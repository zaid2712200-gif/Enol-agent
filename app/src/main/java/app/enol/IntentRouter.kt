package app.enol

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings

data class Reply(val en: String, val ar: String) {
    fun text(arabic: Boolean) = if (arabic) ar else en
}

/** [acted] is true when another screen was opened. */
data class Outcome(val reply: Reply, val acted: Boolean = false)

/** Runs a parsed command on the device. */
class IntentRouter(private val context: Context) {
    private val prefs = context.getSharedPreferences("enol", Context.MODE_PRIVATE)

    /** Returns null when the command is not a device action, or the app was not found. */
    fun run(command: Command): Outcome? = when (command) {
        Command.WhatsApp -> {
            val pm = context.packageManager
            launch(pm.getLaunchIntentForPackage("com.whatsapp")
                ?: pm.getLaunchIntentForPackage("com.whatsapp.w4b"),
                "Opening WhatsApp", "أفتح واتساب")
        }
        Command.YouTube -> launch(
            context.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                ?: web("https://www.youtube.com"),
            "Opening YouTube", "أفتح يوتيوب")
        is Command.SearchYouTube -> searchYouTube(command.query)
        is Command.Maps -> launch(web("geo:0,0?q=" + Uri.encode(command.query)),
            "Opening Maps", "أفتح الخرائط")
        is Command.Call -> dial(command.target)
        is Command.OpenApp -> openApp(command.name)
        is Command.Save -> {
            prefs.edit().putString("prompt", command.text).apply()
            Outcome(Reply("Saved. Say \"copy\" to copy it.", "حفظت النص. قل \"انسخ\" لنسخه."))
        }
        Command.Copy -> copy()
        Command.Help -> Outcome(Reply(
            "Try:\n• open Discord (any installed app)\n• search YouTube for …\n• navigate to …\n• call 0791234567\n• save … / copy",
            "جرّب:\n• افتح ديسكورد (أي تطبيق مثبت)\n• ابحث في يوتيوب عن …\n• خذني إلى …\n• اتصل على 0791234567\n• احفظ … / انسخ"))
        Command.Greeting, Command.Unknown -> null
    }

    fun isInstalled(pkg: String) = context.packageManager.getLaunchIntentForPackage(pkg) != null

    fun openApp(name: String, exact: Boolean = false): Outcome? {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val labels = apps.map { it.loadLabel(pm).toString() }
        val index = AppMatcher.best(name, labels, exact)
        if (index >= 0) {
            val info = apps[index].activityInfo
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(info.packageName, info.name))
            return launch(intent, "Opening ${labels[index]}", "أفتح ${labels[index]}")
        }
        // System screens whose labels differ between phones.
        val wanted = AppMatcher.candidates(name)
        return when {
            "settings" in wanted -> launch(Intent(Settings.ACTION_SETTINGS),
                "Opening Settings", "أفتح الإعدادات")
            "camera" in wanted -> launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                "Opening Camera", "أفتح الكاميرا")
            else -> null
        }
    }

    private fun web(uri: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri))

    private fun searchYouTube(query: String): Outcome {
        val intent = web("https://www.youtube.com/results?search_query=" + Uri.encode(query))
        val en = "Searching YouTube"
        val ar = "أبحث في يوتيوب"
        return if (start(Intent(intent).setPackage("com.google.android.youtube")))
            Outcome(Reply(en, ar), true)
        else launch(intent, en, ar) // no YouTube app: use whatever handles the link
    }

    private fun dial(target: String): Outcome {
        val number = CommandParser.phoneNumber(target)
        val intent = Intent(Intent.ACTION_DIAL,
            Uri.parse(if (number.isEmpty()) "tel:" else "tel:${Uri.encode(number)}"))
        return if (number.isEmpty())
            launch(intent, "Dialer open. Choose the contact or type the number.",
                "فتحت الهاتف، اختر جهة الاتصال أو اكتب الرقم.")
        else launch(intent, "Press call to confirm: $number", "اضغط اتصال للتأكيد: $number")
    }

    private fun copy(): Outcome {
        val text = prefs.getString("prompt", null)
            ?: return Outcome(Reply("Nothing saved yet", "لا يوجد نص محفوظ"))
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("Enol", text))
        return Outcome(Reply("Copied", "تم النسخ"))
    }

    private fun start(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    private fun launch(intent: Intent?, en: String, ar: String): Outcome =
        if (intent != null && start(intent)) Outcome(Reply(en, ar), true)
        else Outcome(Reply("That app isn't installed", "التطبيق غير مثبت"))
}
