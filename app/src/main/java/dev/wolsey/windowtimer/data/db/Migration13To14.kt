package dev.wolsey.windowtimer.data.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.edit
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version 13 to 14, readying the data to be shared between phones (docs/sync-decisions.md):
 *
 * - Every shared table's numeric id becomes a text one (see [Ids]), and every reference to
 *   it is rewritten: columns, ids inside text (breakdowns, per-type paces), and the settings
 *   that hold ids (the last crew, a run in progress).
 * - Runs and visits gain `jobId`, linking them to the saved job with their job's name.
 * - Every shared table gains `editedAt`, `deleted` and `dirty`. Existing rows are dated now
 *   and marked as needing a sync.
 * - Names stop being unique in the database itself, since a deleted record keeps its name.
 * - A visit keeps whether it was a sweeping visit (added in version 13).
 *
 * Old rows are read into memory, the old tables dropped, and the new ones created with the
 * SQL Room saved in schemas/14.json. The crew and visit-people rows keep their own numeric
 * ids, which are never shared. A reference to a record that no longer exists is dropped (or,
 * for a crew member or visit person, kept by name without a link, as before).
 *
 * Foreign keys aren't enforced during a Room upgrade, so the order tables are dropped and
 * filled in doesn't matter.
 *
 * [settingsPrefix] goes before the names of the settings files it rewrites; only the upgrade
 * test sets it, so it never touches the app's real settings.
 */
