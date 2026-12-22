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
    val ids: List<Long>,
    val id: Long = 0
) {
    fun toRow() = SavedCrewRow(name, id)
}

/** A saved crew as stored, without its members. */
@Entity(tableName = "crews", indices = [Index(value = ["name"], unique = true)])
data class SavedCrewRow(
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
)

/** One person in a saved crew. */
@Entity(
    tableName = "crew_members",
    primaryKeys = ["crewId", "personId"],
    foreignKeys = [
        ForeignKey(entity = SavedCrewRow::class, parentColumns = ["id"], childColumns = ["crewId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Person::class, parentColumns = ["id"], childColumns = ["personId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["personId"])]
)
data class SavedCrewMemberRow(
    val crewId: Long,
    val personId: Long,
    val position: Int
)

/** A saved crew read back with its members. */
data class SavedCrewWithMembers(
    @Embedded val crew: SavedCrewRow,
    @Relation(parentColumn = "id", entityColumn = "crewId") val members: List<SavedCrewMemberRow>
) {
    fun toSavedCrew() = SavedCrew(crew.name, members.sortedBy { it.position }.map { it.personId }, crew.id)
}
