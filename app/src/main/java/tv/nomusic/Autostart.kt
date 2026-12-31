package tv.nomusic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log

object Autostart {
    /** С Android 10 запустить экран из фона можно только с разрешением «Поверх других приложений». */
    fun allowed(context: Context) = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(context)

    fun launch(context: Context) {
        if (!allowed(context)) return
        runCatching {
            context.startActivity(Intent(context, AutoStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w("NoMusic", "autostart: $it") }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        if (prefs.enabled && prefs.autoStart) Autostart.launch(context)
    }
}
