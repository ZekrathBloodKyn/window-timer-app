package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Where addresses are on the map ([GeoPlace]). Kept on this phone only; never synced. */
@Dao
interface GeoPlaceDao {
    /** Every address found so far, updating by itself. */
    @Query("SELECT * FROM places")
    fun observeAll(): Flow<List<GeoPlace>>

    /** The place for [address] (trimmed and lower-cased), or null if it hasn't been found. */
    @Query("SELECT * FROM places WHERE address = :address")
    suspend fun find(address: String): GeoPlace?

    /** Saves a place, replacing any for the same address. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(place: GeoPlace)

    /** Forgets where [address] is, so it's looked up again. */
    @Query("DELETE FROM places WHERE address = :address")
    suspend fun delete(address: String)
}