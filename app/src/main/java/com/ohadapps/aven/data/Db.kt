package com.ohadapps.aven.data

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
import com.ohadapps.aven.core.ProjectState
import com.ohadapps.aven.core.projectStateFromJson
import com.ohadapps.aven.core.toJson

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val stateJson: String,
    val updatedAt: Long,
)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    suspend fun all(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun byId(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(entities = [ProjectEntity::class], version = 1, exportSchema = false)
abstract class AvenDb : RoomDatabase() {
    abstract fun projects(): ProjectDao

    companion object {
        @Volatile private var instance: AvenDb? = null
        fun get(context: Context): AvenDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AvenDb::class.java, "aven.db")
                .fallbackToDestructiveMigration()
                .build().also { instance = it }
        }
    }
}

class ProjectRepository(context: Context) {
    private val dao = AvenDb.get(context).projects()

    suspend fun list(): List<ProjectEntity> = dao.all()

    suspend fun load(id: String): ProjectState? =
        dao.byId(id)?.let { runCatching { projectStateFromJson(it.stateJson) }.getOrNull() }

    suspend fun save(id: String, state: ProjectState) {
        dao.upsert(ProjectEntity(id, state.name, state.toJson(), System.currentTimeMillis()))
    }

    suspend fun delete(id: String) = dao.delete(id)
}
