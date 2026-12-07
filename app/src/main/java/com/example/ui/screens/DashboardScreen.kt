package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.BillingCalculator
import com.example.i18n.LocalAppStrings
import com.example.model.PaymentMode
import com.example.model.PaymentRecord
import com.example.model.Student
import com.example.model.TeacherProfile
import com.example.model.UiState
import com.example.ui.components.AdaptiveActionRow
import com.example.ui.components.AvatarThumbnail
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
import com.example.ui.theme.StatusPartialBg
import com.example.ui.theme.StatusPartialText
import com.example.ui.theme.contentStateBucketFor
import com.example.ui.theme.rememberAnimatorDurationScale
import com.example.util.ImageUtils

@Composable
fun DashboardScreen(
    teacherProfile: TeacherProfile?,
    studentsState: UiState<List<Student>>,
    paymentsState: UiState<List<PaymentRecord>>,
    currentMonth: String,
    todayDate: String,
    onRetryLoad: () -> Unit,
    onNavigateToStudents: () -> Unit,
    onNavigateToFees: () -> Unit,
    onNavigateToReports: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val currency = teacherProfile?.currencySymbol?.ifBlank { "₹" } ?: "₹"
    val dueDay = (teacherProfile?.monthlyDueDay ?: 10L).toInt().coerceIn(1, 31)
    val animatorScale = rememberAnimatorDurationScale()
    val stateBucket = contentStateBucketFor(studentsState, paymentsState)
    val listState = rememberLazyListState()

    // One-time subtle entrance for summary cards on first display; stays settled across Firestore snapshot refreshes.
    var hasPlayedSummaryEntrance by rememberSaveable { mutableStateOf(false) }

    AnimatedContent(
        targetState = stateBucket,
        transitionSpec = {
            MotionTokens.tabFadeEnter(animatorScale) togetherWith
                MotionTokens.tabFadeExit(animatorScale)
        },
        modifier = modifier,
        label = "dashboard_state_transition"
    ) { bucket ->
        when (bucket) {
            ContentStateBucket.LOADING -> {
                LoadingStateBox(label = "Loading workspace dashboard...")
            }
            ContentStateBucket.ERROR -> {
                val errMsg = (studentsState as? UiState.Error)?.message
                    ?: (paymentsState as? UiState.Error)?.message
                    ?: "Failed to load dashboard"
                ErrorStateCard(
                    message = errMsg,
                    onRetry = onRetryLoad
                )
            }
            else -> {
                val students = (studentsState as? UiState.Success)?.data.orEmpty()
                val payments = (paymentsState as? UiState.Success)?.data.orEmpty()

                val metrics = remember(students, payments, currentMonth, todayDate, dueDay) {
                    BillingCalculator.calculateDashboardMetrics(
                        students = students,
                        allPayments = payments,
                        currentBillingMonth = currentMonth,
                        todayDate = todayDate,
                        monthlyDueDay = dueDay
                    )
                }

                val bannerBitmap = remember(teacherProfile?.bannerBase64) {
                    ImageUtils.decodeBase64ToBitmap(teacherProfile?.bannerBase64)
                }

                val entranceProgress = remember {
                    Animatable(if (hasPlayedSummaryEntrance || animatorScale <= 0f) 1f else 0f)
                }
                LaunchedEffect(Unit) {
                    if (!hasPlayedSummaryEntrance) {
                        if (animatorScale > 0f) {
                            entranceProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = MotionTokens.tweenOrSnap(
                                    durationMs = MotionTokens.DURATION_STANDARD_MS,
                                    scale = animatorScale,
                                    easing = MotionTokens.EaseDecelerate
                                )
                            )
                        } else {
                            entranceProgress.snapTo(1f)
                        }
                        hasPlayedSummaryEntrance = true
                    }
                }
                val translationOffsetPx = with(LocalDensity.current) { 12.dp.toPx() } * (1f - entranceProgress.value)
                val summaryEntranceModifier = Modifier.graphicsLayer {
                    alpha = entranceProgress.value
                    translationY = translationOffsetPx
                }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("dashboard_list")
                ) {
                    // Hero Centre Header Card
                    item(key = "dashboard_hero_header") {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            ),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(summaryEntranceModifier)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (bannerBitmap != null) {
                                    Image(
                                        bitmap = bannerBitmap.asImageBitmap(),
                                        contentDescription = teacherProfile?.centreName ?: "Centre Banner",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(110.dp)
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp)
                                ) {
                                    AvatarThumbnail(
                                        base64Photo = teacherProfile?.profilePhotoBase64,
                                        fallbackText = teacherProfile?.name ?: "T",
                                        size = 56.dp
                                    )
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = teacherProfile?.centreName?.ifBlank { strings.appName } ?: strings.appName,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                        val tagline = teacherProfile?.tagline?.ifBlank { strings.taglineDefault }
                                            ?: strings.taglineDefault
                                        Text(
                                            text = tagline,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "${teacherProfile?.name ?: ""} • ${strings.billingMonthTag}: $currentMonth • Due Day: $dueDay",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4 Distinct Metric Cards in responsive 2x2 or 1-col Layout
                    item(key = "dashboard_metrics_grid") {
                        val fontScale = LocalDensity.current.fontScale
                        BoxWithConstraints(
                            modifier = summaryEntranceModifier.fillMaxWidth()
                        ) {
                            val stackMetrics = maxWidth < 300.dp || fontScale > 1.35f
                            if (stackMetrics) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    DashboardMetricCard(
                                        title = strings.activeStudentsCard,
                                        valueText = metrics.activeStudentCount.toString(),
                                        subtitle = "Total Roster: ${students.size}",
                                        icon = Icons.Default.Groups,
                                        accentBg = StatusOverpaidBg,
                                        accentFg = StatusOverpaidText,
                                        testTag = "metric_active_students",
                                        onClick = onNavigateToStudents,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    DashboardMetricCard(
                                        title = strings.currentMonthCollectionCard,
                                        valueText = "$currency${metrics.currentMonthCollected}",
                                        subtitle = "${strings.billingMonthTag}: ${metrics.currentBillingMonth}",
                                        icon = Icons.Default.AccountBalanceWallet,
                                        accentBg = StatusPaidBg,
                                        accentFg = StatusPaidText,
                                        testTag = "metric_current_month_collection",
                                        onClick = onNavigateToFees,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    DashboardMetricCard(
                                        title = strings.studentsWithDuesCard,
                                        valueText = metrics.studentsWithOutstandingDuesCount.toString(),
                                        subtitle = "Due Total: $currency${metrics.currentMonthOutstandingDue}",
                                        icon = Icons.Default.WarningAmber,
                                        accentBg = StatusDueBg,
                                        accentFg = StatusDueText,
                                        testTag = "metric_students_with_dues",
                                        onClick = onNavigateToFees,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    DashboardMetricCard(
                                        title = strings.todayActualReceiptsCard,
                                        valueText = "$currency${metrics.todayActualReceiptsTotal}",
                                        subtitle = "${strings.paidOnTag}: ${metrics.todayDate}",
                                        icon = Icons.Default.CalendarToday,
                                        accentBg = StatusPartialBg,
                                        accentFg = StatusPartialText,
                                        testTag = "metric_today_receipts",
                                        onClick = onNavigateToFees,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        DashboardMetricCard(
                                            title = strings.activeStudentsCard,
                                            valueText = metrics.activeStudentCount.toString(),
                                            subtitle = "Total Roster: ${students.size}",
                                            icon = Icons.Default.Groups,
                                            accentBg = StatusOverpaidBg,
                                            accentFg = StatusOverpaidText,
                                            testTag = "metric_active_students",
                                            onClick = onNavigateToStudents,
                                            modifier = Modifier.weight(1f)
                                        )
                                        DashboardMetricCard(
                                            title = strings.currentMonthCollectionCard,
                                            valueText = "$currency${metrics.currentMonthCollected}",
                                            subtitle = "${strings.billingMonthTag}: ${metrics.currentBillingMonth}",
                                            icon = Icons.Default.AccountBalanceWallet,
                                            accentBg = StatusPaidBg,
                                            accentFg = StatusPaidText,
                                            testTag = "metric_current_month_collection",
                                            onClick = onNavigateToFees,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        DashboardMetricCard(
                                            title = strings.studentsWithDuesCard,
                                            valueText = metrics.studentsWithOutstandingDuesCount.toString(),
                                            subtitle = "Due Total: $currency${metrics.currentMonthOutstandingDue}",
                                            icon = Icons.Default.WarningAmber,
                                            accentBg = StatusDueBg,
                                            accentFg = StatusDueText,
                                            testTag = "metric_students_with_dues",
                                            onClick = onNavigateToFees,
                                            modifier = Modifier.weight(1f)
                                        )
                                        DashboardMetricCard(
                                            title = strings.todayActualReceiptsCard,
                                            valueText = "$currency${metrics.todayActualReceiptsTotal}",
                                            subtitle = "${strings.paidOnTag}: ${metrics.todayDate}",
                                            icon = Icons.Default.CalendarToday,
                                            accentBg = StatusPartialBg,
                                            accentFg = StatusPartialText,
                                            testTag = "metric_today_receipts",
                                            onClick = onNavigateToFees,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                // Quick Classroom Actions Row
                item(key = "dashboard_quick_actions") {
                    AdaptiveActionRow(
                        spacing = 10.dp,
                        minSideBySideWidth = 330.dp,
                        firstAction = { btnModifier ->
                            FilledTonalButton(
                                onClick = onNavigateToStudents,
                                modifier = btnModifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_add_student_button")
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.addStudentButton, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        secondAction = { btnModifier ->
                            FilledTonalButton(
                                onClick = onNavigateToFees,
                                modifier = btnModifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_record_fee_button")
                            ) {
                                Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.recordInstallmentButton, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    )
                }

                // 5 Most Recent Payments Header
                item(key = "dashboard_recent_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = strings.recentFivePaymentsTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(
                            imageVector = Icons.Default.Assessment,
                            contentDescription = strings.navReports,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onNavigateToReports() }
                                .padding(6.dp)
                        )
                    }
                }

                if (metrics.recentFivePayments.isEmpty()) {
                    item(key = "dashboard_recent_empty") {
                        EmptyStateCard(
                            icon = Icons.Default.ReceiptLong,
                            title = strings.noPaymentsYet,
                            subtitle = "Installments recorded on the Fees screen appear here ordered by actual payment date.",
                            actionLabel = strings.navFees,
                            onActionClick = onNavigateToFees
                        )
                    }
                } else {
                    items(metrics.recentFivePayments, key = { it.id }) { payment ->
                        RecentPaymentRowCard(
                            payment = payment,
                            currencySymbol = currency,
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
    }
}

@Composable
private fun DashboardMetricCard(
    title: String,
    valueText: String,
    subtitle: String,
    icon: ImageVector,
    accentBg: Color,
    accentFg: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .clickable { onClick() }
            .testTag(testTag)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentBg)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentFg,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RecentPaymentRowCard(
    payment: PaymentRecord,
    currencySymbol: String,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val modeLabel = strings.paymentModeLabel(PaymentMode.fromRaw(payment.mode))

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("recent_payment_item_${payment.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = buildString {
                        if (payment.studentRollSnapshot.isNotBlank()) {
                            append("#${payment.studentRollSnapshot} • ")
                        }
                        append(payment.studentNameSnapshot.ifBlank { "Student" })
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${strings.billingMonthTag}: ${payment.billingMonth}  •  ${strings.paidOnTag}: ${payment.paymentDate}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (payment.note.isNotBlank()) {
                    Text(
                        text = payment.note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "$currencySymbol${payment.amount}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = StatusPaidText
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    color = StatusPaidBg,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = modeLabel,
                        color = StatusPaidText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
