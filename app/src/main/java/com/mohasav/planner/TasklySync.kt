package com.mohasav.planner

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.gson.annotations.SerializedName
import com.mohasav.planner.data.GoalEntity
import com.mohasav.planner.data.PlannerDatabase
import com.mohasav.planner.data.TaskEntity
import com.mohasav.planner.data.RewardTransactionEntity
import com.mohasav.planner.data.AchievementEntity
import com.mohasav.planner.TaskReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

private data class SyncTaskPayload(
    @SerializedName("client_id") val clientId: String,
    val title: String,
    val description: String,
    @SerializedName("due_date") val dueDate: Long?,
    @SerializedName("scheduled_time") val scheduledTime: String?,
    val priority: String,
    @SerializedName("is_completed") val isCompleted: Boolean,
    @SerializedName("goal_id") val goalId: String?,
    @SerializedName("created_at") val createdAt: Long,
    @SerializedName("updated_at") val updatedAt: Long,
    @SerializedName("deleted_at") val deletedAt: Long?,
    @SerializedName("completed_at") val completedAt: Long?
)

private data class SyncGoalPayload(
    @SerializedName("client_id") val clientId: String,
    val title: String,
    val description: String,
    val category: String,
    @SerializedName("target_date") val targetDate: Long?,
    val status: String,
    @SerializedName("created_at") val createdAt: Long,
    @SerializedName("updated_at") val updatedAt: Long,
    @SerializedName("deleted_at") val deletedAt: Long?,
    @SerializedName("completed_at") val completedAt: Long?
)

private data class SyncPushRequest(
    val tasks: List<SyncTaskPayload>,
    val goals: List<SyncGoalPayload>
)

private data class SyncAccepted(
    val tasks: List<String> = emptyList(),
    val goals: List<String> = emptyList()
)

private data class SyncPushResponse(
    val accepted: SyncAccepted
)

private data class RemoteTask(
    @SerializedName("client_id") val clientId: String,
    val title: String,
    val description: String = "",
    @SerializedName("due_date") val dueDate: Long? = null,
    @SerializedName("scheduled_time") val scheduledTime: String? = null,
    val priority: String = "NORMAL",
    @SerializedName("is_completed") val isCompleted: Boolean = false,
    @SerializedName("goal_id") val goalId: String? = null,
    @SerializedName("created_at") val createdAt: Long,
    @SerializedName("updated_at") val updatedAt: Long,
    @SerializedName("deleted_at") val deletedAt: Long? = null,
    @SerializedName("completed_at") val completedAt: Long? = null
)

private data class RemoteGoal(
    @SerializedName("client_id") val clientId: String,
    val title: String,
    val description: String = "",
    val category: String = "PERSONAL",
    @SerializedName("target_date") val targetDate: Long? = null,
    val status: String = "ACTIVE",
    @SerializedName("created_at") val createdAt: Long,
    @SerializedName("updated_at") val updatedAt: Long,
    @SerializedName("deleted_at") val deletedAt: Long? = null,
    @SerializedName("completed_at") val completedAt: Long? = null
)

private data class SyncSnapshot(
    val tasks: List<RemoteTask> = emptyList(),
    val goals: List<RemoteGoal> = emptyList()
)

private interface TasklySyncApi {
    @POST("v1/sync/push")
    suspend fun push(@Body payload: SyncPushRequest): Response<SyncPushResponse>

    @GET("v1/sync/snapshot")
    suspend fun snapshot(): Response<SyncSnapshot>
}

object TasklySyncScheduler {
    private const val PERIODIC_NAME = "taskly-background-sync"

    fun schedulePeriodic(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<TasklySyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<TasklySyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "taskly-sync-immediate",
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_NAME)
        WorkManager.getInstance(context).cancelUniqueWork("taskly-sync-immediate")
    }
}

class TasklySyncWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val token = SecureTokenStore.read(applicationContext) ?: return@withContext Result.success()
        try {
            val api = Retrofit.Builder()
                .baseUrl(TASKLY_API_URL)
                .client(okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder()
                        .header("Authorization", "Bearer $token")
                        .build())
                }.build())
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(TasklySyncApi::class.java)

            val db = PlannerDatabase.getDatabase(applicationContext)
            val pendingGoals = db.goalDao().getPendingSyncGoals()
            val pendingTasks = db.taskDao().getPendingSyncTasks()
            val taskPayloads = pendingTasks.map { task ->
                val linkedGoal = task.goalId?.let { db.goalDao().getGoalById(it) }
                SyncTaskPayload(
                    clientId = task.clientId,
                    title = task.title,
                    description = task.description,
                    dueDate = task.dueDate,
                    scheduledTime = task.scheduledTime,
                    priority = task.priority,
                    isCompleted = task.isCompleted,
                    goalId = linkedGoal?.clientId,
                    createdAt = task.createdAt,
                    updatedAt = task.updatedAt,
                    deletedAt = task.deletedAt,
                    completedAt = task.completedAt
                )
            }
            val goalPayloads = pendingGoals.map { goal ->
                SyncGoalPayload(
                    clientId = goal.clientId,
                    title = goal.title,
                    description = goal.description,
                    category = goal.category,
                    targetDate = goal.targetDate,
                    status = goal.status,
                    createdAt = goal.createdAt,
                    updatedAt = goal.updatedAt,
                    deletedAt = goal.deletedAt,
                    completedAt = goal.completedAt
                )
            }

            if (taskPayloads.isNotEmpty() || goalPayloads.isNotEmpty()) {
                val taskChunks = taskPayloads.chunked(100)
                val goalChunks = goalPayloads.chunked(100)
                val taskIdsAccepted = mutableListOf<String>()
                val goalIdsAccepted = mutableListOf<String>()
                repeat(maxOf(taskChunks.size, goalChunks.size)) { index ->
                    val pushed = api.push(SyncPushRequest(
                        taskChunks.getOrElse(index) { emptyList() },
                        goalChunks.getOrElse(index) { emptyList() }
                    ))
                    if (!pushed.isSuccessful) return@withContext retryOrFail(pushed.code())
                    taskIdsAccepted += pushed.body()?.accepted?.tasks.orEmpty()
                    goalIdsAccepted += pushed.body()?.accepted?.goals.orEmpty()
                }
                taskIdsAccepted.forEach { acceptedId ->
                    taskPayloads.firstOrNull { it.clientId == acceptedId }?.let {
                        db.taskDao().markTaskSynced(it.clientId, it.updatedAt)
                    }
                }
                goalIdsAccepted.forEach { acceptedId ->
                    goalPayloads.firstOrNull { it.clientId == acceptedId }?.let {
                        db.goalDao().markGoalSynced(it.clientId, it.updatedAt)
                    }
                }
            }

            val response = api.snapshot()
            if (!response.isSuccessful) return@withContext retryOrFail(response.code())
            val snapshot = response.body() ?: return@withContext Result.retry()

            // Apply goals first so task-to-goal client IDs can be resolved locally.
            snapshot.goals.forEach { remote ->
                val local = db.goalDao().getGoalByClientId(remote.clientId)
                if (local == null || remote.updatedAt > local.updatedAt) {
                    db.goalDao().upsertSyncedGoal(GoalEntity(
                        id = local?.id ?: 0,
                        title = remote.title,
                        description = remote.description,
                        category = remote.category,
                        targetDate = remote.targetDate,
                        status = remote.status,
                        createdAt = remote.createdAt,
                        completedAt = remote.completedAt,
                        clientId = remote.clientId,
                        updatedAt = remote.updatedAt,
                        deletedAt = remote.deletedAt,
                        syncStatus = "SYNCED"
                    ))
                    if (remote.status == "COMPLETED" && remote.deletedAt == null && local?.status != "COMPLETED") {
                        val syncedGoal = db.goalDao().getGoalByClientId(remote.clientId)
                        if (syncedGoal != null) db.rewardDao().addTransaction(RewardTransactionEntity(
                            sourceType = "GOAL", sourceId = syncedGoal.id, points = 100,
                            reason = "Completed goal: ${remote.title}"
                        ))
                    }
                }
            }

            snapshot.tasks.forEach { remote ->
                val local = db.taskDao().getTaskByClientId(remote.clientId)
                if (local == null || remote.updatedAt > local.updatedAt) {
                    val localGoalId = remote.goalId?.let { db.goalDao().getGoalByClientId(it)?.id }
                    db.taskDao().upsertSyncedTask(TaskEntity(
                        id = local?.id ?: 0,
                        title = remote.title,
                        description = remote.description,
                        dueDate = remote.dueDate,
                        scheduledTime = remote.scheduledTime,
                        priority = remote.priority,
                        isCompleted = remote.isCompleted,
                        goalId = localGoalId,
                        milestoneId = local?.milestoneId,
                        createdAt = remote.createdAt,
                        completedAt = remote.completedAt,
                        clientId = remote.clientId,
                        updatedAt = remote.updatedAt,
                        deletedAt = remote.deletedAt,
                        syncStatus = "SYNCED"
                    ))
                    val syncedTask = db.taskDao().getTaskByClientId(remote.clientId)
                    if (syncedTask != null) {
                        TaskReminderScheduler.cancel(applicationContext, syncedTask.id)
                        if (remote.deletedAt == null && !remote.isCompleted && remote.dueDate != null) {
                            TaskReminderScheduler.schedule(
                                applicationContext, syncedTask.id, remote.title,
                                remote.dueDate, remote.scheduledTime.orEmpty()
                            )
                        }
                        if (remote.isCompleted && remote.deletedAt == null && local?.isCompleted != true) {
                            db.rewardDao().addTransaction(RewardTransactionEntity(
                                sourceType = "TASK", sourceId = syncedTask.id, points = 10,
                                reason = "Completed: ${remote.title}"
                            ))
                        }
                    }
                }
            }
            refreshSyncedAchievements(db)
            Result.success()
        } catch (_: java.io.IOException) {
            Result.retry()
        } catch (_: Exception) {
            Result.retry()
        }
    }


    private suspend fun refreshSyncedAchievements(db: PlannerDatabase) {
        val total = db.rewardDao().observeTotalPoints().first()
        val definitions = listOf(
            Triple("FIRST_POINTS", "First Steps", "Earn your first points") to 10,
            Triple("CENTURY", "Century Club", "Earn 100 points") to 100,
            Triple("FIVE_HUNDRED", "Momentum", "Earn 500 points") to 500,
            Triple("THOUSAND", "Unstoppable", "Earn 1,000 points") to 1000
        )
        definitions.filter { total >= it.second }.forEach { (definition, _) ->
            db.achievementDao().unlockAchievement(AchievementEntity(
                achievementKey = definition.first,
                title = definition.second,
                description = definition.third
            ))
        }
    }

    private fun retryOrFail(status: Int): Result {
        if (status == 401) {
            SecureTokenStore.clear(applicationContext)
            TasklySyncScheduler.cancel(applicationContext)
            return Result.failure()
        }
        return if (status == 408 || status == 429 || status >= 500) Result.retry() else Result.failure()
    }
}
