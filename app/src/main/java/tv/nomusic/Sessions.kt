package tv.nomusic

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import java.util.concurrent.TimeUnit

data class PlayerSession(val session: Int, val uid: Int, val started: Boolean)

/** Находит звуковые сессии других приложений. Нужно разрешение DUMP, его выдают один раз через adb. */
object Sessions {
    fun allowed(context: Context) =
        context.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED

    fun playing(): List<PlayerSession> = try {
        val p = ProcessBuilder("dumpsys", "-t", "3", "audio").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor(1, TimeUnit.SECONDS)
        parse(text).filter { it.uid != Process.myUid() }
    } catch (e: Exception) {
        Log.w("NoMusic", "dumpsys: $e")
        emptyList()
    }

    private val line = Regex("""AudioPlaybackConfiguration .*?u/pid:(\d+)/\d+.*?state:(\w+).*?usage=USAGE_(MEDIA|GAME|UNKNOWN)\b.*?sessionId:(\d+)""")

    fun parse(dump: String): List<PlayerSession> = line.findAll(dump)
        .map { PlayerSession(it.groupValues[4].toInt(), it.groupValues[1].toInt(), it.groupValues[2] == "started") }
        .filter { it.session > 0 }
        .distinctBy { it.session }
        .toList()
}

/** Заглушает исходный звук чужих сессий, пока мы сами проигрываем обработанную копию. */
class SessionMuter {
    private val muted = HashMap<Int, EffectMuter>()

    /** @return сколько играющих сессий сейчас заглушено. */
    @Synchronized
    fun sync(sessions: List<PlayerSession>): Int {
        val ids = sessions.map { it.session }.toSet()
        muted.keys.filter { it !in ids }.forEach { muted.remove(it)?.release() }
        for (id in ids) if (id !in muted) EffectMuter.open(id)?.let { it.apply(Action.MUTE); muted[id] = it }
        return sessions.count { it.started && it.session in muted }
    }

    @Synchronized
    fun release() {
        muted.values.forEach { it.release() }
        muted.clear()
    }
}
