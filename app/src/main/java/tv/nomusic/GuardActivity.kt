package tv.nomusic

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/** Общий порядок запуска: разрешения -> согласие на захват (для вырезания) -> служба. */
abstract class GuardActivity : Activity() {
    protected open fun onGuardStarted() {}
    protected open fun onGuardDenied() {}

    protected fun startGuard() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.RECORD_AUDIO
            if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        }
        if (need.isNotEmpty()) return requestPermissions(need.toTypedArray(), REQ_PERMISSIONS)
        val prefs = Prefs(this)
        if (prefs.mode == Mode.CUT && Build.VERSION.SDK_INT >= 29 && Sessions.allowed(this)) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), REQ_PROJECTION
                )
                return
            } catch (_: ActivityNotFoundException) { /* на некоторых ТВ окна согласия нет */ }
        }
        launch(null)
    }

    private fun launch(projection: Intent?) {
        GuardService.start(this, projection)
        onGuardStarted()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (code != REQ_PERMISSIONS) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startGuard()
        else onGuardDenied()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code == REQ_PROJECTION) launch(if (result == RESULT_OK) data else null)
    }

    private companion object {
        const val REQ_PERMISSIONS = 1
        const val REQ_PROJECTION = 2
    }
}

/** Невидимый экран для запуска службы после включения ТВ. */
class AutoStartActivity : GuardActivity() {
    private var asked = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        asked = state != null
    }

    override fun onResume() {
        super.onResume()
        if (!asked) { asked = true; startGuard() }
    }

    override fun onGuardStarted() = finish()
    override fun onGuardDenied() = finish()
}
