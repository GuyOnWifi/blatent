package com.blatant.latent.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session

class Converters {
    @TypeConverter
    fun privacyToString(p: Privacy): String = p.wire

    @TypeConverter
    fun stringToPrivacy(s: String?): Privacy = Privacy.fromWire(s)
}

/**
 * One recorded sitting.
 *
 * [ownerId] is the account that was signed in when it was recorded, and null
 * means it was recorded with nobody signed in ("on this device only"). Rows are
 * read back scoped to that id, so one account's work can never surface in the
 * next account's grid, and a signed-out row is never uploaded to whoever signs
 * in afterwards. It only moves to an account when the person claims it.
 */
@Entity(
    tableName = "sessions",
    indices = [
        // the profile grid and every range query: owner, newest first
        Index(value = ["ownerId", "startedAtSec"]),
        // tag filter chips
        Index(value = ["tag", "startedAtSec"]),
        // the dirty push queue
        Index(value = ["dirty"]),
    ],
)
data class SessionRow(
    @PrimaryKey val id: String,
    val ownerId: String? = null,
    val startedAtSec: Long,
    val durationSec: Long,
    /** Real wall-clock end; null for rows migrated before it existed. */
    val endedAtSec: Long? = null,
    val tag: String?,
    /** Optional one-liner: what the session was about (sessions.note on the backend). */
    val note: String? = null,
    val privacy: Privacy,
    val videoLocalPath: String?,
    val videoRemoteUrl: String?,
    val thumbnailLocalPath: String?,
    val thumbnailRemoteUrl: String?,
    val kudosCount: Int,
    val commentCount: Int,
    val sharedAtSec: Long?,
    /** true while this session is an unposted phone-local draft. */
    val draft: Boolean = false,
    /**
     * `post_card.song` as JSON (see [com.blatant.latent.data.Song]). Null means
     * no local song (or legacy/incompletely synced data), not an explicit remote
     * removal; see [com.blatant.latent.data.PostCardSongSync].
     */
    val songJson: String? = null,
    /**
     * Photos the author added on this phone before posting, as a JSON array of
     * local image slides (see [com.blatant.latent.data.SessionPhotos]). Kept
     * separately from the cloud `media` rows so drafts and offline edits survive
     * restarts until they can be uploaded. Null when none were added.
     */
    val photosJson: String? = null,
    /** true while the cloud copy is missing or stale */
    val dirty: Boolean = true,
)

@Dao
interface SessionDao {
    /** The rows that belong to [owner]; null is "recorded signed out, on this device". */
    @Query("SELECT * FROM sessions WHERE ownerId IS :owner ORDER BY startedAtSec DESC")
    fun observeFor(owner: String?): kotlinx.coroutines.flow.Flow<List<SessionRow>>

    /** Unposted local drafts for [owner], plus drafts recorded signed out, newest first. */
    @Query("SELECT * FROM sessions WHERE draft = 1 AND (ownerId IS :owner OR ownerId IS NULL) ORDER BY startedAtSec DESC")
    fun observeDrafts(owner: String?): kotlinx.coroutines.flow.Flow<List<SessionRow>>

    /** Diagnostic only: across accounts. Never feed this to a screen. */
    @Query("SELECT * FROM sessions ORDER BY startedAtSec DESC")
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<SessionRow>>

    @Query("SELECT * FROM sessions WHERE tag = :tag ORDER BY startedAtSec DESC")
    fun observeTagged(tag: String): kotlinx.coroutines.flow.Flow<List<SessionRow>>

