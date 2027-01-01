package tv.nomusic

import android.content.Context

enum class Mode { MUTE, CUT }

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var enabled by bool("enabled", false)
    var autoStart by bool("autostart", true)
    /** Подпись, когда музыка убрана. */
    var overlay by bool("overlay", true)
    /** Значок в углу всё время, пока приложение работает. */
    var icon by bool("icon", true)
    /** Возвращать звук по быстрому признаку голоса, не дожидаясь основной модели. */
    var fastVoice by bool("fastVoice", true)

    /** При вырезании оставлять под музыку удары, природу, животных. */
    var keepOthers by bool("keepOthers", true)

    var lang: String
        get() = p.getString("lang", null)?.takeIf { it in Lang.codes } ?: Lang.codes[0]
        set(v) = p.edit().putString("lang", v).commit().let { }

    var mode: Mode
        get() = Mode.entries[p.getInt("mode", 0).coerceIn(0, 1)]
        set(v) = p.edit().putInt("mode", v.ordinal).apply()

    /** 0 низкая, 1 средняя, 2 высокая. */
    var sensitivity: Int
        get() = p.getInt("sensitivity", 1).coerceIn(0, 2)
        set(v) = p.edit().putInt("sensitivity", v).apply()

    val threshold get() = floatArrayOf(0.6f, 0.4f, 0.25f)[sensitivity]

    /** Номер в [MUSIC_LEVELS]: насколько громко играет музыка, пока под неё не говорят. */
    var musicLevel: Int
        get() = p.getInt("musicLevel", 0).coerceIn(MUSIC_LEVELS.indices)
        set(v) = p.edit().putInt("musicLevel", v).apply()

    val musicGain get() = MUSIC_LEVELS[musicLevel] / 100f

    /** Что делать с речью на фоне музыки. */
    var mixedAction: Action
        get() = Action.entries[p.getInt("mixed", Action.VOICE_FILTER.ordinal).coerceIn(0, 2)]
        set(v) = p.edit().putInt("mixed", v.ordinal).apply()

    /** Приложения, в которых убираем музыку; null до первого запуска. */
    val chosen: Set<String>? get() = p.getStringSet("chosen", null)?.toSet()
    /** Приложения, о которых уже решено: о новых спрашиваем. */
    val known: Set<String> get() = p.getStringSet("known", emptySet())!!.toSet()
    /** Отключённые в версиях до 2.0, когда музыка убиралась везде, кроме них. */
    val excluded: Set<String> get() = p.getStringSet("excluded", emptySet())!!.toSet()

    fun settle(chosen: Set<String>, known: Set<String>) =
        p.edit().putStringSet("chosen", chosen).putStringSet("known", known).remove("excluded").apply()

    fun choose(pkg: String, on: Boolean) {
        val was = chosen.orEmpty()
        settle(if (on) was + pkg else was - pkg, known + pkg)
    }

    /** Номер последнего включения ТВ, о котором приложение узнало; -1, если ещё не запускалось. */
    var bootSeen: Int
        get() = p.getInt("bootSeen", -1)
        set(v) = p.edit().putInt("bootSeen", v).apply()

    var savedVolume: Int
        get() = p.getInt("savedVolume", -1)
        set(v) = p.edit().putInt("savedVolume", v).commit().let { }

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getBoolean(key, def)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            p.edit().putBoolean(key, value).apply()
    }

    companion object {
        /** Громкость музыки в процентах от обычной. 0: музыки не слышно совсем. */
        val MUSIC_LEVELS = intArrayOf(0, 5, 15, 30, 50)
    }
}
