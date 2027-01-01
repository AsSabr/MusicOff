package tv.nomusic

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/** Текущее состояние защиты для экрана приложения. */
object GuardState {
    enum class Phase { OFF, IDLE, LISTENING, MUTED, LOWERED, FILTERED, CUTTING, EXCLUDED, SPEECH }

    data class Snapshot(
        val phase: Phase = Phase.OFF,
        val note: String? = null,
    )

    /** Открыт ли сейчас наш экран. */
    @Volatile var ownScreen = false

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
