package dev.wolsey.windowtimer.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/**
 * A named group of people, e.g. "Me + Sam". Stored as a [SavedCrewRow] and one
 * [SavedCrewMemberRow] per person; deleting someone takes them out of every crew.
 */
data class SavedCrew(
    val name: String,
    val ids: List<String>,
    /** "" until it's saved. */
    val id: String = ""
) {
    /** The row to store, changed at [editedAt]. The members are stored separately. */
    fun toRow(editedAt: Long) = SavedCrewRow(name, id, editedAt)
}

/**
 * A saved crew as stored, without its members. Names are unique among crews that aren't
 * deleted; SavedCrewStore checks that. The sync columns are as on [Job].
 */
@Entity(tableName = "crews", indices = [Index(value = ["name"])])
data class SavedCrewRow(
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    @PrimaryKey val id: String,
    val editedAt: Long = 0L,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

/** One person in a saved crew. */
@Entity(
    tableName = "crew_members",
    primaryKeys = ["crewId", "personId"],
    foreignKeys = [
        ForeignKey(entity = SavedCrewRow::class, parentColumns = ["id"], childColumns = ["crewId"], onDelete = ForeignKey.CASCADE)
    ],
    // No foreign key on personId: a synced record can name someone this phone hasn't
    // received yet. Links between shared records are plain ids, as on the server.

    indices = [Index(value = ["personId"])]
)
data class SavedCrewMemberRow(
    val crewId: String,
    val personId: String,
    val position: Int
)

/** A saved crew read back with its members. */
data class SavedCrewWithMembers(
    @Embedded val crew: SavedCrewRow,
    @Relation(parentColumn = "id", entityColumn = "crewId") val members: List<SavedCrewMemberRow>
) {
    /** The crew, its members in the order they were saved. */
    fun toSavedCrew() = SavedCrew(crew.name, members.sortedBy { it.position }.map { it.personId }, crew.id)
}
