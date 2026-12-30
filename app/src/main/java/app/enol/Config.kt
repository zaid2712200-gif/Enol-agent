package app.enol

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Provider(val label: String, val models: List<String>) {
    XPL("Experiential", listOf("claude-haiku-4.5", "claude-haiku-5.5")),
    GEMINI("Gemini", listOf("gemini-flash-latest", "gemini-3.8-flash", "gemini-3.5-flash-lite")),
    CLAUDE("Claude", listOf("claude-haiku-5-5", "claude-sonnet-5-6", "claude-opus-5-6")),
    OPENAI("OpenAI-compatible", emptyList()),
}

/** Keys injected at build time (debug builds only, empty unless the build asked for them). */
private fun builtInKey(p: Provider) = when (p) {
    Provider.XPL -> BuildConfig.XPL_API_KEY
    Provider.GEMINI -> BuildConfig.GEMINI_API_KEY
    Provider.CLAUDE, Provider.OPENAI -> ""
}

/** Settings stored on this phone only. The manifest disables backup so keys are not copied out. */
class Config(context: Context) {
    private val prefs = context.getSharedPreferences("enol", Context.MODE_PRIVATE)
    private val secrets = context.getSharedPreferences("enol_ai", Context.MODE_PRIVATE)

    var uiArabic: Boolean
        get() = prefs.getBoolean("ui_arabic", true)
        set(v) = prefs.edit().putBoolean("ui_arabic", v).apply()

    var voiceArabic: Boolean
        get() = prefs.getBoolean("arabic", true)
        set(v) = prefs.edit().putBoolean("arabic", v).apply()

    var motion: Boolean
        get() = prefs.getBoolean("motion", true)
        set(v) = prefs.edit().putBoolean("motion", v).apply()

    var externalArt: Boolean
        get() = prefs.getBoolean("external_art", false)
        set(v) = prefs.edit().putBoolean("external_art", v).apply()

    var email: String
        get() = prefs.getString("email", "").orEmpty()
        set(v) = prefs.edit().putString("email", v).apply()

    var showEmail: Boolean
        get() = prefs.getBoolean("show_email", false)
        set(v) = prefs.edit().putBoolean("show_email", v).apply()

    var detailed: Boolean
        get() = prefs.getBoolean("detailed", true)
        set(v) = prefs.edit().putBoolean("detailed", v).apply()

    var bubbleEnabled: Boolean
        get() = prefs.getBoolean("bubble_enabled", true)
        set(v) = prefs.edit().putBoolean("bubble_enabled", v).apply()

    var wakeWord: Boolean
        get() = prefs.getBoolean("wake_word", false)
        set(v) = prefs.edit().putBoolean("wake_word", v).apply()

    var cloudVoice: Boolean
        get() = prefs.getBoolean("cloud_voice", true)
        set(v) = prefs.edit().putBoolean("cloud_voice", v).apply()

    val elevenKey: String get() = storedElevenKey.ifBlank { BuildConfig.ELEVENLABS_API_KEY }

    var storedElevenKey: String
        get() = secrets.getString("key_ELEVEN", "").orEmpty()
        set(v) = secrets.edit().putString("key_ELEVEN", cleanKey(v)).apply()

    var elevenVoice: String
        get() = secrets.getString("eleven_voice", "").orEmpty().ifBlank { "JBFqnCBsd6RMkjVDRZzb" }
        set(v) = secrets.edit().putString("eleven_voice", v.trim()).apply()

    var provider: Provider
        get() = Provider.entries.firstOrNull { it.name == secrets.getString("provider", null) }
            ?: if (key(Provider.XPL).isNotBlank()) Provider.XPL else Provider.GEMINI
        set(v) = secrets.edit().putString("provider", v.name).apply()

    fun storedKey(p: Provider) = secrets.getString("key_${p.name}", "").orEmpty()
    fun hasBuiltInKey(p: Provider) = builtInKey(p).isNotBlank()
    fun key(p: Provider = provider) = storedKey(p).ifBlank { builtInKey(p) }
    fun model(p: Provider = provider) = secrets.getString("model_${p.name}", "").orEmpty()
        .ifBlank { p.models.firstOrNull().orEmpty() }

    /** Tried once when the main model stays busy (503). Empty means none. */
    fun fallback(p: Provider = provider) = secrets.getString("fallback_${p.name}", "").orEmpty()
    fun saveFallback(p: Provider, model: String) =
        secrets.edit().putString("fallback_${p.name}", model.trim()).apply()

    var baseUrl: String
        get() = secrets.getString("base_url", "").orEmpty().ifBlank { "https://api.openai.com/v1" }
        set(v) = secrets.edit().putString("base_url", v.trim()).apply()

    fun save(p: Provider, key: String, model: String) = secrets.edit()
        .putString("key_${p.name}", cleanKey(key)).putString("model_${p.name}", model.trim()).apply()

    /** Pasted keys often carry spaces, line breaks or invisible direction marks. */
    fun cleanKey(key: String) = key.filter { it.code in 33..126 }
}

/** Visual preferences as Compose state, so every emblem updates at once. */
object Look {
    var motion by mutableStateOf(true)
    var external by mutableStateOf(false)
    var saver by mutableStateOf(false) // the phone's battery saver is on

    /** Animate only when the user wants motion and the battery allows it. */
    val animate: Boolean get() = motion && !saver

    var email by mutableStateOf("")
    var showEmail by mutableStateOf(false)

    fun load(config: Config) {
        email = config.email
        showEmail = config.showEmail
        motion = config.motion
        external = config.externalArt
    }

    fun readBattery(context: Context) {
        saver = context.getSystemService(PowerManager::class.java).isPowerSaveMode
    }
}
