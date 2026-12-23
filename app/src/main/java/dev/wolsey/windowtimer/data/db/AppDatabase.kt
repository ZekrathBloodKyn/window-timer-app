package dev.wolsey.windowtimer.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * The app's Room database: every table, its version, and the upgrades from each earlier version.
 * Screens reach it through the stores in `data/store`, the sync engine through [syncDao].
 */
@Database(
    entities = [
        Job::class, RunRow::class, RunCrewRow::class, VisitRow::class, VisitPersonRow::class,
        WindowType::class, Person::class, SavedCrewRow::class, SavedCrewMemberRow::class,
        GeoPlace::class, JobNote::class, SyncState::class
    ],
    version = AppDatabase.VERSION,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 14, to = 15),
    ],
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    /** Saved jobs. */
    abstract fun jobDao(): JobDao
    /** Runs and their crews. */
    abstract fun runDao(): RunDao
    /** Visits and who was at them. */
    abstract fun visitDao(): VisitDao
    /** Window types. */
    abstract fun windowTypeDao(): WindowTypeDao
    /** People. */
    abstract fun personDao(): PersonDao
    /** Saved crews and their members. */
    abstract fun savedCrewDao(): SavedCrewDao
    /** Where addresses are on the map. */
    abstract fun geoPlaceDao(): GeoPlaceDao
    /** Job notes and reminders. */
    abstract fun jobNoteDao(): JobNoteDao
    /** What the sync engine reads and writes. */
    abstract fun syncDao(): SyncDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /** Adds the table that remembers where each address is on the map. */
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `places` (" +
                            "`address` TEXT NOT NULL, " +
                            "`lat` REAL NOT NULL, " +
                            "`lng` REAL NOT NULL, " +
                            "PRIMARY KEY(`address`))"
                )
            }
        }

        /** The version this build's entities describe. */
        const val VERSION = 15

        private const val NAME = "windowtimer.db"

        /** One shared database for the whole app, created the first time it's needed. */
        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    NAME
                ).addMigrations(
                    MIGRATION_6_7, MIGRATION_11_12, Migration13To14(context.applicationContext)
                ).build().also { instance = it }
            }

        /**
         * Runs any pending upgrade now. Call before reading settings that hold record ids
         * (the last crew, a run in progress): the upgrade to version 14 rewrites those, so
         * they must not be read first. Only does work when the database file is older than
         * this version; otherwise it's a quick look at the file's version number.
         */
        fun upgradeBeforeReadingSettings(context: Context) {
            val file = context.getDatabasePath(NAME)
            if (!file.exists()) return
            val version = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
                .use { it.version }
            if (version >= VERSION) return
            runBlocking(Dispatchers.IO) { get(context).openHelper.writableDatabase }
        }
    }
}