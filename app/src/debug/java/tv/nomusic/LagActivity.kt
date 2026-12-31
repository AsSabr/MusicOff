package tv.nomusic

import android.app.Activity
import android.os.Bundle
import android.util.Log

/** am start -n tv.nomusic/.LagActivity --ei ms 300: Visualizer опаздывает, как на телевизоре с долгим звуковым трактом. */
class LagActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val ms = intent.getIntExtra("ms", 0)
        Log.i("NoMusic", "lag=$ms ok=${VisualizerLag.set(ms)} output=${VisualizerLag.ofOutput(this)}")
        finish()
    }
}
