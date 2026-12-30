package com.rawos.launcher

import android.content.Context
import android.content.SharedPreferences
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
