package tv.nomusic

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process

data class TvApp(val pkg: String, val label: String, val media: Boolean)

object Apps {
    private val hints = listOf(
        "tv", "video", "music", "player", "kino", "movie", "film", "cinema", "stream", "radio", "youtube", "netflix",
        "ivi", "okko", "wink", "kion", "premier", "vlc", "kodi", "spotify", "twitch", "plex", "tube", "iptv", "media"
    )

    /** Установленные приложения; мультимедийные идут первыми. */
    fun installed(context: Context): List<TvApp> {
        val pm = context.packageManager
        val media = pm.queryIntentServices(Intent("android.media.browse.MediaBrowserService"), 0)
            .map { it.serviceInfo.packageName }.toSet()
        return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { TvApp(it.packageName, pm.getApplicationLabel(it).toString(), isMedia(it, media)) }
            .sortedWith(compareByDescending<TvApp> { it.media }.thenBy { it.label.lowercase() })
    }

    private fun isMedia(info: ApplicationInfo, services: Set<String>): Boolean =
        listOf("settings", "launcher").none { it in info.packageName } && (info.category in listOf(
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_GAME
        ) || info.packageName in services ||
            info.packageName.lowercase().split('.', '_').any { part -> hints.any { part == it || (it.length > 3 && it in part) } })

    fun label(context: Context, pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) { pkg }

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        return when (ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)) {
            AppOpsManager.MODE_ALLOWED -> true
            // Доступ могли выдать и через adb (install -g, pm grant), тогда он записан как обычное разрешение.
            AppOpsManager.MODE_DEFAULT ->
                context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }
}

/** Определяет, какое приложение сейчас на экране (нужен «Доступ к статистике использования»). */
class ForegroundApp(private val context: Context) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private var since = System.currentTimeMillis() - 6 * 3600_000L
    private var last: String? = null

    fun poll(): String? {
        if (!Apps.hasUsageAccess(context)) return null
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(since, now) ?: return last
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) last = e.packageName
        }
        since = now - 2000 // события иногда приходят с задержкой
        return last
    }
}
