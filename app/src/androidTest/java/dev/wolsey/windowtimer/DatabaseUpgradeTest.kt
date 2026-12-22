package dev.wolsey.windowtimer

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.MIGRATION_11_12
import dev.wolsey.windowtimer.data.db.VisitPerson
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
 * schema is saved; only a hand-written upgrade step needs adding to [MIGRATIONS].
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
            helper.runMigrationsAndValidate(name, from + 1, true, *MIGRATIONS).close()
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

        helper.runMigrationsAndValidate(name, latest, true, *MIGRATIONS).close()

        // Open it the way the app does, and read it back through the app's own code.
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*MIGRATIONS)
            .build()
        try {
            runBlocking {
                val job = db.jobDao().observeAll().first().single()
                assertEquals("Smith House", job.name)
                assertEquals(20, job.interior)
                assertEquals(18, job.exterior)
                assertEquals("12 Oak St", job.address)
                assertEquals("", job.breakdown)

                val run = db.runDao().observeAll().first().single().toRun()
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
        val crew = Crew.encode(
            listOf(
                CrewMember(2, "Sam", 18, 16, listOf(TypeCount(1, "Standard", 5, 0)), endMs = 1_800_000L),
                CrewMember(9, "Old", 20, 20, listOf(TypeCount(1, "Standard", 3, 0)), away = listOf(Gap(60_000L, 120_000L)))
            )
        )
        val name = dbName("lists-11")
        helper.createDatabase(name, 11).apply {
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

        helper.runMigrationsAndValidate(name, 12, true, *MIGRATIONS).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*MIGRATIONS)
            .build()
        try {
            runBlocking {
                val runs = db.runDao().observeAll().first().map { it.toRun() }
                val pair = runs.single { it.id == 3L }
                assertEquals(listOf("Sam", "Old"), pair.crew.map { it.name })
                assertEquals(2L, pair.crew[0].personId)
                assertEquals(1_800_000L, pair.crew[0].endMs)
                assertEquals(listOf(TypeCount(1, "Standard", 5, 0)), pair.crew[0].counts)
                // Old kept everything but the link.
                assertTrue(pair.crew[1].personId < 0)
                assertEquals(listOf(Gap(60_000L, 120_000L)), pair.crew[1].away)
                assertEquals(4L, pair.visitId)
                assertEquals(emptyList<CrewMember>(), runs.single { it.id == 5L }.crew)

                val visits = db.visitDao().observeAll().first().map { it.toVisit() }
                assertEquals(
                    listOf(VisitPerson(2L, "Sam"), VisitPerson(null, "")),
                    visits.single { it.id == 4L }.people
                )
                assertEquals(emptyList<VisitPerson>(), visits.single { it.id == 6L }.people)

                assertEquals(listOf(1L, 2L), db.savedCrewDao().observeAll().first().single().toSavedCrew().ids)

                // From now on the database keeps the links: deleting Sam unlinks his history
                // and takes him out of the saved crew.
                db.personDao().deleteById(2L)
                val after = db.runDao().observeAll().first().single { it.run.id == 3L }.toRun()
                assertEquals(listOf("Sam", "Old"), after.crew.map { it.name })
                assertTrue(after.crew.all { it.personId < 0 })
                assertEquals(
                    listOf(VisitPerson(null, "Sam"), VisitPerson(null, "")),
                    db.visitDao().getById(4L)!!.toVisit().people
                )
                assertEquals(listOf(1L), db.savedCrewDao().observeAll().first().single().toSavedCrew().ids)

                // Deleting a run or visit takes its rows with it.
                db.runDao().deleteById(3L)
                db.visitDao().deleteById(4L)
                assertEquals(0, count(db, "run_crew") + count(db, "visit_people"))
            }
        } finally {
            db.close()
        }
    }

    private fun count(db: AppDatabase, table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun versionSixWithoutThePlacesTableGetsIt() {
        // MIGRATION_6_7 is there for databases that reached version 6 without the places
        // table; the saved version 6 schema already has it, so take it away first.
        val name = dbName("six-no-places")
        helper.createDatabase(name, 6).apply {
            execSQL("DROP TABLE places")
            close()
        }
        helper.runMigrationsAndValidate(name, 7, true, *MIGRATIONS).close()
    }

    @Test
    fun visitsFromVersionTwelveAreNotSweeping() {
        val name = dbName("twelve-visit")
        helper.createDatabase(name, 12).apply {
            execSQL("INSERT INTO visits (jobName, arrivedAt, departedAt) VALUES ('Smith House', 1000, 5000)")
            close()
        }
        helper.runMigrationsAndValidate(name, 13, true, *MIGRATIONS).close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*MIGRATIONS)
            .build()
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

    private companion object {
        /** The upgrade steps written by hand; Room supplies the automatic ones. */
        val MIGRATIONS = arrayOf(AppDatabase.MIGRATION_6_7, MIGRATION_11_12)
    }
}
