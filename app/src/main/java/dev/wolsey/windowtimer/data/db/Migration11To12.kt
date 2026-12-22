package dev.wolsey.windowtimer.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew

/**
 * Moves the lists of people out of text columns into their own tables, linked to people:
 * a run's crew (`runs.crew`, JSON) into `run_crew`, who was at a visit (`visits.people`,
 * comma-separated ids) into `visit_people`, and a saved crew's members (`crews.memberIds`)
 * into `crew_members`. The old columns are dropped by rebuilding those three tables.
 *
 * Ids of people already deleted can't be linked. In runs and visits they're kept without
 * a link (a crew member keeps the name saved with the run; visits never saved names), so
 * history reads as before. Saved crews just leave them out, as the app already did.
 */
internal val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Read the old lists before their columns go.
        val people = mutableMapOf<Long, String>()
        db.query("SELECT id, name FROM people").use { c ->
            while (c.moveToNext()) people[c.getLong(0)] = c.getString(1)
        }
        val runCrews = rows(db, "SELECT id, crew FROM runs")
        val visitPeople = rows(db, "SELECT id, people FROM visits")
        val crewMembers = rows(db, "SELECT id, memberIds FROM crews")

        rebuild(
            db, "runs",
            "CREATE TABLE IF NOT EXISTS `runs_new` (`jobName` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, " +
                    "`plannedMs` INTEGER NOT NULL, `actualMs` INTEGER NOT NULL, `interior` INTEGER NOT NULL, " +
                    "`exterior` INTEGER NOT NULL, `plannedInterior` INTEGER NOT NULL, " +
                    "`plannedExterior` INTEGER NOT NULL, `visitId` INTEGER, " +
                    "`breakdown` TEXT NOT NULL DEFAULT '', `plannedBreakdown` TEXT NOT NULL DEFAULT '', " +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)",
            "jobName, startedAt, plannedMs, actualMs, interior, exterior, plannedInterior, " +
                    "plannedExterior, visitId, breakdown, plannedBreakdown, id",
            "CREATE INDEX IF NOT EXISTS `index_runs_startedAt` ON `runs` (`startedAt`)"
        )
        rebuild(
            db, "visits",
            "CREATE TABLE IF NOT EXISTS `visits_new` (`jobName` TEXT NOT NULL, `arrivedAt` INTEGER NOT NULL, " +
                    "`departedAt` INTEGER, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)",
            "jobName, arrivedAt, departedAt, id",
            "CREATE INDEX IF NOT EXISTS `index_visits_arrivedAt` ON `visits` (`arrivedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_visits_jobName` ON `visits` (`jobName`)"
        )
        rebuild(
            db, "crews",
            "CREATE TABLE IF NOT EXISTS `crews_new` (`name` TEXT NOT NULL COLLATE NOCASE, " +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)",
            "name, id",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_crews_name` ON `crews` (`name`)"
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `run_crew` (`runId` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                    "`personId` INTEGER, `name` TEXT NOT NULL, `interiorPace` INTEGER NOT NULL, " +
                    "`exteriorPace` INTEGER NOT NULL, `counts` TEXT NOT NULL, `startMs` INTEGER NOT NULL, " +
                    "`endMs` INTEGER, `away` TEXT NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "FOREIGN KEY(`runId`) REFERENCES `runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`personId`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_run_crew_runId` ON `run_crew` (`runId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_run_crew_personId` ON `run_crew` (`personId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `visit_people` (`visitId` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                    "`personId` INTEGER, `name` TEXT NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "FOREIGN KEY(`visitId`) REFERENCES `visits`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`personId`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_visit_people_visitId` ON `visit_people` (`visitId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_visit_people_personId` ON `visit_people` (`personId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `crew_members` (`crewId` INTEGER NOT NULL, `personId` INTEGER NOT NULL, " +
                    "`position` INTEGER NOT NULL, PRIMARY KEY(`crewId`, `personId`), " +
                    "FOREIGN KEY(`crewId`) REFERENCES `crews`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`personId`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_crew_members_personId` ON `crew_members` (`personId`)")

        fun linked(id: Long): Long? = id.takeIf { it in people }

        runCrews.forEach { (runId, text) ->
            Crew.decode(text).forEachIndexed { i, m ->
                insert(db, "run_crew", ContentValues().apply {
                    put("runId", runId)
                    put("position", i)
                    put("personId", m.personId.toLongOrNull()?.let(::linked))
                    put("name", m.name)
                    put("interiorPace", m.interiorPace)
                    put("exteriorPace", m.exteriorPace)
                    put("counts", Breakdown.encode(m.counts))
                    put("startMs", m.startMs)
                    put("endMs", m.endMs)
                    put("away", Crew.encodeAway(m.away))
                })
            }
        }
        visitPeople.forEach { (visitId, text) ->
            ids(text).forEachIndexed { i, id ->
                insert(db, "visit_people", ContentValues().apply {
                    put("visitId", visitId)
                    put("position", i)
                    put("personId", linked(id))
                    put("name", people[id].orEmpty())
                })
            }
        }
        crewMembers.forEach { (crewId, text) ->
            ids(text).filter { it in people }.forEachIndexed { i, id ->
                insert(db, "crew_members", ContentValues().apply {
                    put("crewId", crewId)
                    put("personId", id)
                    put("position", i)
                })
            }
        }
    }

    /** Each row's id and one text column. */
    private fun rows(db: SupportSQLiteDatabase, sql: String): List<Pair<Long, String>> =
        db.query(sql).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1).orEmpty()) }
        }

    /** "2,3,x" → [2, 3], each once. */
    private fun ids(text: String): List<Long> =
        text.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct()

    /** Recreates [table] from [create] (named `<table>_new`) with only [columns], and its indices. */
    private fun rebuild(db: SupportSQLiteDatabase, table: String, create: String, columns: String, vararg indices: String) {
        db.execSQL(create)
        db.execSQL("INSERT INTO `${table}_new` ($columns) SELECT $columns FROM `$table`")
        db.execSQL("DROP TABLE `$table`")
        db.execSQL("ALTER TABLE `${table}_new` RENAME TO `$table`")
        indices.forEach { db.execSQL(it) }
    }

    private fun insert(db: SupportSQLiteDatabase, table: String, values: ContentValues) {
        db.insert(table, SQLiteDatabase.CONFLICT_ABORT, values)
    }
}
