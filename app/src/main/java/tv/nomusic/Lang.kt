package tv.nomusic

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** Язык приложения выбирается в его настройках и не зависит от языка устройства. */
object Lang {
    val codes = listOf("en", "ru", "tr", "ar")
    val names = listOf("English", "Русский", "Türkçe", "العربية")

    fun wrap(base: Context): Context {
        val lang = Prefs(base).lang
        // Цифры и в арабском обычные: арабский ноль не отличить от точки.
        val locale = Locale.forLanguageTag(if (lang == "ar") "ar-u-nu-latn" else lang)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        cfg.setLayoutDirection(locale)
        return base.createConfigurationContext(cfg)
    }
}

fun appVersion(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

/** Экран на выбранном языке. */
abstract class LocalActivity : Activity() {
    protected open val screen = GuardState.Screen.OTHER

    override fun onResume() { super.onResume(); GuardState.screen = screen }
    override fun onPause() { if (GuardState.screen == screen) GuardState.screen = GuardState.Screen.NONE; super.onPause() }
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))
}
