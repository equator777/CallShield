package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "local_users",
    indices = [Index(value = ["normalizedPhone"], unique = true)],
)
data class LocalUserEntity(
    @PrimaryKey val userId: String,
    val normalizedPhone: String,
    val fullName: String,
    val displayPhone: String,
    val countryCode: String,
    val countryIso: String,
    val cityState: String,
    val passcodeSalt: String,
    val passcodeHash: String,
    val permissionsCompleted: Boolean,
    val autoBlockSpamCalls: Boolean,
    val autoBlockSpamMessages: Boolean,
    val blockAllUnknownCallers: Boolean,
    val blockedPrefixesCsv: String,
    val spamThreshold: Int,
    val callsScreenedCount: Long,
    val spamBlockedCount: Long,
    val aiAssistantEnabled: Boolean,
    val aiVoiceGender: String,
    val aiPersona: String,
    val aiLanguage: String = "english",
    val aiAutoAnswerUnknown: Boolean,
    val aiAutoAnswerSpam: Boolean,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
) {
    fun prefixList(): List<String> =
        blockedPrefixesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(tableName = "local_caller_directory")
data class LocalCallerEntity(
    @PrimaryKey val normalizedNumber: String,
    val displayNumber: String,
    val callerName: String,
    val category: String,
    val lastReportReason: String,
    val spamReports: Long,
    val safeReports: Long,
    val updatedAtMillis: Long,
)

@Entity(tableName = "local_blocked_numbers")
data class LocalBlockedEntity(
    @PrimaryKey val normalizedNumber: String,
    val displayNumber: String,
    val label: String,
    val reason: String,
    val blockCalls: Boolean,
    val blockMessages: Boolean,
    val updatedAtMillis: Long,
)

@Entity(tableName = "local_screening_logs")
data class LocalScreeningLogEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val normalizedNumber: String,
    val displayNumber: String,
    val callerName: String,
    val eventType: String,
    val category: String,
    val messagePreview: String,
    val riskScore: Int,
    val stirVerification: String,
    val timestampMillis: Long,
    val syncedToCloud: Boolean,
)

@Entity(tableName = "local_spam_reports")
data class LocalSpamReportEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val normalizedNumber: String,
    val displayNumber: String,
    val callerName: String,
    val category: String,
    val reason: String,
    val source: String,
    val createdAtMillis: Long,
)

@Entity(tableName = "local_ai_call_sessions")
data class LocalAiCallSessionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val callerName: String,
    val callerNumber: String,
    val voiceGender: String,
    val persona: String,
    val summary: String,
    val transcript: String,
    val outcome: String,
    val createdAtMillis: Long,
)

@Entity(tableName = "local_protection_prefs")
data class LocalProtectionPrefsEntity(
    @PrimaryKey val id: Int = 1,
    val activeUserId: String,
    val autoBlockSpamCalls: Boolean,
    val autoBlockSpamMessages: Boolean,
    val blockAllUnknownCallers: Boolean,
    val blockedPrefixesCsv: String,
    val spamThreshold: Int,
) {
    fun prefixList(): List<String> =
        blockedPrefixesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(tableName = "local_call_recordings")
data class LocalCallRecordingEntity(
    @PrimaryKey val id: String,
    val filePath: String,
    val normalizedNumber: String,
    val displayNumber: String,
    val callerName: String,
    val isOutgoing: Boolean,
    val startedAtMillis: Long,
    val durationMillis: Long,
    val fileSizeBytes: Long,
)

@Dao
interface LocalUserDao {
    @Query("SELECT * FROM local_users WHERE userId = :userId LIMIT 1")
    suspend fun getById(userId: String): LocalUserEntity?

    @Query("SELECT * FROM local_users WHERE userId = :userId LIMIT 1")
    fun observeById(userId: String): Flow<LocalUserEntity?>

    @Query("SELECT * FROM local_users WHERE normalizedPhone = :normalizedPhone LIMIT 1")
    suspend fun getByNormalizedPhone(normalizedPhone: String): LocalUserEntity?

    @Query("SELECT * FROM local_users WHERE normalizedPhone IN (:candidates) LIMIT 1")
    suspend fun findByPhoneCandidates(candidates: List<String>): LocalUserEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(user: LocalUserEntity)

    @Query(
        "UPDATE local_users SET callsScreenedCount = callsScreenedCount + 1, " +
            "spamBlockedCount = spamBlockedCount + :spamDelta, updatedAtMillis = :now " +
            "WHERE userId = :userId"
    )
    suspend fun incrementCounters(userId: String, spamDelta: Long, now: Long)
}

@Dao
interface LocalCallerDao {
    @Query("SELECT * FROM local_caller_directory WHERE normalizedNumber = :normalized LIMIT 1")
    suspend fun getByNumber(normalized: String): LocalCallerEntity?

    @Query(
        "SELECT * FROM local_caller_directory " +
            "WHERE normalizedNumber IN (:candidates) " +
            "OR (LENGTH(:last10) = 10 AND normalizedNumber LIKE '%' || :last10) " +
            "ORDER BY updatedAtMillis DESC LIMIT 1"
    )
    suspend fun findByCandidatesOrSuffix(candidates: List<String>, last10: String): LocalCallerEntity?

    @Query("SELECT * FROM local_caller_directory WHERE callerName LIKE '%' || :query || '%' OR displayNumber LIKE '%' || :query || '%' OR normalizedNumber LIKE '%' || :query || '%' ORDER BY spamReports DESC LIMIT 30")
    fun search(query: String): Flow<List<LocalCallerEntity>>

    @Query("SELECT * FROM local_caller_directory ORDER BY updatedAtMillis DESC LIMIT 50")
    fun observeRecent(): Flow<List<LocalCallerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LocalCallerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<LocalCallerEntity>)
}

