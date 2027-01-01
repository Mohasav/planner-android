package com.mohasav.planner.data

import androidx.lifecycle.ViewModel
import android.content.Context
import com.mohasav.planner.TaskReminderScheduler
import com.mohasav.planner.TasklySyncScheduler
import com.mohasav.planner.SecureTokenStore
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

class PlannerViewModel(
    private val db: PlannerDatabase,
    private val appContext: Context
) : ViewModel() {

    private fun requestCloudSync() {
        if (SecureTokenStore.read(appContext) != null) {
            TasklySyncScheduler.enqueueNow(appContext)
        }
    }


    val tasks = db.taskDao().observeAllTasks().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val goals = db.goalDao().observeAllGoals().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val habits = db.habitDao().observeActiveHabits().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val points = db.rewardDao().observeTotalPoints().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), 0
    )
    val transactions = db.rewardDao().observeTransactions().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val achievements = db.achievementDao().observeAchievements().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    fun addTask(title: String, description: String, priority: String, time: String, dueDate: Long?, context: Context) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val taskId = db.taskDao().insertTask(
                TaskEntity(
                    title = title.trim(),
                    description = description.trim(),
                    priority = priority,
                    scheduledTime = time.trim().ifBlank { null },
                    dueDate = dueDate
                )
            )
            if (dueDate != null) TaskReminderScheduler.schedule(context, taskId, title.trim(), dueDate, time)
            requestCloudSync()
        }
    }

    fun toggleTask(task: TaskEntity, context: Context) {
        viewModelScope.launch {
            val completing = !task.isCompleted
            val timestamp = maxOf(System.currentTimeMillis(), task.updatedAt + 1)
            db.taskDao().updateTask(
                task.copy(
                    isCompleted = completing,
                    completedAt = if (completing) timestamp else null,
                    updatedAt = timestamp,
                    syncStatus = "PENDING"
                )
            )
            requestCloudSync()
            if (completing) {
                TaskReminderScheduler.cancel(context, task.id)
                db.rewardDao().addTransaction(
                    RewardTransactionEntity(
                        sourceType = "TASK",
                        sourceId = task.id,
                        points = 10,
                        reason = "Completed: ${task.title}"
                    )
                )
                refreshAchievements()
            }
        }
    }

    fun deleteTask(task: TaskEntity, context: Context) {
        viewModelScope.launch {
            TaskReminderScheduler.cancel(context, task.id)
            val timestamp = maxOf(System.currentTimeMillis(), task.updatedAt + 1)
            db.taskDao().updateTask(task.copy(
                deletedAt = timestamp,
                updatedAt = timestamp,
                syncStatus = "PENDING"
            ))
            requestCloudSync()
        }
    }

    fun addGoal(title: String, description: String, category: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            db.goalDao().insertGoal(
                GoalEntity(
                    title = title.trim(),
                    description = description.trim(),
                    category = category
                )
            )
            requestCloudSync()
        }
    }

    fun toggleGoal(goal: GoalEntity) {
        viewModelScope.launch {
            val completing = goal.status != "COMPLETED"
            val timestamp = maxOf(System.currentTimeMillis(), goal.updatedAt + 1)
            db.goalDao().updateGoal(
                goal.copy(
                    status = if (completing) "COMPLETED" else "ACTIVE",
                    completedAt = if (completing) timestamp else null,
                    updatedAt = timestamp,
                    syncStatus = "PENDING"
                )
            )
            requestCloudSync()
            if (completing) {
                db.rewardDao().addTransaction(
                    RewardTransactionEntity(
                        sourceType = "GOAL",
                        sourceId = goal.id,
                        points = 100,
                        reason = "Completed goal: ${goal.title}"
                    )
                )
                refreshAchievements()
            }
        }
    }

    fun deleteGoal(goal: GoalEntity) {
        viewModelScope.launch {
            val timestamp = maxOf(System.currentTimeMillis(), goal.updatedAt + 1)
            db.goalDao().updateGoal(goal.copy(
                deletedAt = timestamp,
                updatedAt = timestamp,
                syncStatus = "PENDING"
            ))
            requestCloudSync()
        }
    }

    fun addMilestone(goalId: Long, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            db.milestoneDao().insertMilestone(
                MilestoneEntity(goalId = goalId, title = title.trim())
            )
        }
    }

    fun toggleMilestone(milestone: MilestoneEntity) {
        viewModelScope.launch {
            val completing = !milestone.isCompleted
            db.milestoneDao().updateMilestone(
                milestone.copy(
                    isCompleted = completing,
                    completedAt = if (completing) System.currentTimeMillis() else null
                )
            )
            if (completing) {
                db.rewardDao().addTransaction(
                    RewardTransactionEntity(
                        sourceType = "MILESTONE",
                        sourceId = milestone.id,
                        points = 25,
                        reason = "Milestone: ${milestone.title}"
                    )
                )
                refreshAchievements()
            }
        }
    }

    fun deleteMilestone(milestone: MilestoneEntity) {
        viewModelScope.launch { db.milestoneDao().deleteMilestone(milestone) }
    }

    fun addHabit(title: String, description: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            db.habitDao().insertHabit(
                HabitEntity(title = title.trim(), description = description.trim())
            )
        }
    }

    fun toggleHabit(habit: HabitEntity, alreadyDone: Boolean) {
        viewModelScope.launch {
            val day = LocalDate.now().toEpochDay()
            if (alreadyDone) {
                db.habitDao().undoCompletion(habit.id, day)
            } else {
                val result = db.habitDao().logCompletion(
                    HabitLogEntity(habitId = habit.id, dateEpochDay = day)
                )
                if (result != -1L) {
                    db.rewardDao().addTransaction(
                        RewardTransactionEntity(
                            sourceType = "HABIT_${habit.id}",
                            sourceId = day,
                            points = 5,
                            reason = "Completed habit: ${habit.title}"
                        )
                    )
                    refreshAchievements()
                }
            }
        }
    }

    fun archiveHabit(habit: HabitEntity) {
        viewModelScope.launch {
            db.habitDao().updateHabit(habit.copy(isArchived = true))
        }
    }

    fun buyReward(name: String, cost: Int) {
        viewModelScope.launch {
            val balance = db.rewardDao().observeTotalPoints().first()
            if (balance >= cost) {
                db.rewardDao().addTransaction(
                    RewardTransactionEntity(
                        sourceType = "SHOP_$name",
                        sourceId = System.currentTimeMillis(),
                        points = -cost,
                        reason = "Redeemed: $name"
                    )
                )
            }
        }
    }

    private suspend fun refreshAchievements() {
        val total = db.rewardDao().observeTotalPoints().first()
        data class Definition(val key: String, val title: String, val description: String, val threshold: Int)
        val definitions = listOf(
            Definition("FIRST_POINTS", "First Steps", "Earn your first points", 10),
            Definition("CENTURY", "Century Club", "Earn 100 points", 100),
            Definition("FIVE_HUNDRED", "Momentum", "Earn 500 points", 500),
            Definition("THOUSAND", "Unstoppable", "Earn 1,000 points", 1000)
        )
        definitions.filter { total >= it.threshold }.forEach { definition ->
            db.achievementDao().unlockAchievement(
                AchievementEntity(definition.key, definition.title, definition.description)
            )
        }
    }

    class Factory(
        private val db: PlannerDatabase,
        private val context: Context
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PlannerViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return PlannerViewModel(db, context.applicationContext) as T
            }
            throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
        }
    }
}
