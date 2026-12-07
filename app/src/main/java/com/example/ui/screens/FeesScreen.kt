package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import com.example.domain.BillingCalculator
import com.example.domain.MonthlyFeeStatus
import com.example.domain.StudentMonthLedgerRow
import com.example.i18n.LocalAppStrings
import com.example.model.PaymentMode
import com.example.model.PaymentRecord
import com.example.model.PaymentSubmissionState
import com.example.model.PendingPaymentIntent
import com.example.model.Student
import com.example.model.TeacherProfile
import com.example.model.UiState
import com.example.ui.PendingInstallmentDraft
import com.example.ui.components.AdaptiveActionRow
import com.example.ui.components.BillingMonthSelector
import com.example.ui.components.CalendarDatePickerField
import com.example.ui.components.CompactSearchField
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.FeeStatusBadge
import com.example.ui.components.LoadingStateBox
import com.example.ui.theme.ContentStateBucket
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.StatusDueBg
import com.example.ui.theme.StatusDueText
import com.example.ui.theme.StatusOverpaidBg
import com.example.ui.theme.StatusOverpaidText
import com.example.ui.theme.StatusPaidBg
import com.example.ui.theme.StatusPaidText
import com.example.ui.theme.StatusPartialBg
import com.example.ui.theme.StatusPartialText
import com.example.ui.theme.contentStateBucketFor
import com.example.ui.theme.rememberAnimatorDurationScale

enum class FeesFilterTab {
    ALL,
    PAID,
    DUE // Includes both DUE and PARTIAL payers
}

