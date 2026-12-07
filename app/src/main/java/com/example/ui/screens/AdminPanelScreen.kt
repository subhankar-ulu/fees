package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAddAlt1
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.LocalAppStrings
import com.example.model.AdminConfig
import com.example.model.ApprovalStatus
import com.example.model.ApprovedEmailRecord
import com.example.model.TeacherProfile
import com.example.model.UiState
import com.example.ui.components.AdaptiveActionRow
import com.example.ui.components.ApprovalStatusBadge
import com.example.ui.components.CompactSearchField
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.LoadingStateBox
import com.example.ui.theme.ContentStateBucket
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.StatusDueBg
import com.example.ui.theme.StatusDueText
import com.example.ui.theme.StatusOverpaidBg
import com.example.ui.theme.StatusOverpaidText
import com.example.ui.theme.StatusPaidBg
import com.example.ui.theme.StatusPaidText
import com.example.ui.theme.contentStateBucketFor
import com.example.ui.theme.rememberAnimatorDurationScale

enum class AdminListTab {
    PENDING,
    APPROVED_AND_ALL
}

data class CombinedTeacherApprovalEntry(
    val normalizedEmail: String,
    val teacherProfile: TeacherProfile?,
    val approvalRecord: ApprovedEmailRecord?,
    val effectiveStatus: ApprovalStatus,
    val isProtectedAdmin: Boolean
)

