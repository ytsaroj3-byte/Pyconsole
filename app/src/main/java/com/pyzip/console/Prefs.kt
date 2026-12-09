package com.pyzip.console

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("pyzip", Context.MODE_PRIVATE)

    var project: String
        get() = sp.getString("project", "") ?: ""
        set(v) = sp.edit().putString("project", v).apply()

    var entry: String
        get() = sp.getString("entry", "main.py") ?: "main.py"
        set(v) = sp.edit().putString("entry", v).apply()

    var autoScroll: Boolean
        get() = sp.getBoolean("autoscroll", true)
        set(v) = sp.edit().putBoolean("autoscroll", v).apply()

    var batteryAsked: Boolean
        get() = sp.getBoolean("battery_asked", false)
        set(v) = sp.edit().putBoolean("battery_asked", v).apply()

    fun cmd(i: Int): String = sp.getString("cmd$i", listOf("help", "status", "exit")[i - 1]) ?: ""
    fun setCmd(i: Int, v: String) = sp.edit().putString("cmd$i", v).apply()
}
