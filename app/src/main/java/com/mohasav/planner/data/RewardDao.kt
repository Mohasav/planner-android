package com.mohasav.planner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RewardDao {

    @Query("SELECT * FROM reward_transactions ORDER BY createdAt DESC")
    fun observeTransactions(): Flow<List<RewardTransactionEntity>>

    @Query("SELECT COALESCE(SUM(points), 0) FROM reward_transactions")
    fun observeTotalPoints(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTransaction(transaction: RewardTransactionEntity): Long

    @Query("SELECT * FROM reward_transactions WHERE sourceType = :sourceType AND sourceId = :sourceId LIMIT 1")
    suspend fun findTransaction(sourceType: String, sourceId: Long): RewardTransactionEntity?
}
