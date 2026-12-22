package dev.wolsey.windowtimer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Someone who works jobs. The paces are windows per hour on Standard windows;
 * other window types are scaled from these by their pace relative to Standard.
 *
 * [userId] is their account on the sync server, once linked. A deleted person stays in the
 * table, so runs and visits still link to them; lists of people to pick from leave them out.
 * The sync columns are as on [Job].
 */
@Entity(tableName = "people", indices = [Index(value = ["name"])])
data class Person(
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val interiorPace: Int,
    val exteriorPace: Int,
    val isOwner: Boolean = false,   // "Me": created automatically, can't be deleted
    @PrimaryKey val id: String = "",
    val typePaces: String = "",
    val userId: String? = null,
    val editedAt: Long = 0L,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)
