package tv.nomusic

import android.content.Context

enum class Mode { MUTE, CUT }

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var enabled by bool("enabled", false)
    var autoStart by bool("autostart", true)
    var overlay by bool("overlay", true)

    var mode: Mode
        get() = Mode.entries[p.getInt("mode", 0).coerceIn(0, 1)]
        set(v) = p.edit().putInt("mode", v.ordinal).apply()

    /** 0 низкая, 1 средняя, 2 высокая. */
    var sensitivity: Int
        get() = p.getInt("sensitivity", 1).coerceIn(0, 2)
        set(v) = p.edit().putInt("sensitivity", v).apply()

    val threshold get() = floatArrayOf(0.6f, 0.4f, 0.25f)[sensitivity]

    /** Что делать с речью на фоне музыки. */
    var mixedAction: Action
        get() = Action.entries[p.getInt("mixed", Action.VOICE_FILTER.ordinal).coerceIn(0, 2)]
        set(v) = p.edit().putInt("mixed", v.ordinal).apply()

    var excluded: Set<String>
        get() = p.getStringSet("excluded", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("excluded", v).apply()

    var savedVolume: Int
        get() = p.getInt("savedVolume", -1)
        set(v) = p.edit().putInt("savedVolume", v).commit().let { }

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getBoolean(key, def)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            p.edit().putBoolean(key, value).apply()
    }
}
