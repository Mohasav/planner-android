package com.mohasav.planner.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface GoalDao {

    @Query("SELECT * FROM goals WHERE deletedAt IS NULL ORDER BY createdAt DESC")
    fun observeAllGoals(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goals WHERE id = :goalId LIMIT 1")
    suspend fun getGoalById(goalId: Long): GoalEntity?

    @Insert
    suspend fun insertGoal(goal: GoalEntity): Long

    @Query("SELECT * FROM goals WHERE clientId = :clientId LIMIT 1")
    suspend fun getGoalByClientId(clientId: String): GoalEntity?

    @Query("SELECT * FROM goals WHERE syncStatus = 'PENDING' ORDER BY updatedAt ASC")
    suspend fun getPendingSyncGoals(): List<GoalEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertSyncedGoal(goal: GoalEntity)

    @Query("UPDATE goals SET syncStatus = 'SYNCED' WHERE clientId = :clientId AND updatedAt = :updatedAt")
    suspend fun markGoalSynced(clientId: String, updatedAt: Long)

    @Update
    suspend fun updateGoal(goal: GoalEntity)

    @Delete
    suspend fun deleteGoal(goal: GoalEntity)
}
