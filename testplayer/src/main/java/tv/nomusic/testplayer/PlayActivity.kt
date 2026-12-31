package tv.nomusic.testplayer

import android.app.Activity
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import java.io.File

/** adb shell am start -n tv.nomusic.testplayer/.PlayActivity --es file test.wav */
class PlayActivity : Activity() {
    private var player: MediaPlayer? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(TextView(this).apply { text = "Test player"; textSize = 32f })
        play(intent)
    }

    override fun onNewIntent(intent: Intent) = play(intent)

    private fun play(intent: Intent) {
        player?.release()
        val name = intent.getStringExtra("file") ?: return
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
            )
            setDataSource(File(filesDir, name).path)
            setOnCompletionListener { Log.i("TestPlayer", "END $name") }
            prepare()
            start()
            Log.i("TestPlayer", "START $name")
        }
    }

    override fun onDestroy() {
        player?.release()
        super.onDestroy()
    }
}
