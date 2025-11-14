package com.example.quincyedgepaced.util

import android.content.Context
import androidx.core.content.edit

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("quincy_prefs", Context.MODE_PRIVATE)

    var lastSite: String?
        get() = p.getString("lastSite", null)
        set(v) = p.edit { putString("lastSite", v) }

    var lastLine: String?
        get() = p.getString("lastLine", null)
        set(v) = p.edit { putString("lastLine", v) }

    var lastFacade: String?                // <-- store the enum name
        get() = p.getString("lastFacade", null)
        set(v) = p.edit { putString("lastFacade", v) }

    var dayCounter: Int
        get() = p.getInt("dayCounter", 0)
        set(v) = p.edit { putInt("dayCounter", v) }
}
