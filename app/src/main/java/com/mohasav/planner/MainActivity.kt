package com.mohasav.planner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import com.mohasav.planner.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Ink = Color(0xFFF1F7F6)
private val Canvas = Color(0xFF101C22)
private val Violet = Color(0xFF42CDB5)
private val Mint = Color(0xFF8BE0CE)
private val Grey = Color(0xFF91A5A8)
private val White = Color(0xFFF1F7F6)
private val CardSurface = Color(0xFF1B2B33)
private val ElevatedSurface = Color(0xFF243943)
private val OceanBorder = Color(0xFF34515A)
@Composable
private fun tasklyFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Ink,
    unfocusedTextColor = Ink,
    focusedContainerColor = CardSurface,
    unfocusedContainerColor = CardSurface,
    focusedBorderColor = Violet,
    unfocusedBorderColor = OceanBorder,
    focusedLabelColor = Mint,
    unfocusedLabelColor = Grey,
    cursorColor = Mint
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(16, 28, 34)
        window.navigationBarColor = android.graphics.Color.rgb(16, 28, 34)
        window.decorView.systemUiVisibility = 0
        val db = PlannerDatabase.getDatabase(applicationContext)
        val vm = ViewModelProvider(this, PlannerViewModel.Factory(db)).get(PlannerViewModel::class.java)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Violet,
                    secondary = Mint,
                    background = Canvas,
                    surface = CardSurface,
                    surfaceVariant = ElevatedSurface,
                    onSurfaceVariant = Grey,
                    outline = OceanBorder,
                    onPrimary = Canvas,
                    onBackground = Ink,
                    onSurface = Ink
                )
            ) {
                PlannerApp(vm, db)
            }
        }
    }
}