@Dao
interface LocalBlockedDao {
    @Query("SELECT * FROM local_blocked_numbers WHERE normalizedNumber = :normalized LIMIT 1")
    suspend fun getByNumber(normalized: String): LocalBlockedEntity?

    @Query(
        "SELECT * FROM local_blocked_numbers " +
            "WHERE normalizedNumber IN (:candidates) " +
            "OR (LENGTH(:last10) = 10 AND normalizedNumber LIKE '%' || :last10) " +
            "ORDER BY updatedAtMillis DESC LIMIT 1"
    )
    suspend fun findByCandidatesOrSuffix(candidates: List<String>, last10: String): LocalBlockedEntity?

    @Query("SELECT * FROM local_blocked_numbers ORDER BY updatedAtMillis DESC")
    fun observeAll(): Flow<List<LocalBlockedEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<LocalBlockedEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LocalBlockedEntity)

    @Query("DELETE FROM local_blocked_numbers WHERE normalizedNumber = :normalized")
    suspend fun deleteByNumber(normalized: String)

    @Query("DELETE FROM local_blocked_numbers")
    suspend fun clearAll()
}

@Dao
interface LocalScreeningLogDao {
    @Query("SELECT * FROM local_screening_logs WHERE userId = :userId ORDER BY timestampMillis DESC LIMIT 100")
    fun observeForUser(userId: String): Flow<List<LocalScreeningLogEntity>>