internal class Migration13To14(
    private val context: Context,
    private val settingsPrefix: String = ""
) : Migration(13, 14) {

    override fun migrate(db: SupportSQLiteDatabase) {
        val now = System.currentTimeMillis()
        val jobs = rows(db, "jobs")
        val notes = rows(db, "job_notes")
        val people = rows(db, "people")
        val types = rows(db, "window_types")
        val runs = rows(db, "runs")
        val runCrew = rows(db, "run_crew")
        val visits = rows(db, "visits")
        val visitPeople = rows(db, "visit_people")
        val crews = rows(db, "crews")
        val crewMembers = rows(db, "crew_members")

        val jobIds = newIds(jobs)
        val peopleIds = newIds(people)
        val typeIds = newIds(types)
        val runIds = newIds(runs)
        val visitIds = newIds(visits)
        val crewIds = newIds(crews)
        // The job each name belongs to, for linking runs and visits (names ignore case).
        val jobByName = jobs.associate { it.string("name").lowercase() to jobIds.getValue(it.long("id")) }
        fun jobFor(name: String) = jobByName[name.lowercase()]

        listOf(
            "run_crew", "visit_people", "crew_members", "job_notes", "runs", "visits",
            "crews", "jobs", "people", "window_types"
        ).forEach { db.execSQL("DROP TABLE `$it`") }
        CREATE.forEach { db.execSQL(it) }

        val typesByOldId = typeIds.mapKeys { it.key.toString() }
        val peopleByOldId = peopleIds.mapKeys { it.key.toString() }
        fun synced(values: ContentValues) = values.apply {
            put("editedAt", now)
            put("deleted", 0)
            put("dirty", 1)
        }

        people.forEach {
            insert(db, "people", synced(ContentValues().apply {
                put("name", it.string("name"))
                put("interiorPace", it.long("interiorPace"))
                put("exteriorPace", it.long("exteriorPace"))
                put("isOwner", it.long("isOwner"))
                put("id", peopleIds.getValue(it.long("id")))
                put("typePaces", IdRewrite.typePaces(it.string("typePaces"), typesByOldId))
                putNull("userId")
            }))
        }
        types.forEach {
            insert(db, "window_types", synced(ContentValues().apply {
                put("name", it.string("name"))
                put("interiorPace", it.long("interiorPace"))
                put("exteriorPace", it.long("exteriorPace"))
                put("isStandard", it.long("isStandard"))
                put("id", typeIds.getValue(it.long("id")))
            }))
        }
        jobs.forEach {
            insert(db, "jobs", synced(ContentValues().apply {
                put("name", it.string("name"))
                put("interior", it.long("interior"))
                put("exterior", it.long("exterior"))
                put("savedAt", it.long("savedAt"))
                put("address", it.string("address"))
                put("breakdown", IdRewrite.breakdown(it.string("breakdown"), typesByOldId))
                put("kind", it.string("kind"))
                put("linkedJobId", it.longOrNull("linkedJobId")?.let { id -> jobIds[id] })
                put("id", jobIds.getValue(it.long("id")))
            }))
        }
        notes.forEach {
            val jobId = jobIds[it.long("jobId")] ?: return@forEach   // its job was deleted
            insert(db, "job_notes", synced(ContentValues().apply {
                put("jobId", jobId)
                put("text", it.string("text"))
                put("createdAt", it.long("createdAt"))
                put("isReminder", it.long("isReminder"))
                put("done", it.long("done"))
                put("id", Ids.new())
            }))
        }
        visits.forEach {
            insert(db, "visits", synced(ContentValues().apply {
                put("jobName", it.string("jobName"))
                put("jobId", jobFor(it.string("jobName")))
                put("arrivedAt", it.long("arrivedAt"))
                put("departedAt", it.longOrNull("departedAt"))
                put("sweeping", it.long("sweeping"))
                put("id", visitIds.getValue(it.long("id")))
            }))
        }
        visitPeople.forEach {
            val visitId = visitIds[it.long("visitId")] ?: return@forEach
            insert(db, "visit_people", ContentValues().apply {
                put("visitId", visitId)
                put("position", it.long("position"))
                put("personId", it.longOrNull("personId")?.let { id -> peopleIds[id] })
                put("name", it.string("name"))
                put("id", it.long("id"))
            })
        }
        runs.forEach {
            insert(db, "runs", synced(ContentValues().apply {
                put("jobName", it.string("jobName"))
                put("jobId", jobFor(it.string("jobName")))
                put("startedAt", it.long("startedAt"))
                put("plannedMs", it.long("plannedMs"))
                put("actualMs", it.long("actualMs"))
                put("interior", it.long("interior"))
                put("exterior", it.long("exterior"))
                put("plannedInterior", it.long("plannedInterior"))
                put("plannedExterior", it.long("plannedExterior"))
                put("visitId", it.longOrNull("visitId")?.let { id -> visitIds[id] })
                put("breakdown", IdRewrite.breakdown(it.string("breakdown"), typesByOldId))
                put("plannedBreakdown", IdRewrite.breakdown(it.string("plannedBreakdown"), typesByOldId))
                put("id", runIds.getValue(it.long("id")))
            }))
        }
        runCrew.forEach {
            val runId = runIds[it.long("runId")] ?: return@forEach
            insert(db, "run_crew", ContentValues().apply {
                put("runId", runId)
                put("position", it.long("position"))
                put("personId", it.longOrNull("personId")?.let { id -> peopleIds[id] })
                put("name", it.string("name"))
                put("interiorPace", it.long("interiorPace"))
                put("exteriorPace", it.long("exteriorPace"))
                put("counts", IdRewrite.breakdown(it.string("counts"), typesByOldId))
                put("startMs", it.long("startMs"))
                put("endMs", it.longOrNull("endMs"))
                put("away", it.string("away"))
                put("id", it.long("id"))
            })
        }
        crews.forEach {
            insert(db, "crews", synced(ContentValues().apply {
                put("name", it.string("name"))
                put("id", crewIds.getValue(it.long("id")))
            }))
        }
        crewMembers.forEach {
            val crewId = crewIds[it.long("crewId")] ?: return@forEach
            val personId = peopleIds[it.long("personId")] ?: return@forEach
            insert(db, "crew_members", ContentValues().apply {
                put("crewId", crewId)
                put("personId", personId)
                put("position", it.long("position"))
            })
        }

        rewriteSettings(peopleByOldId, typesByOldId)
    }

    /**
     * Settings that hold ids. Written at once, so they're done before anything reads them;
     * the app runs this upgrade before reading them (see AppDatabase.upgradeBeforeReadingSettings).
     * Ids already in the new form are kept, so running this again after an upgrade that
     * didn't finish loses nothing.
     */
    private fun rewriteSettings(people: Map<String, String>, types: Map<String, String>) {
        context.getSharedPreferences(settingsPrefix + "crew", Context.MODE_PRIVATE).let { prefs ->
            prefs.getString("last", null)?.let { last ->
                prefs.edit(commit = true) { putString("last", IdRewrite.idList(last, people)) }
            }
        }
        context.getSharedPreferences(settingsPrefix + "active_run", Context.MODE_PRIVATE).let { prefs ->
            val service = prefs.getString("service", null)
            val inputs = prefs.getString("inputs", null)
            if (service != null || inputs != null) {
                prefs.edit(commit = true) {
                    service?.let { putString("service", IdRewrite.serviceSnapshot(it, types)) }
                    inputs?.let { putString("inputs", IdRewrite.runInputs(it, people, types)) }
                }
            }
        }
    }

    private class Row(val values: Map<String, Any?>) {
        fun string(column: String): String = values[column] as? String ?: ""
        fun long(column: String): Long = longOrNull(column) ?: 0L
        fun longOrNull(column: String): Long? = (values[column] as? Number)?.toLong()
    }

    private fun rows(db: SupportSQLiteDatabase, table: String): List<Row> =
        db.query("SELECT * FROM `$table`").use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Row((0 until c.columnCount).associate { i ->
                        c.getColumnName(i) to when (c.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            android.database.Cursor.FIELD_TYPE_STRING -> c.getString(i)
                            else -> null
                        }
                    }))
                }
            }
        }

    private fun newIds(rows: List<Row>): Map<Long, String> = rows.associate { it.long("id") to Ids.new() }

    private fun insert(db: SupportSQLiteDatabase, table: String, values: ContentValues) {
        db.insert(table, SQLiteDatabase.CONFLICT_ABORT, values)
    }

    private companion object {
        /** Copied from schemas/14.json. */
        val CREATE = listOf(
            "CREATE TABLE IF NOT EXISTS `jobs` (`name` TEXT NOT NULL COLLATE NOCASE, `interior` INTEGER NOT NULL, `exterior` INTEGER NOT NULL, `savedAt` INTEGER NOT NULL, `address` TEXT NOT NULL, `breakdown` TEXT NOT NULL, `kind` TEXT NOT NULL, `linkedJobId` TEXT, `id` TEXT NOT NULL, `editedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_jobs_name` ON `jobs` (`name`)",
            "CREATE TABLE IF NOT EXISTS `runs` (`jobName` TEXT NOT NULL, `jobId` TEXT, `startedAt` INTEGER NOT NULL, `plannedMs` INTEGER NOT NULL, `actualMs` INTEGER NOT NULL, `interior` INTEGER NOT NULL, `exterior` INTEGER NOT NULL, `plannedInterior` INTEGER NOT NULL, `plannedExterior` INTEGER NOT NULL, `visitId` TEXT, `breakdown` TEXT NOT NULL, `plannedBreakdown` TEXT NOT NULL, `id` TEXT NOT NULL, `editedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_runs_startedAt` ON `runs` (`startedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_runs_jobId` ON `runs` (`jobId`)",
            "CREATE INDEX IF NOT EXISTS `index_runs_visitId` ON `runs` (`visitId`)",
            "CREATE TABLE IF NOT EXISTS `run_crew` (`runId` TEXT NOT NULL, `position` INTEGER NOT NULL, `personId` TEXT, `name` TEXT NOT NULL, `interiorPace` INTEGER NOT NULL, `exteriorPace` INTEGER NOT NULL, `counts` TEXT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER, `away` TEXT NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, FOREIGN KEY(`runId`) REFERENCES `runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`personId`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            "CREATE INDEX IF NOT EXISTS `index_run_crew_runId` ON `run_crew` (`runId`)",
            "CREATE INDEX IF NOT EXISTS `index_run_crew_personId` ON `run_crew` (`personId`)",
            "CREATE TABLE IF NOT EXISTS `visits` (`jobName` TEXT NOT NULL, `jobId` TEXT, `arrivedAt` INTEGER NOT NULL, `departedAt` INTEGER, `id` TEXT NOT NULL, `editedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, `sweeping` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_visits_arrivedAt` ON `visits` (`arrivedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_visits_jobName` ON `visits` (`jobName`)",
            "CREATE INDEX IF NOT EXISTS `index_visits_jobId` ON `visits` (`jobId`)",
            "CREATE TABLE IF NOT EXISTS `visit_people` (`visitId` TEXT NOT NULL, `position` INTEGER NOT NULL, `personId` TEXT, `name` TEXT NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, FOREIGN KEY(`visitId`) REFERENCES `visits`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`personId`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            "CREATE INDEX IF NOT EXISTS `index_visit_people_visitId` ON `visit_people` (`visitId`)",
            "CREATE INDEX IF NOT EXISTS `index_visit_people_personId` ON `visit_people` (`personId`)",
            "CREATE TABLE IF NOT EXISTS `window_types` (`name` TEXT NOT NULL COLLATE NOCASE, `interiorPace` INTEGER NOT NULL, `exteriorPace` INTEGER NOT NULL, `isStandard` INTEGER NOT NULL, `id` TEXT NOT NULL, `editedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_window_types_name` ON `window_types` (`name`)",
            "CREATE TABLE IF NOT EXISTS `people` (`name` TEXT NOT NULL COLLATE NOCASE, `interiorPace` INTEGER NOT NULL, `exteriorPace` INTEGER NOT NULL, `isOwner` INTEGER NOT NULL, `id` TEXT NOT NULL, `typePaces` TEXT NOT NULL, `userId` TEXT, `editedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_people_name` ON `people` (`name`)",
            "CREATE TABLE IF NOT EXISTS `crews` (`name` TEXT NOT NULL COLLATE NOCASE, `id` TEXT NOT NULL, `editedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_crews_name` ON `crews` (`name`)",
            "CREATE TABLE IF NOT EXISTS `crew_members` (`crewId` TEXT NOT NULL, `personId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`crewId`, `personId`), FOREIGN KEY(`crewId`) REFERENCES `crews`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`personId`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_crew_members_personId` ON `crew_members` (`personId`)",
            "CREATE TABLE IF NOT EXISTS `job_notes` (`jobId` TEXT NOT NULL, `text` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `isReminder` INTEGER NOT NULL, `done` INTEGER NOT NULL, `id` TEXT NOT NULL, `editedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_job_notes_jobId` ON `job_notes` (`jobId`)"
        )
    }
}
