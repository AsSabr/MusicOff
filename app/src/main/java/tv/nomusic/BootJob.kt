package tv.nomusic

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Второй путь автозапуска, для TCL. Сигнал о включении менеджер TCL не передаёт даже приложениям с ТВ-входом, а вот
 * службы таких приложений системе запускать, по отзывам, даёт. Сохраняемое задание Android хранит на диске и после
 * включения запускает само, именно как службу.
 *
 * Задание одноразовое, поэтому каждое ставит следующее: на диске всегда лежит одно готовое.
 */
class BootJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val prefs = Prefs(this)
        if (!prefs.enabled || !prefs.autoStart) return false
        // Перезаписать работающее задание нельзя, система его прервёт, поэтому номера чередуются.
        schedule(this, if (params.jobId == ID_A) ID_B else ID_A)
        if (GuardState.current.phase == GuardState.Phase.OFF) {
            Log.i("NoMusic", "autostart: job")
            Autostart.start(this)
        }
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID_A = 1
        private const val ID_B = 2
        /** После короткого отключения питания дольше этого ждать не придётся. */
        private const val STEP_MS = 60_000L

        fun set(context: Context, on: Boolean) {
            runCatching {
                val jobs = context.getSystemService(JobScheduler::class.java)
                if (!on) { jobs.cancel(ID_A); jobs.cancel(ID_B) }
                else if (jobs.getPendingJob(ID_A) == null && jobs.getPendingJob(ID_B) == null) schedule(context, ID_A)
            }.onFailure { Log.w("NoMusic", "autostart: job $it") }
        }

        private fun schedule(context: Context, id: Int) {
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(id, ComponentName(context, BootJob::class.java))
                    .setPersisted(true).setMinimumLatency(STEP_MS)
                    .setOverrideDeadline(STEP_MS) // без срока система может отложить задание на полчаса
                    .build()
            )
        }
    }
}
