package app.enol

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class Failure { NO_KEY, NO_MODEL, HTTP, TIMEOUT, OFFLINE, TLS, NETWORK, BAD_URL, BAD_REPLY }

class AiError(
    val kind: Failure, val code: Int = 0, val detail: String = "",
    /** Set when the Gemini fallback failed too: the first provider's failure. */
    val earlier: AiError? = null,
) : Exception(detail)

data class Turn(val fromUser: Boolean, val text: String)

data class AiSettings(
    val provider: Provider, val key: String, val model: String, val baseUrl: String,
    val fallback: String = "",
    val backup: AiSettings? = null,
) {
    val usable: Boolean get() = key.isNotBlank() || backup != null

    companion object {
        private fun of(config: Config, p: Provider) =
            AiSettings(p, config.key(p), config.model(p), config.baseUrl, config.fallback(p))

        /** The chosen provider, with Gemini behind it when a Gemini key exists. */
        fun from(config: Config): AiSettings {
            val primary = of(config, config.provider)
            val gemini = of(config, Provider.GEMINI)
            return if (primary.provider == Provider.GEMINI || gemini.key.isBlank()) primary
            else primary.copy(backup = gemini)
        }
    }
}

/** [failed] is why the chosen provider did not answer, when the fallback did. */
data class AiReply(val text: String, val failed: AiError? = null)

/** Blocking network calls: run off the main thread. */
object AiClient {
    private const val GEMINI = "https://generativelanguage.googleapis.com/v1beta"
    private const val CLAUDE = "https://api.anthropic.com/v1"

    private const val XPL = "https://api.experientiallabs.ai/v1"

    private const val BUSY = 503
    private const val MAX_TOKENS = 4096
    private const val RETRY_DELAY = 1500L

    fun complete(s: AiSettings, system: String, turns: List<Turn>, onRetry: () -> Unit = {}): AiReply {
        val first = try {
            return AiReply(attempt(s, system, turns, onRetry))
        } catch (e: AiError) {
            e
        }
        val spare = s.backup ?: throw first
        if (first.kind == Failure.OFFLINE) throw first
        onRetry()
        try {
            return AiReply(attempt(spare, system, turns, onRetry), first)
        } catch (e: AiError) {
            throw AiError(e.kind, e.code, e.detail, earlier = first)
        }
    }

    /** One provider. On a temporary error: one retry, then its fallback model on 503. */
    private fun attempt(s: AiSettings, system: String, turns: List<Turn>, onRetry: () -> Unit): String {
        if (s.key.isBlank()) throw AiError(Failure.NO_KEY)
        if (s.model.isBlank()) throw AiError(Failure.NO_MODEL)
        try {
            return ask(s, system, turns)
        } catch (e: AiError) {
            if (!temporary(e)) throw e
        }
        onRetry()
        Thread.sleep(RETRY_DELAY)
        try {
            return ask(s, system, turns)
        } catch (e: AiError) {
            if (e.code != BUSY || s.fallback.isBlank() || s.fallback == s.model) throw e
        }
        try {
            return ask(s.copy(model = s.fallback), system, turns)
        } catch (e: AiError) {
            throw AiError(e.kind, e.code, "fallback ${s.fallback}: ${e.detail}")
        }
    }

    private fun temporary(e: AiError) =
        e.code in listOf(500, 502, 503, 504) || e.kind == Failure.TIMEOUT || e.kind == Failure.NETWORK

    private fun ask(s: AiSettings, system: String, turns: List<Turn>): String {
        val text = try {
            when (s.provider) {
                Provider.GEMINI -> gemini(s, system, turns)
                Provider.CLAUDE -> claude(s, system, turns)
                Provider.OPENAI -> openai(s, system, turns)
                Provider.XPL -> openai(s.copy(baseUrl = XPL), system, turns)
            }.trim()
        } catch (e: JSONException) {
            throw AiError(Failure.BAD_REPLY, detail = e.message.orEmpty())
        }
        if (text.isEmpty()) throw AiError(Failure.BAD_REPLY, detail = "empty reply")
        return text
    }

