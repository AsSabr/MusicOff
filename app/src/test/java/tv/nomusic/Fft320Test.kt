package tv.nomusic

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class Fft320Test {
    @Test fun sameAsDefinitionAndBack() {
        val rnd = Random(3); val x = FloatArray(320) { rnd.nextFloat() - .5f }; val f = Fft320(); f.real(x)
        for (k in 0..160) {
            var r = 0.0; var m = 0.0
            for (i in 0 until 320) { r += x[i] * cos(2 * PI * k * i / 320); m -= x[i] * sin(2 * PI * k * i / 320) }
            assertEquals(r, f.re[k].toDouble(), 1e-4); assertEquals(m, f.im[k].toDouble(), 1e-4)
        }
        val y = FloatArray(320); f.inverse(y)
        for (i in 0 until 320) assertEquals(x[i], y[i] / 320, 1e-6f)
    }
}
