package tv.nomusic

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Process
import java.text.Collator

/** [watch]: в нём смотрят видео или слушают музыку. */
data class TvApp(val pkg: String, val label: String, val watch: Boolean)

object Apps {
    /** Ищем внутри слов и в имени пакета, и в названии: плееры, кинотеатры, сайты с видео, музыка, браузеры. */
    private val parts = listOf(
        "video", "music", "player", "kino", "movie", "film", "cinema", "stream", "radio", "tube", "iptv", "mediacenter", "browser", "anime",
        "netflix", "disney", "paramount", "starz", "hotstar", "crunchyroll", "dailymotion", "twitch", "spotify", "stremio", "jellyfin", "plexapp",
        "premier", "megogo", "amediateka", "smotrim", "limehd", "hdrezka", "tabii", "exxen", "tivibu", "digiturk", "shahid", "weyyak", "skyshowtime",
        "firefox", "кино", "видео", "фильм", "плеер", "браузер", "музык"
    )
    /** Слишком короткие, чтобы искать внутри слова: должны совпасть целиком, в имени пакета или в названии. */
    private val brands = setOf(
        "ivi", "иви", "okko", "wink", "kion", "viju", "zona", "lampa", "tod", "puhu", "blutv", "gain", "osn", "viu", "hbo", "hulu", "mubi", "dazn", "viki",
        "iqiyi", "wetv", "zee5", "sonyliv", "bilibili", "rumble", "vimeo", "tiktok", "vlc", "kodi", "plex", "emby", "mpv", "deezer", "chrome", "opera"
    )
    /** Только в имени пакета: в названиях эти слова бывают у чего угодно. */
    private val words = setOf("media", "ott", "avod")
    private val notWatch = listOf(
        "settings", "launcher", "file", "explorer", "xplore", "nextapp", "commander", "gallery", "файл", "проводник", "галерея", "dosya", "galeri", "ملف", "معرض"
    )
    /** Приёмники видео с телефона: в меню это одна строка, своих значков у них нет. */
    const val CAST = "cast"
    private val cast = setOf("com.google.android.apps.mediashell", "com.mediatek.AirplayAPK", "com.tcl.miracast")
    /** Приложения с видео, которые открываются не значком, а с главного экрана ТВ. */
    private val hidden = listOf("com.tcl.channelplus")
    private val notLetters = Regex("[^\\p{L}\\d]+")

    /** Установленные приложения по алфавиту выбранного языка. */
    fun installed(context: Context): List<TvApp> {
        val pm = context.packageManager
        fun owners(list: List<ResolveInfo>) = list.mapNotNull { it.activityInfo ?: it.serviceInfo }.map { it.packageName }.toSet()
        val players = owners(pm.queryIntentActivities(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://media/video"), "video/mp4"), 0)) +
            owners(pm.queryIntentServices(Intent("android.media.browse.MediaBrowserService"), 0))
        val home = owners(pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0))
        val extra = hidden.mapNotNull { info(pm, it) }.map { TvApp(it.packageName, pm.getApplicationLabel(it).toString(), true) } +
            listOfNotNull(TvApp(CAST, context.getString(R.string.app_cast), true).takeIf { cast.any { p -> info(pm, p) != null } })
        return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName && it.packageName !in hidden && it.packageName !in cast }
            .map {
                val label = pm.getApplicationLabel(it).toString()
                val marked = it.packageName in players || it.category == ApplicationInfo.CATEGORY_VIDEO || it.category == ApplicationInfo.CATEGORY_AUDIO
                TvApp(it.packageName, label, it.packageName !in home && forWatching(it.packageName, label, marked))
            }
            .plus(extra)
            .sortedWith(compareBy<TvApp, Any>(Collator.getInstance(context.resources.configuration.locales[0])) { it.label })
    }

    private fun info(pm: PackageManager, pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()?.takeIf { it.enabled }

    /** Под каким именем приложение стоит в списке. */
    fun key(pkg: String) = if (pkg in cast) CAST else pkg

    /** Сколько из выбранных приложений сейчас установлено. */
    fun present(context: Context, chosen: Set<String>) = chosen.count { c -> if (c == CAST) cast.any { info(context.packageManager, it) != null } else info(context.packageManager, c) != null }

    /** При первом запуске выбираем все установленные приложения для видео, кроме отключённых в прежних версиях. */
    fun settle(context: Context, prefs: Prefs) {
        if (prefs.chosen != null) return
        val apps = installed(context)
        prefs.settle(first(apps, prefs.excluded), apps.map { it.pkg }.toSet())
    }

    fun first(apps: List<TvApp>, excluded: Set<String>) = apps.filter { it.watch && it.pkg !in excluded }.map { it.pkg }.toSet()

    /**
     * Убирать ли музыку сейчас. [front]: что на экране, null, если узнать нельзя. [playing]: чей звук слышен, пусто, если
     * неизвестно. Второе важнее: поверх фильма может открыться панель, а сам он играть в окошке.
     */
    fun wanted(chosen: Set<String>, front: String?, playing: Set<String>) =
        front in chosen || playing.any { it in chosen } || (front == null && playing.isEmpty())

    /** Приложения, чей звук сейчас играет. Системные не считаем: у некоторых ТВ их поток открыт всегда, даже в тишине. */
    fun owners(context: Context, sessions: List<PlayerSession>): Set<String> = sessions
        .filter { it.started && it.uid >= Process.FIRST_APPLICATION_UID }
        .flatMap { s -> context.packageManager.getPackagesForUid(s.uid)?.toList().orEmpty() }
        .map(::key).toSet()

    /** Новое приложение для видео, о котором ещё не решено; null, если это не оно. */
    fun newcomer(context: Context, pkg: String, known: Set<String>): TvApp? =
        if (pkg in known) null else installed(context).find { it.pkg == pkg && it.watch }

    /**
     * Смотрят ли в приложении видео. [marked]: так говорит сама система. Кинотеатры она обычно никак не отмечает, поэтому
     * смотрим и на имя пакета, и на название.
     */
    fun forWatching(pkg: String, label: String, marked: Boolean): Boolean {
        val name = pkg.lowercase()
        val title = label.lowercase()
        if (notWatch.any { it in name || it in title }) return false
        val own = name.split('.', '_')
        return marked || parts.any { it in name || it in title } || own.any { it in words } || (own + title.split(notLetters)).any { it in brands } ||
            own.first() == "tv" || own.last() == "tv" || own.any { it.length > 3 && it.endsWith("tv") && it != "androidtv" && it != "smarttv" }
    }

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
    private val pm = context.packageManager
    private val home by lazy { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }.toSet() }
    private val seen = HashMap<String, Boolean>()

    /** Панели, запросы разрешений, настройки и наш экран открываются поверх приложения и его не сменяют. */
    private fun counts(pkg: String) = seen.getOrPut(pkg) {
        pkg != context.packageName && "settings" !in pkg &&
            (pkg in home || Apps.key(pkg) != pkg || pm.getLeanbackLaunchIntentForPackage(pkg) != null || pm.getLaunchIntentForPackage(pkg) != null)
    }

    fun poll(): String? {
        if (!Apps.hasUsageAccess(context)) return null
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(since, now) ?: return last
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND && counts(e.packageName)) last = Apps.key(e.packageName)
        }
        since = now - 2000 // события иногда приходят с задержкой
        return last
    }
}
