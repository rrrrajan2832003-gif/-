package com.example.database

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface SmartDotDao {

    // CLIPBOARD ACTIONS
    @Query("SELECT * FROM clipboard_entries ORDER BY timestamp DESC LIMIT 30")
    fun getAllClipsFlow(): Flow<List<ClipEntry>>

    @Query("SELECT * FROM clipboard_entries ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestClip(): ClipEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClip(entry: ClipEntry)

    @Query("DELETE FROM clipboard_entries WHERE id = :id")
    suspend fun deleteClipById(id: Long)

    @Query("DELETE FROM clipboard_entries")
    suspend fun clearAllClips()

    // NOTES ACTIONS
    @Query("SELECT * FROM notes ORDER BY pinned DESC, timestamp DESC")
    fun getAllNotesFlow(): Flow<List<NoteEntry>>

    @Query("SELECT * FROM notes ORDER BY pinned DESC, timestamp DESC")
    suspend fun getAllNotesSnapshot(): List<NoteEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: NoteEntry)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNoteReturningId(note: NoteEntry): Long

    @Update
    suspend fun updateNote(note: NoteEntry)

    @Query("UPDATE notes SET pinned = :pinned, timestamp = :timestamp WHERE id = :id")
    suspend fun setNotePinned(id: Long, pinned: Boolean, timestamp: Long = System.currentTimeMillis())

    @Query("SELECT * FROM notes WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getNoteByCloudId(cloudId: String): NoteEntry?

    @Query("UPDATE notes SET cloudId = :cloudId WHERE id = :id")
    suspend fun updateNoteCloudId(id: Long, cloudId: String)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: Long)
}
