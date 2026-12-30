package com.rawos.launcher

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class Prefs(c: Context) {
    private val sp: SharedPreferences = c.getSharedPreferences("rawos", Context.MODE_PRIVATE)

    var dark by flag(true)
    var color by flag(false)
    var wallpaper by flag(false)
    var boot by flag(true)
    var sound by flag(false)
    var tilt by flag(true)
    /** Access to contacts and the rest has been asked for at least once. */
    var asked by flag(false)
    /** Warn before a flame goes out. */
    var remind by flag(true)
    /** Leave to send warnings has been asked for. */
    var warned by flag(false)

    /** The secondary colour, one of [Shades]. */
    var accent: Int
        get() = sp.getInt("accent", Skin.RED)
        set(v) = sp.edit().putInt("accent", v).apply()

    /** Date of birth, for the memento mori. */
    var birth: LocalDate?
        get() = sp.getString("birth", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        set(v) = sp.edit().putString("birth", v?.toString()).apply()
    /** Years a life is expected to last. */
    var hope: Int
        get() = sp.getInt("hope", 80)
        set(v) = sp.edit().putInt("hope", v).apply()

    /** See [Habits]. */
    var habits: String
        get() = sp.getString("habits", "").orEmpty()
        set(v) = sp.edit().putString("habits", v).apply()
    /** Date of the last Instagram export that was looked at. */
    var export: Long
        get() = sp.getLong("export", 0)
        set(v) = sp.edit().putLong("export", v).apply()

    /** Null until the first layout has been saved. */
    var placed by keys()
    var dock by keys()
    var wheel by flag(true)
    /** The three at the bottom of the wheel follow what is used. */
    var guess by flag(true)
    /** Eight keys, clockwise from the top, empty ones included. Null until one was chosen. */
    var slots: List<String>?
        get() = sp.getString("slots", null)?.split('\n')?.takeIf { it.size == 8 }
        set(v) = sp.edit().putString("slots", v?.joinToString("\n")).apply()
    /** Every app opened from RawOs, see [Habits]. */
    var opened: String
        get() = sp.getString("opened", "").orEmpty()
        set(v) = sp.edit().putString("opened", v).apply()
    /** See [Spot]. Null until one was moved, added or changed. */
    var widgets: String?
        get() = sp.getString("widgets", null)
        set(v) = sp.edit().putString("widgets", v).apply()
    /** One [Box] per line. */
    var boxes by keys()

    private fun flag(default: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = sp.getBoolean(property.name, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) =
            sp.edit().putBoolean(property.name, value).apply()
    }

    private fun keys() = object : ReadWriteProperty<Prefs, List<String>?> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) =
            sp.getString(property.name, null)?.split('\n')?.filter { it.isNotEmpty() }

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: List<String>?) =
            sp.edit().putString(property.name, value?.joinToString("\n")).apply()
    }
}
