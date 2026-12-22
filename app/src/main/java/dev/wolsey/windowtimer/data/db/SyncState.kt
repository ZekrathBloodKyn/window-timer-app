package dev.wolsey.windowtimer.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * How far this phone has pulled one server collection: the `updated` time and id of the
 * last record applied, in the order the server sorts them. Empty before the first pull.
 */
@Entity(tableName = "sync_state")
data class SyncState(
    @PrimaryKey val collection: String,
    val updated: String = "",
    val lastId: String = ""
)