    @Query("SELECT * FROM local_screening_logs WHERE syncedToCloud = 0 AND userId = :userId")
    suspend fun getPendingSync(userId: String): List<LocalScreeningLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: LocalScreeningLogEntity)

    @Query("UPDATE local_screening_logs SET syncedToCloud = 1 WHERE id = :id")
    suspend fun markSynced(id: String)

    @Query("SELECT * FROM local_screening_logs WHERE userId = :userId AND normalizedNumber IN (:candidates) ORDER BY timestampMillis DESC LIMIT 10")
    suspend fun findRecentByNumbers(userId: String, candidates: List<String>): List<LocalScreeningLogEntity>

    @Query(
        "SELECT * FROM local_screening_logs WHERE userId = :userId " +
            "AND (normalizedNumber IN (:candidates) OR (LENGTH(:last10) = 10 AND normalizedNumber LIKE '%' || :last10)) " +
            "ORDER BY timestampMillis DESC LIMIT 10"
    )
    suspend fun findRecentByCandidatesOrSuffix(
        userId: String,
        candidates: List<String>,
        last10: String,
    ): List<LocalScreeningLogEntity>

    @Query("DELETE FROM local_screening_logs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface LocalSpamReportDao {
    @Query("SELECT * FROM local_spam_reports WHERE userId = :userId ORDER BY createdAtMillis DESC LIMIT 100")
    fun observeForUser(userId: String): Flow<List<LocalSpamReportEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(report: LocalSpamReportEntity)

    @Query("DELETE FROM local_spam_reports WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface LocalAiCallSessionDao {
    @Query("SELECT * FROM local_ai_call_sessions WHERE userId = :userId ORDER BY createdAtMillis DESC LIMIT 100")
    fun observeForUser(userId: String): Flow<List<LocalAiCallSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: LocalAiCallSessionEntity)

    @Query("DELETE FROM local_ai_call_sessions WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface LocalProtectionPrefsDao {
    @Query("SELECT * FROM local_protection_prefs WHERE id = 1 LIMIT 1")
    suspend fun getPrefs(): LocalProtectionPrefsEntity?

    @Query("SELECT * FROM local_protection_prefs WHERE id = 1 LIMIT 1")
    fun observePrefs(): Flow<LocalProtectionPrefsEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePrefs(prefs: LocalProtectionPrefsEntity)
}

@Dao
interface LocalCallRecordingDao {
    @Query("SELECT * FROM local_call_recordings ORDER BY startedAtMillis DESC LIMIT 200")
    fun observeAll(): Flow<List<LocalCallRecordingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recording: LocalCallRecordingEntity)

    @Query("UPDATE local_call_recordings SET callerName = :callerName, displayNumber = :displayNumber WHERE id = :id")
    suspend fun updateCallerInfo(id: String, callerName: String, displayNumber: String)

    @Query("DELETE FROM local_call_recordings WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [
        LocalUserEntity::class,
        LocalCallerEntity::class,
        LocalBlockedEntity::class,
        LocalScreeningLogEntity::class,
        LocalSpamReportEntity::class,
        LocalAiCallSessionEntity::class,
        LocalProtectionPrefsEntity::class,
        LocalCallRecordingEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class CallShieldDatabase : RoomDatabase() {
    abstract fun userDao(): LocalUserDao
    abstract fun callerDao(): LocalCallerDao
    abstract fun blockedDao(): LocalBlockedDao
    abstract fun screeningLogDao(): LocalScreeningLogDao
    abstract fun spamReportDao(): LocalSpamReportDao
    abstract fun aiCallSessionDao(): LocalAiCallSessionDao
    abstract fun prefsDao(): LocalProtectionPrefsDao
    abstract fun callRecordingDao(): LocalCallRecordingDao

    companion object {
        @Volatile
        private var INSTANCE: CallShieldDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS local_call_recordings (
                        id TEXT NOT NULL PRIMARY KEY,
                        filePath TEXT NOT NULL,
                        normalizedNumber TEXT NOT NULL,
                        displayNumber TEXT NOT NULL,
                        callerName TEXT NOT NULL,
                        isOutgoing INTEGER NOT NULL,
                        startedAtMillis INTEGER NOT NULL,
                        durationMillis INTEGER NOT NULL,
                        fileSizeBytes INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS local_users (
                        userId TEXT NOT NULL PRIMARY KEY,
                        normalizedPhone TEXT NOT NULL,
                        fullName TEXT NOT NULL,
                        displayPhone TEXT NOT NULL,
                        countryCode TEXT NOT NULL,
                        countryIso TEXT NOT NULL,
                        cityState TEXT NOT NULL,
                        passcodeSalt TEXT NOT NULL,
                        passcodeHash TEXT NOT NULL,
                        permissionsCompleted INTEGER NOT NULL,
                        autoBlockSpamCalls INTEGER NOT NULL,
                        autoBlockSpamMessages INTEGER NOT NULL,
                        blockAllUnknownCallers INTEGER NOT NULL,
                        blockedPrefixesCsv TEXT NOT NULL,
                        spamThreshold INTEGER NOT NULL,
                        callsScreenedCount INTEGER NOT NULL,
                        spamBlockedCount INTEGER NOT NULL,
                        aiAssistantEnabled INTEGER NOT NULL,
                        aiVoiceGender TEXT NOT NULL,
                        aiPersona TEXT NOT NULL,
                        aiAutoAnswerUnknown INTEGER NOT NULL,
                        aiAutoAnswerSpam INTEGER NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_local_users_normalizedPhone ON local_users(normalizedPhone)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS local_spam_reports (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        normalizedNumber TEXT NOT NULL,
                        displayNumber TEXT NOT NULL,
                        callerName TEXT NOT NULL,
                        category TEXT NOT NULL,
                        reason TEXT NOT NULL,
                        source TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS local_ai_call_sessions (
                        id TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        callerName TEXT NOT NULL,
                        callerNumber TEXT NOT NULL,
                        voiceGender TEXT NOT NULL,
                        persona TEXT NOT NULL,
                        summary TEXT NOT NULL,
                        transcript TEXT NOT NULL,
                        outcome TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE local_users ADD COLUMN aiLanguage TEXT NOT NULL DEFAULT 'english'"
                )
            }
        }

        fun getInstance(context: Context): CallShieldDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CallShieldDatabase::class.java,
                    "callshield_local.db",
                ).addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
