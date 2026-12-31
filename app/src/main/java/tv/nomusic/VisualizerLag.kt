package tv.nomusic

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.util.Log
import java.util.UUID

/**
 * Android отдаёт Visualizer звук с опозданием на всю задержку звукового тракта, чтобы картинка анализатора совпадала
 * с тем, что слышно из динамиков. На телевизоре это могут быть сотни миллисекунд. Мы же включаем и заглушаем звук
 * в самом начале тракта, и для нас это потерянное время: начало фразы успевает уйти заглушённым.
 *
 * Открытого способа убрать опоздание нет, но у эффекта есть такой параметр. Ставим его через второе подключение
 * к тому же эффекту; если система этого не разрешит, всё работает как раньше.
 */
object VisualizerLag {
    private val VISUALIZER = UUID.fromString("e46b26a0-dddd-11db-8afd-0002a5d5c51b")
    private val ANY = UUID.fromString("ec7178ec-e5e1-4432-a3f4-4657e6795210")
    private const val PARAM_LATENCY = 2

    fun set(ms: Int): Boolean = try {
        val cls = AudioEffect::class.java
        val fx = cls.getConstructor(UUID::class.java, UUID::class.java, Int::class.java, Int::class.java)
            .newInstance(VISUALIZER, ANY, 1, 0) as AudioEffect
        try {
            val r = cls.getMethod("setParameter", IntArray::class.java, ShortArray::class.java)
                .invoke(fx, intArrayOf(PARAM_LATENCY), shortArrayOf(ms.toShort(), 0)) as Int
            if (r != AudioEffect.SUCCESS) Log.w("NoMusic", "visualizer lag: $r")
            r == AudioEffect.SUCCESS
        } finally {
            fx.release()
        }
    } catch (e: Exception) {
        Log.w("NoMusic", "visualizer lag: ${e.cause ?: e}")
        false
    }

    @Volatile private var hidden = false

    /** Задержка звукового тракта, мс, или -1, если система её не сообщает. */
    fun ofOutput(context: Context): Int = if (hidden) -1 else try {
        val am = context.getSystemService(AudioManager::class.java)
        AudioManager::class.java.getMethod("getOutputLatency", Int::class.java).invoke(am, AudioManager.STREAM_MUSIC) as Int
    } catch (e: Exception) {
        Log.w("NoMusic", "output latency: ${e.cause ?: e}")
        hidden = true // не спрашиваем зря каждую секунду
        -1
    }
}