data class PendingAdminConfirmation(
    val targetEmail: String,
    val targetTeacherUid: String?,
    val targetName: String,
    val newStatus: ApprovalStatus // REJECTED or REVOKED
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminPanelScreen(
    isVerifiedAdmin: Boolean,
    teachersState: UiState<List<TeacherProfile>>,
    approvalsState: UiState<List<ApprovedEmailRecord>>,
    onRetryLoad: () -> Unit,
    onAdminSetApproval: (
        targetEmail: String,
        targetTeacherUid: String?,
        newStatus: ApprovalStatus,
        note: String,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current

    if (!isVerifiedAdmin) {
        ErrorStateCard(
            message = "Access restricted to verified administrators only.",
            onRetry = onRetryLoad,
            modifier = modifier
        )
        return
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableStateOf(AdminListTab.PENDING) }

    var preApproveEmail by rememberSaveable { mutableStateOf("") }
    var preApproveNote by rememberSaveable { mutableStateOf("") }
    var isMutating by rememberSaveable { mutableStateOf(false) }
    var errorBanner by rememberSaveable { mutableStateOf<String?>(null) }
    var successBanner by rememberSaveable { mutableStateOf<String?>(null) }

    var confirmationDialog by remember { mutableStateOf<PendingAdminConfirmation?>(null) }
    val animatorScale = rememberAnimatorDurationScale()
    val listState = rememberLazyListState()
    val stateBucket = contentStateBucketFor(teachersState, approvalsState)

    AnimatedContent(
        targetState = stateBucket,
        transitionSpec = {
            MotionTokens.tabFadeEnter(animatorScale) togetherWith
                MotionTokens.tabFadeExit(animatorScale)
        },
        modifier = modifier,
        label = "admin_state_transition"
    ) { bucket ->
        when (bucket) {
            ContentStateBucket.LOADING -> {
                LoadingStateBox(label = "Loading administrator directory...")
            }
            ContentStateBucket.ERROR -> {
                val errMsg = (teachersState as? UiState.Error)?.message
                    ?: (approvalsState as? UiState.Error)?.message
                    ?: "Failed to load administrator directory"
                ErrorStateCard(
                    message = errMsg,
                    onRetry = onRetryLoad
                )
            }
            else -> {
                val teachers = (teachersState as? UiState.Success)?.data.orEmpty()
                val approvals = (approvalsState as? UiState.Success)?.data.orEmpty()

            val combinedEntries = remember(teachers, approvals) {
                val teachersByEmail = teachers.associateBy { AdminConfig.normalizeEmail(it.email) }
                val approvalsByEmail = approvals.associateBy { AdminConfig.normalizeEmail(it.email.ifBlank { it.id }) }
                val allEmails = (teachersByEmail.keys + approvalsByEmail.keys).filter { it.isNotBlank() }.distinct()

                allEmails.map { email ->
                    val t = teachersByEmail[email]
                    val a = approvalsByEmail[email]
                    val isAdminEmail = email in AdminConfig.ADMIN_EMAILS
                    val status = when {
                        isAdminEmail -> ApprovalStatus.APPROVED
                        a != null -> a.approvalStatus
                        t != null -> t.approvalStatus
                        else -> ApprovalStatus.PENDING
                    }
                    CombinedTeacherApprovalEntry(
                        normalizedEmail = email,
                        teacherProfile = t,
                        approvalRecord = a,
                        effectiveStatus = status,
                        isProtectedAdmin = isAdminEmail
                    )
                }.sortedWith(
                    compareBy<CombinedTeacherApprovalEntry> { it.effectiveStatus != ApprovalStatus.PENDING }
                        .thenBy { it.normalizedEmail }
                )
            }

            val pendingCount = remember(combinedEntries) {
                combinedEntries.count { it.effectiveStatus == ApprovalStatus.PENDING }
            }
            val approvedAndOtherCount = remember(combinedEntries) {
                combinedEntries.count { it.effectiveStatus != ApprovalStatus.PENDING }
            }

            val filteredEntries = remember(combinedEntries, selectedTab, searchQuery) {
                val q = searchQuery.trim().lowercase()
                combinedEntries.filter { entry ->
                    val matchesTab = when (selectedTab) {
                        AdminListTab.PENDING -> entry.effectiveStatus == ApprovalStatus.PENDING
                        AdminListTab.APPROVED_AND_ALL -> entry.effectiveStatus != ApprovalStatus.PENDING
                    }
                    val matchesSearch = q.isEmpty() ||
                        entry.normalizedEmail.contains(q) ||
                        (entry.teacherProfile?.name?.lowercase()?.contains(q) == true) ||
                        (entry.teacherProfile?.centreName?.lowercase()?.contains(q) == true) ||
                        (entry.teacherProfile?.mobile?.lowercase()?.contains(q) == true) ||
                        (entry.approvalRecord?.note?.lowercase()?.contains(q) == true)
                    matchesTab && matchesSearch
                }
            }

            Column(modifier = Modifier.fillMaxSize()) {
                AnimatedVisibility(
                    visible = !errorBanner.isNullOrBlank(),
                    enter = MotionTokens.inlineExpandEnter(animatorScale),
                    exit = MotionTokens.inlineShrinkExit(animatorScale)
                ) {
                    Surface(
                        color = StatusDueBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .testTag("admin_error_banner")
                    ) {
                        Text(
                            text = errorBanner.orEmpty(),
                            color = StatusDueText,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                AnimatedVisibility(
                    visible = !successBanner.isNullOrBlank(),
                    enter = MotionTokens.inlineExpandEnter(animatorScale),
                    exit = MotionTokens.inlineShrinkExit(animatorScale)
                ) {
                    Surface(
                        color = StatusPaidBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .testTag("admin_success_banner")
                    ) {
                        Text(
                            text = successBanner.orEmpty(),
                            color = StatusPaidText,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("admin_panel_list")
                ) {

                // Pre-Approve Teacher Email Before Registration Card
                item(key = "admin_pre_approve_card") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.PersonAddAlt1,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = strings.adminPreApproveSection,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            OutlinedTextField(
                                value = preApproveEmail,
                                onValueChange = { preApproveEmail = it },
                                label = { Text(strings.emailLabel) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_pre_approve_email_input")
                            )

                            OutlinedTextField(
                                value = preApproveNote,
                                onValueChange = { preApproveNote = it },
                                label = { Text(strings.noteOptionalLabel) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_pre_approve_note_input")
                            )

                            Button(
                                onClick = {
                                    val clean = AdminConfig.normalizeEmail(preApproveEmail)
                                    if (clean.isBlank() || !clean.contains("@")) {
                                        errorBanner = "Please enter a valid teacher email address to pre-approve."
                                        return@Button
                                    }
                                    val matchingProfile = teachers.firstOrNull {
                                        AdminConfig.normalizeEmail(it.email) == clean
                                    }
                                    isMutating = true
                                    errorBanner = null
                                    successBanner = null
                                    onAdminSetApproval(
                                        clean,
                                        matchingProfile?.uid,
                                        ApprovalStatus.APPROVED,
                                        preApproveNote.trim()
                                    ) { res ->
                                        isMutating = false
                                        res.fold(
                                            onSuccess = {
                                                successBanner = "Pre-approved $clean."
                                                preApproveEmail = ""
                                                preApproveNote = ""
                                            },
                                            onFailure = { err ->
                                                errorBanner = err.localizedMessage ?: "Failed to pre-approve email."
                                            }
                                        )
                                    }
                                },
                                enabled = !isMutating,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_pre_approve_submit_button")
                            ) {
                                Text(strings.preApproveButton, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Search & Pending / Approved Tabs
                item(key = "admin_search_and_tabs") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactSearchField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = strings.searchTeachersHint,
                            accessibilityDescription = strings.searchTeachersA11y,
                            testTag = "admin_search_input"
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilterChip(
                                selected = selectedTab == AdminListTab.PENDING,
                                onClick = { selectedTab = AdminListTab.PENDING },
                                label = { Text("${strings.adminPendingTab} ($pendingCount)") },
                                modifier = Modifier.testTag("admin_tab_pending")
                            )
                            FilterChip(
                                selected = selectedTab == AdminListTab.APPROVED_AND_ALL,
                                onClick = { selectedTab = AdminListTab.APPROVED_AND_ALL },
                                label = { Text("${strings.adminApprovedTab} ($approvedAndOtherCount)") },
                                modifier = Modifier.testTag("admin_tab_approved")
                            )
                        }
                    }
                }

                if (filteredEntries.isEmpty()) {
                    item(key = "admin_empty_state") {
                        EmptyStateCard(
                            icon = Icons.Default.AdminPanelSettings,
                            title = if (selectedTab == AdminListTab.PENDING) {
                                "No Pending Teacher Applications"
                            } else {
                                "No Approved or Reviewed Records Found"
                            },
                            subtitle = "Teacher sign-up requests and pre-approved emails appear here in real time.",
                            modifier = Modifier.animateItem(
                                fadeInSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_TAB_FADE_MS, animatorScale),
                                placementSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_STANDARD_MS, animatorScale),
                                fadeOutSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale)
                            )
                        )
                    }
                } else {
                    items(filteredEntries, key = { it.normalizedEmail }) { entry ->
                        AdminTeacherEntryCard(
                            entry = entry,
                            isMutating = isMutating,
                            onApproveClick = {
                                isMutating = true
                                errorBanner = null
                                successBanner = null
                                onAdminSetApproval(
                                    entry.normalizedEmail,
                                    entry.teacherProfile?.uid,
                                    ApprovalStatus.APPROVED,
                                    entry.teacherProfile?.name ?: entry.approvalRecord?.note ?: ""
                                ) { res ->
                                    isMutating = false
                                    res.fold(
                                        onSuccess = {
                                            successBanner = "Approved ${entry.normalizedEmail}."
                                        },
                                        onFailure = { err ->
                                            errorBanner = err.localizedMessage ?: "Approval action failed."
                                        }
                                    )
                                }
                            },
                            onRejectClick = {
                                if (entry.isProtectedAdmin) {
                                    errorBanner = "Protected administrator accounts cannot be rejected."
                                } else {
                                    confirmationDialog = PendingAdminConfirmation(
                                        targetEmail = entry.normalizedEmail,
                                        targetTeacherUid = entry.teacherProfile?.uid,
                                        targetName = entry.teacherProfile?.name ?: entry.normalizedEmail,
                                        newStatus = ApprovalStatus.REJECTED
                                    )
                                }
                            },
                            onRevokeClick = {
                                if (entry.isProtectedAdmin) {
                                    errorBanner = "Protected administrator accounts cannot be revoked."
                                } else {
                                    confirmationDialog = PendingAdminConfirmation(
                                        targetEmail = entry.normalizedEmail,
                                        targetTeacherUid = entry.teacherProfile?.uid,
                                        targetName = entry.teacherProfile?.name ?: entry.normalizedEmail,
                                        newStatus = ApprovalStatus.REVOKED
                                    )
                                }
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

            // Confirmation Dialog for Rejection & Revocation
            confirmationDialog?.let { confirm ->
                val isReject = confirm.newStatus == ApprovalStatus.REJECTED
                AlertDialog(
                    onDismissRequest = { confirmationDialog = null },
                    title = {
                        Text(
                            text = if (isReject) strings.confirmRejectTitle else strings.confirmRevokeTitle,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "${confirm.targetName}\n(${confirm.targetEmail})",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (isReject) {
                                    "This application will leave the Pending list and be marked as REJECTED."
                                } else {
                                    "This teacher's workspace access will be immediately revoked while retaining all of their historical students and payment records."
                                }
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            colors = ButtonDefaults.buttonColors(containerColor = StatusDueText),
                            onClick = {
                                val target = confirm
                                confirmationDialog = null
                                isMutating = true
                                errorBanner = null
                                successBanner = null
                                onAdminSetApproval(
                                    target.targetEmail,
                                    target.targetTeacherUid,
                                    target.newStatus,
                                    target.targetName
                                ) { res ->
                                    isMutating = false
                                    res.fold(
                                        onSuccess = {
                                            successBanner = "Updated ${target.targetEmail} to ${target.newStatus.name}."
                                        },
                                        onFailure = { err ->
                                            errorBanner = err.localizedMessage ?: "Action failed."
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.testTag("admin_confirm_modal_button")
                        ) {
                            Text(strings.confirmActionButton)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmationDialog = null }) {
                            Text(strings.cancelButton)
                        }
                    }
                )
            }
        }
    }
    }
}

@Composable
private fun AdminTeacherEntryCard(
    entry: CombinedTeacherApprovalEntry,
    isMutating: Boolean,
    onApproveClick: () -> Unit,
    onRejectClick: () -> Unit,
    onRevokeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val profile = entry.teacherProfile
    val animatorScale = rememberAnimatorDurationScale()

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale))
            .testTag("admin_entry_card_${entry.normalizedEmail}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile?.name?.ifBlank { entry.normalizedEmail } ?: entry.normalizedEmail,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = entry.normalizedEmail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (profile != null) {
                        Text(
                            text = "${profile.centreName} • Mobile: ${profile.mobile}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (profile.address.isNotBlank()) {
                            Text(
                                text = profile.address,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (!entry.approvalRecord?.note.isNullOrBlank()) {
                        Text(
                            text = "Pre-approved Note: ${entry.approvalRecord?.note}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "Pre-approved email (Awaiting teacher registration)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                ApprovalStatusBadge(status = entry.effectiveStatus)
            }

            if (entry.isProtectedAdmin) {
                Surface(
                    color = StatusOverpaidBg,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = StatusOverpaidText,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.protectedAdminTag,
                            color = StatusOverpaidText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                HorizontalDivider()
                if (entry.effectiveStatus == ApprovalStatus.PENDING) {
                    AdaptiveActionRow(
                        spacing = 8.dp,
                        minSideBySideWidth = 280.dp,
                        firstAction = { btnModifier ->
                            Button(
                                onClick = onApproveClick,
                                enabled = !isMutating,
                                modifier = btnModifier
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_approve_btn_${entry.normalizedEmail}")
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = strings.approveButton,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        secondAction = { btnModifier ->
                            OutlinedButton(
                                onClick = onRejectClick,
                                enabled = !isMutating,
                                modifier = btnModifier
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_reject_btn_${entry.normalizedEmail}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    tint = StatusDueText,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = strings.rejectButton,
                                    color = StatusDueText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    )
                } else if (entry.effectiveStatus == ApprovalStatus.APPROVED) {
                    OutlinedButton(
                        onClick = onRevokeClick,
                        enabled = !isMutating,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("admin_revoke_btn_${entry.normalizedEmail}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Block,
                            contentDescription = null,
                            tint = StatusDueText,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.revokeButton, color = StatusDueText)
                    }
                } else {
                    Button(
                        onClick = onApproveClick,
                        enabled = !isMutating,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("admin_approve_btn_${entry.normalizedEmail}")
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.approveButton, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