@Composable
private fun PlannerApp(vm: PlannerViewModel, db: PlannerDatabase) {
    var page by remember { mutableStateOf("Home") }
    var showProfile by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Canvas,
        bottomBar = {
            NavigationBar(
                containerColor = CardSurface,
                contentColor = Ink
            ) {
                listOf(
                    "Home" to "⌂",
                    "Tasks" to "✓",
                    "Goals" to "◎",
                    "Habits" to "↗",
                    "Rewards" to "✦"
                ).forEach { (name, symbol) ->
                    NavigationBarItem(
                        selected = page == name && !showProfile,
                        onClick = { page = name; showProfile = false },
                        icon = { Text(symbol, fontSize = 20.sp) },
                        label = { Text(name, fontSize = 10.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Violet,
                            selectedTextColor = Mint,
                            indicatorColor = ElevatedSurface,
                            unselectedIconColor = Grey,
                            unselectedTextColor = Grey
                        )
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("TASKLY", color = Violet, fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Your day. Your way.", color = Grey, fontSize = 10.sp)
                    Text(
                        if (showProfile) "Your profile" else page,
                        color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold
                    )
                }
                val points by vm.points.collectAsState()
                Surface(
                    shape = RoundedCornerShape(30.dp),
                    color = ElevatedSurface,
                    modifier = Modifier.clickable { page = "Rewards"; showProfile = false }
                ) {
                    Text("✦ $points", color = Violet, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "●",
                    color = Violet,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showProfile = !showProfile }
                        .background(ElevatedSurface)
                        .padding(12.dp)
                )
            }

            if (showProfile) ProfileScreen(vm)
            else when (page) {
                "Home" -> HomeScreen(vm, onNavigate = {
                    page = it
                })
                "Tasks" -> TasksScreen(vm)
                "Goals" -> GoalsScreen(vm, db)
                "Habits" -> HabitsScreen(vm, db)
                "Rewards" -> RewardsScreen(vm)
            }
        }
    }
}

@Composable
private fun PageContent(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        content = content
    )
}

@Composable
private fun HomeScreen(vm: PlannerViewModel, onNavigate: (String) -> Unit) {
    val tasks by vm.tasks.collectAsState()
    val goals by vm.goals.collectAsState()
    val habits by vm.habits.collectAsState()
    val points by vm.points.collectAsState()
    val completed = tasks.count { it.isCompleted }
    val pending = tasks.size - completed
    val percent = if (tasks.isEmpty()) 0f else completed.toFloat() / tasks.size

    PageContent {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Text(
                    LocalDate.now().format(
                        DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault())
                    ),
                    color = Grey, fontSize = 14.sp
                )
                Spacer(Modifier.height(4.dp))
                Text("Make today count.", color = Ink, fontSize = 27.sp,
                    fontWeight = FontWeight.Bold)
            }
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = CardSurface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(22.dp)) {
                        Text("YOUR DAILY PROGRESS", color = Grey,
                            fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            BigStat(" $completed", "Completed")
                            BigStat(" $pending", "Remaining")
                            BigStat(" ${tasks.size}", "Total")
                        }
                        Spacer(Modifier.height(18.dp))
                        LinearProgressIndicator(
                            progress = { percent },
                            modifier = Modifier.fillMaxWidth().height(9.dp)
                                .clip(CircleShape),
                            color = Mint,
                            trackColor = ElevatedSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("${(percent * 100).toInt()}% of your tasks completed",
                            color = White, fontSize = 12.sp)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MiniStat("✦ $points", "Taskly points", Modifier.weight(1f))
                    MiniStat("${goals.count { it.status == "ACTIVE" }}", "Active goals",
                        Modifier.weight(1f))
                    MiniStat("${habits.size}", "Habits", Modifier.weight(1f))
                }
            }
            item { SectionHeading("Today's tasks", "View all") { onNavigate("Tasks") } }
            if (tasks.isEmpty()) {
                item { EmptyState("No tasks yet", "Add your first task to get moving.") }
            } else {
                items(tasks.take(4), key = { it.id }) { task ->
                    TaskCard(task, { vm.toggleTask(task) }, { vm.deleteTask(task) })
                }
            }
            item { SectionHeading("Your goals", "Explore") { onNavigate("Goals") } }
            if (goals.isEmpty()) {
                item { EmptyState("No goals yet", "Give your progress a direction.") }
            } else {
                items(goals.take(3), key = { it.id }) { goal ->
                    SimpleCard(goal.title, goal.category, goal.status == "COMPLETED")
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun BigStat(value: String, label: String) {
    Column {
        Text(value, color = White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Grey, fontSize = 11.sp)
    }
}

@Composable
private fun MiniStat(value: String, label: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface)) {
        Column(Modifier.padding(13.dp)) {
            Text(value, color = Violet, fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Text(label, color = Grey, fontSize = 10.sp)
        }
    }
}

@Composable
private fun SectionHeading(title: String, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), color = Ink,
            fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(action, color = Violet, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable { onClick() }.padding(5.dp))
    }
}

@Composable
private fun TasksScreen(vm: PlannerViewModel) {
    val tasks by vm.tasks.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    var calendar by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val visibleTasks = if (calendar) tasks.filter {
        it.dueDate?.let { date ->
            java.time.Instant.ofEpochMilli(date).atZone(java.time.ZoneId.systemDefault())
                .toLocalDate() == today
        } == true
    } else tasks

    PageContent {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${tasks.count { !it.isCompleted }} tasks to do",
                    color = Grey, fontSize = 13.sp)
            }
            TextButton(onClick = { calendar = !calendar }) {
                Text(if (calendar) "All tasks" else "Today", color = Violet)
            }
            Button(onClick = { showDialog = true },
                shape = RoundedCornerShape(13.dp),
                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 9.dp)) {
                Text("+ Add")
            }
        }
        Spacer(Modifier.height(10.dp))
        if (visibleTasks.isEmpty()) {
            EmptyState(if (calendar) "Nothing scheduled today" else "Your task list is clear",
                "Tap Add to create your first task.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(visibleTasks, key = { it.id }) { task ->
                    TaskCard(task, { vm.toggleTask(task) }, { vm.deleteTask(task) })
                }
            }
        }
    }
    if (showDialog) TaskDialog(
        onDismiss = { showDialog = false },
        onSave = { title, desc, priority, time ->
            vm.addTask(title, desc, priority, time)
            showDialog = false
        }
    )
}

