package tv.nomusic

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/** Текущее состояние защиты для экрана приложения. */
object GuardState {
    enum class Phase { OFF, IDLE, LISTENING, MUTED, FILTERED, CUTTING, EXCLUDED, SPEECH }

    data class Snapshot(
        val phase: Phase = Phase.OFF,
        val music: Float = 0f,
        val speech: Float = 0f,
        val app: String? = null,
        val inferMs: Int = 0,
        val note: String? = null,
    )

    /** Какой из наших экранов открыт: окна поверх него располагаются так, чтобы ничего не закрыть. */
    enum class Screen { NONE, MAIN, OTHER }
    @Volatile var screen = Screen.NONE

    @Volatile var current = Snapshot()
        private set
    private val listeners = CopyOnWriteArraySet<(Snapshot) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun publish(s: Snapshot) {
        current = s
        main.post { listeners.forEach { it(s) } }
    }

    fun observe(l: (Snapshot) -> Unit) { listeners += l; l(current) }
    fun remove(l: (Snapshot) -> Unit) { listeners -= l }
}