    /** Model names the key can actually use. */
    fun models(s: AiSettings): List<String> {
        if (s.key.isBlank()) throw AiError(Failure.NO_KEY)
        try {
            val url = when (s.provider) {
                Provider.GEMINI -> "$GEMINI/models?pageSize=200"
                Provider.CLAUDE -> "$CLAUDE/models?limit=100"
                Provider.OPENAI -> s.baseUrl.trimEnd('/') + "/models"
                Provider.XPL -> "$XPL/models"
            }
            val json = request(url, headers(s), null)
            val list = json.getJSONArray(if (s.provider == Provider.GEMINI) "models" else "data")
            return (0 until list.length()).map { list.getJSONObject(it) }
                .filter {
                    s.provider != Provider.GEMINI ||
                        it.optJSONArray("supportedGenerationMethods")?.toString().orEmpty().contains("generateContent")
                }
                .map { it.optString(if (s.provider == Provider.GEMINI) "name" else "id").removePrefix("models/") }
                .filter { it.isNotBlank() }
        } catch (e: JSONException) {
            throw AiError(Failure.BAD_REPLY, detail = e.message.orEmpty())
        }
    }

    private fun headers(s: AiSettings): Map<String, String> = when (s.provider) {
        Provider.GEMINI -> mapOf("x-goog-api-key" to s.key)
        Provider.CLAUDE -> mapOf("x-api-key" to s.key, "anthropic-version" to "2023-06-01")
        Provider.OPENAI, Provider.XPL -> mapOf("Authorization" to "Bearer ${s.key}")
    }

    private fun gemini(s: AiSettings, system: String, turns: List<Turn>): String {
        val contents = JSONArray()
        turns.forEach {
            contents.put(JSONObject().put("role", if (it.fromUser) "user" else "model")
                .put("parts", JSONArray().put(JSONObject().put("text", it.text))))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
        val json = request("$GEMINI/models/${s.model}:generateContent", headers(s), body)
        val parts = json.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        return (0 until parts.length()).map { parts.getJSONObject(it) }
            .filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }
    }

    private fun claude(s: AiSettings, system: String, turns: List<Turn>): String {
        val body = JSONObject().put("model", s.model).put("max_tokens", MAX_TOKENS)
            .put("system", system).put("messages", messages(turns))
        val content = request("$CLAUDE/messages", headers(s), body).getJSONArray("content")
        return (0 until content.length()).map { content.getJSONObject(it) }
            .filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
    }

    private fun openai(s: AiSettings, system: String, turns: List<Turn>): String {
        val all = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        val rest = messages(turns)
        for (i in 0 until rest.length()) all.put(rest.getJSONObject(i))
        val body = JSONObject().put("model", s.model).put("messages", all)
        // Other OpenAI-compatible services disagree on this field's name, so only the known gateway gets it.
        if (s.provider == Provider.XPL) body.put("max_tokens", MAX_TOKENS)
        val json = request(s.baseUrl.trimEnd('/') + "/chat/completions", headers(s), body)
        return json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
    }

    private fun messages(turns: List<Turn>): JSONArray {
        val out = JSONArray()
        turns.forEach {
            out.put(JSONObject().put("role", if (it.fromUser) "user" else "assistant").put("content", it.text))
        }
        return out
    }

    /** GET when [body] is null, otherwise POST. Every failure becomes an [AiError]. */
    private fun request(url: String, headers: Map<String, String>, body: JSONObject?): JSONObject {
        if (!url.startsWith("https://")) throw AiError(Failure.BAD_URL, detail = url)
        var connection: HttpURLConnection? = null
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            connection = c
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = false // never forward the key elsewhere
            headers.forEach { (name, value) -> c.setRequestProperty(name, value) }
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(text).getJSONObject("error").getString("message") }
                    .getOrDefault(text)
                throw AiError(Failure.HTTP, code, message.take(180))
            }
            return JSONObject(text)
        } catch (e: SocketTimeoutException) {
            throw AiError(Failure.TIMEOUT)
        } catch (e: UnknownHostException) {
            throw AiError(Failure.OFFLINE)
        } catch (e: ConnectException) {
            throw AiError(Failure.OFFLINE)
        } catch (e: SSLException) {
            throw AiError(Failure.TLS, detail = e.message.orEmpty())
        } catch (e: MalformedURLException) {
            throw AiError(Failure.BAD_URL, detail = url)
        } catch (e: JSONException) {
            throw AiError(Failure.BAD_REPLY, detail = e.message.orEmpty())
        } catch (e: IOException) {
            throw AiError(Failure.NETWORK, detail = "${e.javaClass.simpleName}: ${e.message}".take(180))
        } finally {
            connection?.disconnect()
        }
    }
}

