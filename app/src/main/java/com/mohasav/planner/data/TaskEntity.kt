package com.mohasav.planner.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "tasks",
    indices = [Index(value = ["goalId"]), Index(value = ["milestoneId"])]
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val description: String = "",
    val dueDate: Long? = null,
    val scheduledTime: String? = null,
    val priority: String = "NORMAL",
    val isCompleted: Boolean = false,
    val goalId: Long? = null,
    @ColumnInfo(defaultValue = "NULL")
    val milestoneId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    @ColumnInfo(defaultValue = "''")
    val clientId: String = UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "0")
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "NULL")
    val deletedAt: Long? = null,
    @ColumnInfo(defaultValue = "'PENDING'")
    val syncStatus: String = "PENDING"
)
