package tv.nomusic

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.tv.TvInputService
import android.os.Build
import android.util.Log
import java.io.File

/**
 * Пустой «ТВ-вход», нужен только для автозапуска на телевизорах TCL. Он ничего не показывает и не принимает.
 *
 * Менеджер запуска TCL (TclAppBoot) не даёт системе запускать сторонние приложения при включении. Для приложений с
 * ТВ-входом он, по отзывам владельцев, делает исключение, но только для служб: сигнал о включении (проверено на
 * Smart TV Pro, Android 14) не доходит и до них. Поэтому запускает приложение BootJob, а вход открывает ему дорогу.
 * На других устройствах вход выключен, и в списке входов его нет.
 */
class BootInput : TvInputService() {
    override fun onCreateSession(inputId: String): Session? = null

    companion object {
        fun isTcl(maker: String?, brand: String?) = listOf(maker, brand).any { it.equals("TCL", ignoreCase = true) }

        /** Нужен ли обход. Файл force_tcl в папке приложения включает его на любом устройстве, только для проверки. */
        fun wanted(context: Context) =
            isTcl(Build.MANUFACTURER, Build.BRAND) || File(context.filesDir, "force_tcl").exists()

        fun set(context: Context, autoStart: Boolean) {
            val on = autoStart && wanted(context)
            val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            runCatching {
                val me = ComponentName(context, BootInput::class.java)
                val pm = context.packageManager
                if (pm.getComponentEnabledSetting(me) == state) return
                // Обычно Android записывает такое на диск через 10 с, а ТВ могут выключить из розетки раньше.
                val now = if (Build.VERSION.SDK_INT >= 33) PackageManager.SYNCHRONOUS else 0
                pm.setComponentEnabledSetting(me, state, PackageManager.DONT_KILL_APP or now)
                Log.i("NoMusic", "autostart: tv input on=$on")
            }.onFailure { Log.w("NoMusic", "autostart: tv input $it") }
        }
    }
}
