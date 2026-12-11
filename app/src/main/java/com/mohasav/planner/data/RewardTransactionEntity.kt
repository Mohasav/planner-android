package com.mohasav.planner.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "reward_transactions",
    indices = [
        Index(value = ["sourceType", "sourceId"], unique = true)
    ]
)
data class RewardTransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sourceType: String,
    val sourceId: Long,
    val points: Int,
    val reason: String,
    val createdAt: Long = System.currentTimeMillis()
)
