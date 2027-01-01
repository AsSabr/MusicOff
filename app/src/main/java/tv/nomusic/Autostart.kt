package tv.nomusic

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

object Autostart {
    private const val ACTION_CHECK = "tv.nomusic.CHECK"
    private const val CHECK_MS = 60_000L
    /** Сколько ждём сигнала о включении, прежде чем решить, что телевизор его не прислал. */
    private const val BOOT_WAIT_MS = 120_000L

    /** С Android 10 запустить экран из фона можно только с разрешением «Поверх других приложений». */
    fun allowed(context: Context) = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(context)

    fun launch(context: Context) {
        if (!allowed(context)) return
        runCatching {
            context.startActivity(Intent(context, AutoStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w("NoMusic", "autostart: $it") }
    }

    private fun boots(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** Запоминаем, что про это включение телевизор нам сообщил (или что мы уже работали). */
    fun noteBoot(context: Context) { Prefs(context).bootSeen = boots(context) }

    /**
     * Телевизор включился, а приложению об этом не сказали. На TCL и некоторых других ТВ автозапуск сторонних
     * приложений запрещён отдельной настройкой, и узнать о ней можно только так.
     */
    fun blocked(context: Context): Boolean {
        val prefs = Prefs(context)
        if (prefs.bootSeen < 0) noteBoot(context) // первый запуск после установки
        return SystemClock.elapsedRealtime() > BOOT_WAIT_MS && boots(context) > prefs.bootSeen
    }

    /** Устройство включилось: поднимаем службу, а если с первого раза не выйдет, попробуем через минуту. */
    fun start(context: Context) {
        noteBoot(context)
        val prefs = Prefs(context)
        if (!prefs.enabled || !prefs.autoStart) return
        watch(context, true)
        launch(context)
    }

    /** Пока приложение включено, раз в минуту проверяем, не закрыл ли его телевизор, например пока спал. */
    fun watch(context: Context, on: Boolean) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val check = PendingIntent.getBroadcast(
            context, 2, Intent(context, BootReceiver::class.java).setAction(ACTION_CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Обычный, не будящий таймер: спящий телевизор он не включит, а сработает сразу после пробуждения.
        if (on) alarms.setRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + CHECK_MS, CHECK_MS, check)
        else alarms.cancel(check)
        BootJob.set(context, on && BootInput.wanted(context))
    }

    /** true, если службу надо поднять: её включили, но сейчас она не работает, а экран горит. */
    fun needed(context: Context, prefs: Prefs) = prefs.enabled && prefs.autoStart &&
        GuardState.current.phase == GuardState.Phase.OFF && context.getSystemService(PowerManager::class.java).isInteractive
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        Log.i("NoMusic", "autostart: ${intent.action} enabled=${prefs.enabled}/${prefs.autoStart} phase=${GuardState.current.phase}")
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            Autostart.start(context)
        } else if (Autostart.needed(context, prefs)) Autostart.launch(context)
    }
}
