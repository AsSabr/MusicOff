package tv.nomusic

import android.content.Context
import tv.nomusic.GuardState.Phase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Текст окна отладки: что приложение слышит, что решило и как быстро. */
class Diagnostics(private val version: String) {
    class Facts(
        val state: GuardState.Snapshot,
        val scores: Scores?,
        val levelDb: Float,
        val method: Int,
        val switchMs: Int,
        val fast: String,
        /** Задержка звукового тракта ТВ и с каким опозданием звук слышим мы, мс; -1: неизвестно. */
        val outputMs: Int,
        val lagMs: Int,
    )

    private val events = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun event(text: String) {
        events.addLast("${clock.format(Date())}  $text")
        while (events.size > 5) events.removeFirst()
    }

    @Synchronized
    fun text(ui: Context, f: Facts) = buildList {
        add(ui.getString(R.string.dbg_title, version))
        add(ui.getString(phaseText(f.state.phase)))
        f.state.app?.let { add(ui.getString(R.string.now_app, it)) }
        add("${bar(f.state.music)} ${percent(f.state.music)}  ${ui.getString(R.string.music)}")
        add("${bar(f.state.speech)} ${percent(f.state.speech)}  ${ui.getString(R.string.speech)}")
        f.scores?.let { add(ui.getString(R.string.dbg_hears, it.top)) }
        add(ui.getString(R.string.dbg_level, f.levelDb.toInt()) + "  ·  " + ui.getString(f.method))
        add(ui.getString(R.string.dbg_times, f.state.inferMs, f.switchMs))
        add(ui.getString(R.string.dbg_fast, f.fast))
        add(ui.getString(R.string.dbg_lag, known(f.lagMs), known(f.outputMs)))
        f.state.note?.let { add("⚠ $it") }
        if (events.isNotEmpty()) add("")
        addAll(events)
    }.joinToString("\n")

    private fun known(ms: Int) = if (ms < 0) "?" else ms.toString()
    private fun bar(v: Float): String { val n = (v * 10 + 0.5f).toInt().coerceIn(0, 10); return "■".repeat(n) + "□".repeat(10 - n) }
    private fun percent(v: Float) = "${(v * 100).toInt()}%"

    companion object {
        fun phaseText(p: Phase) = when (p) {
            Phase.OFF -> R.string.st_off
            Phase.IDLE -> R.string.st_idle
            Phase.LISTENING -> R.string.st_listening
            Phase.MUTED -> R.string.st_muted
            Phase.FILTERED -> R.string.st_filtered
            Phase.CUTTING -> R.string.st_cutting
            Phase.EXCLUDED -> R.string.st_excluded
            Phase.SPEECH -> R.string.st_speech
        }
    }
}
