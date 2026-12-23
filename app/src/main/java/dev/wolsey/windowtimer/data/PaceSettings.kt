package dev.wolsey.windowtimer.data

import android.content.Context
import androidx.core.content.edit

/** Windows per hour for each kind of window. */
data class Pace(val interior: Int, val exterior: Int)

/**
 * The paces from before window types existed. Only read once now, to give the Standard type and
 * "Me" their first paces.
 */
object PaceSettings {
    private const val PREFS = "pace_settings"

    const val DEFAULT_INTERIOR = 24
    const val DEFAULT_EXTERIOR = 22

    /** The saved paces, or the defaults. */
    fun load(context: Context): Pace {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Pace(
            interior = prefs.getInt("interior", DEFAULT_INTERIOR),
            exterior = prefs.getInt("exterior", DEFAULT_EXTERIOR)
        )
    }

    /** Saves the paces. */
    fun save(context: Context, pace: Pace) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putInt("interior", pace.interior)
                .putInt("exterior", pace.exterior)
        }
    }
}