@Composable
private fun TaskCard(task: TaskEntity, onToggle: () -> Unit, onDelete: () -> Unit) {
    Card(shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(25.dp).clip(CircleShape)
                    .background(if (task.isCompleted) Mint else Canvas)
                    .clickable { onToggle() },
                contentAlignment = Alignment.Center
            ) {
                if (task.isCompleted) Text("✓", color = Canvas, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(task.title, color = if (task.isCompleted) Grey else Ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp)
                if (task.description.isNotBlank()) {
                    Text(task.description, color = Grey, fontSize = 11.sp)
                }
                Text(
                    "${task.priority}  •  ${task.scheduledTime ?: "No time set"}",
                    color = Grey, fontSize = 10.sp
                )
            }
            Text("×", color = Grey, fontSize = 22.sp,
                modifier = Modifier.clickable { onDelete() }.padding(5.dp))
        }
    }
}

@Composable
private fun TaskDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("NORMAL") }
    var time by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        titleContentColor = Ink,
        textContentColor = Grey,
        title = { Text("Create task") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Task title") },
                colors = tasklyFieldColors(),
                    singleLine = true)
                OutlinedTextField(description, { description = it },
                colors = tasklyFieldColors(),
                    label = { Text("Description") })
                Text("Priority", color = Grey, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("LOW", "NORMAL", "HIGH").forEach {
                        FilterChip(selected = priority == it, onClick = { priority = it },
                            label = { Text(it, fontSize = 10.sp) })
                    }
                }
                OutlinedTextField(time, { time = it }, label = { Text("Time (optional)") },
                colors = tasklyFieldColors(),
                    singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(title, description, priority, time) },
                enabled = title.isNotBlank()) { Text("Save task") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun GoalsScreen(vm: PlannerViewModel, db: PlannerDatabase) {
    val goals by vm.goals.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    var milestoneGoal by remember { mutableStateOf<GoalEntity?>(null) }
    var milestoneTitle by remember { mutableStateOf("") }

    PageContent {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${goals.count { it.status == "ACTIVE" }} active goals",
                color = Grey, modifier = Modifier.weight(1f))
            Button(onClick = { showDialog = true }) { Text("+ Goal") }
        }
        Spacer(Modifier.height(10.dp))
        if (goals.isEmpty()) EmptyState("Think bigger.", "Create a goal and break it into milestones.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(goals, key = { it.id }) { goal ->
                val milestones by db.milestoneDao().observeMilestones(goal.id)
                    .collectAsState(initial = emptyList())
                val done = milestones.count { it.isCompleted }
                Card(shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(goal.title, color = Ink, fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp)
                                Text(goal.category, color = Violet, fontSize = 10.sp)
                            }
                            Text(if (goal.status == "COMPLETED") "COMPLETED" else "ACTIVE",
                                color = if (goal.status == "COMPLETED") Mint else Violet,
                                fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        if (goal.description.isNotBlank()) {
                            Text(goal.description, color = Grey, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { if (milestones.isEmpty()) 0f
                                else done.toFloat() / milestones.size },
                            modifier = Modifier.fillMaxWidth().height(7.dp)
                                .clip(CircleShape)
                        )
                        Text("$done of ${milestones.size} milestones complete",
                            color = Grey, fontSize = 11.sp,
                            modifier = Modifier.padding(top = 5.dp))
                        milestones.forEach { milestone ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(milestone.isCompleted,
                                    { vm.toggleMilestone(milestone) })
                                Text(milestone.title, Modifier.weight(1f),
                                    color = Ink, fontSize = 12.sp)
                                Text("×", color = Grey, modifier = Modifier.clickable {
                                    vm.deleteMilestone(milestone)
                                }.padding(5.dp))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                milestoneGoal = goal
                                milestoneTitle = ""
                            }) { Text("+ Milestone") }
                            TextButton(onClick = { vm.toggleGoal(goal) }) {
                                Text(if (goal.status == "COMPLETED") "Reopen" else "Complete goal")
                            }
                            TextButton(onClick = { vm.deleteGoal(goal) }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    if (showDialog) SimpleInputDialog("New goal", "Goal title", "Description",
        onDismiss = { showDialog = false }) { title, desc ->
        vm.addGoal(title, desc, "PERSONAL")
        showDialog = false
    }

    if (milestoneGoal != null) {
        AlertDialog(
            onDismissRequest = { milestoneGoal = null },
            containerColor = CardSurface,
            titleContentColor = Ink,
            textContentColor = Grey,
            title = { Text("Add milestone") },
            text = {
                OutlinedTextField(milestoneTitle, { milestoneTitle = it },
                colors = tasklyFieldColors(),
                    label = { Text("Milestone title") })
            },
            confirmButton = {
                Button(onClick = {
                    vm.addMilestone(milestoneGoal!!.id, milestoneTitle)
                    milestoneGoal = null
                }, enabled = milestoneTitle.isNotBlank()) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { milestoneGoal = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun HabitsScreen(vm: PlannerViewModel, db: PlannerDatabase) {
    val habits by vm.habits.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    val today = LocalDate.now().toEpochDay()

    PageContent {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Build consistency, one day at a time.", Modifier.weight(1f),
                color = Grey, fontSize = 12.sp)
            Button(onClick = { showDialog = true }) { Text("+ Habit") }
        }
        Spacer(Modifier.height(12.dp))
        if (habits.isEmpty()) EmptyState("Build a routine", "Add habits you want to practise daily.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(habits, key = { it.id }) { habit ->
                val logs by db.habitDao().observeHabitLogs(habit.id)
                    .collectAsState(initial = emptyList())
                val doneToday = logs.any { it.dateEpochDay == today }
                Card(shape = RoundedCornerShape(17.dp),
                    colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(habit.title, color = Ink, fontWeight = FontWeight.Bold)
                            Text("${logs.size} recorded completions",
                                color = Grey, fontSize = 11.sp)
                            Text(if (doneToday) "Completed today" else "Not completed today",
                                color = if (doneToday) Mint else Violet,
                                fontSize = 10.sp)
                        }
                        Button(onClick = { vm.toggleHabit(habit, doneToday) }) {
                            Text(if (doneToday) "Undo" else "Done")
                        }
                        Text("×", color = Grey, modifier = Modifier.clickable {
                            vm.archiveHabit(habit)
                        }.padding(8.dp))
                    }
                }
            }
        }
    }

    if (showDialog) SimpleInputDialog("New habit", "Habit name", "Description",
        onDismiss = { showDialog = false }) { title, desc ->
        vm.addHabit(title, desc)
        showDialog = false
    }
}

@Composable
private fun RewardsScreen(vm: PlannerViewModel) {
    val points by vm.points.collectAsState()
    val transactions by vm.transactions.collectAsState()
    val achievements by vm.achievements.collectAsState()
    val level = (points.coerceAtLeast(0) / 100) + 1
    val progress = (points.coerceAtLeast(0) % 100) / 100f

    PageContent {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(13.dp)) {
            item {
                Card(shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Column(Modifier.padding(22.dp)) {
                        Text("YOUR REWARD BALANCE", color = Grey,
                            fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("✦ $points", color = White, fontSize = 38.sp,
                            fontWeight = FontWeight.Bold)
                        Text("LEVEL $level", color = Mint, fontWeight = FontWeight.Bold,
                            fontSize = 12.sp)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(8.dp)
                                .clip(CircleShape), color = Mint,
                            trackColor = ElevatedSurface)
                        Text("${(progress * 100).toInt()} / 100 points to next level",
                            color = Grey, fontSize = 11.sp)
                    }
                }
            }
            item { Text("Reward shop", color = Ink, fontSize = 19.sp,
                fontWeight = FontWeight.Bold) }
            item {
                RewardShopItem("Focus theme", "A fresh look for your workspace", 100,
                    points >= 100) { vm.buyReward("Focus theme", 100) }
            }
            item {
                RewardShopItem("Momentum badge", "A badge for your profile", 150,
                    points >= 150) { vm.buyReward("Momentum badge", 150) }
            }
            item {
                RewardShopItem("Pro dashboard style", "A premium dashboard decoration", 250,
                    points >= 250) { vm.buyReward("Pro dashboard style", 250) }
            }
            item { Text("Achievements", color = Ink, fontSize = 19.sp,
                fontWeight = FontWeight.Bold) }
            if (achievements.isEmpty()) {
                item { EmptyState("Your achievements start here",
                    "Complete tasks and earn points to unlock badges.") }
            } else {
                items(achievements, key = { it.achievementKey }) {
                    SimpleCard("🏆 ${it.title}", it.description, true)
                }
            }
            item { Text("Points history", color = Ink, fontSize = 19.sp,
                fontWeight = FontWeight.Bold) }
            if (transactions.isEmpty()) {
                item { Text("No reward activity yet.", color = Grey) }
            } else {
                items(transactions.take(20), key = { it.id }) { transaction ->
                    SimpleCard(
                        transaction.reason,
                        if (transaction.points > 0) "+${transaction.points} points"
                        else "${transaction.points} points",
                        transaction.points > 0
                    )
                }
            }
        }
    }
}

@Composable
private fun RewardShopItem(
    title: String, description: String, cost: Int, canAfford: Boolean, onBuy: () -> Unit
) {
    Card(shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface)) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Ink, fontWeight = FontWeight.Bold)
                Text(description, color = Grey, fontSize = 11.sp)
                Text("✦ $cost points", color = Violet, fontSize = 12.sp)
            }
            Button(onClick = onBuy, enabled = canAfford) { Text("Redeem") }
        }
    }
}

