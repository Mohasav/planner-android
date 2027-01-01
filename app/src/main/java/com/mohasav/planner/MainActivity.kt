package com.mohasav.planner

import android.os.Bundle
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.platform.LocalContext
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
        val vm = ViewModelProvider(this, PlannerViewModel.Factory(db, applicationContext)).get(PlannerViewModel::class.java)
        if (SecureTokenStore.read(applicationContext) != null) {
            TasklySyncScheduler.schedulePeriodic(applicationContext)
            TasklySyncScheduler.enqueueNow(applicationContext)
        }

        setContent {
            LaunchedEffect(Unit) {
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 901)
                }
            }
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
    var profilePage by remember { mutableStateOf("Main") }
    val points by vm.points.collectAsState()
    val navItems = listOf(
        Triple("Home", Icons.Outlined.Home, "Home"),
        Triple("Tasks", Icons.Outlined.CheckCircle, "Tasks"),
        Triple("Goals", Icons.Outlined.Flag, "Goals"),
        Triple("Habits", Icons.Outlined.Loop, "Habits"),
        Triple("Rewards", Icons.Outlined.Star, "Rewards")
    )
    Scaffold(
        containerColor = Canvas,
        bottomBar = {
            NavigationBar(containerColor = CardSurface, tonalElevation = 0.dp) {
                navItems.forEach { (name, icon, label) ->
                    NavigationBarItem(
                        selected = page == name && profilePage == "Main",
                        onClick = { page = name; profilePage = "Main" },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, fontSize = 10.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Violet, selectedTextColor = Mint,
                            indicatorColor = ElevatedSurface,
                            unselectedIconColor = Grey, unselectedTextColor = Grey
                        )
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("TASKLY", color = Violet, fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Your day. Your way.", color = Grey, fontSize = 10.sp)
                    Text(if (profilePage == "Main") page else profilePage,
                        color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                }
                Surface(shape = RoundedCornerShape(30.dp), color = ElevatedSurface,
                    modifier = Modifier.clickable { page = "Rewards"; profilePage = "Main" }) {
                    Row(Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Stars, null, tint = Violet, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("$points", color = Violet, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { profilePage = "Profile" }) {
                    Icon(Icons.Outlined.AccountCircle, "Profile", tint = Mint, modifier = Modifier.size(29.dp))
                }
            }
            when {
                profilePage == "Settings" -> SettingsScreen(onPrivacy = { profilePage = "Privacy" }, onBack = { profilePage = "Profile" })
                profilePage == "Privacy" -> PrivacyScreen(onBack = { profilePage = "Settings" })
                profilePage == "Profile" -> ProfileScreen(vm,
                    onSettings = { profilePage = "Settings" }, onHistory = { page = "History"; profilePage = "Main" })
                page == "History" -> HistoryScreen(vm)
                profilePage == "Main" -> when (page) {
                    "Home" -> HomeScreen(vm, onNavigate = { page = it })
                    "Tasks" -> TasksScreen(vm)
                    "Goals" -> GoalsScreen(vm, db)
                    "Habits" -> HabitsScreen(vm, db)
                    "Rewards" -> RewardsScreen(vm)
                }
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
    val context = LocalContext.current
    val tasks by vm.tasks.collectAsState()
    val goals by vm.goals.collectAsState()
    val habits by vm.habits.collectAsState()
    val points by vm.points.collectAsState()
    val completed = tasks.count { it.isCompleted }
    val pendingTasks = tasks.filter { !it.isCompleted }
    val percent = if (tasks.isEmpty()) 0f else completed.toFloat() / tasks.size
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); now = System.currentTimeMillis() } }
    val date = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
    PageContent {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                val greeting = when (date.hour) {
                    in 5..11 -> "Good morning."
                    in 12..16 -> "Good afternoon."
                    else -> "Good evening."
                }
                Text(date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())),
                    color = Grey, fontSize = 12.sp)
                Spacer(Modifier.height(5.dp))
                Text(greeting, color = Ink, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                Text("Make a little progress on what matters.", color = Grey, fontSize = 13.sp)
            }
            item {
                FocusCard(
                    task = pendingTasks.minWithOrNull(
                        compareBy<TaskEntity> { it.dueDate ?: Long.MAX_VALUE }
                            .thenBy { when (it.priority) { "HIGH" -> 0; "NORMAL" -> 1; else -> 2 } }
                    ),
                    onComplete = { task -> vm.toggleTask(task, context) },
                    onAddTask = { onNavigate("Tasks") }
                )
            }
            item {
                Card(shape = RoundedCornerShape(25.dp), colors = CardDefaults.cardColors(containerColor = CardSurface),
                    modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("DAILY PROGRESS", color = Grey, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Text("${(percent * 100).toInt()}%", color = Mint, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(17.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            BigStat("$completed", "Completed")
                            BigStat("${pendingTasks.size}", "Remaining")
                            BigStat("${tasks.size}", "Total")
                        }
                        Spacer(Modifier.height(17.dp))
                        LinearProgressIndicator(progress = { percent }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                            color = Mint, trackColor = ElevatedSurface)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    MiniStat("$points", "Points", Modifier.weight(1f))
                    MiniStat("${goals.count { it.status == "ACTIVE" }}", "Active goals", Modifier.weight(1f))
                    MiniStat("${habits.size}", "Habits", Modifier.weight(1f))
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    QuickActionTile(Icons.Outlined.AddTask, "Add task", Modifier.weight(1f)) { onNavigate("Tasks") }
                    QuickActionTile(Icons.Outlined.Flag, "New goal", Modifier.weight(1f)) { onNavigate("Goals") }
                    QuickActionTile(Icons.Outlined.Loop, "Habits", Modifier.weight(1f)) { onNavigate("Habits") }
                }
            }
            item { SectionHeading("Up next", "All tasks") { onNavigate("Tasks") } }
            if (pendingTasks.isEmpty()) item { EmptyState("You're all caught up", "Add a task whenever you're ready.") }
            else items(pendingTasks.take(4), key = { it.id }) { task -> TaskCard(task, { vm.toggleTask(task, context) }, { vm.deleteTask(task, context) }) }
            item { SectionHeading("Your goals", "Explore") { onNavigate("Goals") } }
            if (goals.isEmpty()) item { EmptyState("No goals yet", "Give your progress a direction.") }
            else items(goals.take(3), key = { it.id }) { goal -> SimpleCard(goal.title, goal.category, goal.status == "COMPLETED") }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun FocusCard(
    task: TaskEntity?,
    onComplete: (TaskEntity) -> Unit,
    onAddTask: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).background(ElevatedSurface, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Bolt, null, tint = Mint, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(9.dp))
                Text("YOUR NEXT MOVE", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Spacer(Modifier.weight(1f))
                if (task != null) {
                    Text(task.priority, color = if (task.priority == "HIGH") Color(0xFFFFB38A) else Grey, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(task?.title ?: "Choose one meaningful task", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(
                task?.description?.takeIf { it.isNotBlank() }
                    ?: if (task == null) "Your list is clear. Add a task to give today some direction." else "Keep your attention on one thing at a time.",
                color = Grey, fontSize = 12.sp
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (task != null) {
                    Text(
                        task.dueDate?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE · d MMM")) } ?: "No deadline",
                        color = Grey, fontSize = 10.sp, modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { onComplete(task) }, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Outlined.Check, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Complete")
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onAddTask, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Outlined.Add, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Add a task")
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.clickable { onClick() },
        shape = RoundedCornerShape(15.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 13.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, null, tint = Mint, modifier = Modifier.size(19.dp))
            Text(label, color = Ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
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
    val context = LocalContext.current
    val tasks by vm.tasks.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    var showToday by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val active = tasks.filter { !it.isCompleted }
    val visible = if (showToday) active.filter { task -> task.dueDate?.let {
        java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == today
    } ?: false } else active
    PageContent {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${active.size} active tasks", color = Grey, fontSize = 13.sp)
                Text("Stay focused on what matters.", color = Grey, fontSize = 11.sp)
            }
            TextButton(onClick = { showToday = !showToday }) { Text(if (showToday) "All tasks" else "Today", color = Mint) }
            Button(onClick = { showDialog = true }, shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Outlined.Add, null, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(4.dp)); Text("New")
            }
        }
        Spacer(Modifier.height(10.dp))
        if (visible.isEmpty()) EmptyState(if (showToday) "Nothing due today" else "Your task list is clear", "Create a task and give it a deadline.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(visible, key = { it.id }) { task -> TaskCard(task, { vm.toggleTask(task, context) }, { vm.deleteTask(task, context) }) }
        }
    }
    if (showDialog) TaskDialog(onDismiss = { showDialog = false }) { title, desc, priority, dueDate, time ->
        vm.addTask(title, desc, priority, time, dueDate, context)
        showDialog = false
    }
}

@Composable
private fun TaskCard(task: TaskEntity, onToggle: () -> Unit, onDelete: () -> Unit) {
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = CardSurface),
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onToggle, modifier = Modifier.size(34.dp).background(if (task.isCompleted) Mint else ElevatedSurface, CircleShape)) {
                Icon(if (task.isCompleted) Icons.Outlined.Check else Icons.Outlined.RadioButtonUnchecked,
                    "Mark task done", tint = if (task.isCompleted) Canvas else Mint, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(task.title, color = if (task.isCompleted) Grey else Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                if (task.description.isNotBlank()) Text(task.description, color = Grey, fontSize = 11.sp)
                val dateText = task.dueDate?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy")) } ?: "No date"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Event, null, tint = Grey, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("$dateText  ${task.scheduledTime ?: ""}  •  ${task.priority.lowercase().replaceFirstChar { it.uppercase() }}",
                        color = Grey, fontSize = 10.sp)
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.DeleteOutline, "Delete task", tint = Grey) }
        }
    }
}

@Composable
private fun TaskDialog(onDismiss: () -> Unit,
    onSave: (String, String, String, Long?, String) -> Unit) {
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("NORMAL") }
    var dueDate by remember { mutableStateOf<Long?>(System.currentTimeMillis()) }
    var time by remember { mutableStateOf("") }
    val zone = java.time.ZoneId.systemDefault()
    val dateLabel = dueDate?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy")) } ?: "No deadline"
    AlertDialog(onDismissRequest = onDismiss, containerColor = CardSurface,
        titleContentColor = Ink, textContentColor = Grey,
        title = { Text("Create a task", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Task title") }, colors = tasklyFieldColors(), singleLine = true)
                OutlinedTextField(description, { description = it }, label = { Text("Description (optional)") }, colors = tasklyFieldColors())
                Text("Priority", color = Grey, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("LOW", "NORMAL", "HIGH").forEach { FilterChip(selected = priority == it, onClick = { priority = it }, label = { Text(it, fontSize = 10.sp) }) }
                }
                OutlinedButton(onClick = {
                    val initial = dueDate?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: LocalDate.now()
                    DatePickerDialog(context, { _, y, m, d ->
                        dueDate = LocalDate.of(y, m + 1, d).atStartOfDay(zone).toInstant().toEpochMilli()
                    }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.CalendarMonth, null); Spacer(Modifier.width(8.dp)); Text(dateLabel)
                }
                OutlinedButton(onClick = {
                    val parts = time.split(":")
                    val hour = parts.getOrNull(0)?.toIntOrNull() ?: 9
                    val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    TimePickerDialog(context, { _, h, m -> time = "%02d:%02d".format(h, m) }, hour, minute, false).show()
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Schedule, null); Spacer(Modifier.width(8.dp)); Text(if (time.isBlank()) "Set deadline time" else time)
                }
                Text("A reminder will be scheduled before the deadline.", color = Grey, fontSize = 10.sp)
            }
        },
        confirmButton = { Button(onClick = { onSave(title, description, priority, dueDate, time) }, enabled = title.isNotBlank()) { Text("Create task") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun GoalsScreen(vm: PlannerViewModel, db: PlannerDatabase) {
    val context = LocalContext.current
    val goals by vm.goals.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    var milestoneGoal by remember { mutableStateOf<GoalEntity?>(null) }
    var milestoneTitle by remember { mutableStateOf("") }

    PageContent {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${goals.count { it.status == "ACTIVE" }} active goals",
                color = Grey, modifier = Modifier.weight(1f))
            Button(onClick = { showDialog = true }) {
                Icon(Icons.Outlined.Add, null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("Goal")
            }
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
                            val milestoneTasks by db.taskDao()
                                .observeTasksForMilestone(milestone.id)
                                .collectAsState(initial = emptyList())

                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(milestone.isCompleted,
                                        { vm.toggleMilestone(milestone) })
                                    Text(milestone.title, Modifier.weight(1f),
                                        color = Ink, fontSize = 12.sp)
                                    IconButton(onClick = { vm.deleteMilestone(milestone) }) {
                                        Icon(Icons.Outlined.Close, "Delete milestone", tint = Grey)
                                    }
                                }

                                if (milestoneTasks.isNotEmpty()) {
                                    Column(
                                        Modifier.padding(start = 18.dp, bottom = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        milestoneTasks.forEach { task ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Checkbox(
                                                    checked = task.isCompleted,
                                                    onCheckedChange = {
                                                        vm.toggleTask(task, context)
                                                    }
                                                )
                                                Text(
                                                    task.title,
                                                    color = if (task.isCompleted) Grey else Ink,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                    }
                                }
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
            Button(onClick = { showDialog = true }) { Icon(Icons.Outlined.Add, null, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(4.dp)); Text("Habit") }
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
                        IconButton(onClick = { vm.archiveHabit(habit) }) {
                            Icon(Icons.Outlined.Archive, "Archive habit", tint = Grey)
                        }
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
                        Text("$points", color = White, fontSize = 38.sp,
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
                    SimpleCard(it.title, it.description, true)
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
                Text("$cost points", color = Violet, fontSize = 12.sp)
            }
            Button(onClick = onBuy, enabled = canAfford) { Text("Redeem") }
        }
    }
}

@Composable
private fun ProfileScreen(vm: PlannerViewModel, onSettings: () -> Unit, onHistory: () -> Unit) {
    val tasks by vm.tasks.collectAsState(); val goals by vm.goals.collectAsState()
    val habits by vm.habits.collectAsState(); val points by vm.points.collectAsState()
    PageContent {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(13.dp)) {
            item {
                Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(58.dp).background(ElevatedSurface, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Person, null, tint = Mint, modifier = Modifier.size(32.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Your Taskly space", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("Level ${(points.coerceAtLeast(0) / 100) + 1} · Keep building momentum", color = Mint, fontSize = 11.sp)
                        }
                    }
                }
            }
            item { Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                MiniStat("$points", "Points", Modifier.weight(1f))
                MiniStat("${tasks.count { it.isCompleted }}", "Completed", Modifier.weight(1f))
                MiniStat("${goals.count { it.status == "COMPLETED" }}", "Goals", Modifier.weight(1f))
            } }
            item { ProfileAction(Icons.Outlined.History, "Task history", "Review completed tasks and earned points", onHistory) }
            item { ProfileAction(Icons.Outlined.Settings, "Settings", "Preferences and app controls", onSettings) }
        }
    }
}

@Composable
private fun ProfileAction(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = CardSurface), modifier = Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Mint, modifier = Modifier.size(24.dp)); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) { Text(title, color = Ink, fontWeight = FontWeight.SemiBold); Text(subtitle, color = Grey, fontSize = 11.sp) }
            Icon(Icons.Outlined.ChevronRight, null, tint = Grey)
        }
    }
}

@Composable
private fun HistoryScreen(vm: PlannerViewModel) {
    val tasks by vm.tasks.collectAsState()
    val completed = tasks.filter { it.isCompleted }.sortedByDescending { it.completedAt ?: 0L }
    PageContent {
        Text("${completed.size} completed tasks", color = Grey, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        if (completed.isEmpty()) EmptyState("Your history starts here", "Completed tasks will be saved here automatically.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(completed, key = { it.id }) { task ->
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.TaskAlt, null, tint = Mint, modifier = Modifier.size(23.dp)); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(task.title, color = Ink, fontWeight = FontWeight.SemiBold)
                            Text("Completed ${task.completedAt?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm")) } ?: ""}", color = Grey, fontSize = 10.sp)
                        }
                        Text("+10 pts", color = Mint, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(onPrivacy: () -> Unit, onBack: () -> Unit) {
    PageContent {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Mint) }
                    Column(Modifier.weight(1f)) {
                        Text("Settings", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Personalise how Taskly works.", color = Grey, fontSize = 12.sp)
                    }
                }
            }
            item { TasklyAccountSection() }
            item {
                ProfileAction(Icons.Outlined.PrivacyTip, "Privacy", "How your information is handled", onPrivacy)
            }
            item {
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.NotificationsActive, null, tint = Mint, modifier = Modifier.size(23.dp))
                        Spacer(Modifier.width(13.dp))
                        Column {
                            Text("Deadline reminders", color = Ink, fontWeight = FontWeight.SemiBold)
                            Text("Taskly schedules a notification 15 minutes before each task deadline. You can control notification access in Android settings.", color = Grey, fontSize = 11.sp)
                        }
                    }
                }
            }
            item { Text("Taskly · Your day. Your way. · Version 2.1.0", color = Grey, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun PrivacyScreen(onBack: () -> Unit) {
    PageContent {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = Mint) }
            Text("Privacy", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = CardSurface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Offline-first by default", color = Ink, fontWeight = FontWeight.Bold)
                Text("Tasks, goals, habits and rewards are stored in the local app database. Core planner features continue working without an account or internet connection.", color = Grey, fontSize = 13.sp)
                Divider(color = OceanBorder)
                Text("Optional cloud sync", color = Ink, fontWeight = FontWeight.Bold)
                Text("When you sign in, tasks and goals can sync to your Taskly account over HTTPS. You can sign out at any time; local data remains on this device. Habit logs and reward history remain local in this release.", color = Grey, fontSize = 13.sp)
                Divider(color = OceanBorder)
                Text("Notifications", color = Ink, fontWeight = FontWeight.Bold)
                Text("Task reminders use Android notifications. You can manage notification permission in your device settings.", color = Grey, fontSize = 13.sp)
                Divider(color = OceanBorder)
                Text("Your control", color = Ink, fontWeight = FontWeight.Bold)
                Text("You can delete individual tasks, goals and habits from within the app. Uninstalling Taskly removes its locally stored app data.", color = Grey, fontSize = 13.sp)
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
            Icon(Icons.Outlined.AutoAwesome, null, tint = Violet, modifier = Modifier.size(27.dp))
            Spacer(Modifier.height(7.dp))
            Text(title, color = Ink, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Grey, fontSize = 12.sp)
        }
    }
}
