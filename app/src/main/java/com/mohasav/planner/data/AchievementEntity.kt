package com.mohasav.planner.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "achievements")
data class AchievementEntity(
    @PrimaryKey
    val achievementKey: String,
    val title: String,
    val description: String,
    val unlockedAt: Long = System.currentTimeMillis()
)