@Composable
private fun ProfileScreen(vm: PlannerViewModel) {
    val tasks by vm.tasks.collectAsState()
    val goals by vm.goals.collectAsState()
    val habits by vm.habits.collectAsState()
    val points by vm.points.collectAsState()

    PageContent {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(13.dp)) {
            item {
                Card(shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Column(Modifier.fillMaxWidth().padding(22.dp)) {
                        Text("YOUR TASKLY PROFILE", color = Grey,
                            fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("Progress in motion.", color = White, fontSize = 23.sp,
                            fontWeight = FontWeight.Bold)
                        Text("Level ${(points.coerceAtLeast(0) / 100) + 1}",
                            color = Mint, fontSize = 13.sp)
                    }
                }
            }
            item { MiniStat("$points", "Total points", Modifier.fillMaxWidth()) }
            item { MiniStat("${tasks.count { it.isCompleted }} / ${tasks.size}",
                "Tasks completed", Modifier.fillMaxWidth()) }
            item { MiniStat("${goals.count { it.status == "COMPLETED" }} / ${goals.size}",
                "Goals completed", Modifier.fillMaxWidth()) }
            item { MiniStat("${habits.size}", "Active habits", Modifier.fillMaxWidth()) }
            item {
                SimpleCard("Taskly settings", "Your data is stored locally on this device.", true)
            }
            item {
                SimpleCard("Privacy", "No account or internet connection is required for core features.", true)
            }
        }
    }
}

@Composable
private fun SimpleInputDialog(
    title: String,
    firstLabel: String,
    secondLabel: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        titleContentColor = Ink,
        textContentColor = Grey,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(
                    first, { first = it },
                    label = { Text(firstLabel) },
                    colors = tasklyFieldColors(),
                    singleLine = true
                )
                OutlinedTextField(
                    second, { second = it },
                    label = { Text(secondLabel) },
                    colors = tasklyFieldColors()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(first, second) }, enabled = first.isNotBlank()) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SimpleCard(title: String, subtitle: String, positive: Boolean) {
    Card(shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape)
                .background(if (positive) Mint else Violet))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, color = Ink, fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp)
                Text(subtitle, color = Grey, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Card(shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(23.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✦", color = Violet, fontSize = 27.sp)
            Spacer(Modifier.height(7.dp))
            Text(title, color = Ink, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Grey, fontSize = 12.sp)
        }
    }
}