data class InstallmentRemovalConfirmation(
    val isClearAllForMonth: Boolean,
    val studentName: String,
    val studentRoll: String,
    val studentId: String,
    val billingMonth: String,
    val totalAmount: Long,
    val singlePaymentId: String? = null,
    val installmentsForMonth: List<PaymentRecord> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FeesScreen(
    teacherProfile: TeacherProfile?,
    studentsState: UiState<List<Student>>,
    paymentsState: UiState<List<PaymentRecord>>,
    selectedBillingMonth: String,
    todayDate: String,
    paymentDraft: PendingInstallmentDraft,
    unresolvedIntents: List<PendingPaymentIntent>,
    onShiftMonth: (Int) -> Unit,
    onRetryLoad: () -> Unit,
    onOpenNewPaymentIntent: (Student, String, Long) -> Unit,
    onOpenExistingPendingIntent: (PendingPaymentIntent) -> Unit,
    onUpdatePaymentDraftField: (
        amountText: String?,
        paymentDate: String?,
        mode: PaymentMode?,
        note: String?
    ) -> Unit,
    onSubmitPaymentDraft: (Student, onConfirmed: () -> Unit) -> Unit,
    onResolveOrRetryPendingIntent: (String, onConfirmed: () -> Unit) -> Unit,
    onDiscardPendingIntent: (String) -> Unit,
    onRemoveSingleInstallment: (String, onResult: (Result<Unit>) -> Unit) -> Unit,
    onRemoveAllInstallmentsForStudentMonth: (String, String, List<PaymentRecord>, onResult: (Result<Int>) -> Unit) -> Unit,
    onNavigateToStudents: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val currency = teacherProfile?.currencySymbol?.ifBlank { "₹" } ?: "₹"
    val dueDay = (teacherProfile?.monthlyDueDay ?: 10L).toInt().coerceIn(1, 31)

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(FeesFilterTab.ALL) }
    var showPaymentSheet by rememberSaveable { mutableStateOf(false) }
    var removalConfirmation by remember { mutableStateOf<InstallmentRemovalConfirmation?>(null) }

    val animatorScale = rememberAnimatorDurationScale()
    val listState = rememberLazyListState()
    val stateBucket = contentStateBucketFor(studentsState, paymentsState)
    val students = (studentsState as? UiState.Success)?.data.orEmpty()
    val activePaymentStudent = remember(students, paymentDraft) {
        students.firstOrNull { it.id == paymentDraft.studentId }
            ?: if (paymentDraft.studentId.isNotBlank()) {
                Student(
                    id = paymentDraft.studentId,
                    teacherUid = "",
                    name = paymentDraft.studentNameSnapshot.ifBlank { "Student" },
                    rollNumber = paymentDraft.studentRollSnapshot
                )
            } else {
                null
            }
    }

    BackHandler(enabled = showPaymentSheet) {
        showPaymentSheet = false
    }

    AnimatedContent(
        targetState = stateBucket,
        transitionSpec = {
            MotionTokens.tabFadeEnter(animatorScale) togetherWith
                MotionTokens.tabFadeExit(animatorScale)
        },
        modifier = modifier,
        label = "fees_state_transition"
    ) { bucket ->
        when (bucket) {
            ContentStateBucket.LOADING -> {
                LoadingStateBox(label = "Calculating monthly ledger...")
            }
            ContentStateBucket.ERROR -> {
                val errMsg = (studentsState as? UiState.Error)?.message
                    ?: (paymentsState as? UiState.Error)?.message
                    ?: "Failed to load monthly ledger"
                ErrorStateCard(
                    message = errMsg,
                    onRetry = onRetryLoad
                )
            }
            else -> {
                val payments = (paymentsState as? UiState.Success)?.data.orEmpty()

                val ledger = remember(students, payments, selectedBillingMonth, dueDay, todayDate) {
                    BillingCalculator.calculateMonthlyLedger(
                        students = students,
                        allPayments = payments,
                        billingMonth = selectedBillingMonth,
                        monthlyDueDay = dueDay,
                        todayDate = todayDate
                    )
                }

                val filteredRows = remember(ledger.eligibleRows, searchQuery, activeFilter) {
                    val q = searchQuery.trim().lowercase()
                    ledger.eligibleRows.filter { row ->
                        val matchesSearch = q.isEmpty() ||
                            row.student.name.lowercase().contains(q) ||
                            row.student.rollNumber.lowercase().contains(q) ||
                            row.student.className.lowercase().contains(q) ||
                            row.student.batch.lowercase().contains(q)

                        val matchesFilter = when (activeFilter) {
                            FeesFilterTab.ALL -> true
                            FeesFilterTab.PAID ->
                                row.status == MonthlyFeeStatus.PAID || row.status == MonthlyFeeStatus.OVERPAID
                            FeesFilterTab.DUE ->
                                row.status == MonthlyFeeStatus.DUE || row.status == MonthlyFeeStatus.PARTIAL
                        }
                        matchesSearch && matchesFilter
                    }
                }

            Column(modifier = Modifier.fillMaxSize()) {
                // Month Navigation & Summary Header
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
                        BillingMonthSelector(
                            billingMonth = selectedBillingMonth,
                            onShiftMonth = onShiftMonth,
                            prevTestTag = "fees_prev_month_button",
                            nextTestTag = "fees_next_month_button",
                            monthLabelTestTag = "selected_billing_month_label",
                            dueDay = dueDay
                        )

                        // Monthly Totals Strip
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SummaryPill(
                                label = "Expected",
                                value = "$currency${ledger.totalExpected}",
                                bg = MaterialTheme.colorScheme.surfaceVariant,
                                fg = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            SummaryPill(
                                label = "Collected",
                                value = "$currency${ledger.totalCollectedAll}",
                                bg = StatusPaidBg,
                                fg = StatusPaidText,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("fees_summary_collected")
                            )
                            SummaryPill(
                                label = "Outstanding",
                                value = "$currency${ledger.totalOutstandingDue}",
                                bg = StatusDueBg,
                                fg = StatusDueText,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("fees_summary_outstanding")
                            )
                        }

                        // Compact Search & Wrapping All/Due/Paid Filter Chips
                        CompactSearchField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = strings.searchStudentsHint,
                            accessibilityDescription = strings.searchNameOrRollHint,
                            testTag = "fees_search_input"
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilterChip(
                                selected = activeFilter == FeesFilterTab.ALL,
                                onClick = { activeFilter = FeesFilterTab.ALL },
                                label = { Text("${strings.filterAll} (${ledger.eligibleRows.size})") },
                                modifier = Modifier.testTag("fees_filter_all")
                            )
                            FilterChip(
                                selected = activeFilter == FeesFilterTab.DUE,
                                onClick = { activeFilter = FeesFilterTab.DUE },
                                label = { Text("${strings.filterDue} (${ledger.dueOrPartialStudentCount})") },
                                modifier = Modifier.testTag("fees_filter_due")
                            )
                            FilterChip(
                                selected = activeFilter == FeesFilterTab.PAID,
                                onClick = { activeFilter = FeesFilterTab.PAID },
                                label = { Text("${strings.filterPaid} (${ledger.paidOrOverpaidStudentCount})") },
                                modifier = Modifier.testTag("fees_filter_paid")
                            )
                        }
                    }
                }

                HorizontalDivider()

                val isLedgerEmpty = ledger.eligibleRows.isEmpty() &&
                    ledger.outsideRosterReceipts.isEmpty() &&
                    unresolvedIntents.isEmpty()

                AnimatedContent(
                    targetState = isLedgerEmpty,
                    transitionSpec = {
                        MotionTokens.tabFadeEnter(animatorScale) togetherWith
                            MotionTokens.tabFadeExit(animatorScale)
                    },
                    label = "fees_empty_or_list_transition"
                ) { empty ->
                    if (empty) {
                        Column(
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            EmptyStateCard(
                                icon = Icons.Default.Payments,
                                title = "No Eligible Students for ${BillingCalculator.formatBillingMonthShort(selectedBillingMonth)}",
                                subtitle = "Add active students with an admission date on or before $selectedBillingMonth to record monthly fees.",
                                actionLabel = strings.addStudentButton,
                                onActionClick = onNavigateToStudents
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("fees_ledger_list")
                        ) {
                            if (unresolvedIntents.isNotEmpty()) {
                                item(key = "unresolved_intents_header") {
                                    Text(
                                        text = "${strings.pendingIntentsHeader} (${unresolvedIntents.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = StatusPartialText,
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_TAB_FADE_MS, animatorScale),
                                                placementSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_STANDARD_MS, animatorScale),
                                                fadeOutSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale)
                                            )
                                            .testTag("unresolved_intents_header")
                                    )
                                }
                                items(unresolvedIntents, key = { "pending_${it.requestId}" }) { pendingIntent ->
                                    UnresolvedPaymentIntentCard(
                                        intent = pendingIntent,
                                        currencySymbol = currency,
                                        onCheckAndRetry = {
                                            onResolveOrRetryPendingIntent(pendingIntent.requestId) {}
                                        },
                                        onOpenInSheet = {
                                            onOpenExistingPendingIntent(pendingIntent)
                                            showPaymentSheet = true
                                        },
                                        onDiscard = {
                                            onDiscardPendingIntent(pendingIntent.requestId)
                                        },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_TAB_FADE_MS, animatorScale),
                                            placementSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_STANDARD_MS, animatorScale),
                                            fadeOutSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale)
                                        )
                                    )
                                }
                            }

                            items(filteredRows, key = { it.student.id }) { row ->
                                StudentFeeRowCard(
                                    row = row,
                                    currencySymbol = currency,
                                    onRecordInstallmentClick = {
                                        onOpenNewPaymentIntent(
                                            row.student,
                                            selectedBillingMonth,
                                            row.dueAmount
                                        )
                                        showPaymentSheet = true
                                    },
                                    onRemoveSingleInstallmentClick = { installment ->
                                        removalConfirmation = InstallmentRemovalConfirmation(
                                            isClearAllForMonth = false,
                                            studentName = row.student.name,
                                            studentRoll = row.student.rollNumber,
                                            studentId = row.student.id,
                                            billingMonth = selectedBillingMonth,
                                            totalAmount = installment.amount,
                                            singlePaymentId = installment.id
                                        )
                                    },
                                    onRemoveAllMonthInstallmentsClick = {
                                        removalConfirmation = InstallmentRemovalConfirmation(
                                            isClearAllForMonth = true,
                                            studentName = row.student.name,
                                            studentRoll = row.student.rollNumber,
                                            studentId = row.student.id,
                                            billingMonth = selectedBillingMonth,
                                            totalAmount = row.paidAmount,
                                            installmentsForMonth = row.installments
                                        )
                                    },
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_TAB_FADE_MS, animatorScale),
                                        placementSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_STANDARD_MS, animatorScale),
                                        fadeOutSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale)
                                    )
                                )
                            }

                            // Outside-roster receipts for the selected billing month
                            if (ledger.outsideRosterReceipts.isNotEmpty()) {
                                item(key = "outside_roster_header") {
                                    Text(
                                        text = "Receipts Outside Selected Month's Eligible Roster ($currency${ledger.totalCollectedOutsideRoster})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 8.dp)
                                    )
                                }
                                items(ledger.outsideRosterReceipts, key = { "outside_${it.studentId}" }) { item ->
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateItem(
                                                fadeInSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_TAB_FADE_MS, animatorScale),
                                                placementSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_STANDARD_MS, animatorScale),
                                                fadeOutSpec = MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale)
                                            )
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Text(
                                                text = "#${item.studentRoll.ifBlank { "-" }} • ${item.studentName} (${item.reason})",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "Collected: $currency${item.totalCollected} (Reconciled separately; does not reduce other students' dues)",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    // Record Installment Payment Modal Bottom Sheet
    if (showPaymentSheet && activePaymentStudent != null) {
        ModalBottomSheet(
            onDismissRequest = { showPaymentSheet = false }
        ) {
            RecordInstallmentSheetContent(
                student = activePaymentStudent,
                currencySymbol = currency,
                draft = paymentDraft,
                onUpdateField = onUpdatePaymentDraftField,
                onSubmit = {
                    onSubmitPaymentDraft(activePaymentStudent) {
                        // Keep confirmation status visible briefly or allow closing
                    }
                },
                onDiscardPending = {
                    onDiscardPendingIntent(paymentDraft.requestId)
                },
                onClose = { showPaymentSheet = false }
            )
        }
    }

    // Confirmed Removal Dialog (Single Installment or All Installments for Student & Month)
    removalConfirmation?.let { confirm ->
        AlertDialog(
            onDismissRequest = { removalConfirmation = null },
            title = {
                Text(strings.deleteInstallmentTitle, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Student: ${confirm.studentName} (Roll #${confirm.studentRoll})",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("Billing Month: ${confirm.billingMonth}")
                    Text("Amount to Remove: $currency${confirm.totalAmount}", fontWeight = FontWeight.Bold)
                    Text(
                        text = if (confirm.isClearAllForMonth) {
                            "Scope: Remove ALL (${confirm.installmentsForMonth.size}) installments for this student in ${confirm.billingMonth}."
                        } else {
                            "Scope: Remove 1 selected installment record."
                        },
                        color = StatusDueText,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = StatusDueText),
                    onClick = {
                        if (confirm.isClearAllForMonth) {
                            onRemoveAllInstallmentsForStudentMonth(
                                confirm.studentId,
                                confirm.billingMonth,
                                confirm.installmentsForMonth
                            ) {
                                removalConfirmation = null
                            }
                        } else if (confirm.singlePaymentId != null) {
                            onRemoveSingleInstallment(confirm.singlePaymentId) {
                                removalConfirmation = null
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_remove_installment_button")
                ) {
                    Text(strings.confirmActionButton)
                }
            },
            dismissButton = {
                TextButton(onClick = { removalConfirmation = null }) {
                    Text(strings.cancelButton)
                }
            }
        )
    }
}

@Composable
private fun SummaryPill(
    label: String,
    value: String,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 7.dp, horizontal = 6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudentFeeRowCard(
    row: StudentMonthLedgerRow,
    currencySymbol: String,
    onRecordInstallmentClick: () -> Unit,
    onRemoveSingleInstallmentClick: (PaymentRecord) -> Unit,
    onRemoveAllMonthInstallmentsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val animatorScale = rememberAnimatorDurationScale()

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale))
            .testTag("fee_row_card_${row.student.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            // Top Header: Roll, Student Name, Class/Batch, and Explicit Status Badge
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "#${row.student.rollNumber} • ${row.student.name}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${row.student.className} • ${row.student.batch}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FeeStatusBadge(
                    status = row.status,
                    isOverdue = row.isOverdue,
                    modifier = Modifier.testTag("fee_status_badge_${row.student.id}")
                )
            }

            if (row.hasIncompleteHistoryFlag) {
                Surface(
                    color = StatusPartialBg,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = StatusPartialText,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.incompleteHistoryNotice,
                            color = StatusPartialText,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            // Financial Breakdown Row
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text(
                        text = "Monthly Fee",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$currencySymbol${row.expectedFee}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column {
                    Text(
                        text = "Paid (${row.installments.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$currencySymbol${row.paidAmount}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = StatusPaidText
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (row.overpaidAmount > 0L) {
                        Text(
                            text = "Overpaid",
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusOverpaidText
                        )
                        Text(
                            text = "+$currencySymbol${row.overpaidAmount}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = StatusOverpaidText
                        )
                    } else {
                        Text(
                            text = "Outstanding Due",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$currencySymbol${row.dueAmount}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (row.dueAmount > 0L) StatusDueText else StatusPaidText,
                            modifier = Modifier.testTag("student_due_amount_${row.student.id}")
                        )
                    }
                }
            }

            // Individual Installment List
            if (row.installments.isNotEmpty()) {
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.installments.forEachIndexed { idx, inst ->
                        val modeLabel = strings.paymentModeLabel(PaymentMode.fromRaw(inst.mode))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("installment_item_${inst.id}")
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Installment #${idx + 1}: $currencySymbol${inst.amount} ($modeLabel)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${strings.paidOnTag}: ${inst.paymentDate}" +
                                        if (inst.note.isNotBlank()) " • ${inst.note}" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onRemoveSingleInstallmentClick(inst) },
                                modifier = Modifier.testTag("remove_installment_btn_${inst.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Remove Installment",
                                    tint = StatusDueText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Action Buttons Row (wraps cleanly on narrow phones or large fonts)
            FlowRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (row.installments.size > 1) {
                    TextButton(
                        onClick = onRemoveAllMonthInstallmentsClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("clear_all_month_installments_btn_${row.student.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = null,
                            tint = StatusDueText,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.deleteAllMonthInstallmentsButton, color = StatusDueText)
                    }
                } else {
                    Spacer(modifier = Modifier.width(4.dp))
                }

                Button(
                    onClick = onRecordInstallmentClick,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("record_payment_btn_${row.student.id}")
                ) {
                    Icon(Icons.Default.AddCard, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.recordInstallmentButton, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnresolvedPaymentIntentCard(
    intent: PendingPaymentIntent,
    currencySymbol: String,
    onCheckAndRetry: () -> Unit,
    onOpenInSheet: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val animatorScale = rememberAnimatorDurationScale()
    val isConflict = intent.submissionState == PaymentSubmissionState.CONFLICT
    val isSubmitting = intent.submissionState == PaymentSubmissionState.SUBMITTING
    val cardBg = if (isConflict) StatusDueBg else StatusPartialBg
    val accentFg = if (isConflict) StatusDueText else StatusPartialText
    val modeLabel = strings.paymentModeLabel(intent.mode)

    Card(
        colors = CardDefaults.cardColors(containerColor = cardBg),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale))
            .testTag("unresolved_intent_card_${intent.requestId}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isConflict) Icons.Default.ErrorOutline else Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = accentFg
                    )
                    Text(
                        text = if (isConflict) strings.paymentConflictTitle else strings.paymentNeedsConfirmation,
                        color = accentFg,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "ID: ${intent.requestId.takeLast(8)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = accentFg
                )
            }

            Text(
                text = "#${intent.studentRollSnapshot.ifBlank { "-" }} ${intent.studentNameSnapshot.ifBlank { intent.studentId }} • $currencySymbol${intent.amount} ($modeLabel) • ${intent.billingMonth} • ${intent.paymentDate}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = accentFg
            )

            val detailsText = if (isConflict) intent.conflictDetails else intent.statusMessage
            if (detailsText.isNotBlank()) {
                Text(
                    text = detailsText,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentFg
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!isConflict) {
                    Button(
                        onClick = onCheckAndRetry,
                        enabled = !isSubmitting,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("resolve_intent_btn_${intent.requestId}")
                    ) {
                        Text(
                            text = if (isSubmitting) "..." else strings.checkStatusRetryButton,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                OutlinedButton(
                    onClick = onOpenInSheet,
                    enabled = !isSubmitting,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("open_intent_btn_${intent.requestId}")
                ) {
                    Text("Open")
                }
                TextButton(
                    onClick = onDiscard,
                    enabled = !isSubmitting,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("discard_intent_btn_${intent.requestId}")
                ) {
                    Text(strings.discardIntentButton, color = StatusDueText)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordInstallmentSheetContent(
    student: Student,
    currencySymbol: String,
    draft: PendingInstallmentDraft,
    onUpdateField: (
        amountText: String?,
        paymentDate: String?,
        mode: PaymentMode?,
        note: String?
    ) -> Unit,
    onSubmit: () -> Unit,
    onDiscardPending: () -> Unit,
    onClose: () -> Unit
) {
    val strings = LocalAppStrings.current
    val animatorScale = rememberAnimatorDurationScale()
    val isSubmitting = draft.submissionState == PaymentSubmissionState.SUBMITTING
    val isConfirmed = draft.submissionState == PaymentSubmissionState.CONFIRMED
    val isConflict = draft.submissionState == PaymentSubmissionState.CONFLICT
    val isUncertain = draft.submissionState == PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION

    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .padding(bottom = 28.dp)
            .animateContentSize(MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale))
    ) {
        Text(
            text = "${strings.recordInstallmentButton} — ${student.name} (#${student.rollNumber})",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "${strings.billingMonthTag}: ${draft.billingMonth}  •  Request ID: ${draft.requestId.takeLast(10)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )

        // Explicit Submission Outcome Banner (Never shows a failed, uncertain, or conflicted write as confirmed)
        AnimatedContent(
            targetState = draft.submissionState,
            transitionSpec = {
                MotionTokens.tabFadeEnter(animatorScale) togetherWith
                    MotionTokens.tabFadeExit(animatorScale)
            },
            label = "payment_submission_banner"
        ) { outcomeState ->
            when (outcomeState) {
                PaymentSubmissionState.CONFIRMED -> {
                    Surface(
                        color = StatusPaidBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_confirmed_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusPaidText)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = strings.paymentSavedConfirmed,
                                    color = StatusPaidText,
                                    fontWeight = FontWeight.Bold
                                )
                                if (draft.statusMessage.isNotBlank()) {
                                    Text(
                                        text = draft.statusMessage,
                                        color = StatusPaidText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
                PaymentSubmissionState.CONFLICT -> {
                    Surface(
                        color = StatusDueBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_conflict_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = StatusDueText)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = strings.paymentConflictTitle,
                                    color = StatusDueText,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (draft.conflictDetails.isNotBlank()) {
                                    Text(
                                        text = draft.conflictDetails,
                                        color = StatusDueText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                Text(
                                    text = strings.startSeparatePaymentHint,
                                    color = StatusDueText,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
                PaymentSubmissionState.FAILED -> {
                    Surface(
                        color = StatusDueBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_failed_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = StatusDueText)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = strings.paymentSaveFailed,
                                    color = StatusDueText,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (draft.statusMessage.isNotBlank()) {
                                    Text(
                                        text = draft.statusMessage,
                                        color = StatusDueText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
                PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION -> {
                    Surface(
                        color = StatusPartialBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_uncertain_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StatusPartialText)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = strings.paymentNeedsConfirmation,
                                    color = StatusPartialText,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (draft.statusMessage.isNotBlank()) {
                                    Text(
                                        text = draft.statusMessage,
                                        color = StatusPartialText,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                Text(
                                    text = strings.startSeparatePaymentHint,
                                    color = StatusPartialText,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
                else -> {}
            }
        }

        OutlinedTextField(
            value = draft.amountText,
            onValueChange = { onUpdateField(it, null, null, null) },
            label = { Text("${strings.installmentAmountLabel} ($currencySymbol)") },
            singleLine = true,
            enabled = !isSubmitting,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("installment_amount_input")
        )

        CalendarDatePickerField(
            value = draft.paymentDate,
            onValueChange = { onUpdateField(null, it, null, null) },
            label = strings.paymentDateLabel,
            enabled = !isSubmitting,
            testTag = "installment_date_input",
            modifier = Modifier.fillMaxWidth()
        )

        // Payment Mode Selection: Cash or UPI (Bookkeeping labels)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = strings.paymentModeLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PaymentMode.entries.forEach { mode ->
                    FilterChip(
                        selected = draft.mode == mode,
                        onClick = { onUpdateField(null, null, mode, null) },
                        enabled = !isSubmitting,
                        label = { Text(strings.paymentModeLabel(mode)) },
                        modifier = Modifier.testTag("payment_mode_chip_${mode.name}")
                    )
                }
            }
        }

        OutlinedTextField(
            value = draft.note,
            onValueChange = { onUpdateField(null, null, null, it) },
            label = { Text(strings.noteOptionalLabel) },
            singleLine = true,
            enabled = !isSubmitting,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("installment_note_input")
        )

        AnimatedVisibility(
            visible = draft.isPersistedPendingIntent &&
                (isUncertain || isConflict || draft.submissionState == PaymentSubmissionState.FAILED),
            enter = MotionTokens.inlineExpandEnter(animatorScale),
            exit = MotionTokens.inlineShrinkExit(animatorScale)
        ) {
            OutlinedButton(
                onClick = onDiscardPending,
                enabled = !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("discard_active_intent_button")
            ) {
                Text(strings.discardIntentButton, color = StatusDueText)
            }
        }

        if (!isConfirmed && !isConflict) {
            AdaptiveActionRow(
                spacing = 10.dp,
                minSideBySideWidth = 310.dp,
                firstAction = { btnModifier ->
                    OutlinedButton(
                        onClick = onClose,
                        modifier = btnModifier
                            .heightIn(min = 48.dp)
                            .testTag("close_payment_sheet_button")
                    ) {
                        Text(strings.cancelButton)
                    }
                },
                secondAction = { btnModifier ->
                    Button(
                        onClick = onSubmit,
                        enabled = !isSubmitting,
                        modifier = btnModifier
                            .heightIn(min = 48.dp)
                            .testTag("submit_installment_button")
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(
                                text = when {
                                    isUncertain -> strings.checkStatusRetryButton
                                    draft.submissionState == PaymentSubmissionState.FAILED -> "${strings.retryButton} Save"
                                    else -> strings.confirmPaymentButton
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            )
        } else {
            OutlinedButton(
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("close_payment_sheet_button")
            ) {
                Text(if (isConfirmed) "Done" else strings.cancelButton)
            }
        }
    }
}
