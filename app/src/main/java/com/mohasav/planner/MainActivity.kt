package com.mohasav.planner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import com.mohasav.planner.data.PlannerDatabase
import com.mohasav.planner.data.TaskEntity
import com.mohasav.planner.data.TaskRepository
import com.mohasav.planner.data.TaskViewModel
import com.mohasav.planner.data.TaskViewModelFactory
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Navy = Color(0xFF17233C)
private val Background = Color(0xFFF5F6FA)
private val Purple = Color(0xFF7161EF)
private val Muted = Color(0xFF858B9B)


class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val database = PlannerDatabase.getDatabase(applicationContext)
        val repository = TaskRepository(database.taskDao())
        val taskViewModel = ViewModelProvider(
            this,
            TaskViewModelFactory(repository)
        )[TaskViewModel::class.java]
        setContent {
            MaterialTheme {
                PlannerDashboard(taskViewModel)
            }
        }
    }
}

@Composable
fun PlannerDashboard(viewModel: TaskViewModel) {
    val tasks by viewModel.tasks.collectAsState()

    val completed = tasks.count { it.isCompleted }
    val pending = tasks.size - completed

    val today = LocalDate.now().format(
        DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Text(
                text = "PLANNER",
                color = Purple,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "Your day,",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = Navy
            )

            Text(
                text = "your plans, your progress.",
                fontSize = 22.sp,
                color = Navy
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = today,
                color = Muted,
                fontSize = 14.sp
            )

            Spacer(modifier = Modifier.height(26.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = Navy)
            ) {
                Column(modifier = Modifier.padding(22.dp)) {
                    Text(
                        text = "YOUR DAILY OVERVIEW",
                        color = Color(0xFFBFC8E0),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        OverviewNumber("TOTAL TASKS", tasks.size.toString())
                        OverviewNumber("COMPLETED", completed.toString())
                        OverviewNumber("PENDING", pending.toString())
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF3A4660))
                    ) {
                        if (completed > 0) {
                            Box(
                                modifier = Modifier
                                    .weight(completed.toFloat())
                                    .fillMaxHeight()
                                    .background(Color(0xFF72D6AD))
                            )
                        }

                        if (pending > 0) {
                            Box(
                                modifier = Modifier
                                    .weight(pending.toFloat())
                                    .fillMaxHeight()
                                    .background(Color(0xFF59647B))
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(9.dp))

                    Text(
                        text = if (tasks.isEmpty()) "No tasks yet"
                        else "${completed * 100 / tasks.size}% completed",
                        color = Color.White,
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Today's tasks",
                    color = Navy,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "$pending remaining",
                    color = Purple,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            tasks.forEach { task ->
                TaskItem(
                    task = task,
                    onToggle = {
                        viewModel.toggleTask(task)
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "Small steps. Consistent progress.",
                modifier = Modifier.fillMaxWidth(),
                color = Muted,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
fun OverviewNumber(label: String, value: String) {
    Column {
        Text(
            text = label,
            color = Color(0xFFBFC8E0),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = value,
            color = Color.White,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun TaskItem(task: TaskEntity, onToggle: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        if (task.isCompleted) Color(0xFF72D6AD)
                        else Background
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (task.isCompleted) {
                    Text(
                        text = "✓",
                        color = Navy,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.width(13.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    color = if (task.isCompleted) Muted else Navy,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = task.scheduledTime ?: "No time set",
                    color = Muted,
                    fontSize = 12.sp
                )
            }

            if (task.isCompleted) {
                Text(
                    text = "DONE",
                    color = Color(0xFF299B72),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

