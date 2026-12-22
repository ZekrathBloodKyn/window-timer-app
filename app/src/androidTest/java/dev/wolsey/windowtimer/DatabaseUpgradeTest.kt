package dev.wolsey.windowtimer

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.TypePace
import dev.wolsey.windowtimer.data.TypePaces
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.JobKind
import dev.wolsey.windowtimer.data.db.MIGRATION_11_12
import dev.wolsey.windowtimer.data.db.Migration13To14
import dev.wolsey.windowtimer.data.db.VisitPerson
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.ui.timer.RunInputs
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Upgrading the database from every older version, so an update can't crash the app on
 * start for someone with existing data.
 *
 * Each old database is built from the schema Room saved for that version (app/schemas).
 * The newest version is found from those files, so a new version is covered as soon as its
 * schema is saved; only a hand-written upgrade step needs adding to [migrations].
 *
 * Runs on a phone or emulator. Its databases have their own names, so the app's real data
 * isn't touched. Don't run it with `connectedAndroidTest` on a phone that matters: that
 * uninstalls the app afterwards, data and all. See ROADMAP.md item 2 for how to run it.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseUpgradeTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private val names = mutableListOf<String>()

    private fun dbName(label: String) = "upgrade-test-$label.db".also { names += it }

    private val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    /**
     * Deletes the test databases once the helper is done with them. It wraps the helper
     * because the helper closes its databases after @After, which leaves lock files.
     */
    private val cleanup = object : ExternalResource() {
        override fun after() {
            names.forEach {
                context.deleteDatabase(it)
                // Room's lock file, which deleteDatabase leaves behind.
                File(context.getDatabasePath(it).path + ".lck").delete()
            }
            listOf("crew", "active_run").forEach { context.deleteSharedPreferences(PREFS_PREFIX + it) }
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(cleanup).around(helper)

    /** The newest version with a saved schema. */
    private val latest: Int = instrumentation.context.assets
        .list(AppDatabase::class.java.canonicalName!!)!!
        .mapNotNull { it.removeSuffix(".json").toIntOrNull() }
        .max()

    @Test
    fun everyStepUpgradesOnItsOwn() {
        assertTrue("Expected saved schemas up to at least 11, found $latest", latest >= 11)
        for (from in 1 until latest) {
            val name = dbName("step-$from")
            helper.createDatabase(name, from).close()
            helper.runMigrationsAndValidate(name, from + 1, true, *migrations).close()
        }
    }

    @Test
    fun dataFromTheFirstVersionSurvivesToTheNewest() {
        val name = dbName("from-1")
        helper.createDatabase(name, 1).apply {
            execSQL(
                "INSERT INTO jobs (name, interior, exterior, savedAt, address) " +
                        "VALUES ('Smith House', 20, 18, 1000, '12 Oak St')"
            )
            execSQL(
                "INSERT INTO runs (jobName, startedAt, plannedMs, actualMs, interior, exterior, " +
                        "plannedInterior, plannedExterior) " +
                        "VALUES ('Smith House', 2000, 3600000, 3500000, 20, 15, 20, 18)"
            )
            close()
        }

        helper.runMigrationsAndValidate(name, latest, true, *migrations).close()

        // Open it the way the app does, and read it back through the app's own code.
        val db = open(name)
        try {
            runBlocking {
                val job = db.jobDao().observeAll().first().single()
                assertEquals("Smith House", job.name)
                assertEquals(20, job.interior)
                assertEquals(18, job.exterior)
                assertEquals("12 Oak St", job.address)
                assertEquals("", job.breakdown)

                val row = db.runDao().observeAll().first().single()
                assertEquals(job.id, row.run.jobId)
                val run = row.toRun()
                assertEquals("Smith House", run.jobName)
                assertEquals(3_500_000L, run.actualMs)
                assertEquals(15, run.exterior)
                assertEquals(18, run.plannedExterior)
                assertNull(run.visitId)
                assertEquals(emptyList<CrewMember>(), run.crew)
                assertEquals("", run.breakdown)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun peopleListsMoveIntoTheirOwnTablesAndKeepSomeoneAlreadyDeleted() {
        // Version 11 kept these lists as text. Person 9 was deleted before the upgrade.
        // Written out as version 11 saved it, with numeric ids.
        val crew = """[{"id":2,"name":"Sam","ip":18,"ep":16,""" +
                """"counts":[{"id":1,"name":"Standard","int":5,"ext":0}],"e":1800000},""" +
                """{"id":9,"name":"Old","ip":20,"ep":20,""" +
                """"counts":[{"id":1,"name":"Standard","int":3,"ext":0}],"a":[[60000,120000]]}]"""
        val name = dbName("lists-11")
        helper.createDatabase(name, 11).apply {
            execSQL("INSERT INTO window_types (name, interiorPace, exteriorPace, isStandard, id) VALUES ('Standard', 24, 22, 1, 1)")
            execSQL("INSERT INTO people (name, interiorPace, exteriorPace, isOwner, id) VALUES ('Me', 24, 22, 1, 1)")
            execSQL("INSERT INTO people (name, interiorPace, exteriorPace, isOwner, id) VALUES ('Sam', 18, 16, 0, 2)")
            execSQL(
                "INSERT INTO runs (jobName, startedAt, plannedMs, actualMs, interior, exterior, plannedInterior, " +
                        "plannedExterior, visitId, breakdown, plannedBreakdown, crew, id) " +
                        "VALUES ('Pair', 2000, 3600000, 3500000, 8, 0, 8, 0, 4, '', '', '$crew', 3)"
            )
            execSQL("INSERT INTO runs (jobName, startedAt, plannedMs, actualMs, interior, exterior, plannedInterior, plannedExterior, id) VALUES ('Solo', 1000, 60000, 60000, 1, 0, 1, 0, 5)")
            execSQL("INSERT INTO visits (jobName, arrivedAt, departedAt, people, id) VALUES ('Pair', 1500, NULL, '2,9,2', 4)")
            execSQL("INSERT INTO visits (jobName, arrivedAt, departedAt, people, id) VALUES ('Old', 500, 900, '', 6)")
            execSQL("INSERT INTO crews (name, memberIds, id) VALUES ('Us', '1,9,2', 7)")
            close()
        }

        helper.runMigrationsAndValidate(name, 12, true, *migrations).close()

        // Opening it with the app's code also takes it on to the newest version.
        val db = open(name)
        try {
            runBlocking {
                val people = db.personDao().getAll().associate { it.name to it.id }
                val standard = db.windowTypeDao().findStandard()!!.id
                val runs = db.runDao().observeAll().first().map { it.toRun() }
                val visits = db.visitDao().observeAll().first().map { it.toVisit() }
                val pair = runs.single { it.jobName == "Pair" }
                assertEquals(listOf("Sam", "Old"), pair.crew.map { it.name })
                assertEquals(people["Sam"], pair.crew[0].personId)
                assertEquals(1_800_000L, pair.crew[0].endMs)
                assertEquals(listOf(TypeCount(standard, "Standard", 5, 0)), pair.crew[0].counts)
                // Old kept everything but the link.
                assertTrue(Ids.isStandIn(pair.crew[1].personId))
                assertEquals(listOf(Gap(60_000L, 120_000L)), pair.crew[1].away)
                assertEquals(visits.single { it.jobName == "Pair" }.id, pair.visitId)
                assertEquals(emptyList<CrewMember>(), runs.single { it.jobName == "Solo" }.crew)

                assertEquals(
                    listOf(VisitPerson(people["Sam"], "Sam"), VisitPerson(null, "")),
                    visits.single { it.jobName == "Pair" }.people
                )
                assertEquals(emptyList<VisitPerson>(), visits.single { it.jobName == "Old" }.people)

                assertEquals(
                    listOf(people["Me"], people["Sam"]),
                    db.savedCrewDao().observeAll().first().single().toSavedCrew().ids
                )
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun everyRecordGetsATextIdAndEveryLinkFollowsIt() {
        // Realistic version 13 data. Type 9 and person 7 were deleted before the upgrade;
        // job 5 too, leaving a note behind. "Never Saved" is a run whose job was never saved.
        val counts = """[{"id":1,"name":"Standard","int":14,"ext":6},{"id":9,"name":"Arched","int":2,"ext":0}]"""
        val samCounts = """[{"id":2,"name":"French","int":3,"ext":0}]"""
        val name = dbName("ids-13")
        helper.createDatabase(name, 13).apply {
            execSQL("INSERT INTO window_types (name, interiorPace, exteriorPace, isStandard, id) VALUES ('Standard', 24, 22, 1, 1)")
            execSQL("INSERT INTO window_types (name, interiorPace, exteriorPace, isStandard, id) VALUES ('French', 12, 11, 0, 2)")
            execSQL("INSERT INTO people (name, interiorPace, exteriorPace, isOwner, id, typePaces) VALUES ('Me', 24, 22, 1, 1, '')")
            execSQL("""INSERT INTO people (name, interiorPace, exteriorPace, isOwner, id, typePaces) VALUES ('Sam', 18, 16, 0, 2, '{"2":{"i":10},"9":{"i":5,"e":4}}')""")
            execSQL("INSERT INTO jobs (name, interior, exterior, savedAt, address, breakdown, kind, linkedJobId, id) VALUES ('Smith House', 16, 6, 100, '12 Oak St', '$counts', 'standard', 2, 1)")
            execSQL("INSERT INTO jobs (name, interior, exterior, savedAt, address, breakdown, kind, linkedJobId, id) VALUES ('Smith Build', 40, 0, 200, '12 Oak St', '', 'construction', 1, 2)")
            execSQL("INSERT INTO job_notes (jobId, text, createdAt, isReminder, done, id) VALUES (1, 'gate code 1234', 300, 1, 0, 1)")
            execSQL("INSERT INTO job_notes (jobId, text, createdAt, isReminder, done, id) VALUES (5, 'job is gone', 400, 0, 0, 2)")
            execSQL("INSERT INTO visits (jobName, arrivedAt, departedAt, id) VALUES ('smith house', 1000, 9000, 4)")
            execSQL("INSERT INTO visit_people (visitId, position, personId, name, id) VALUES (4, 0, 1, 'Me', 1)")
            execSQL("INSERT INTO visit_people (visitId, position, personId, name, id) VALUES (4, 1, 2, 'Sam', 2)")
            execSQL("INSERT INTO visit_people (visitId, position, personId, name, id) VALUES (4, 2, NULL, 'Gone', 3)")
            execSQL(
                "INSERT INTO runs (jobName, startedAt, plannedMs, actualMs, interior, exterior, plannedInterior, " +
                        "plannedExterior, visitId, breakdown, plannedBreakdown, id) " +
                        "VALUES ('Smith House', 2000, 3600000, 3500000, 19, 6, 16, 6, 4, '$counts', '$counts', 3)"
            )
            execSQL("INSERT INTO runs (jobName, startedAt, plannedMs, actualMs, interior, exterior, plannedInterior, plannedExterior, visitId, breakdown, plannedBreakdown, id) VALUES ('Never Saved', 5000, 60000, 60000, 1, 0, 1, 0, NULL, '', '', 5)")
            execSQL("INSERT INTO run_crew (runId, position, personId, name, interiorPace, exteriorPace, counts, startMs, endMs, away, id) VALUES (3, 0, 1, 'Me', 24, 22, '$counts', 0, NULL, '', 10)")
            execSQL("INSERT INTO run_crew (runId, position, personId, name, interiorPace, exteriorPace, counts, startMs, endMs, away, id) VALUES (3, 1, 2, 'Sam', 18, 16, '$samCounts', 600000, NULL, '', 11)")
            execSQL("INSERT INTO run_crew (runId, position, personId, name, interiorPace, exteriorPace, counts, startMs, endMs, away, id) VALUES (3, 2, NULL, 'Gone', 20, 20, '', 0, 1800000, '', 40)")
            execSQL("INSERT INTO crews (name, id) VALUES ('Us', 7)")
            execSQL("INSERT INTO crew_members (crewId, personId, position) VALUES (7, 1, 0)")
            execSQL("INSERT INTO crew_members (crewId, personId, position) VALUES (7, 2, 1)")
            close()
        }
        // A run in progress and the last crew, saved with the old ids.
        prefs("crew").edit().putString("last", "1,2,7").commit()
        prefs("active_run").edit()
            .putString("service", JSONObject().put("jobName", "Smith House").put("plannedBreakdown", counts).toString())
            .putString(
                "inputs",
                """{"jobName":"Smith House","address":"12 Oak St",""" +
                        """"rows":[{"typeId":1,"name":"Standard","interior":"14","exterior":"6"},""" +
                        """{"typeId":2,"name":"French","interior":"3","exterior":""}],""" +
                        """"crewIds":[1,2,7],"availability":"2:600000::;7:0::","unknownIds":"7"}"""
            )
            .commit()

        helper.runMigrationsAndValidate(name, 14, true, *migrations).close()

        val db = open(name)
        try {
            runBlocking {
                val types = db.windowTypeDao().getAll().associate { it.name to it.id }
                val people = db.personDao().getAll().associate { it.name to it.id }
                val jobs = db.jobDao().observeAll().first().associateBy { it.name }
                val (standard, french) = types.getValue("Standard") to types.getValue("French")
                val (me, sam) = people.getValue("Me") to people.getValue("Sam")
                val smith = jobs.getValue("Smith House")
                val build = jobs.getValue("Smith Build")

                // Every shared record has a new id, all different.
                val shared = listOf("jobs", "job_notes", "people", "window_types", "runs", "visits", "crews")
                    .flatMap { table -> column(db, "SELECT id FROM $table") }
                assertEquals(11, shared.size)
                assertEquals(shared.size, shared.toSet().size)
                assertTrue(shared.toString(), shared.all { Regex("[a-z][a-z0-9]{14}").matches(it) })
                // And all of them still need sending, none deleted, all stamped.
                for (table in listOf("jobs", "job_notes", "people", "window_types", "runs", "visits", "crews")) {
                    assertEquals(table, listOf("0"), column(db, "SELECT COUNT(*) FROM $table WHERE dirty = 0 OR deleted = 1 OR editedAt <= 0"))
                }
                assertEquals(emptyList<String>(), column(db, "PRAGMA foreign_key_check"))

                assertEquals(mapOf(french to TypePace(10, null)), TypePaces.decode(db.personDao().getAll().single { it.id == sam }.typePaces))
                assertEquals(build.id, smith.linkedJobId)
                assertEquals(smith.id, build.linkedJobId)
                assertEquals(JobKind.CONSTRUCTION, build.kind)
                val expected = listOf(TypeCount(standard, "Standard", 14, 6), TypeCount("~9", "Arched", 2, 0))
                assertEquals(expected, Breakdown.decode(smith.breakdown))

                // The note whose job was gone is dropped; the other follows its job.
                val note = db.jobNoteDao().observeAll().first().single()
                assertEquals(smith.id, note.jobId)
                assertEquals("gate code 1234", note.text)

                // The visit and run are linked to the job by name, ignoring case.
                val visitRow = db.visitDao().observeAll().first().single()
                assertEquals(smith.id, visitRow.visit.jobId)
                val visit = visitRow.toVisit()
                assertEquals("smith house", visit.jobName)
                assertEquals(listOf(VisitPerson(me, "Me"), VisitPerson(sam, "Sam"), VisitPerson(null, "Gone")), visit.people)

                val runs = db.runDao().observeAll().first()
                val smithRow = runs.single { it.run.jobName == "Smith House" }
                assertEquals(smith.id, smithRow.run.jobId)
                assertNull(runs.single { it.run.jobName == "Never Saved" }.run.jobId)
                val run = smithRow.toRun()
                assertEquals(visit.id, run.visitId)
                assertEquals(expected, Breakdown.decode(run.breakdown))
                assertEquals(expected, Breakdown.decode(run.plannedBreakdown))
                assertEquals(listOf(me, sam, "~40"), run.crew.map { it.personId })
                assertEquals(expected, run.crew[0].counts)
                assertEquals(listOf(TypeCount(french, "French", 3, 0)), run.crew[1].counts)
                assertEquals(600_000L, run.crew[1].startMs)
                assertEquals(1_800_000L, run.crew[2].endMs)
                assertEquals(listOf(run.id), db.runDao().forVisit(visit.id).map { it.run.id })

                assertEquals(listOf(me, sam), db.savedCrewDao().observeAll().first().single().toSavedCrew().ids)

                // Settings follow the new ids; anyone gone is left out.
                assertEquals("$me,$sam", prefs("crew").getString("last", null))
                val inputs = RunInputs.decode(prefs("active_run").getString("inputs", null))!!
                assertEquals(listOf(standard, french), inputs.rows.map { it.typeId })
                assertEquals(listOf(me, sam), inputs.crewIds)
                assertEquals(setOf(sam), AvailabilityCodec.decode(inputs.availability).keys)
                assertEquals("", inputs.unknownIds)
                val service = JSONObject(prefs("active_run").getString("service", null)!!)
                assertEquals(expected, Breakdown.decode(service.getString("plannedBreakdown")))
                assertEquals("Smith House", service.getString("jobName"))
            }
        } finally {
            db.close()
        }
    }

    private fun open(name: String): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*migrations)
            .build()

    private fun prefs(name: String) = context.getSharedPreferences(PREFS_PREFIX + name, Context.MODE_PRIVATE)

    private fun column(db: AppDatabase, sql: String): List<String> =
        db.openHelper.readableDatabase.query(sql).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    @Test
    fun versionSixWithoutThePlacesTableGetsIt() {
        // MIGRATION_6_7 is there for databases that reached version 6 without the places
        // table; the saved version 6 schema already has it, so take it away first.
        val name = dbName("six-no-places")
        helper.createDatabase(name, 6).apply {
            execSQL("DROP TABLE places")
            close()
        }
        helper.runMigrationsAndValidate(name, 7, true, *migrations).close()
    }

    @Test
    fun aSweepingVisitStaysOneThroughTheTextIdUpgrade() {
        val name = dbName("thirteen-sweeping")
        helper.createDatabase(name, 13).apply {
            execSQL("INSERT INTO visits (jobName, arrivedAt, departedAt, sweeping, id) VALUES ('Smith House', 1000, 5000, 1, 4)")
            execSQL("INSERT INTO visits (jobName, arrivedAt, departedAt, sweeping, id) VALUES ('Jones', 6000, NULL, 0, 5)")
            close()
        }
        helper.runMigrationsAndValidate(name, 14, true, *migrations).close()

        val db = open(name)
        try {
            runBlocking {
                val visits = db.visitDao().observeAll().first().map { it.toVisit() }.associateBy { it.jobName }
                assertEquals(true, visits.getValue("Smith House").sweeping)
                assertEquals(5000L, visits.getValue("Smith House").departedAt)
                assertEquals(false, visits.getValue("Jones").sweeping)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun visitsFromVersionTwelveAreNotSweeping() {
        val name = dbName("twelve-visit")
        helper.createDatabase(name, 12).apply {
            execSQL("INSERT INTO visits (jobName, arrivedAt, departedAt) VALUES ('Smith House', 1000, 5000)")
            close()
        }
        helper.runMigrationsAndValidate(name, 13, true, *migrations).close()

        val db = open(name)
        try {
            runBlocking {
                val visit = db.visitDao().observeAll().first().single().toVisit()
                assertEquals("Smith House", visit.jobName)
                assertEquals(5000L, visit.departedAt)
                assertEquals(false, visit.sweeping)
            }
        } finally {
            db.close()
        }
    }

    /**
     * The upgrade steps written by hand; Room supplies the automatic ones. The step to 14
     * rewrites settings files of the test's own, never the app's.
     */
    private val migrations = arrayOf(
        AppDatabase.MIGRATION_6_7, MIGRATION_11_12, Migration13To14(context, PREFS_PREFIX)
    )

    private companion object {
        const val PREFS_PREFIX = "upgrade-test-"
    }
}