/** The real reason, in the user's language. */
fun explainAi(error: Throwable, arabic: Boolean): String {
    fun t(ar: String, en: String) = if (arabic) ar else en
    val e = error as? AiError
        ?: return t("خطأ غير متوقع", "Unexpected error") + ": ${error.javaClass.simpleName}"
    val detail = if (e.detail.isBlank()) "" else "\n${e.detail}"
    e.earlier?.let { first ->
        val second = AiError(e.kind, e.code, e.detail)
        return explainAi(first, arabic) + "\n" + t("وفشل Gemini الاحتياطي: ", "The Gemini fallback failed too: ") +
            explainAi(second, arabic)
    }
    return when (e.kind) {
        Failure.NO_KEY -> t("المفتاح ناقص: الصقه من الإعدادات.", "Missing API key: add it in Settings.")
        Failure.NO_MODEL -> t("ما اخترت موديل من الإعدادات.", "No model selected in Settings.")
        Failure.TIMEOUT -> t("انتهت مهلة الشبكة. الإنترنت بطيء أو الخدمة متأخرة.",
            "Network timeout. Slow internet or a slow service.")
        Failure.OFFLINE -> t("ما في اتصال بالخادم. افحص الإنترنت أو الـ VPN.",
            "Can't reach the server. Check internet or VPN.")
        Failure.TLS -> t("فشل الاتصال الآمن. تأكد من تاريخ الهاتف والـ VPN.",
            "Secure connection failed. Check the phone date and VPN.") + detail
        Failure.NETWORK -> t("خطأ شبكة", "Network error") + detail
        Failure.BAD_URL -> t("الرابط لازم يبدأ بـ https://", "The URL must start with https://") + detail
        Failure.BAD_REPLY -> t("الخدمة ردت برد فارغ أو غير مفهوم.", "The service sent an empty or unreadable reply.") + detail
        Failure.HTTP -> when {
            e.code == 401 || (e.code == 400 && e.detail.contains("API key", ignoreCase = true)) ->
                t("المفتاح غلط أو منتهي (${e.code}).", "Invalid or expired key (${e.code}).")
            e.code == 402 -> t("رصيد المزود خلص (402).", "The provider balance is used up (402).") + detail
            e.code == 403 -> t("المفتاح ما إله صلاحية، أو الخدمة غير متاحة في منطقتك (403).",
                "The key lacks permission, or the service isn't available in your region (403).") + detail
            e.code == 404 -> t("الموديل غير موجود (404). اضغط \"جلب الموديلات\" واختر واحد.",
                "Model not found (404). Tap \"Load models\" and pick one.") + detail
            e.code == 429 -> t("وصلت الحد (Limit): خلصت الحصة أو الطلبات كثيرة (429).", "Limit reached: quota or rate limit (429).") + detail
            e.code == 503 -> t("خادم الذكاء مشغول (503) جرّبت أكثر من مرة وما زبط. أعد المحاولة بعد شوي.",
                "The AI server is busy (503) I retried and it's still busy. Try again shortly.")
            e.code >= 500 -> t("خادم الذكاء مشغول (${e.code}). جرّب بعد دقيقة.",
                "The AI server is busy (${e.code}). Try again in a minute.")
            else -> t("الخدمة رفضت الطلب (${e.code}).", "The service rejected the request (${e.code}).") + detail
        }
    }
}
