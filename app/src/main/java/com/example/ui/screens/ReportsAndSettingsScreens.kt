package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.R
import com.example.domain.BillingCalculator
import com.example.domain.CsvExporter
import com.example.domain.PdfReportGenerator
import com.example.i18n.LocalAppStrings
import com.example.model.AppLanguage
import com.example.model.PaymentRecord
import com.example.model.Student
import com.example.model.TeacherProfile
import com.example.model.UiState
import com.example.ui.components.AdaptiveActionRow
import com.example.ui.components.AvatarThumbnail
import com.example.ui.components.BillingMonthSelector
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.LoadingStateBox
import com.example.ui.theme.ContentStateBucket
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.StatusDueBg
import com.example.ui.theme.StatusDueText
import com.example.ui.theme.StatusPaidBg
import com.example.ui.theme.StatusPaidText
import com.example.ui.theme.contentStateBucketFor
import com.example.ui.theme.rememberAnimatorDurationScale
import com.example.util.FileExportHelper
import com.example.util.ImageUtils
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportsScreen(
    teacherProfile: TeacherProfile?,
    studentsState: UiState<List<Student>>,
    paymentsState: UiState<List<PaymentRecord>>,
    selectedBillingMonth: String,
    currentLocalMonth: String,
    todayDate: String,
    onShiftMonth: (Int) -> Unit,
    onRetryLoad: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val currency = teacherProfile?.currencySymbol?.ifBlank { "₹" } ?: "₹"
    val dueDay = (teacherProfile?.monthlyDueDay ?: 10L).toInt().coerceIn(1, 31)

    var exportFeedback by rememberSaveable { mutableStateOf<String?>(null) }
    var exportError by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }

    // SAF CreateDocument launcher so teacher can save PDF or CSV directly to any device folder with zero storage permissions
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri: Uri? ->
        val src = pendingSaveFile
        if (destUri != null && src != null && src.exists()) {
            try {
                context.contentResolver.openOutputStream(destUri)?.use { out ->
                    src.inputStream().use { input -> input.copyTo(out) }
                }
                exportFeedback = "Saved ${src.name} to device."
                exportError = null
            } catch (e: Exception) {
                exportError = e.localizedMessage ?: "Failed to save file."
            }
        }
    }

    val animatorScale = rememberAnimatorDurationScale()
    val listState = rememberLazyListState()
    val stateBucket = contentStateBucketFor(studentsState, paymentsState)

    AnimatedContent(
        targetState = stateBucket,
        transitionSpec = {
            MotionTokens.tabFadeEnter(animatorScale) togetherWith
                MotionTokens.tabFadeExit(animatorScale)
        },
        modifier = modifier,
        label = "reports_state_transition"
    ) { bucket ->
        when (bucket) {
            ContentStateBucket.LOADING -> {
                LoadingStateBox(label = "Preparing reports...")
            }
            ContentStateBucket.ERROR -> {
                val errMsg = (studentsState as? UiState.Error)?.message
                    ?: (paymentsState as? UiState.Error)?.message
                    ?: "Failed to load reports"
                ErrorStateCard(
                    message = errMsg,
                    onRetry = onRetryLoad
                )
            }
            else -> {
                val students = (studentsState as? UiState.Success)?.data.orEmpty()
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

                Column(modifier = Modifier.fillMaxSize()) {
                    AnimatedVisibility(
                        visible = !exportFeedback.isNullOrBlank(),
                        enter = MotionTokens.inlineExpandEnter(animatorScale),
                        exit = MotionTokens.inlineShrinkExit(animatorScale)
                    ) {
                        Surface(
                            color = StatusPaidBg,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                .testTag("export_success_banner")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusPaidText)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = exportFeedback.orEmpty(),
                                    color = StatusPaidText,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = !exportError.isNullOrBlank(),
                        enter = MotionTokens.inlineExpandEnter(animatorScale),
                        exit = MotionTokens.inlineShrinkExit(animatorScale)
                    ) {
                        Surface(
                            color = StatusDueBg,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = exportError.orEmpty(),
                                color = StatusDueText,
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
                            .testTag("reports_list")
                    ) {
                        // Month Selector Card for Monthly Fee Report
                        item(key = "reports_month_selector") {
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
                                    BillingMonthSelector(
                                        billingMonth = selectedBillingMonth,
                                        onShiftMonth = onShiftMonth,
                                        prevTestTag = "reports_prev_month_button",
                                        nextTestTag = "reports_next_month_button",
                                        monthLabelTestTag = "reports_billing_month_label"
                                    )

                                    HorizontalDivider()

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Students: ${ledger.eligibleRows.size}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "Expected: $currency${ledger.totalExpected}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "Collected: $currency${ledger.totalCollectedAll}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StatusPaidText
                                        )
                                        Text(
                                            text = "Due: $currency${ledger.totalOutstandingDue}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StatusDueText
                                        )
                                    }
                                }
                            }
                        }

                // 1. Paginated Monthly Fee Report PDF
                item {
                    ReportActionCard(
                        icon = Icons.Default.PictureAsPdf,
                        title = "${strings.monthlyFeeReportTitle} ($selectedBillingMonth)",
                        description = strings.monthlyFeeReportDesc,
                        primaryActionLabel = strings.generatePdfButton,
                        secondaryActionLabel = "Open / Save PDF",
                        primaryTestTag = "generate_monthly_pdf_button",
                        secondaryTestTag = "save_monthly_pdf_button",
                        onPrimaryClick = {
                            try {
                                val outFile = File(
                                    FileExportHelper.getExportsDir(context),
                                    "Monthly_Fee_Report_${selectedBillingMonth}.pdf"
                                )
                                val result = PdfReportGenerator.generateMonthlyFeeReportPdf(
                                    outputFile = outFile,
                                    teacher = teacherProfile,
                                    ledger = ledger,
                                    generatedDate = todayDate
                                )
                                exportFeedback = "Generated ${result.file.name} (${result.pageCount} page(s))."
                                exportError = null
                                FileExportHelper.shareFile(
                                    context,
                                    result.file,
                                    "application/pdf",
                                    "Share Monthly Fee Report PDF"
                                )
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to generate Monthly Fee PDF."
                            }
                        },
                        onSecondaryClick = {
                            try {
                                val outFile = File(
                                    FileExportHelper.getExportsDir(context),
                                    "Monthly_Fee_Report_${selectedBillingMonth}.pdf"
                                )
                                val result = PdfReportGenerator.generateMonthlyFeeReportPdf(
                                    outputFile = outFile,
                                    teacher = teacherProfile,
                                    ledger = ledger,
                                    generatedDate = todayDate
                                )
                                pendingSaveFile = result.file
                                exportFeedback = "Generated ${result.file.name} (${result.pageCount} page(s))."
                                exportError = null
                                createDocumentLauncher.launch(result.file.name)
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to save Monthly Fee PDF."
                            }
                        }
                    )
                }

                // 2. Paginated Active Student Master List PDF
                item {
                    val activeCount = remember(students, currentLocalMonth) {
                        students.count { BillingCalculator.isStudentActiveInMonth(it, currentLocalMonth) }
                    }
                    ReportActionCard(
                        icon = Icons.Default.Description,
                        title = "${strings.activeStudentsReportTitle} ($activeCount Active)",
                        description = strings.activeStudentsReportDesc,
                        primaryActionLabel = strings.generatePdfButton,
                        secondaryActionLabel = "Save PDF to Device",
                        primaryTestTag = "generate_master_list_pdf_button",
                        secondaryTestTag = "save_master_list_pdf_button",
                        onPrimaryClick = {
                            try {
                                val outFile = File(
                                    FileExportHelper.getExportsDir(context),
                                    "Active_Students_Master_List_${todayDate}.pdf"
                                )
                                val result = PdfReportGenerator.generateActiveStudentMasterListPdf(
                                    outputFile = outFile,
                                    teacher = teacherProfile,
                                    students = students,
                                    generatedDate = todayDate,
                                    billingMonth = currentLocalMonth
                                )
                                exportFeedback = "Generated ${result.file.name} (${result.pageCount} page(s))."
                                exportError = null
                                FileExportHelper.shareFile(
                                    context,
                                    result.file,
                                    "application/pdf",
                                    "Share Active Student Master List PDF"
                                )
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to generate Active Students PDF."
                            }
                        },
                        onSecondaryClick = {
                            try {
                                val outFile = File(
                                    FileExportHelper.getExportsDir(context),
                                    "Active_Students_Master_List_${todayDate}.pdf"
                                )
                                val result = PdfReportGenerator.generateActiveStudentMasterListPdf(
                                    outputFile = outFile,
                                    teacher = teacherProfile,
                                    students = students,
                                    generatedDate = todayDate,
                                    billingMonth = currentLocalMonth
                                )
                                pendingSaveFile = result.file
                                exportFeedback = "Generated ${result.file.name} (${result.pageCount} page(s))."
                                exportError = null
                                createDocumentLauncher.launch(result.file.name)
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to save Active Students PDF."
                            }
                        }
                    )
                }

                // 3. UTF-8 Students CSV Export
                item {
                    ReportActionCard(
                        icon = Icons.Default.TableChart,
                        title = "${strings.exportStudentsCsvTitle} (${students.size} Records)",
                        description = "UTF-8 CSV preserving leading zeroes in roll numbers and guardian phone numbers.",
                        primaryActionLabel = strings.exportCsvButton,
                        secondaryActionLabel = "Save CSV to Device",
                        primaryTestTag = "export_students_csv_button",
                        secondaryTestTag = "save_students_csv_button",
                        onPrimaryClick = {
                            try {
                                val csv = CsvExporter.generateStudentsCsv(students)
                                val file = FileExportHelper.writeUtf8File(
                                    context,
                                    "students_directory_${todayDate}.csv",
                                    csv
                                )
                                exportFeedback = "Exported ${file.name} (${students.size} students)."
                                exportError = null
                                FileExportHelper.shareFile(context, file, "text/csv", "Share Students CSV")
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to export Students CSV."
                            }
                        },
                        onSecondaryClick = {
                            try {
                                val csv = CsvExporter.generateStudentsCsv(students)
                                val file = FileExportHelper.writeUtf8File(
                                    context,
                                    "students_directory_${todayDate}.csv",
                                    csv
                                )
                                pendingSaveFile = file
                                exportFeedback = "Prepared ${file.name}."
                                exportError = null
                                createDocumentLauncher.launch(file.name)
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to save Students CSV."
                            }
                        }
                    )
                }

                // 4. UTF-8 Payments CSV Export
                item {
                    val studentsById = remember(students) { students.associateBy { it.id } }
                    ReportActionCard(
                        icon = Icons.Default.TableChart,
                        title = "${strings.exportPaymentsCsvTitle} (${payments.size} Installments)",
                        description = "UTF-8 CSV of all installments using saved student-name snapshots when a student record is unavailable.",
                        primaryActionLabel = strings.exportCsvButton,
                        secondaryActionLabel = "Save CSV to Device",
                        primaryTestTag = "export_payments_csv_button",
                        secondaryTestTag = "save_payments_csv_button",
                        onPrimaryClick = {
                            try {
                                val csv = CsvExporter.generatePaymentsCsv(payments, studentsById)
                                val file = FileExportHelper.writeUtf8File(
                                    context,
                                    "fee_payments_${todayDate}.csv",
                                    csv
                                )
                                exportFeedback = "Exported ${file.name} (${payments.size} installments)."
                                exportError = null
                                FileExportHelper.shareFile(context, file, "text/csv", "Share Payments CSV")
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to export Payments CSV."
                            }
                        },
                        onSecondaryClick = {
                            try {
                                val csv = CsvExporter.generatePaymentsCsv(payments, studentsById)
                                val file = FileExportHelper.writeUtf8File(
                                    context,
                                    "fee_payments_${todayDate}.csv",
                                    csv
                                )
                                pendingSaveFile = file
                                exportFeedback = "Prepared ${file.name}."
                                exportError = null
                                createDocumentLauncher.launch(file.name)
                            } catch (e: Exception) {
                                exportError = e.localizedMessage ?: "Failed to save Payments CSV."
                            }
                        }
                    )
                }
            }
            }
        }
    }
    }
}