    /** Unscoped by design: used to sweep local files when a row is deleted. */
    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: String): SessionRow?

    @Query("SELECT * FROM sessions WHERE id = :id AND ownerId IS :owner")
    suspend fun byIdFor(id: String, owner: String?): SessionRow?

    @Query("SELECT * FROM sessions WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<SessionRow>

    @Query("SELECT * FROM sessions WHERE startedAtSec >= :since ORDER BY startedAtSec DESC")
    suspend fun since(since: Long): List<SessionRow>

    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM sessions WHERE draft = 0 AND startedAtSec >= :from AND startedAtSec < :to")
    fun sumBetween(from: Long, to: Long): kotlinx.coroutines.flow.Flow<Long>

    @Query("SELECT COUNT(*) FROM sessions WHERE draft = 0 AND startedAtSec >= :from AND startedAtSec < :to")
    fun countBetween(from: Long, to: Long): kotlinx.coroutines.flow.Flow<Int>

    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM sessions WHERE draft = 0 AND startedAtSec >= :from")
    fun totalSince(from: Long): kotlinx.coroutines.flow.Flow<Long>

    @Upsert
    suspend fun upsert(row: SessionRow)

    /** Only the signed-in account's queue: signed-out rows wait for a claim, drafts are never queued. */
    @Query("SELECT * FROM sessions WHERE ownerId = :owner AND dirty = 1 AND draft = 0 ORDER BY startedAtSec DESC")
    suspend fun dirtyRowsFor(owner: String): List<SessionRow>

    /** Clear only the dirty flag — never overwrite newer edits with a stale push snapshot. */
    @Query("UPDATE sessions SET dirty = 0 WHERE id = :id")
    suspend fun markClean(id: String)

    @Query("SELECT COUNT(*) FROM sessions WHERE ownerId IS NULL AND draft = 0")
    fun observeUnownedCount(): kotlinx.coroutines.flow.Flow<Int>

    /** A deleted tag's sessions move to the catch-all tag, keeping their time. */
    @Query("UPDATE sessions SET tag = :to, dirty = 1 WHERE tag = :from")
    suspend fun reassignTag(from: String, to: String)

    @Query("SELECT COUNT(*) FROM sessions WHERE ownerId IS NULL AND draft = 0")
    suspend fun unownedCount(): Int

    /** Hands the device's account-less posted rows to [owner], marked for upload. Drafts stay local. */
    @Query("UPDATE sessions SET ownerId = :owner, dirty = 1 WHERE ownerId IS NULL AND draft = 0")
    suspend fun adoptUnowned(owner: String): Int

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: String)

    /** Which of [ids] already have a row, whoever owns it. */
    @Query("SELECT id FROM sessions WHERE id IN (:ids)")
    suspend fun existingIds(ids: List<String>): List<String>

    /** Cloud-only rows: the signed-in account's posted sessions with no media on this device. */
    @Query("SELECT * FROM sessions WHERE ownerId = :owner AND draft = 0 AND videoLocalPath IS NULL AND thumbnailLocalPath IS NULL ORDER BY startedAtSec DESC LIMIT :limit")
    suspend fun cloudOnlyFor(owner: String, limit: Int): List<SessionRow>

    /** Song edits only touch the song and mark posted rows for push; drafts stay local. */
    @Query("UPDATE sessions SET songJson = :song, dirty = CASE WHEN draft = 1 THEN 0 ELSE 1 END WHERE id = :id")
    suspend fun setSong(id: String, song: String?)

    @Query("UPDATE sessions SET videoRemoteUrl = :video, thumbnailRemoteUrl = :thumb WHERE id = :id")
    suspend fun setRemoteUrls(id: String, video: String?, thumb: String?)

    /** Existing local-photo JSON, used to preserve it across ordinary row saves. */
    @Query("SELECT photosJson FROM sessions WHERE id = :id")
    suspend fun photosJsonFor(id: String): String?

    /** Only the added-photo list changes; other columns and newer edits stay intact. */
    @Query("UPDATE sessions SET photosJson = :photos WHERE id = :id")
    suspend fun updatePhotosJson(id: String, photos: String?)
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
    /** profiles.created_at in epoch seconds, cached so the stats stepper knows its floor offline. */
    val createdAtSec: Long? = null,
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
    version = 8,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun profileDao(): ProfileDao

    companion object {
        lateinit var instance: AppDatabase

        /**
         * v2 added [SessionRow.ownerId] and the query indexes. Rows written
         * before it existed become account-less (ownerId null): they stay on
         * the device and can be claimed from the profile page.
         *
         * There is deliberately no destructive fallback: a version bump with no
         * migration should fail loudly in development, not wipe someone's
         * sessions. Index names must match what Room derives from @Entity.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN ownerId TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_sessions_ownerId_startedAtSec " +
                        "ON sessions (ownerId, startedAtSec)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_sessions_tag_startedAtSec " +
                        "ON sessions (tag, startedAtSec)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sessions_dirty ON sessions (dirty)")
            }
        }

        /** v3 adds [SessionRow.note] — the caption iOS keeps in `sessions.note`. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN note TEXT")
            }
        }

        /** v4 adds [SessionRow.songJson] for the attached song. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN songJson TEXT")
            }
        }

        /** v5 adds [ProfileRow.createdAtSec] (profiles.created_at). */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE profiles ADD COLUMN createdAtSec INTEGER")
            }
        }

        /**
         * v6 adds [SessionRow.draft]. Existing rows default to 0 (already posted),
         * so history and uploads for everything recorded before drafts existed
         * carry on unchanged.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN draft INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v7 adds the real wall-clock [SessionRow.endedAtSec]; existing rows stay null. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN endedAtSec INTEGER")
            }
        }

        /**
         * v8 adds [SessionRow.photosJson] for extra photos attached in Save session.
         * Existing rows have no added photos, so null keeps their carousel unchanged.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN photosJson TEXT")
            }
        }

        fun get(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "latent.db")
                .addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                    MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                )
                .build()
    }
}
