package com.mohasav.planner.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {

    @Query("SELECT * FROM tasks WHERE deletedAt IS NULL ORDER BY createdAt DESC")
    fun observeAllTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE milestoneId = :milestoneId AND deletedAt IS NULL ORDER BY createdAt DESC")
    fun observeTasksForMilestone(milestoneId: Long): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: Long): TaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: TaskEntity): Long

    @Query("SELECT * FROM tasks WHERE clientId = :clientId LIMIT 1")
    suspend fun getTaskByClientId(clientId: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE syncStatus = 'PENDING' ORDER BY updatedAt ASC")
    suspend fun getPendingSyncTasks(): List<TaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncedTask(task: TaskEntity)

    @Query("UPDATE tasks SET syncStatus = 'SYNCED' WHERE clientId = :clientId AND updatedAt = :updatedAt")
    suspend fun markTaskSynced(clientId: String, updatedAt: Long)

    @Update
    suspend fun updateTask(task: TaskEntity)

    @Delete
    suspend fun deleteTask(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :taskId")
    suspend fun deleteTaskById(taskId: Long)
}
