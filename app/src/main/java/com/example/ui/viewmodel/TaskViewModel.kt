package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.model.AttachmentItem
import com.example.data.model.AttachmentType
import com.example.data.model.Category
import com.example.data.model.ChecklistItem
import com.example.data.model.Note
import com.example.data.model.Priority
import com.example.data.model.Task
import com.example.data.repository.TaskRepository
import com.example.notifications.AlarmScheduler
import android.net.Uri
import com.example.data.backup.BackupManager
import com.example.data.backup.BackupResult
import com.example.data.backup.BackupSettings
import com.example.data.backup.RestoreResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar

enum class NavTab(val title: String) {
    TODAY("Today"),
    CALENDAR("Calendar"),
    NOTES("Notes"),
    SETTINGS("Settings")
}

sealed class BackupUiState {
    object Idle : BackupUiState()
    data class InProgress(val message: String) : BackupUiState()
    data class Success(val message: String) : BackupUiState()
    data class Error(val message: String) : BackupUiState()
    data class NeedsPassword(
        val sourceUri: Uri,
        val replaceExisting: Boolean,
        val wrongPassword: Boolean
    ) : BackupUiState()
}

sealed class UpdateUiState {
    object Idle : UpdateUiState()
    object Checking : UpdateUiState()
    object UpToDate : UpdateUiState()
    data class Available(val info: com.example.util.UpdateInfo) : UpdateUiState()
    data class Failed(val message: String) : UpdateUiState()
}

