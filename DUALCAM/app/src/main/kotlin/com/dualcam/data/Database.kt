package com.dualcam.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.dualcam.core.prompter.DeviceRole
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "scripts")
data class ScriptEntity(
    @PrimaryKey val id: String,
    val title: String,
    val language: String,
    val text: String,
    val updatedAt: Long,
) {
    override fun toString() = "ScriptEntity(id=$id)" // never log private text
}

/** One pairing between two phones, for the "recent sessions" list. */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    /** Role of this phone in the session. */
    val role: DeviceRole,
    val peerName: String,
    val startedAt: Long,
    val lastActiveAt: Long,
    val recordings: Int = 0,
)

@Dao
interface ScriptDao {
    @Query("SELECT * FROM scripts ORDER BY updatedAt DESC")
    fun all(): Flow<List<ScriptEntity>>

    @Query("SELECT * FROM scripts WHERE id = :id")
    suspend fun find(id: String): ScriptEntity?

    @Upsert suspend fun save(script: ScriptEntity)

    @Query("UPDATE scripts SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, title: String, now: Long)

    @Query("DELETE FROM scripts WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY lastActiveAt DESC LIMIT 10")
    fun recent(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun find(id: String): SessionEntity?

    @Upsert suspend fun save(session: SessionEntity)

    @Query("UPDATE sessions SET lastActiveAt = :now, recordings = recordings + :newRecordings WHERE id = :id")
    suspend fun touch(id: String, now: Long, newRecordings: Int)

    @Query("DELETE FROM sessions")
    suspend fun clear()
}

@Database(entities = [ScriptEntity::class, SessionEntity::class], version = 1)
abstract class AppDatabase : RoomDatabase() {
    abstract fun scripts(): ScriptDao
    abstract fun sessions(): SessionDao
}
