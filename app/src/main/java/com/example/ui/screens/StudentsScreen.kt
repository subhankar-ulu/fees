package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.domain.BillingCalculator
import com.example.i18n.LocalAppStrings
import com.example.model.Student
import com.example.model.TeacherProfile
import com.example.model.UiState
import com.example.ui.components.ActiveStatusBadge
import com.example.ui.components.AdaptiveActionRow
import com.example.ui.components.AvatarThumbnail
import com.example.ui.components.CalendarDatePickerField
import com.example.ui.components.CompactSearchField
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.LoadingStateBox
import com.example.ui.theme.ContentStateBucket
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.StatusDueBg
import com.example.ui.theme.StatusDueText
import com.example.ui.theme.contentStateBucketFor
import com.example.ui.theme.rememberAnimatorDurationScale
import com.example.util.FileExportHelper
import com.example.util.ImageUtils

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StudentsScreen(
    teacherProfile: TeacherProfile?,
    studentsState: UiState<List<Student>>,
    currentLocalMonth: String,
    currentLocalDate: String,
    onRetryLoad: () -> Unit,
    onAddStudent: (
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        monthlyFee: Long,
        admissionDate: String,
        active: Boolean,
        photoBase64: String,
        onResult: (Result<String>) -> Unit
    ) -> Unit,
    onUpdateStudent: (
        student: Student,
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        newMonthlyFee: Long,
        feeEffectiveMonth: String,
        admissionDate: String,
        newActive: Boolean,
        statusEffectiveMonth: String,
        photoBase64: String,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit,
    onToggleStudentActive: (
        student: Student,
        newActive: Boolean,
        effectiveMonth: String,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit,
    onDeleteStudentPermanently: (
        studentId: String,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val currency = teacherProfile?.currencySymbol?.ifBlank { "₹" } ?: "₹"
    val defaultMonthlyFee = teacherProfile?.defaultMonthlyFee ?: 0L

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedClassFilter by rememberSaveable { mutableStateOf("") }
    var selectedBatchFilter by rememberSaveable { mutableStateOf("") }
    var showInactiveStudents by rememberSaveable { mutableStateOf(true) }

    var showStudentFormSheet by rememberSaveable { mutableStateOf(false) }
    var editingStudentId by rememberSaveable { mutableStateOf<String?>(null) }
    var studentToDeletePermanently by remember { mutableStateOf<Student?>(null) }
    var statusToggleDialogStudent by remember { mutableStateOf<Student?>(null) }
    var statusToggleEffectiveMonth by rememberSaveable { mutableStateOf(currentLocalMonth) }

    BackHandler(enabled = showStudentFormSheet) {
        showStudentFormSheet = false
        editingStudentId = null
    }

    val animatorScale = rememberAnimatorDurationScale()
    val listState = rememberLazyListState()
    val stateBucket = contentStateBucketFor(studentsState)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    editingStudentId = null
                    showStudentFormSheet = true
                },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(strings.addStudentButton, fontWeight = FontWeight.Bold) },
                modifier = Modifier.testTag("add_student_fab")
            )
        },
        modifier = modifier
    ) { innerPadding ->
        AnimatedContent(
            targetState = stateBucket,
            transitionSpec = {
                MotionTokens.tabFadeEnter(animatorScale) togetherWith
                    MotionTokens.tabFadeExit(animatorScale)
            },
            modifier = Modifier.padding(innerPadding),
            label = "students_state_transition"
        ) { bucket ->
            when (bucket) {
                ContentStateBucket.LOADING -> {
                    LoadingStateBox(
                        label = "Loading student directory..."
                    )
                }
                ContentStateBucket.ERROR -> {
                    ErrorStateCard(
                        message = (studentsState as? UiState.Error)?.message ?: "Failed to load students",
                        onRetry = onRetryLoad
                    )
                }
                else -> {
                    val allStudents = (studentsState as? UiState.Success)?.data.orEmpty()
                    val editingStudent = remember(allStudents, editingStudentId) {
                        allStudents.firstOrNull { it.id == editingStudentId }
                    }

                val distinctClasses = remember(allStudents) {
                    allStudents.map { it.className.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
                }
                val distinctBatches = remember(allStudents) {
                    allStudents.map { it.batch.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
                }

                val filteredStudents = remember(
                    allStudents,
                    searchQuery,
                    selectedClassFilter,
                    selectedBatchFilter,
                    showInactiveStudents,
                    currentLocalMonth
                ) {
                    val q = searchQuery.trim().lowercase()
                    allStudents.filter { student ->
                        val isActiveThisMonth = BillingCalculator.isStudentActiveInMonth(student, currentLocalMonth)
                        val matchesQuery = q.isEmpty() ||
                            student.name.lowercase().contains(q) ||
                            student.rollNumber.lowercase().contains(q) ||
                            student.guardianPhone.lowercase().contains(q)
                        val matchesClass = selectedClassFilter.isEmpty() ||
                            student.className.equals(selectedClassFilter, ignoreCase = true)
                        val matchesBatch = selectedBatchFilter.isEmpty() ||
                            student.batch.equals(selectedBatchFilter, ignoreCase = true)
                        val matchesStatus = showInactiveStudents || isActiveThisMonth
                        matchesQuery && matchesClass && matchesBatch && matchesStatus
                    }.sortedWith(
                        compareByDescending<Student> { BillingCalculator.isStudentActiveInMonth(it, currentLocalMonth) }
                            .thenBy { it.rollNumber.padStart(12, '0') }
                            .thenBy { it.name.lowercase() }
                    )
                }

                Column(
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Directory Top Search & Filter Bar
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            CompactSearchField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = strings.searchStudentsHint,
                                accessibilityDescription = strings.searchNameOrRollHint,
                                testTag = "student_search_input"
                            )

                            if (allStudents.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (distinctClasses.isNotEmpty()) {
                                        FilterChip(
                                            selected = selectedClassFilter.isEmpty(),
                                            onClick = { selectedClassFilter = "" },
                                            label = { Text(strings.filterAllClasses) }
                                        )
                                        distinctClasses.forEach { cls ->
                                            FilterChip(
                                                selected = selectedClassFilter.equals(cls, ignoreCase = true),
                                                onClick = {
                                                    selectedClassFilter = if (selectedClassFilter == cls) "" else cls
                                                },
                                                label = { Text("Class $cls") }
                                            )
                                        }
                                    }

                                    if (distinctBatches.isNotEmpty()) {
                                        FilterChip(
                                            selected = selectedBatchFilter.isEmpty(),
                                            onClick = { selectedBatchFilter = "" },
                                            label = { Text(strings.filterAllBatches) }
                                        )
                                        distinctBatches.forEach { b ->
                                            FilterChip(
                                                selected = selectedBatchFilter.equals(b, ignoreCase = true),
                                                onClick = {
                                                    selectedBatchFilter = if (selectedBatchFilter == b) "" else b
                                                },
                                                label = { Text(b) }
                                            )
                                        }
                                    }

                                    FilterChip(
                                        selected = showInactiveStudents,
                                        onClick = { showInactiveStudents = !showInactiveStudents },
                                        label = { Text(if (showInactiveStudents) "Showing Inactive" else "Active Only") },
                                        modifier = Modifier.testTag("students_active_filter_chip")
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    val emptyOrListBucket = if (allStudents.isEmpty()) "empty" else "list"
                    AnimatedContent(
                        targetState = emptyOrListBucket,
                        transitionSpec = {
                            MotionTokens.tabFadeEnter(animatorScale) togetherWith
                                MotionTokens.tabFadeExit(animatorScale)
                        },
                        label = "students_empty_list_transition"
                    ) { listMode ->
                        if (listMode == "empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                EmptyStateCard(
                                    icon = Icons.Default.Groups,
                                    title = strings.emptyStudentsTitle,
                                    subtitle = strings.emptyStudentsSubtitle
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 96.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("students_directory_list")
                            ) {
                                items(filteredStudents, key = { it.id }) { student ->
                                    StudentDirectoryCard(
                                        student = student,
                                        currentLocalMonth = currentLocalMonth,
                                        currencySymbol = currency,
                                        onEditClick = {
                                            editingStudentId = student.id
                                            showStudentFormSheet = true
                                        },
                                        onToggleStatusClick = {
                                            statusToggleEffectiveMonth = currentLocalMonth
                                            statusToggleDialogStudent = student
                                        },
                                        onDeletePermanentClick = {
                                            studentToDeletePermanently = student
                                        },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_TAB_FADE_MS, animatorScale),
                                            placementSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_STANDARD_MS, animatorScale),
                                            fadeOutSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale)
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                // Add / Edit Student Bottom Sheet (Manual Enrollment Only)
                if (showStudentFormSheet) {
                    ModalBottomSheet(
                        onDismissRequest = {
                            showStudentFormSheet = false
                            editingStudentId = null
                        }
                    ) {
                        StudentManualFormSheetContent(
                            existingStudent = editingStudent,
                            defaultMonthlyFee = defaultMonthlyFee,
                            currencySymbol = currency,
                            currentLocalMonth = currentLocalMonth,
                            currentLocalDate = currentLocalDate,
                            onDismiss = {
                                showStudentFormSheet = false
                                editingStudentId = null
                            },
                            onSaveNew = { name, roll, cls, batch, phone, fee, admDate, active, photo, cb ->
                                onAddStudent(name, roll, cls, batch, phone, fee, admDate, active, photo, cb)
                            },
                            onSaveUpdate = { stu, name, roll, cls, batch, phone, fee, feeEffMonth, admDate, active, statusEffMonth, photo, cb ->
                                onUpdateStudent(
                                    stu, name, roll, cls, batch, phone, fee,
                                    feeEffMonth, admDate, active, statusEffMonth, photo, cb
                                )
                            }
                        )
                    }
                }

                // Deactivate / Reactivate with Effective Month Dialog
                statusToggleDialogStudent?.let { targetStudent ->
                    val isCurrentlyActive = BillingCalculator.isStudentActiveInMonth(targetStudent, currentLocalMonth)
                    val targetNewActive = !isCurrentlyActive
                    var dialogError by remember { mutableStateOf<String?>(null) }

                    AlertDialog(
                        onDismissRequest = { statusToggleDialogStudent = null },
                        title = {
                            Text(
                                text = if (targetNewActive) strings.reactivateStudentButton else strings.deactivateStudentButton,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "${targetStudent.name} (Roll #${targetStudent.rollNumber})",
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (targetNewActive) {
                                        "Specify the billing month (YYYY-MM) from which this student is active again. Earlier months preserve their past status."
                                    } else {
                                        "Specify the billing month (YYYY-MM) from which this student is inactive. No fee will be charged for inactive months, while earlier payments and history remain intact."
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )
                                OutlinedTextField(
                                    value = statusToggleEffectiveMonth,
                                    onValueChange = { statusToggleEffectiveMonth = it },
                                    label = { Text(strings.effectiveMonthLabel) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("status_effective_month_input")
                                )
                                if (!dialogError.isNullOrBlank()) {
                                    Text(
                                        text = dialogError!!,
                                        color = StatusDueText,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    if (!BillingCalculator.isValidMonth(statusToggleEffectiveMonth)) {
                                        dialogError = "Enter a valid billing month in YYYY-MM format."
                                        return@Button
                                    }
                                    onToggleStudentActive(targetStudent, targetNewActive, statusToggleEffectiveMonth.trim()) { res ->
                                        res.fold(
                                            onSuccess = { statusToggleDialogStudent = null },
                                            onFailure = { err -> dialogError = err.localizedMessage ?: "Failed to update status" }
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("confirm_status_toggle_button")
                            ) {
                                Text(strings.confirmActionButton)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { statusToggleDialogStudent = null }) {
                                Text(strings.cancelButton)
                            }
                        }
                    )
                }

                // Permanent Removal Confirmation Dialog
                studentToDeletePermanently?.let { targetStudent ->
                    AlertDialog(
                        onDismissRequest = { studentToDeletePermanently = null },
                        title = {
                            Text(strings.deleteStudentConfirmTitle, fontWeight = FontWeight.Bold)
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "${targetStudent.name} (Roll #${targetStudent.rollNumber})",
                                    fontWeight = FontWeight.Bold
                                )
                                Text(strings.deleteStudentConfirmMessage)
                            }
                        },
                        confirmButton = {
                            Button(
                                colors = ButtonDefaults.buttonColors(containerColor = StatusDueText),
                                onClick = {
                                    onDeleteStudentPermanently(targetStudent.id) {
                                        studentToDeletePermanently = null
                                    }
                                },
                                modifier = Modifier.testTag("confirm_permanent_delete_student_button")
                            ) {
                                Text(strings.deleteStudentPermanentButton)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { studentToDeletePermanently = null }) {
                                Text(strings.cancelButton)
                            }
                        }
                    )
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudentDirectoryCard(
    student: Student,
    currentLocalMonth: String,
    currencySymbol: String,
    onEditClick: () -> Unit,
    onToggleStatusClick: () -> Unit,
    onDeletePermanentClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val isActiveThisMonth = BillingCalculator.isStudentActiveInMonth(student, currentLocalMonth)
    val nextScheduled = BillingCalculator.nextScheduledStatusChange(student, currentLocalMonth)
    val evalThisMonth = BillingCalculator.evaluateStudentForMonth(student, currentLocalMonth)
    val displayedMonthlyFee = if (isActiveThisMonth) evalThisMonth.expectedFee else student.monthlyFee

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onEditClick() }
            .testTag("student_card_${student.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                AvatarThumbnail(
                    base64Photo = student.photoBase64,
                    fallbackText = student.name,
                    size = 50.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "#${student.rollNumber}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        ActiveStatusBadge(active = isActiveThisMonth)
                    }
                    Text(
                        text = student.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${student.className} • ${student.batch} • Phone: ${student.guardianPhone}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Admission: ${student.admissionDate}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (nextScheduled != null) {
                        val prefix = if (nextScheduled.second) {
                            strings.scheduledActivePrefix
                        } else {
                            strings.scheduledInactivePrefix
                        }
                        Text(
                            text = "$prefix ${nextScheduled.first}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "$currencySymbol$displayedMonthlyFee",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "/ month",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    TextButton(
                        onClick = onEditClick,
                        modifier = Modifier.testTag("edit_student_btn_${student.id}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Edit")
                    }
                    TextButton(
                        onClick = onToggleStatusClick,
                        modifier = Modifier.testTag("toggle_student_status_btn_${student.id}")
                    ) {
                        Text(
                            if (isActiveThisMonth) strings.deactivateStudentButton else strings.reactivateStudentButton
                        )
                    }
                }
                IconButton(
                    onClick = onDeletePermanentClick,
                    modifier = Modifier.testTag("delete_student_btn_${student.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteForever,
                        contentDescription = strings.deleteStudentPermanentButton,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudentManualFormSheetContent(
    existingStudent: Student?,
    defaultMonthlyFee: Long,
    currencySymbol: String,
    currentLocalMonth: String,
    currentLocalDate: String,
    onDismiss: () -> Unit,
    onSaveNew: (
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        monthlyFee: Long,
        admissionDate: String,
        active: Boolean,
        photoBase64: String,
        onResult: (Result<String>) -> Unit
    ) -> Unit,
    onSaveUpdate: (
        student: Student,
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        newMonthlyFee: Long,
        feeEffectiveMonth: String,
        admissionDate: String,
        newActive: Boolean,
        statusEffectiveMonth: String,
        photoBase64: String,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val initialActiveInCurrentMonth = existingStudent?.let {
        BillingCalculator.isStudentActiveInMonth(it, currentLocalMonth)
    } ?: true

    var name by rememberSaveable(existingStudent?.id) {
        mutableStateOf(existingStudent?.name ?: "")
    }
    var rollNumber by rememberSaveable(existingStudent?.id) {
        mutableStateOf(existingStudent?.rollNumber ?: "")
    }
    var className by rememberSaveable(existingStudent?.id) {
        mutableStateOf(existingStudent?.className ?: "")
    }
    var batch by rememberSaveable(existingStudent?.id) {
        mutableStateOf(existingStudent?.batch ?: "")
    }
    var guardianPhone by rememberSaveable(existingStudent?.id) {
        mutableStateOf(existingStudent?.guardianPhone ?: "")
    }
    var monthlyFeeText by rememberSaveable(existingStudent?.id) {
        mutableStateOf((existingStudent?.monthlyFee ?: defaultMonthlyFee).toString())
    }
    var admissionDate by rememberSaveable(existingStudent?.id) {
        mutableStateOf(existingStudent?.admissionDate ?: currentLocalDate)
    }
    var active by rememberSaveable(existingStudent?.id) {
        mutableStateOf(initialActiveInCurrentMonth)
    }
    var feeEffectiveMonth by rememberSaveable(existingStudent?.id) {
        mutableStateOf(currentLocalMonth)
    }
    var statusEffectiveMonth by rememberSaveable(existingStudent?.id) {
        mutableStateOf(currentLocalMonth)
    }
    var photoBase64 by rememberSaveable(existingStudent?.id) {
        mutableStateOf(existingStudent?.photoBase64 ?: "")
    }

    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var formError by rememberSaveable { mutableStateOf<String?>(null) }
    var isSaving by rememberSaveable { mutableStateOf(false) }

    // Zero-permission Android Photo Picker
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            ImageUtils.processAndCompressImage(context, uri, cropSquare = true).fold(
                onSuccess = { compressed ->
                    photoBase64 = compressed
                    formError = null
                },
                onFailure = { err ->
                    formError = err.localizedMessage ?: "Failed to process selected image."
                }
            )
        }
    }

    // Camera capture launcher
    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            ImageUtils.processAndCompressImage(context, uri, cropSquare = true).fold(
                onSuccess = { compressed ->
                    photoBase64 = compressed
                    formError = null
                },
                onFailure = { err ->
                    formError = err.localizedMessage ?: "Failed to process captured photo."
                }
            )
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted: Boolean ->
        if (granted) {
            try {
                val file = FileExportHelper.getCameraCaptureFile(context)
                val uri = FileExportHelper.getUriForFile(context, file)
                pendingCameraUri = uri
                takePictureLauncher.launch(uri)
            } catch (e: Exception) {
                formError = e.localizedMessage ?: "Unable to launch camera."
            }
        } else {
            formError = "Camera permission denied. You can still choose a photo from Gallery or continue without a photo."
        }
    }

    val animatorScale = rememberAnimatorDurationScale()
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .padding(bottom = 28.dp)
            .animateContentSize(MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale))
    ) {
        Text(
            text = if (existingStudent == null) strings.addStudentButton else strings.editStudentTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        AnimatedVisibility(
            visible = !formError.isNullOrBlank(),
            enter = MotionTokens.inlineExpandEnter(animatorScale),
            exit = MotionTokens.inlineShrinkExit(animatorScale)
        ) {
            Surface(
                color = StatusDueBg,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = formError.orEmpty(),
                    color = StatusDueText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Photo Picker / Camera / Remove Row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            AvatarThumbnail(
                base64Photo = photoBase64,
                fallbackText = name.ifBlank { "S" },
                size = 64.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) {
                                try {
                                    val file = FileExportHelper.getCameraCaptureFile(context)
                                    val uri = FileExportHelper.getUriForFile(context, file)
                                    pendingCameraUri = uri
                                    takePictureLauncher.launch(uri)
                                } catch (e: Exception) {
                                    formError = e.localizedMessage ?: "Unable to open camera."
                                }
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("student_camera_button")
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.capturePhotoButton)
                    }

                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("student_gallery_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.chooseGalleryButton)
                    }
                }
                if (photoBase64.isNotBlank()) {
                    TextButton(
                        onClick = { photoBase64 = "" },
                        modifier = Modifier.testTag("student_remove_photo_button")
                    ) {
                        Text(strings.removePhotoButton, color = StatusDueText)
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(strings.studentNameLabel) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("student_name_input")
        )

        OutlinedTextField(
            value = rollNumber,
            onValueChange = { rollNumber = it },
            label = { Text(strings.rollNumberLabel) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("student_roll_input")
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = className,
                onValueChange = { className = it },
                label = { Text(strings.classLabel) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("student_class_input")
            )
            OutlinedTextField(
                value = batch,
                onValueChange = { batch = it },
                label = { Text(strings.batchLabel) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("student_batch_input")
            )
        }

        OutlinedTextField(
            value = guardianPhone,
            onValueChange = { guardianPhone = it },
            label = { Text(strings.guardianPhoneLabel) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("student_phone_input")
        )

        OutlinedTextField(
            value = monthlyFeeText,
            onValueChange = { monthlyFeeText = it },
            label = { Text("${strings.monthlyFeeLabel} ($currencySymbol)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("student_fee_input")
        )

        CalendarDatePickerField(
            value = admissionDate,
            onValueChange = { admissionDate = it },
            label = strings.admissionDateLabel,
            testTag = "student_admission_date_input",
            modifier = Modifier.fillMaxWidth()
        )

        // If editing an existing student and the fee changed, let the teacher specify the effective month
        val parsedFee = monthlyFeeText.trim().toLongOrNull()
        AnimatedVisibility(
            visible = existingStudent != null && parsedFee != null && parsedFee != existingStudent.monthlyFee,
            enter = MotionTokens.inlineExpandEnter(animatorScale),
            exit = MotionTokens.inlineShrinkExit(animatorScale)
        ) {
            OutlinedTextField(
                value = feeEffectiveMonth,
                onValueChange = { feeEffectiveMonth = it },
                label = { Text("${strings.effectiveMonthLabel} (Fee Change)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("student_fee_effective_month_input")
            )
        }

        // Active / Inactive status switch
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (active) strings.statusActive else strings.statusInactive,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Inactive students are not charged for inactive months while preserving past history.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = active,
                onCheckedChange = { active = it },
                modifier = Modifier.testTag("student_active_switch")
            )
        }

        AnimatedVisibility(
            visible = existingStudent != null && active != initialActiveInCurrentMonth,
            enter = MotionTokens.inlineExpandEnter(animatorScale),
            exit = MotionTokens.inlineShrinkExit(animatorScale)
        ) {
            OutlinedTextField(
                value = statusEffectiveMonth,
                onValueChange = { statusEffectiveMonth = it },
                label = { Text("${strings.effectiveMonthLabel} (Status Change)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("student_status_effective_month_input")
            )
        }

        AdaptiveActionRow(
            spacing = 10.dp,
            minSideBySideWidth = 300.dp,
            firstAction = { btnModifier ->
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = btnModifier.heightIn(min = 48.dp)
                ) {
                    Text(strings.cancelButton)
                }
            },
            secondAction = { btnModifier ->
                Button(
                    onClick = {
                        val feeVal = monthlyFeeText.trim().toLongOrNull()
                        when {
                            name.trim().isEmpty() -> formError = "Student name is required."
                            rollNumber.trim().isEmpty() -> formError = "Roll number is required."
                            className.trim().isEmpty() -> formError = "Class is required."
                            batch.trim().isEmpty() -> formError = "Batch is required."
                            guardianPhone.trim().isEmpty() -> formError = "Guardian phone number is required."
                            feeVal == null || feeVal < 0L -> formError = "Enter a valid monthly fee (0 or greater)."
                            !BillingCalculator.isValidDate(admissionDate) -> formError = strings.invalidCalendarDateError
                            existingStudent != null && !BillingCalculator.isValidMonth(feeEffectiveMonth) ->
                                formError = "Effective month must be YYYY-MM."
                            existingStudent != null && !BillingCalculator.isValidMonth(statusEffectiveMonth) ->
                                formError = "Status effective month must be YYYY-MM."
                            else -> {
                                isSaving = true
                                formError = null
                                if (existingStudent == null) {
                                    onSaveNew(
                                        name.trim(),
                                        rollNumber.trim(),
                                        className.trim(),
                                        batch.trim(),
                                        guardianPhone.trim(),
                                        feeVal,
                                        admissionDate.trim(),
                                        active,
                                        photoBase64
                                    ) { res ->
                                        isSaving = false
                                        res.fold(
                                            onSuccess = { onDismiss() },
                                            onFailure = { err -> formError = err.localizedMessage ?: "Failed to save student." }
                                        )
                                    }
                                } else {
                                    onSaveUpdate(
                                        existingStudent,
                                        name.trim(),
                                        rollNumber.trim(),
                                        className.trim(),
                                        batch.trim(),
                                        guardianPhone.trim(),
                                        feeVal,
                                        feeEffectiveMonth.trim(),
                                        admissionDate.trim(),
                                        active,
                                        statusEffectiveMonth.trim(),
                                        photoBase64
                                    ) { res ->
                                        isSaving = false
                                        res.fold(
                                            onSuccess = { onDismiss() },
                                            onFailure = { err -> formError = err.localizedMessage ?: "Failed to update student." }
                                        )
                                    }
                                }
                            }
                        }
                    },
                    enabled = !isSaving,
                    modifier = btnModifier
                        .heightIn(min = 48.dp)
                        .testTag("student_save_submit_button")
                ) {
                    Text(strings.saveProfileButton, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