class TaskViewModel(
    private val repository: TaskRepository,
    private val appContext: Context? = null
) : ViewModel() {

    init {
        appContext?.let { context ->
            AlarmScheduler.rescheduleAllActiveAlarms(context)
        }
    }

    val allTasks: StateFlow<List<Task>> = repository.allTasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allNotes: StateFlow<List<Note>> = repository.allNotes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Active Navigation
    private val _currentTab = MutableStateFlow(NavTab.TODAY)
    val currentTab: StateFlow<NavTab> = _currentTab.asStateFlow()

    // Filters & Search
    private val _categoryFilter = MutableStateFlow<Category?>(null)
    val categoryFilter: StateFlow<Category?> = _categoryFilter.asStateFlow()

    private val _selectedCalendarDate = MutableStateFlow(getTodayStartMillis())
    val selectedCalendarDate: StateFlow<Long> = _selectedCalendarDate.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    // Sheet / Dialog states
    private val _isAddTaskSheetVisible = MutableStateFlow(false)
    val isAddTaskSheetVisible: StateFlow<Boolean> = _isAddTaskSheetVisible.asStateFlow()

    private val _isTaskDetailSheetVisible = MutableStateFlow(false)
    val isTaskDetailSheetVisible: StateFlow<Boolean> = _isTaskDetailSheetVisible.asStateFlow()

    private val _selectedTask = MutableStateFlow<Task?>(null)
    val selectedTask: StateFlow<Task?> = _selectedTask.asStateFlow()

    private val _editingTask = MutableStateFlow<Task?>(null)
    val editingTask: StateFlow<Task?> = _editingTask.asStateFlow()

    private val _isAddNoteDialogVisible = MutableStateFlow(false)
    val isAddNoteDialogVisible: StateFlow<Boolean> = _isAddNoteDialogVisible.asStateFlow()

    private val _editingNote = MutableStateFlow<Note?>(null)
    val editingNote: StateFlow<Note?> = _editingNote.asStateFlow()

    // Note Editor Screen State
    private val _isNoteEditorOpen = MutableStateFlow(false)
    val isNoteEditorOpen: StateFlow<Boolean> = _isNoteEditorOpen.asStateFlow()

    private val _editorNote = MutableStateFlow<Note?>(null)
    val editorNote: StateFlow<Note?> = _editorNote.asStateFlow()

    // New Note Heading Dialog State
    private val _isNewNoteHeadingDialogVisible = MutableStateFlow(false)
    val isNewNoteHeadingDialogVisible: StateFlow<Boolean> = _isNewNoteHeadingDialogVisible.asStateFlow()

    // SharedPreferences for settings persistence
    private val sharedPrefs = appContext?.getSharedPreferences("tasknest_prefs", Context.MODE_PRIVATE)

    // Selected Material 3 Color Theme Palette
    private val _selectedThemePalette = MutableStateFlow(
        sharedPrefs?.getString("theme_palette", null)?.let { saved ->
            try {
                com.example.ui.theme.AppThemePalette.valueOf(saved)
            } catch (e: Exception) {
                com.example.ui.theme.AppThemePalette.BLUE
            }
        } ?: com.example.ui.theme.AppThemePalette.BLUE
    )
    val selectedThemePalette: StateFlow<com.example.ui.theme.AppThemePalette> = _selectedThemePalette.asStateFlow()

    private val _isDarkMode = MutableStateFlow<Boolean?>(
        when (sharedPrefs?.getString("dark_mode", "SYSTEM")) {
            "DARK" -> true
            "LIGHT" -> false
            else -> null
        }
    )
    val isDarkMode: StateFlow<Boolean?> = _isDarkMode.asStateFlow()

    fun setAppThemePalette(palette: com.example.ui.theme.AppThemePalette) {
        _selectedThemePalette.value = palette
        sharedPrefs?.edit()?.putString("theme_palette", palette.name)?.apply()
    }

    fun setDarkMode(isDark: Boolean?) {
        _isDarkMode.value = isDark
        val modeStr = when (isDark) {
            true -> "DARK"
            false -> "LIGHT"
            null -> "SYSTEM"
        }
        sharedPrefs?.edit()?.putString("dark_mode", modeStr)?.apply()
    }

    // Local Backup & Restore State
    private val _backupUiState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val backupUiState: StateFlow<BackupUiState> = _backupUiState.asStateFlow()

    private val _lastBackupTime = MutableStateFlow(sharedPrefs?.getLong("last_backup_time", 0L) ?: 0L)
    val lastBackupTime: StateFlow<Long> = _lastBackupTime.asStateFlow()

    // App update check (manual, plus an optional once-a-day check)
    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private val _autoUpdateCheck = MutableStateFlow(sharedPrefs?.getBoolean("auto_update_check", false) ?: false)
    val autoUpdateCheck: StateFlow<Boolean> = _autoUpdateCheck.asStateFlow()

    fun setAutoUpdateCheck(enabled: Boolean) {
        _autoUpdateCheck.value = enabled
        sharedPrefs?.edit()?.putBoolean("auto_update_check", enabled)?.apply()
    }

    fun checkForUpdates() {
        if (_updateState.value is UpdateUiState.Checking) return
        _updateState.value = UpdateUiState.Checking
        viewModelScope.launch {
            _updateState.value = when (val r = com.example.util.UpdateChecker.check(com.example.BuildConfig.VERSION_NAME)) {
                is com.example.util.UpdateCheckResult.Available -> UpdateUiState.Available(r.info)
                is com.example.util.UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate
                is com.example.util.UpdateCheckResult.Failed -> UpdateUiState.Failed(r.message)
            }
            sharedPrefs?.edit()?.putLong("last_update_check", System.currentTimeMillis())?.apply()
        }
    }

    /** Runs the daily check when the user has opted in. */
    fun maybeAutoCheckForUpdates() {
        if (!_autoUpdateCheck.value) return
        val last = sharedPrefs?.getLong("last_update_check", 0L) ?: 0L
        if (System.currentTimeMillis() - last > 24L * 60 * 60 * 1000) checkForUpdates()
    }

    fun clearBackupUiState() {
        _backupUiState.value = BackupUiState.Idle
    }

    fun createBackup(destinationUri: Uri, context: Context, lockedPassword: String? = null) {
        viewModelScope.launch {
            _backupUiState.value = BackupUiState.InProgress("Creating local backup zip...")
            val currentSettings = BackupSettings(
                themePalette = _selectedThemePalette.value.name,
                isDarkMode = _isDarkMode.value
            )
            val result = BackupManager.createBackup(
                context = context,
                destinationUri = destinationUri,
                repository = repository,
                settings = currentSettings,
                lockedPassword = lockedPassword?.toCharArray()
            )
            when (result) {
                is BackupResult.Success -> {
                    val now = System.currentTimeMillis()
                    _lastBackupTime.value = now
                    sharedPrefs?.edit()?.putLong("last_backup_time", now)?.apply()
                    _backupUiState.value = BackupUiState.Success(
                        "Backup saved successfully!\nExported ${result.taskCount} tasks, ${result.noteCount} notes, and ${result.mediaCount} media files." +
                            if (result.lockedCount > 0) "\n${result.lockedCount} locked items are encrypted with your export password." else ""
                    )
                    _userMessage.value = "Backup created: ${result.fileName}"
                }
                is BackupResult.Error -> {
                    _backupUiState.value = BackupUiState.Error(result.message)
                }
            }
        }
    }

    fun restoreBackup(sourceUri: Uri, replaceExisting: Boolean, context: Context, lockedPassword: String? = null) {
        viewModelScope.launch {
            _backupUiState.value = BackupUiState.InProgress("Restoring database & extracting media...")
            val result = BackupManager.restoreBackup(
                context = context,
                sourceUri = sourceUri,
                repository = repository,
                replaceExisting = replaceExisting,
                lockedPassword = lockedPassword?.toCharArray()
            )
            when (result) {
                is RestoreResult.Success -> {
                    result.settings?.let { restoredSettings ->
                        try {
                            val pal = com.example.ui.theme.AppThemePalette.valueOf(restoredSettings.themePalette)
                            setAppThemePalette(pal)
                        } catch (e: Exception) {
                            // ignore
                        }
                        setDarkMode(restoredSettings.isDarkMode)
                    }
                    _backupUiState.value = BackupUiState.Success(
                        "Restored ${result.taskCount} tasks, ${result.noteCount} notes, ${result.mediaCount} media files, and app settings!"
                    )
                    _userMessage.value = "Restore completed successfully!"
                }
                is RestoreResult.Error -> {
                    _backupUiState.value = BackupUiState.Error(result.message)
                }
                is RestoreResult.NeedsPassword -> {
                    _backupUiState.value = BackupUiState.NeedsPassword(sourceUri, replaceExisting, wrongPassword = false)
                }
                is RestoreResult.WrongPassword -> {
                    _backupUiState.value = BackupUiState.NeedsPassword(sourceUri, replaceExisting, wrongPassword = true)
                }
            }
        }
    }

    fun openNewNoteHeadingDialog() {
        _isNewNoteHeadingDialogVisible.value = true
    }

    fun closeNewNoteHeadingDialog() {
        _isNewNoteHeadingDialogVisible.value = false
    }

    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    // Items the user has unlocked this session (cleared when the app leaves the foreground)
    private val _unlockedTaskIds = MutableStateFlow<Set<Long>>(emptySet())
    val unlockedTaskIds: StateFlow<Set<Long>> = _unlockedTaskIds.asStateFlow()
    private val _unlockedNoteIds = MutableStateFlow<Set<Long>>(emptySet())
    val unlockedNoteIds: StateFlow<Set<Long>> = _unlockedNoteIds.asStateFlow()

    fun markTaskUnlocked(id: Long) { _unlockedTaskIds.value = _unlockedTaskIds.value + id }
    fun markNoteUnlocked(id: Long) { _unlockedNoteIds.value = _unlockedNoteIds.value + id }
    fun relockAll() {
        _unlockedTaskIds.value = emptySet()
        _unlockedNoteIds.value = emptySet()
    }

    // Notes for the selected task
    val selectedTaskNotes: StateFlow<List<Note>> = _selectedTask
        .flatMapLatest { task ->
            if (task != null) repository.getNotesForTask(task.id) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // First note preview cache for all tasks: map taskId -> note preview text
    val taskNotePreviews: StateFlow<Map<Long, String>> = allNotes.map { notes ->
        notes.filter { it.taskId != null && !it.isLocked }
            .groupBy { it.taskId!! }
            .mapValues { entry -> entry.value.firstOrNull()?.content ?: "" }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // Filtered tasks for today (with category and search query support)
    val todayTasks: StateFlow<List<Task>> = combine(
        allTasks,
        _categoryFilter,
        _searchQuery,
        allNotes
    ) { tasks, category, query, notes ->
        val todayStart = getTodayStartMillis()
        val todayEnd = todayStart + (24 * 60 * 60 * 1000L) - 1
        val trimmed = query.trim()

        // Only build the note search index when actually searching.
        val notesByTaskId = if (trimmed.isEmpty()) emptyMap() else notes.filter { it.taskId != null && !it.isLocked }
            .groupBy { it.taskId!! }
            .mapValues { entry ->
                entry.value.joinToString(" ") { "${it.title} ${it.content}" }
            }

        tasks.filter { task ->
            val isCatMatch = category == null || task.category == category

            if (trimmed.isEmpty()) {
                val isDateMatch = task.dueDate in todayStart..todayEnd
                isCatMatch && isDateMatch
            } else {
                val matchesTitle = task.title.contains(trimmed, ignoreCase = true)
                val matchesDesc = task.description.contains(trimmed, ignoreCase = true)
                val matchesChecklist = task.checklistJson.contains(trimmed, ignoreCase = true)
                val matchesNote = notesByTaskId[task.id]?.contains(trimmed, ignoreCase = true) == true
                val matchesContent = matchesTitle || matchesDesc || matchesChecklist || matchesNote

                isCatMatch && matchesContent
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Filtered tasks for selected calendar date
    val calendarTasks: StateFlow<List<Task>> = combine(allTasks, _selectedCalendarDate) { tasks, selectedDate ->
        val dateStart = getDayStartMillis(selectedDate)
        val dateEnd = dateStart + (24 * 60 * 60 * 1000L) - 1
        tasks.filter { it.dueDate in dateStart..dateEnd }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Navigation and Sheet controls
    fun setTab(tab: NavTab) {
        _currentTab.value = tab
    }

    fun setCategoryFilter(category: Category?) {
        _categoryFilter.value = category
    }

    fun setSelectedCalendarDate(dateMillis: Long) {
        _selectedCalendarDate.value = getDayStartMillis(dateMillis)
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun openAddTaskSheet(taskToEdit: Task? = null, presetDate: Long? = null) {
        _editingTask.value = taskToEdit
        if (taskToEdit == null && presetDate != null) {
            _selectedCalendarDate.value = getDayStartMillis(presetDate)
        }
        _isAddTaskSheetVisible.value = true
    }

    fun closeAddTaskSheet() {
        _isAddTaskSheetVisible.value = false
        // A locked task re-locks as soon as you leave it (unless its detail sheet is still open)
        if (!_isTaskDetailSheetVisible.value) {
            _editingTask.value?.id?.let { _unlockedTaskIds.value = _unlockedTaskIds.value - it }
        }
        _editingTask.value = null
    }

    fun openTaskDetail(task: Task) {
        _selectedTask.value = task
        _isTaskDetailSheetVisible.value = true
    }

    fun closeTaskDetail() {
        _isTaskDetailSheetVisible.value = false
        _selectedTask.value?.id?.let { _unlockedTaskIds.value = _unlockedTaskIds.value - it }
        _selectedTask.value = null
    }

    fun openAddNoteDialog(noteToEdit: Note? = null) {
        _editingNote.value = noteToEdit
        _isAddNoteDialogVisible.value = true
    }

    fun closeAddNoteDialog() {
        _isAddNoteDialogVisible.value = false
        _editingNote.value = null
    }

    fun clearUserMessage() {
        _userMessage.value = null
    }

    // CRUD Operations for Task
    fun saveTask(
        title: String,
        description: String,
        dueDate: Long,
        dueTime: String,
        priority: Priority,
        category: Category,
        attachedNoteContent: String,
        checklistItems: List<ChecklistItem>,
        attachments: List<AttachmentItem> = emptyList(),
        reminderEnabled: Boolean = true,
        reminderMinutesBefore: Int = 0,
        isLocked: Boolean = false,
        context: Context
    ) {
        if (title.isBlank()) return

        viewModelScope.launch {
            val checklistEncoded = ChecklistItem.encodeList(checklistItems)
            val attachmentsEncoded = AttachmentItem.encodeList(attachments)
            val editing = _editingTask.value

            if (editing != null) {
                val updated = editing.copy(
                    title = title.trim(),
                    description = description.trim(),
                    dueDate = getDayStartMillis(dueDate),
                    dueTime = dueTime,
                    priority = priority,
                    category = category,
                    checklistJson = checklistEncoded,
                    attachmentsJson = attachmentsEncoded,
                    reminderEnabled = reminderEnabled,
                    reminderMinutesBefore = reminderMinutesBefore,
                    isLocked = isLocked
                )
                repository.updateTask(updated)
                if (isLocked) markTaskUnlocked(updated.id)
                if (attachedNoteContent.isNotBlank()) {
                    repository.insertNote(
                        Note(
                            taskId = updated.id,
                            title = "Note on ${updated.title}",
                            content = attachedNoteContent.trim()
                        )
                    )
                }
                if (updated.reminderEnabled) {
                    AlarmScheduler.scheduleTaskAlarms(context, updated)
                } else {
                    AlarmScheduler.cancelTaskAlarms(context, updated.id)
                }
                _selectedTask.value = updated
                _userMessage.value = if (updated.reminderEnabled) "Task & reminder updated" else "Task updated"
            } else {
                val newTask = Task(
                    title = title.trim(),
                    description = description.trim(),
                    dueDate = getDayStartMillis(dueDate),
                    dueTime = dueTime,
                    priority = priority,
                    category = category,
                    checklistJson = checklistEncoded,
                    attachmentsJson = attachmentsEncoded,
                    reminderEnabled = reminderEnabled,
                    reminderMinutesBefore = reminderMinutesBefore,
                    isLocked = isLocked
                )
                val taskId = repository.insertTask(newTask)
                val createdTask = newTask.copy(id = taskId)
                if (attachedNoteContent.isNotBlank()) {
                    repository.insertNote(
                        Note(
                            taskId = taskId,
                            title = "Note on ${createdTask.title}",
                            content = attachedNoteContent.trim()
                        )
                    )
                }
                if (createdTask.reminderEnabled) {
                    AlarmScheduler.scheduleTaskAlarms(context, createdTask)
                }
                _userMessage.value = if (createdTask.reminderEnabled) "Task scheduled with reminder alarm" else "Task saved"
            }
            closeAddTaskSheet()
        }
    }

    fun setTaskReminder(task: Task, enabled: Boolean, minutesBefore: Int, context: Context) {
        viewModelScope.launch {
            val updated = task.copy(
                reminderEnabled = enabled,
                reminderMinutesBefore = minutesBefore
            )
            repository.updateTask(updated)
            if (_selectedTask.value?.id == task.id) {
                _selectedTask.value = updated
            }
            if (enabled && !updated.isCompleted) {
                AlarmScheduler.scheduleTaskAlarms(context, updated)
                _userMessage.value = "Reminder set: ${updated.getReminderLabel()}"
            } else {
                AlarmScheduler.cancelTaskAlarms(context, task.id)
                _userMessage.value = "Reminder turned off"
            }
        }
    }

    fun testTaskReminder(task: Task, context: Context) {
        AlarmScheduler.scheduleTestAlarm(context, task.id, task.title, delaySeconds = 5)
        _userMessage.value = "Alarm test scheduled! Notification will fire in 5 seconds."
    }

    fun loadAndOpenTaskById(taskId: Long) {
        viewModelScope.launch {
            val task = repository.getTaskByIdSync(taskId)
            if (task != null) {
                _selectedTask.value = task
                _isTaskDetailSheetVisible.value = true
            }
        }
    }

    fun toggleTaskCompletion(task: Task, context: Context) {
        viewModelScope.launch {
            val newStatus = !task.isCompleted
            val updated = task.copy(isCompleted = newStatus)
            repository.updateTask(updated)
            if (_selectedTask.value?.id == task.id) {
                _selectedTask.value = updated
            }
            if (newStatus) {
                AlarmScheduler.cancelTaskAlarms(context, task.id)
                _userMessage.value = "Completed: ${task.title}"
            } else {
                AlarmScheduler.scheduleTaskAlarms(context, updated)
                _userMessage.value = "Task marked active"
            }
        }
    }

    fun deleteTask(task: Task, context: Context) {
        viewModelScope.launch {
            AlarmScheduler.cancelTaskAlarms(context, task.id)
            repository.deleteTaskById(task.id)
            if (_selectedTask.value?.id == task.id) {
                closeTaskDetail()
            }
            _userMessage.value = "Task deleted"
        }
    }

    // Checklist Operations
    fun toggleChecklistItem(task: Task, itemId: String) {
        viewModelScope.launch {
            val currentItems = ChecklistItem.decodeList(task.checklistJson)
            val updatedItems = currentItems.map {
                if (it.id == itemId) it.copy(isDone = !it.isDone) else it
            }
            val updatedTask = task.copy(checklistJson = ChecklistItem.encodeList(updatedItems))
            repository.updateTask(updatedTask)
            _selectedTask.value = updatedTask
        }
    }

    fun addChecklistItem(task: Task, text: String) {
        if (text.isBlank()) return
        viewModelScope.launch {
            val currentItems = ChecklistItem.decodeList(task.checklistJson)
            val updatedItems = currentItems + ChecklistItem(text = text.trim())
            val updatedTask = task.copy(checklistJson = ChecklistItem.encodeList(updatedItems))
            repository.updateTask(updatedTask)
            _selectedTask.value = updatedTask
        }
    }

    fun removeChecklistItem(task: Task, itemId: String) {
        viewModelScope.launch {
            val currentItems = ChecklistItem.decodeList(task.checklistJson)
            val updatedItems = currentItems.filterNot { it.id == itemId }
            val updatedTask = task.copy(checklistJson = ChecklistItem.encodeList(updatedItems))
            repository.updateTask(updatedTask)
            _selectedTask.value = updatedTask
        }
    }

    // Note Operations
    fun saveNote(title: String, content: String, colorIndex: Int, taskId: Long? = null) {
        if (content.isBlank() && title.isBlank()) return
        viewModelScope.launch {
            val editing = _editingNote.value
            if (editing != null) {
                repository.updateNote(
                    editing.copy(
                        title = title.trim(),
                        content = content.trim(),
                        colorIndex = colorIndex,
                        taskId = taskId ?: editing.taskId
                    )
                )
                _userMessage.value = "Note updated"
            } else {
                repository.insertNote(
                    Note(
                        title = title.trim(),
                        content = content.trim(),
                        colorIndex = colorIndex,
                        taskId = taskId
                    )
                )
                _userMessage.value = "Note created"
            }
            closeAddNoteDialog()
        }
    }

    fun setNoteLocked(note: Note, locked: Boolean) {
        viewModelScope.launch {
            repository.updateNote(note.copy(isLocked = locked))
            if (!locked) markNoteUnlocked(note.id)
            _userMessage.value = if (locked) "Note locked" else "Lock removed"
        }
    }

    fun setTaskLocked(task: Task, locked: Boolean) {
        viewModelScope.launch {
            val updated = task.copy(isLocked = locked)
            repository.updateTask(updated)
            if (!locked) markTaskUnlocked(task.id)
            appContext?.let { AlarmScheduler.scheduleTaskAlarms(it, updated) }
            _userMessage.value = if (locked) "Task locked" else "Lock removed"
        }
    }

    fun deleteNote(note: Note) {
        viewModelScope.launch {
            repository.deleteNote(note)
            _userMessage.value = "Note deleted"
        }
    }

    fun createNoteAndOpenEditor(heading: String, colorIndex: Int = 0) {
        viewModelScope.launch {
            val cleanTitle = if (heading.isNotBlank()) heading.trim() else "Untitled Note"
            val newNote = Note(
                title = cleanTitle,
                content = "",
                colorIndex = colorIndex,
                checklistJson = "[]",
                attachmentsJson = "[]"
            )
            val newId = repository.insertNote(newNote)
            _editorNote.value = newNote.copy(id = newId)
            _isNoteEditorOpen.value = true
            _isNewNoteHeadingDialogVisible.value = false
            _isAddNoteDialogVisible.value = false
        }
    }

    fun openNoteEditor(note: Note? = null) {
        if (note != null) {
            _editorNote.value = note
            _isNoteEditorOpen.value = true
        } else {
            _isNewNoteHeadingDialogVisible.value = true
        }
    }

    fun closeNoteEditor() {
        _isNoteEditorOpen.value = false
        // A locked note re-locks as soon as you leave it
        _editorNote.value?.id?.let { _unlockedNoteIds.value = _unlockedNoteIds.value - it }
    }

    fun saveEditorNote(note: Note) {
        _editorNote.value = note
        viewModelScope.launch {
            if (note.id != 0L) {
                repository.updateNote(note)
            } else {
                val newId = repository.insertNote(note)
                _editorNote.value = note.copy(id = newId)
            }
        }
    }

    fun addNoteToSelectedTask(content: String) {
        val currentTask = _selectedTask.value ?: return
        if (content.isBlank()) return
        viewModelScope.launch {
            repository.insertNote(
                Note(
                    taskId = currentTask.id,
                    title = "Note for ${currentTask.title}",
                    content = content.trim()
                )
            )
        }
    }

    companion object {
        fun getTodayStartMillis(): Long {
            return getDayStartMillis(System.currentTimeMillis())
        }

        fun getDayStartMillis(timestamp: Long): Long {
            val cal = Calendar.getInstance().apply {
                timeInMillis = timestamp
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return cal.timeInMillis
        }

        fun provideFactory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val db = AppDatabase.getInstance(context)
                    val repository = TaskRepository(db.taskDao(), db.noteDao())
                    return TaskViewModel(repository, context.applicationContext) as T
                }
            }
    }
}
