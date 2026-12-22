package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val videoUri: String,
    val thumbnailPath: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val durationMs: Long,
    val resolutionLabel: String,
    val fpsLabel: String,
    val aspectLabel: String,
    val analysisMode: String,
    val reportLanguage: String,
    val originalScore: Double,
    val revisedScore: Double?,
    val photorealismScore: Double?,
    val hookScore: Double?,
    val motionScore: Double?,
    val identityScore: Double?,
    val retentionScore: Double?,
    val technicalScore: Double?,
    val criticalIssueCount: Int,
    val verdict: String,
    val reportJson: String,
    val version: Int = 1,
    val parentProjectId: String? = null
)

@Entity(tableName = "reference_images")
data class ReferenceImageEntity(
    @PrimaryKey val id: String,
    val modeTag: String, // "RUHI_NOIR" or "UNIVERSAL"
    val category: String,
    val localPath: String,
    val label: String,
    val authorized: Boolean,
    val createdAtMs: Long
)

@Dao
interface StudioDao {
    @Query("SELECT * FROM projects ORDER BY updatedAtMs DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getProjectById(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteProjectById(id: String)

    @Query("DELETE FROM projects")
    suspend fun clearAllProjects()

    @Query("SELECT * FROM reference_images ORDER BY createdAtMs DESC")
    fun observeReferences(): Flow<List<ReferenceImageEntity>>

    @Query("SELECT * FROM reference_images WHERE modeTag = :modeTag ORDER BY createdAtMs DESC")
    suspend fun getReferencesByMode(modeTag: String): List<ReferenceImageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReference(ref: ReferenceImageEntity)

    @Query("DELETE FROM reference_images WHERE id = :id")
    suspend fun deleteReferenceById(id: String)

    @Query("DELETE FROM reference_images")
    suspend fun clearAllReferences()
}

@Database(
    entities = [ProjectEntity::class, ReferenceImageEntity::class],
    version = 1,
    exportSchema = false
)
abstract class StudioDatabase : RoomDatabase() {
    abstract fun studioDao(): StudioDao

    companion object {
        @Volatile
        private var INSTANCE: StudioDatabase? = null

        fun getInstance(context: Context): StudioDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StudioDatabase::class.java,
                    "ruhi_noir_studio.db"
                ).build().also { INSTANCE = it }
            }
    }
}

class StudioRepository(private val dao: StudioDao) {
    val projects: Flow<List<ProjectEntity>> = dao.observeProjects()
    val references: Flow<List<ReferenceImageEntity>> = dao.observeReferences()

    suspend fun getProject(id: String): ProjectEntity? = dao.getProjectById(id)
    suspend fun saveProject(project: ProjectEntity) = dao.upsertProject(project)
    suspend fun deleteProject(id: String) = dao.deleteProjectById(id)
    suspend fun clearProjects() = dao.clearAllProjects()

    suspend fun getReferencesForMode(isRuhiNoir: Boolean): List<ReferenceImageEntity> =
        dao.getReferencesByMode(if (isRuhiNoir) "RUHI_NOIR" else "UNIVERSAL")

    suspend fun saveReference(ref: ReferenceImageEntity) = dao.upsertReference(ref)
    suspend fun deleteReference(id: String) = dao.deleteReferenceById(id)
    suspend fun clearReferences() = dao.clearAllReferences()
}
