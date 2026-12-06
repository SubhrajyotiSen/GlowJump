package com.example.glowjump.game

import android.content.Context

/** Remembers the best score between launches. */
class ScoreStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("glow_jump", Context.MODE_PRIVATE)

    var best: Int
        get() = prefs.getInt(KeyBest, 0)
        set(value) {
            prefs.edit().putInt(KeyBest, value).apply()
        }

    private companion object {
        const val KeyBest = "best_score"
    }
}
