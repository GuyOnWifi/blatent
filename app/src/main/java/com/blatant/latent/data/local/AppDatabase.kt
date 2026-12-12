package com.blatant.latent.data.local

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session

class Converters {
    @TypeConverter
    fun privacyToString(p: Privacy): String = p.wire

    @TypeConverter
    fun stringToPrivacy(s: String?): Privacy = Privacy.fromWire(s)
}

@Entity(tableName = "sessions")
data class SessionRow(
    @PrimaryKey val id: String,
    val startedAtSec: Long,
    val durationSec: Long,
    val tag: String?,
    val privacy: Privacy,
    val videoLocalPath: String?,
    val videoRemoteUrl: String?,
    val thumbnailLocalPath: String?,
    val thumbnailRemoteUrl: String?,
    val kudosCount: Int,
    val commentCount: Int,
    val sharedAtSec: Long?,
    /** true while the cloud copy is missing or stale */
    val dirty: Boolean = true,
)

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY startedAtSec DESC")
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<SessionRow>>

    @Query("SELECT * FROM sessions WHERE tag = :tag ORDER BY startedAtSec DESC")
    fun observeTagged(tag: String): kotlinx.coroutines.flow.Flow<List<SessionRow>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: String): SessionRow?

    @Query("SELECT * FROM sessions WHERE startedAtSec >= :since ORDER BY startedAtSec DESC")
    suspend fun since(since: Long): List<SessionRow>

    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM sessions WHERE startedAtSec >= :from AND startedAtSec < :to")
    fun sumBetween(from: Long, to: Long): kotlinx.coroutines.flow.Flow<Long>

    @Query("SELECT COUNT(*) FROM sessions WHERE startedAtSec >= :from AND startedAtSec < :to")
    fun countBetween(from: Long, to: Long): kotlinx.coroutines.flow.Flow<Int>

    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM sessions WHERE startedAtSec >= :from")
    fun totalSince(from: Long): kotlinx.coroutines.flow.Flow<Long>

    @Upsert
    suspend fun upsert(row: SessionRow)

    @Query("SELECT * FROM sessions WHERE dirty = 1 ORDER BY startedAtSec DESC")
    suspend fun dirtyRows(): List<SessionRow>

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: String)
}

@Entity(tableName = "profiles")
data class ProfileRow(
    @PrimaryKey val id: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
    val bio: String?,
    val kudos: Int,
    val friendsCount: Int?,
    val allTimeSec: Long?,
    val longestSec: Long?,
)

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles")
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<ProfileRow>>

    @Query("SELECT * FROM profiles WHERE handle = :handle")
    suspend fun byHandle(handle: String): ProfileRow?

    @Upsert
    suspend fun upsert(row: ProfileRow)
}

@Database(
    entities = [SessionRow::class, ProfileRow::class],
    version = 1,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun profileDao(): ProfileDao

    companion object {
        lateinit var instance: AppDatabase

        fun get(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "latent.db")
                .build()
    }
}