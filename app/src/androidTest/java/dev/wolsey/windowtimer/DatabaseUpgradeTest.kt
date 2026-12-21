package dev.wolsey.windowtimer

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.wolsey.windowtimer.data.db.AppDatabase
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
import java.io.File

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

                val run = db.runDao().observeAll().first().single()
                assertEquals("Smith House", run.jobName)
                assertEquals(3_500_000L, run.actualMs)
                assertEquals(15, run.exterior)
                assertEquals(18, run.plannedExterior)
                assertNull(run.visitId)
                assertEquals("", run.crew)
                assertEquals("", run.breakdown)
            }
        } finally {
            db.close()
        }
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
        helper.runMigrationsAndValidate(name, 7, true, *MIGRATIONS).close()
    }

    private companion object {
        /** The upgrade steps written by hand; Room supplies the automatic ones. */
        val MIGRATIONS = arrayOf(AppDatabase.MIGRATION_6_7)
    }
}
