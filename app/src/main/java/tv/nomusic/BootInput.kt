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
 * Менеджер запуска TCL (TclAppBoot) не передаёт сторонним приложениям сигнал о включении, а выданное через adb
 * разрешение AUTO_START сам сбрасывает. Приложения, у которых есть ТВ-вход, он, по отзывам владельцев, пропускает.
 * На других устройствах вход выключен, и в списке входов его нет.
 */
class BootInput : TvInputService() {
    override fun onCreateSession(inputId: String): Session? = null

    companion object {
        fun isTcl(maker: String?, brand: String?) = listOf(maker, brand).any { it.equals("TCL", ignoreCase = true) }

        /** Файл force_tcl в папке приложения включает вход на любом устройстве: нужен только для проверки. */
        fun set(context: Context, autoStart: Boolean) {
            val on = autoStart && (isTcl(Build.MANUFACTURER, Build.BRAND) || File(context.filesDir, "force_tcl").exists())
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