@Composable
private fun ReportActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    primaryActionLabel: String,
    secondaryActionLabel: String,
    primaryTestTag: String,
    secondaryTestTag: String,
    onPrimaryClick: () -> Unit,
    onSecondaryClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AdaptiveActionRow(
                spacing = 8.dp,
                minSideBySideWidth = 330.dp,
                firstAction = { btnModifier ->
                    Button(
                        onClick = onPrimaryClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = btnModifier
                            .heightIn(min = 48.dp)
                            .testTag(primaryTestTag)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = primaryActionLabel,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                secondAction = { btnModifier ->
                    OutlinedButton(
                        onClick = onSecondaryClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = btnModifier
                            .heightIn(min = 48.dp)
                            .testTag(secondaryTestTag)
                    ) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = secondaryActionLabel,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    teacherProfile: TeacherProfile?,
    currentLanguage: AppLanguage,
    onLanguageChanged: (AppLanguage) -> Unit,
    onSaveSettings: (
        name: String,
        mobile: String,
        centreName: String,
        address: String,
        tagline: String,
        profilePhotoBase64: String,
        bannerBase64: String,
        currencySymbol: String,
        defaultMonthlyFee: Long,
        monthlyDueDay: Long,
        language: AppLanguage,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current

    var name by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.name ?: "")
    }
    var mobile by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.mobile ?: "")
    }
    var centreName by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.centreName ?: "")
    }
    var address by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.address ?: "")
    }
    var tagline by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.tagline ?: "")
    }
    var profilePhotoBase64 by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.profilePhotoBase64 ?: "")
    }
    var bannerBase64 by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.bannerBase64 ?: "")
    }
    var currencySymbol by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf(teacherProfile?.currencySymbol?.ifBlank { "₹" } ?: "₹")
    }
    // Saved default fee of 0 stays 0
    var defaultMonthlyFeeText by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf((teacherProfile?.defaultMonthlyFee ?: 0L).toString())
    }
    var monthlyDueDayText by rememberSaveable(teacherProfile?.uid) {
        mutableStateOf((teacherProfile?.monthlyDueDay ?: 10L).toString())
    }
    var selectedLang by rememberSaveable(currentLanguage) {
        mutableStateOf(currentLanguage)
    }

    var isSaving by rememberSaveable { mutableStateOf(false) }
    var feedbackMsg by rememberSaveable { mutableStateOf<String?>(null) }
    var errorMsg by rememberSaveable { mutableStateOf<String?>(null) }

    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val profileGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            ImageUtils.processAndCompressImage(context, uri, cropSquare = true).fold(
                onSuccess = { profilePhotoBase64 = it },
                onFailure = { errorMsg = it.localizedMessage ?: "Failed to process profile photo" }
            )
        }
    }

    val bannerGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            ImageUtils.processAndCompressImage(context, uri, cropSquare = false, maxDimension = 640, maxBytes = 100_000).fold(
                onSuccess = { bannerBase64 = it },
                onFailure = { errorMsg = it.localizedMessage ?: "Failed to process banner image" }
            )
        }
    }

    val profileCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            ImageUtils.processAndCompressImage(context, uri, cropSquare = true).fold(
                onSuccess = { profilePhotoBase64 = it },
                onFailure = { errorMsg = it.localizedMessage ?: "Failed to process camera photo" }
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
                profileCameraLauncher.launch(uri)
            } catch (e: Exception) {
                errorMsg = e.localizedMessage
            }
        } else {
            errorMsg = "Camera permission denied."
        }
    }

    val bannerBitmap = remember(bannerBase64) { ImageUtils.decodeBase64ToBitmap(bannerBase64) }
    val animatorScale = rememberAnimatorDurationScale()
    val listState = rememberLazyListState()

    Column(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = !feedbackMsg.isNullOrBlank(),
            enter = MotionTokens.inlineExpandEnter(animatorScale),
            exit = MotionTokens.inlineShrinkExit(animatorScale)
        ) {
            Surface(
                color = StatusPaidBg,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("settings_saved_banner")
            ) {
                Text(
                    text = feedbackMsg.orEmpty(),
                    color = StatusPaidText,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = !errorMsg.isNullOrBlank(),
            enter = MotionTokens.inlineExpandEnter(animatorScale),
            exit = MotionTokens.inlineShrinkExit(animatorScale)
        ) {
            Surface(
                color = StatusDueBg,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = errorMsg.orEmpty(),
                    color = StatusDueText,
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
                .testTag("settings_list")
        ) {

        // Language Selection Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = strings.appLanguageLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = selectedLang == lang,
                                onClick = {
                                    selectedLang = lang
                                    onLanguageChanged(lang)
                                },
                                label = { Text(lang.nativeLabel) },
                                modifier = Modifier.testTag("settings_lang_${lang.code}")
                            )
                        }
                    }
                }
            }
        }

        // Profile Photo & Centre Banner Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Profile Photo & Centre Banner",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AvatarThumbnail(
                            base64Photo = profilePhotoBase64,
                            fallbackText = name.ifBlank { "T" },
                            size = 64.dp
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.CAMERA
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            val file = FileExportHelper.getCameraCaptureFile(context)
                                            val uri = FileExportHelper.getUriForFile(context, file)
                                            pendingCameraUri = uri
                                            profileCameraLauncher.launch(uri)
                                        } else {
                                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(strings.capturePhotoButton)
                                }
                                OutlinedButton(
                                    onClick = {
                                        profileGalleryLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                ) {
                                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(strings.chooseGalleryButton)
                                }
                            }
                            AnimatedVisibility(
                                visible = profilePhotoBase64.isNotBlank(),
                                enter = MotionTokens.inlineExpandEnter(animatorScale),
                                exit = MotionTokens.inlineShrinkExit(animatorScale)
                            ) {
                                TextButton(onClick = { profilePhotoBase64 = "" }) {
                                    Text(strings.removePhotoButton, color = StatusDueText)
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    AnimatedVisibility(
                        visible = bannerBitmap != null,
                        enter = MotionTokens.inlineExpandEnter(animatorScale),
                        exit = MotionTokens.inlineShrinkExit(animatorScale)
                    ) {
                        if (bannerBitmap != null) {
                            Image(
                                bitmap = bannerBitmap.asImageBitmap(),
                                contentDescription = "Centre Banner",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(100.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                bannerGalleryLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (bannerBase64.isBlank()) "Choose Centre Banner" else "Replace Banner")
                        }
                        if (bannerBase64.isNotBlank()) {
                            TextButton(onClick = { bannerBase64 = "" }) {
                                Text("Remove Banner", color = StatusDueText)
                            }
                        }
                    }
                }
            }
        }

        // Teacher & Centre Details Form Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(strings.teacherNameLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_name_input")
                    )

                    OutlinedTextField(
                        value = mobile,
                        onValueChange = { mobile = it },
                        label = { Text(strings.mobileNumberLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_mobile_input")
                    )

                    OutlinedTextField(
                        value = centreName,
                        onValueChange = { centreName = it },
                        label = { Text(strings.centreNameLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_centre_input")
                    )

                    OutlinedTextField(
                        value = tagline,
                        onValueChange = { tagline = it },
                        label = { Text(strings.centreTaglineLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_tagline_input")
                    )

                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text(strings.addressOptionalLabel) },
                        maxLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_address_input")
                    )

                    AdaptiveActionRow(
                        spacing = 10.dp,
                        minSideBySideWidth = 310.dp,
                        firstAction = { fieldModifier ->
                            OutlinedTextField(
                                value = currencySymbol,
                                onValueChange = { currencySymbol = it },
                                label = { Text(strings.currencySymbolLabel) },
                                singleLine = true,
                                modifier = fieldModifier.testTag("settings_currency_input")
                            )
                        },
                        secondAction = { fieldModifier ->
                            OutlinedTextField(
                                value = defaultMonthlyFeeText,
                                onValueChange = { defaultMonthlyFeeText = it },
                                label = { Text(strings.defaultMonthlyFeeLabel) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = fieldModifier.testTag("settings_default_fee_input")
                            )
                        }
                    )

                    OutlinedTextField(
                        value = monthlyDueDayText,
                        onValueChange = { monthlyDueDayText = it },
                        label = { Text(strings.monthlyDueDayLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_due_day_input")
                    )

                    Button(
                        onClick = {
                            val defaultFee = defaultMonthlyFeeText.trim().toLongOrNull()
                            val dueDay = monthlyDueDayText.trim().toLongOrNull()
                            when {
                                name.trim().isEmpty() -> errorMsg = "Teacher name is required."
                                mobile.trim().isEmpty() -> errorMsg = "Mobile number is required."
                                centreName.trim().isEmpty() -> errorMsg = "Centre name is required."
                                currencySymbol.trim().isEmpty() -> errorMsg = "Currency symbol is required."
                                defaultFee == null || defaultFee < 0L -> errorMsg = "Default monthly fee must be 0 or greater."
                                dueDay == null || dueDay !in 1L..31L -> errorMsg = "Monthly due day must be between 1 and 31."
                                else -> {
                                    isSaving = true
                                    errorMsg = null
                                    feedbackMsg = null
                                    onSaveSettings(
                                        name.trim(),
                                        mobile.trim(),
                                        centreName.trim(),
                                        address.trim(),
                                        tagline.trim(),
                                        profilePhotoBase64,
                                        bannerBase64,
                                        currencySymbol.trim(),
                                        defaultFee,
                                        dueDay,
                                        selectedLang
                                    ) { res ->
                                        isSaving = false
                                        res.fold(
                                            onSuccess = { feedbackMsg = strings.settingsSavedSuccess },
                                            onFailure = { err -> errorMsg = err.localizedMessage ?: "Failed to save settings." }
                                        )
                                    }
                                }
                            }
                        },
                        enabled = !isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("settings_save_button")
                    ) {
                        Text(strings.saveSettingsButton, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = onSignOut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("settings_sign_out_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.signOutButton)
                    }
                }
            }
        }

        // About App Section
        item(key = "settings_about_card") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_about_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = strings.aboutAppTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.fee_tracker_logo),
                            contentDescription = strings.appName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(
                                    width = 1.dp,
                                    color = Color(0xFF096565).copy(alpha = 0.25f),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .testTag("settings_about_logo")
                        )
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = strings.appName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("settings_about_app_name")
                            )
                            Text(
                                text = "${strings.versionLabel} ${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = strings.aboutAppDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        }
    }
}
