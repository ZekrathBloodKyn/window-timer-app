package dev.wolsey.windowtimer.ui.settings

import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.sync.Auth

/**
 * Which paces and people this phone's user may change, as the server decides
 * (server/pb_hooks/lib/edits.js). Not signed in, everything is open: the phone is on its own.
 * Signed in, an admin can change anything; anyone else only their own person's paces, and
 * can't delete a person linked to an account. New records may set any paces.
 */
data class PaceRules(val auth: Auth?) {
    val canEditTypePaces: Boolean get() = auth == null || auth.isAdmin

    fun canEditPaces(person: Person): Boolean =
        auth == null || auth.isAdmin || (person.userId != null && person.userId == auth.userId)

    fun canDelete(person: Person): Boolean = auth == null || auth.isAdmin || person.userId == null
}
