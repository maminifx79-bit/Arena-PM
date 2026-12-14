package ir.projectmanager

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface VoiceDao {
    @Query("SELECT * FROM voice_requests WHERE processing_status NOT IN ('CANCELLED','DISCARDED','COMMITTED') ORDER BY created_at DESC")
    fun queue(): Flow<List<VoiceRequest>>
    @Query("SELECT * FROM voice_requests WHERE id=:id")
    suspend fun get(id: String): VoiceRequest?
    @Query("SELECT * FROM voice_segments WHERE request_id=:id ORDER BY segment_index")
    suspend fun segments(id: String): List<Segment>
    @Query("SELECT * FROM extraction_results WHERE request_id=:id AND status='pending_review' LIMIT 1")
    suspend fun review(id: String): Extraction?
    @Insert suspend fun insert(item: VoiceRequest)
    @Insert suspend fun add(item: Segment)
    @Update suspend fun update(item: Segment)
    @Insert suspend fun result(item: Extraction)
    @Query("UPDATE voice_requests SET processing_status=:state,error_message=:message WHERE id=:id AND processing_status NOT IN ('CANCELLED','DISCARDED','COMMITTED')")
    suspend fun status(id: String, state: String, message: String? = null): Int
    @Query("UPDATE voice_requests SET transcript=:text,processing_status='EXTRACTING' WHERE id=:id AND processing_status='TRANSCRIBING'")
    suspend fun transcribed(id: String, text: String): Int
    @Query("UPDATE extraction_results SET status='committed',committed_at=:now WHERE id=:id AND status='pending_review'")
    suspend fun commit(id: String, now: Long): Int
    @Query("DELETE FROM extraction_results WHERE request_id=:id")
    suspend fun forget(id: String)
    @Query("DELETE FROM voice_requests WHERE id=:id AND processing_status!='COMMITTED'")
    suspend fun delete(id: String)
    @Query("SELECT * FROM project_aliases")
    suspend fun aliases(): List<Alias>
}
