package com.example.ui

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.FeeTrackerDataSource
import com.example.data.InMemoryPendingPaymentStore
import com.example.data.PendingPaymentStore
import com.example.domain.BillingCalculator
import com.example.domain.DashboardMetrics
import com.example.domain.MonthlyLedgerSummary
import com.example.model.AdminConfig
import com.example.model.AppLanguage
import com.example.model.ApprovalStatus
import com.example.model.ApprovedEmailRecord
import com.example.model.PaymentCommitResult
import com.example.model.PaymentMode
import com.example.model.PaymentRecord
import com.example.model.PaymentSubmissionState
import com.example.model.PendingPaymentIntent
import com.example.model.Student
import com.example.model.TeacherProfile
import com.example.model.UiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

private val Context.languageDataStore by preferencesDataStore(name = "fee_tracker_prefs")

class LanguagePreferencesManager(private val context: Context) {
    private val KEY_LANGUAGE = stringPreferencesKey("app_language")

    suspend fun saveLanguage(code: String) {
        context.languageDataStore.edit { prefs ->
            prefs[KEY_LANGUAGE] = code
        }
    }
}

data class PendingInstallmentDraft(
    val requestId: String = newPaymentRequestId(),
    val studentId: String = "",
    val studentNameSnapshot: String = "",
    val studentRollSnapshot: String = "",
    val billingMonth: String = BillingCalculator.currentLocalMonth(),
    val amountText: String = "",
    val paymentDate: String = BillingCalculator.currentLocalDate(),
    val mode: PaymentMode = PaymentMode.CASH,
    val note: String = "",
    val submissionState: PaymentSubmissionState = PaymentSubmissionState.IDLE,
    val statusMessage: String = "",
    val conflictDetails: String = "",
    val isPersistedPendingIntent: Boolean = false
)

private fun newPaymentRequestId(): String =
    "req_${UUID.randomUUID().toString().replace("-", "")}"

class FeeTrackerViewModel(
    private val repository: FeeTrackerDataSource,
    private val uid: String,
    private val email: String,
    private val isEmailVerified: Boolean,
    private val pendingPaymentStore: PendingPaymentStore = InMemoryPendingPaymentStore()
) : ViewModel() {

    val normalizedEmail: String = AdminConfig.normalizeEmail(email)
    val isVerifiedAdmin: Boolean = AdminConfig.isVerifiedAdmin(normalizedEmail, isEmailVerified)

    private val _profileState = MutableStateFlow<UiState<TeacherProfile?>>(UiState.Loading)
    val profileState: StateFlow<UiState<TeacherProfile?>> = _profileState.asStateFlow()

    private val _approvalState = MutableStateFlow<UiState<ApprovedEmailRecord?>>(UiState.Loading)
    val approvalState: StateFlow<UiState<ApprovedEmailRecord?>> = _approvalState.asStateFlow()

    private val _studentsState = MutableStateFlow<UiState<List<Student>>>(UiState.Loading)
    val studentsState: StateFlow<UiState<List<Student>>> = _studentsState.asStateFlow()

    private val _paymentsState = MutableStateFlow<UiState<List<PaymentRecord>>>(UiState.Loading)
    val paymentsState: StateFlow<UiState<List<PaymentRecord>>> = _paymentsState.asStateFlow()

    private val _adminTeachersState = MutableStateFlow<UiState<List<TeacherProfile>>>(UiState.Loading)
    val adminTeachersState: StateFlow<UiState<List<TeacherProfile>>> = _adminTeachersState.asStateFlow()

    private val _adminApprovalsState = MutableStateFlow<UiState<List<ApprovedEmailRecord>>>(UiState.Loading)
    val adminApprovalsState: StateFlow<UiState<List<ApprovedEmailRecord>>> = _adminApprovalsState.asStateFlow()

    private val _currentLocalDate = MutableStateFlow(BillingCalculator.currentLocalDate())
    val currentLocalDate: StateFlow<String> = _currentLocalDate.asStateFlow()

    private val _currentLocalMonth = MutableStateFlow(BillingCalculator.currentLocalMonth())
    val currentLocalMonth: StateFlow<String> = _currentLocalMonth.asStateFlow()

    private val _selectedBillingMonth = MutableStateFlow(BillingCalculator.currentLocalMonth())
    val selectedBillingMonth: StateFlow<String> = _selectedBillingMonth.asStateFlow()

    private val _selectedLanguage = MutableStateFlow(AppLanguage.ENGLISH)
    val selectedLanguage: StateFlow<AppLanguage> = _selectedLanguage.asStateFlow()

    private val _paymentDraft = MutableStateFlow(PendingInstallmentDraft())
    val paymentDraft: StateFlow<PendingInstallmentDraft> = _paymentDraft.asStateFlow()

    private val _unresolvedPaymentIntents = MutableStateFlow<List<PendingPaymentIntent>>(emptyList())
    val unresolvedPaymentIntents: StateFlow<List<PendingPaymentIntent>> = _unresolvedPaymentIntents.asStateFlow()

    private val _actionBannerMessage = MutableStateFlow<String?>(null)
    val actionBannerMessage: StateFlow<String?> = _actionBannerMessage.asStateFlow()

    private val isSubmissionInFlight = AtomicBoolean(false)

    private var profileJob: Job? = null
    private var approvalJob: Job? = null
    private var workspaceListenersJob: Job? = null
    private var adminListenersJob: Job? = null

    init {
        if (uid.isNotBlank()) {
            startCoreIdentityListeners()
            restorePendingPaymentIntents()
        }
    }

    fun clearBannerMessage() {
        _actionBannerMessage.value = null
    }

    fun setLanguage(language: AppLanguage) {
        _selectedLanguage.value = language
    }

    fun refreshLocalDateAndMonth(
        date: String = BillingCalculator.currentLocalDate(),
        month: String = BillingCalculator.currentLocalMonth()
    ) {
        val previousMonth = _currentLocalMonth.value
        if (_currentLocalDate.value != date) {
            _currentLocalDate.value = date
        }
        if (previousMonth != month) {
            _currentLocalMonth.value = month
            if (_selectedBillingMonth.value == previousMonth) {
                _selectedBillingMonth.value = month
            }
        }
    }

    fun selectBillingMonth(month: String) {
        if (BillingCalculator.isValidMonth(month)) {
            _selectedBillingMonth.value = month
        }
    }

    fun shiftSelectedBillingMonth(delta: Int) {
        _selectedBillingMonth.value = BillingCalculator.shiftMonth(_selectedBillingMonth.value, delta)
    }

    /**
     * Evaluates whether the current teacher is approved to open their workspace:
     * - Either they are one of the two verified administrators, OR
     * - Their email is verified AND `approved_emails/{normalizedEmail}.status == APPROVED`.
     */
    fun isWorkspaceUnlocked(
        profile: TeacherProfile?,
        approvalRecord: ApprovedEmailRecord?,
        emailVerifiedNow: Boolean = isEmailVerified
    ): Boolean {
        if (!emailVerifiedNow) return false
        if (AdminConfig.isVerifiedAdmin(normalizedEmail, emailVerifiedNow)) return true
        val approvalStatus = approvalRecord?.approvalStatus
        if (approvalStatus == ApprovalStatus.APPROVED) return true
        return false
    }

    fun effectiveApprovalStatus(
        profile: TeacherProfile?,
        approvalRecord: ApprovedEmailRecord?,
        emailVerifiedNow: Boolean = isEmailVerified
    ): ApprovalStatus {
        if (AdminConfig.isVerifiedAdmin(normalizedEmail, emailVerifiedNow)) {
            return ApprovalStatus.APPROVED
        }
        val fromApprovalDoc = approvalRecord?.approvalStatus
        val fromProfileDoc = profile?.approvalStatus
        return when {
            fromApprovalDoc == ApprovalStatus.REVOKED || fromProfileDoc == ApprovalStatus.REVOKED -> ApprovalStatus.REVOKED
            fromApprovalDoc == ApprovalStatus.REJECTED || fromProfileDoc == ApprovalStatus.REJECTED -> ApprovalStatus.REJECTED
            fromApprovalDoc == ApprovalStatus.APPROVED -> ApprovalStatus.APPROVED
            else -> ApprovalStatus.PENDING
        }
    }

    fun startCoreIdentityListeners() {
        profileJob?.cancel()
        approvalJob?.cancel()

        profileJob = viewModelScope.launch {
            repository.observeTeacherProfile(uid)
                .catch { error ->
                    val firestoreError = unwrapFirestoreException(error)
                    if (firestoreError == null && error is CancellationException) throw error
                    val root = firestoreError ?: error
                    _profileState.value = UiState.Error(
                        message = root.message ?: "Failed to load teacher profile",
                        isPermissionDenied = isPermissionDenied(firestoreError)
                    )
                }
                .collect { profile ->
                    _profileState.value = UiState.Success(profile)
                    if (profile != null) {
                        _selectedLanguage.value = profile.appLanguage
                    }
                    evaluateAndSyncWorkspaceListeners()
                }
        }

        if (normalizedEmail.isNotBlank() && isEmailVerified) {
            approvalJob = viewModelScope.launch {
                repository.observeApprovalRecord(normalizedEmail)
                    .catch { error ->
                        val firestoreError = unwrapFirestoreException(error)
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        _approvalState.value = UiState.Error(
                            message = root.message ?: "Failed to check approval status",
                            isPermissionDenied = isPermissionDenied(firestoreError)
                        )
                    }
                    .collect { record ->
                        _approvalState.value = UiState.Success(record)
                        evaluateAndSyncWorkspaceListeners()
                    }
            }
        } else {
            _approvalState.value = UiState.Success(null)
        }

        if (isVerifiedAdmin) {
            startAdminListeners()
        }
    }

    private fun restorePendingPaymentIntents() {
        viewModelScope.launch {
            val loaded = try {
                pendingPaymentStore.loadForTeacher(uid)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _actionBannerMessage.value =
                    "Unable to read saved pending payments: ${err.localizedMessage ?: "Storage error"}"
                return@launch
            }

            val normalized = loaded.map { intent ->
                if (intent.submissionState == PaymentSubmissionState.SUBMITTING) {
                    val upgraded = intent.copy(
                        submissionState = PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION,
                        statusMessage = "App closed during submission. Check payment status before retrying."
                    )
                    try {
                        pendingPaymentStore.upsertIntent(upgraded)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Still expose the restored uncertain intent in memory for reconciliation
                    }
                    upgraded
                } else {
                    intent
                }
            }.filter {
                it.teacherUid == uid && it.submissionState != PaymentSubmissionState.CONFIRMED
            }
            _unresolvedPaymentIntents.value = normalized
        }
    }

    private fun evaluateAndSyncWorkspaceListeners() {
        val profile = (_profileState.value as? UiState.Success)?.data
        val approval = (_approvalState.value as? UiState.Success)?.data
        val unlocked = isWorkspaceUnlocked(profile, approval, isEmailVerified)

        if (unlocked && profile != null) {
            if (profile.approvalStatus != ApprovalStatus.APPROVED) {
                viewModelScope.launch {
                    repository.syncTeacherApprovedStatus(uid)
                }
            }
            startWorkspaceDataListenersIfNeeded()
        } else {
            stopWorkspaceDataListenersAndClear()
        }
    }

    private fun startWorkspaceDataListenersIfNeeded() {
        val hasErroredStream = _studentsState.value is UiState.Error || _paymentsState.value is UiState.Error
        if (workspaceListenersJob?.isActive == true && !hasErroredStream) return
        if (hasErroredStream) {
            workspaceListenersJob?.cancel()
            workspaceListenersJob = null
        }
        workspaceListenersJob = viewModelScope.launch {
            launch {
                repository.observeStudents(uid)
                    .catch { error ->
                        val firestoreError = unwrapFirestoreException(error)
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        _studentsState.value = UiState.Error(
                            message = root.message ?: "Failed to load students",
                            isPermissionDenied = isPermissionDenied(firestoreError)
                        )
                    }
                    .collect { students ->
                        _studentsState.value = UiState.Success(students)
                    }
            }
            launch {
                repository.observePayments(uid)
                    .catch { error ->
                        val firestoreError = unwrapFirestoreException(error)
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        _paymentsState.value = UiState.Error(
                            message = root.message ?: "Failed to load payments",
                            isPermissionDenied = isPermissionDenied(firestoreError)
                        )
                    }
                    .collect { payments ->
                        _paymentsState.value = UiState.Success(payments)
                    }
            }
        }
    }

    private fun startAdminListeners() {
        val hasErroredStream = _adminTeachersState.value is UiState.Error || _adminApprovalsState.value is UiState.Error
        if (adminListenersJob?.isActive == true && !hasErroredStream) return
        if (hasErroredStream) {
            adminListenersJob?.cancel()
            adminListenersJob = null
        }
        adminListenersJob = viewModelScope.launch {
            launch {
                repository.observeAllTeachersForAdmin()
                    .catch { error ->
                        val firestoreError = unwrapFirestoreException(error)
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        _adminTeachersState.value = UiState.Error(
                            message = root.message ?: "Failed to load teacher applications",
                            isPermissionDenied = isPermissionDenied(firestoreError)
                        )
                    }
                    .collect { list ->
                        _adminTeachersState.value = UiState.Success(list)
                    }
            }
            launch {
                repository.observeAllApprovalsForAdmin()
                    .catch { error ->
                        val firestoreError = unwrapFirestoreException(error)
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        _adminApprovalsState.value = UiState.Error(
                            message = root.message ?: "Failed to load approval directory",
                            isPermissionDenied = isPermissionDenied(firestoreError)
                        )
                    }
                    .collect { list ->
                        _adminApprovalsState.value = UiState.Success(list)
                    }
            }
        }
    }

    fun stopWorkspaceDataListenersAndClear() {
        workspaceListenersJob?.cancel()
        workspaceListenersJob = null
        _studentsState.value = UiState.Loading
        _paymentsState.value = UiState.Loading
    }

    /**
     * Called strictly on explicit sign-out: detaches listeners, wipes in-memory workspace state,
     * and clears locally persisted pending payment intents so another account can never view them.
     */
    suspend fun signOutAndClearLocalData() {
        withContext(NonCancellable) {
            detachAllListenersAndClearWorkspace()
            pendingPaymentStore.clearForTeacher(uid)
            pendingPaymentStore.clearAll()
        }
    }

    fun detachAllListenersAndClearWorkspace() {
        profileJob?.cancel()
        approvalJob?.cancel()
        workspaceListenersJob?.cancel()
        adminListenersJob?.cancel()
        profileJob = null
        approvalJob = null
        workspaceListenersJob = null
        adminListenersJob = null
        _profileState.value = UiState.Loading
        _approvalState.value = UiState.Loading
        _studentsState.value = UiState.Loading
        _paymentsState.value = UiState.Loading
        _adminTeachersState.value = UiState.Loading
        _adminApprovalsState.value = UiState.Loading
        _unresolvedPaymentIntents.value = emptyList()
        _paymentDraft.value = PendingInstallmentDraft()
    }

    override fun onCleared() {
        super.onCleared()
        // Note: onCleared also runs on configuration/process changes; do NOT delete PendingPaymentStore here.
        // Only cancel coroutine jobs and clear memory references.
        profileJob?.cancel()
        approvalJob?.cancel()
        workspaceListenersJob?.cancel()
        adminListenersJob?.cancel()
    }

    fun completeTeacherProfile(
        name: String,
        mobile: String,
        centreName: String,
        address: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val approval = (_approvalState.value as? UiState.Success)?.data
            val isPreApprovedOrAdmin = isVerifiedAdmin ||
                (isEmailVerified && approval?.approvalStatus == ApprovalStatus.APPROVED)
            val result = repository.createOrCompleteTeacherProfile(
                uid = uid,
                email = normalizedEmail,
                name = name,
                mobile = mobile,
                centreName = centreName,
                address = address,
                language = _selectedLanguage.value.code,
                isPreApprovedOrAdmin = isPreApprovedOrAdmin
            )
            onResult(result)
        }
    }

    fun saveSettings(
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
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            _selectedLanguage.value = language
            val result = repository.updateTeacherSettings(
                uid = uid,
                name = name,
                mobile = mobile,
                centreName = centreName,
                address = address,
                tagline = tagline,
                profilePhotoBase64 = profilePhotoBase64,
                bannerBase64 = bannerBase64,
                currencySymbol = currencySymbol,
                defaultMonthlyFee = defaultMonthlyFee,
                monthlyDueDay = monthlyDueDay,
                language = language.code
            )
            onResult(result)
        }
    }

    fun addStudent(
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        monthlyFee: Long,
        admissionDate: String,
        active: Boolean,
        photoBase64: String,
        onResult: (Result<String>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.addStudent(
                teacherUid = uid,
                name = name,
                rollNumber = rollNumber,
                className = className,
                batch = batch,
                guardianPhone = guardianPhone,
                monthlyFee = monthlyFee,
                admissionDate = admissionDate,
                active = active,
                photoBase64 = photoBase64
            )
            onResult(res)
        }
    }

    fun updateStudent(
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
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.updateStudent(
                teacherUid = uid,
                student = student,
                name = name,
                rollNumber = rollNumber,
                className = className,
                batch = batch,
                guardianPhone = guardianPhone,
                newMonthlyFee = newMonthlyFee,
                feeEffectiveMonth = feeEffectiveMonth,
                admissionDate = admissionDate,
                newActive = newActive,
                statusEffectiveMonth = statusEffectiveMonth,
                photoBase64 = photoBase64
            )
            onResult(res)
        }
    }

    fun toggleStudentStatus(
        student: Student,
        newActive: Boolean,
        effectiveMonth: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.toggleStudentActiveStatus(
                teacherUid = uid,
                student = student,
                newActive = newActive,
                effectiveMonth = effectiveMonth
            )
            onResult(res)
        }
    }

    fun deleteStudentPermanently(
        studentId: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.permanentlyDeleteStudent(uid, studentId)
            onResult(res)
        }
    }

    /**
     * Opens a fresh IDLE payment draft with a new requestId.
     * Any existing unresolved/uncertain intents remain preserved in [unresolvedPaymentIntents].
     */
    fun openNewPaymentIntent(
        student: Student,
        billingMonth: String,
        suggestedAmount: Long
    ) {
        _paymentDraft.value = PendingInstallmentDraft(
            requestId = newPaymentRequestId(),
            studentId = student.id,
            studentNameSnapshot = student.name,
            studentRollSnapshot = student.rollNumber,
            billingMonth = billingMonth,
            amountText = if (suggestedAmount > 0L) suggestedAmount.toString() else "",
            paymentDate = _currentLocalDate.value,
            mode = PaymentMode.CASH,
            note = "",
            submissionState = PaymentSubmissionState.IDLE,
            statusMessage = "",
            conflictDetails = "",
            isPersistedPendingIntent = false
        )
    }

    /**
     * Loads a previously persisted uncertain/failed/conflicted intent into the active sheet
     * so the teacher can check Firestore status, retry, or discard it.
     */
    fun openExistingPendingIntent(intent: PendingPaymentIntent) {
        _paymentDraft.value = PendingInstallmentDraft(
            requestId = intent.requestId,
            studentId = intent.studentId,
            studentNameSnapshot = intent.studentNameSnapshot,
            studentRollSnapshot = intent.studentRollSnapshot,
            billingMonth = intent.billingMonth,
            amountText = intent.amount.toString(),
            paymentDate = intent.paymentDate,
            mode = intent.mode,
            note = intent.note,
            submissionState = intent.submissionState,
            statusMessage = intent.statusMessage,
            conflictDetails = intent.conflictDetails,
            isPersistedPendingIntent = true
        )
    }

    /**
     * Updates fields on the active payment draft.
     * If the draft has already been submitted / is uncertain / is conflicted / is confirmed and any of
     * the 5 core intent fields (student, billingMonth, amount, paymentDate, mode) changes, creates a
     * separate new IDLE intent with a new requestId while preserving the original unresolved intent.
     */
    fun updatePaymentDraftField(
        amountText: String? = null,
        paymentDate: String? = null,
        mode: PaymentMode? = null,
        note: String? = null,
        student: Student? = null,
        billingMonth: String? = null
    ) {
        val current = _paymentDraft.value
        if (current.submissionState == PaymentSubmissionState.SUBMITTING) return

        val amountChanged = amountText != null && amountText != current.amountText
        val dateChanged = paymentDate != null && paymentDate != current.paymentDate
        val modeChanged = mode != null && mode != current.mode
        val studentChanged = student != null && student.id != current.studentId
        val monthChanged = billingMonth != null && billingMonth != current.billingMonth
        val editedCoreIntent = amountChanged || dateChanged || modeChanged || studentChanged || monthChanged

        val shouldForkNewIntent = editedCoreIntent && (
            current.isPersistedPendingIntent ||
                current.submissionState == PaymentSubmissionState.CONFIRMED ||
                current.submissionState == PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION ||
                current.submissionState == PaymentSubmissionState.CONFLICT
            )

        if (shouldForkNewIntent) {
            _paymentDraft.value = PendingInstallmentDraft(
                requestId = newPaymentRequestId(),
                studentId = student?.id ?: current.studentId,
                studentNameSnapshot = student?.name ?: current.studentNameSnapshot,
                studentRollSnapshot = student?.rollNumber ?: current.studentRollSnapshot,
                billingMonth = billingMonth ?: current.billingMonth,
                amountText = amountText ?: current.amountText,
                paymentDate = paymentDate ?: current.paymentDate,
                mode = mode ?: current.mode,
                note = note ?: current.note,
                submissionState = PaymentSubmissionState.IDLE,
                statusMessage = "",
                conflictDetails = "",
                isPersistedPendingIntent = false
            )
            return
        }

        val nextState = when (current.submissionState) {
            PaymentSubmissionState.CONFIRMED -> PaymentSubmissionState.IDLE
            PaymentSubmissionState.FAILED -> if (!current.isPersistedPendingIntent) PaymentSubmissionState.IDLE else current.submissionState
            else -> current.submissionState
        }

        val nextRequestId = if (current.submissionState == PaymentSubmissionState.CONFIRMED) {
            newPaymentRequestId()
        } else {
            current.requestId
        }

        _paymentDraft.value = current.copy(
            requestId = nextRequestId,
            studentId = student?.id ?: current.studentId,
            studentNameSnapshot = student?.name ?: current.studentNameSnapshot,
            studentRollSnapshot = student?.rollNumber ?: current.studentRollSnapshot,
            billingMonth = billingMonth ?: current.billingMonth,
            amountText = amountText ?: current.amountText,
            paymentDate = paymentDate ?: current.paymentDate,
            mode = mode ?: current.mode,
            note = note ?: current.note,
            submissionState = nextState,
            statusMessage = if (nextState == PaymentSubmissionState.IDLE) "" else current.statusMessage,
            conflictDetails = if (nextState == PaymentSubmissionState.IDLE) "" else current.conflictDetails,
            isPersistedPendingIntent = if (nextState == PaymentSubmissionState.IDLE && current.submissionState == PaymentSubmissionState.CONFIRMED) {
                false
            } else {
                current.isPersistedPendingIntent
            }
        )
    }

    /**
     * Submits the active payment draft safely:
     * - Guarded against double taps / concurrent submissions.
     * - Validates amount, billingMonth, and strict calendar paymentDate.
     * - Persists the PendingPaymentIntent locally BEFORE its first Firestore write.
     * - If retrying an already-persisted uncertain/failed intent, checks Firestore for the requestId first.
     */
    fun submitPaymentDraft(
        student: Student,
        onConfirmed: () -> Unit = {}
    ) {
        val draft = _paymentDraft.value
        if (draft.submissionState == PaymentSubmissionState.SUBMITTING ||
            draft.submissionState == PaymentSubmissionState.CONFIRMED ||
            draft.submissionState == PaymentSubmissionState.CONFLICT
        ) {
            return
        }

        if (!isSubmissionInFlight.compareAndSet(false, true)) {
            return
        }

        val amount = draft.amountText.trim().toLongOrNull()
        if (amount == null || amount <= 0L) {
            _paymentDraft.value = draft.copy(
                submissionState = PaymentSubmissionState.FAILED,
                statusMessage = "Enter a positive whole amount"
            )
            isSubmissionInFlight.set(false)
            return
        }
        if (!BillingCalculator.isValidMonth(draft.billingMonth)) {
            _paymentDraft.value = draft.copy(
                submissionState = PaymentSubmissionState.FAILED,
                statusMessage = "Enter a valid billing month (YYYY-MM)"
            )
            isSubmissionInFlight.set(false)
            return
        }
        if (!BillingCalculator.isValidDate(draft.paymentDate)) {
            _paymentDraft.value = draft.copy(
                submissionState = PaymentSubmissionState.FAILED,
                statusMessage = "Enter a valid calendar date (YYYY-MM-DD)"
            )
            isSubmissionInFlight.set(false)
            return
        }

        val existingPersisted = _unresolvedPaymentIntents.value.firstOrNull { it.requestId == draft.requestId }
        val mayHaveReachedFirestore = draft.isPersistedPendingIntent ||
            existingPersisted != null ||
            draft.submissionState == PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION
        val priorUnresolvedState = when {
            draft.submissionState == PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION ||
                existingPersisted?.submissionState == PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION ->
                PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION
            else -> PaymentSubmissionState.FAILED
        }

        val intentToPersist = PendingPaymentIntent(
            teacherUid = uid,
            requestId = draft.requestId,
            studentId = student.id,
            studentNameSnapshot = student.name.trim(),
            studentRollSnapshot = student.rollNumber.trim(),
            billingMonth = draft.billingMonth.trim(),
            amount = amount,
            paymentDate = draft.paymentDate.trim(),
            mode = draft.mode,
            note = draft.note.trim(),
            submissionState = PaymentSubmissionState.SUBMITTING,
            statusMessage = "",
            conflictDetails = "",
            createdAtEpochMs = existingPersisted?.createdAtEpochMs ?: System.currentTimeMillis()
        )

        _paymentDraft.value = draft.copy(
            studentId = student.id,
            studentNameSnapshot = student.name.trim(),
            studentRollSnapshot = student.rollNumber.trim(),
            submissionState = PaymentSubmissionState.SUBMITTING,
            statusMessage = "",
            conflictDetails = "",
            isPersistedPendingIntent = mayHaveReachedFirestore
        )

        viewModelScope.launch {
            try {
                // Persist locally BEFORE any Firestore call so process death preserves the intent
                try {
                    pendingPaymentStore.upsertIntent(intentToPersist)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (localErr: Throwable) {
                    val errorMessage = buildLocalWriteErrorMessage(localErr, mayHaveReachedFirestore)
                    if (_paymentDraft.value.requestId == intentToPersist.requestId) {
                        _paymentDraft.value = _paymentDraft.value.copy(
                            submissionState = priorUnresolvedState,
                            statusMessage = errorMessage,
                            conflictDetails = existingPersisted?.conflictDetails ?: "",
                            isPersistedPendingIntent = mayHaveReachedFirestore
                        )
                    }
                    if (existingPersisted != null) {
                        publishIntentInMemory(
                            existingPersisted.copy(
                                submissionState = priorUnresolvedState,
                                statusMessage = errorMessage
                            )
                        )
                    }
                    return@launch
                }

                publishIntentInMemory(intentToPersist)
                if (_paymentDraft.value.requestId == intentToPersist.requestId) {
                    _paymentDraft.value = _paymentDraft.value.copy(isPersistedPendingIntent = true)
                }

                executeResolveOrCommit(
                    intent = intentToPersist,
                    student = student,
                    checkFirestoreFirst = mayHaveReachedFirestore,
                    onConfirmed = onConfirmed
                )
            } finally {
                isSubmissionInFlight.set(false)
            }
        }
    }

    /**
     * Resolves an uncertain or failed pending payment intent (including those restored after app restart):
     * Always queries Firestore for [requestId] first, confirms only on exact 5-field match,
     * surfaces a conflict if fields differ, or retries with the same requestId if absent.
     */
    fun resolveOrRetryPendingIntent(
        requestId: String,
        onConfirmed: () -> Unit = {}
    ) {
        val priorIntent = _unresolvedPaymentIntents.value.firstOrNull { it.requestId == requestId } ?: return
        val priorState = priorIntent.submissionState
        if (priorState == PaymentSubmissionState.CONFIRMED ||
            priorState == PaymentSubmissionState.CONFLICT ||
            priorState == PaymentSubmissionState.SUBMITTING
        ) {
            return
        }
        if (!isSubmissionInFlight.compareAndSet(false, true)) {
            return
        }

        val currentStudents = (_studentsState.value as? UiState.Success)?.data.orEmpty()
        val matchedStudent = currentStudents.firstOrNull { it.id == priorIntent.studentId }
            ?: Student(
                id = priorIntent.studentId,
                teacherUid = uid,
                name = priorIntent.studentNameSnapshot.ifBlank { "Student" },
                rollNumber = priorIntent.studentRollSnapshot
            )

        val submittingIntent = priorIntent.copy(
            submissionState = PaymentSubmissionState.SUBMITTING,
            statusMessage = ""
        )

        publishIntentInMemory(submittingIntent)
        if (_paymentDraft.value.requestId == requestId) {
            _paymentDraft.value = _paymentDraft.value.copy(
                submissionState = PaymentSubmissionState.SUBMITTING,
                statusMessage = "",
                conflictDetails = "",
                isPersistedPendingIntent = true
            )
        }

        viewModelScope.launch {
            try {
                try {
                    pendingPaymentStore.upsertIntent(submittingIntent)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (localErr: Throwable) {
                    val errorMessage = buildLocalWriteErrorMessage(localErr, mayHaveReachedFirestore = true)
                    val restoredIntent = priorIntent.copy(
                        submissionState = priorState,
                        statusMessage = errorMessage
                    )
                    publishIntentInMemory(restoredIntent)
                    if (_paymentDraft.value.requestId == requestId) {
                        _paymentDraft.value = _paymentDraft.value.copy(
                            submissionState = priorState,
                            statusMessage = errorMessage,
                            conflictDetails = priorIntent.conflictDetails,
                            isPersistedPendingIntent = true
                        )
                    }
                    return@launch
                }

                executeResolveOrCommit(
                    intent = submittingIntent,
                    student = matchedStudent,
                    checkFirestoreFirst = true,
                    onConfirmed = onConfirmed
                )
            } finally {
                isSubmissionInFlight.set(false)
            }
        }
    }

    fun discardPendingIntent(requestId: String) {
        if (_paymentDraft.value.requestId == requestId &&
            _paymentDraft.value.submissionState == PaymentSubmissionState.SUBMITTING
        ) {
            return
        }
        viewModelScope.launch {
            try {
                pendingPaymentStore.removeIntent(uid, requestId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (localErr: Throwable) {
                _actionBannerMessage.value =
                    "Unable to remove local pending payment: ${localErr.localizedMessage ?: "Storage error"}"
                return@launch
            }
            _unresolvedPaymentIntents.value = _unresolvedPaymentIntents.value.filterNot { it.requestId == requestId }
            if (_paymentDraft.value.requestId == requestId) {
                val currentDraft = _paymentDraft.value
                _paymentDraft.value = PendingInstallmentDraft(
                    requestId = newPaymentRequestId(),
                    studentId = currentDraft.studentId,
                    studentNameSnapshot = currentDraft.studentNameSnapshot,
                    studentRollSnapshot = currentDraft.studentRollSnapshot,
                    billingMonth = currentDraft.billingMonth,
                    amountText = currentDraft.amountText,
                    paymentDate = currentDraft.paymentDate,
                    mode = currentDraft.mode,
                    note = currentDraft.note,
                    submissionState = PaymentSubmissionState.IDLE,
                    statusMessage = "",
                    conflictDetails = "",
                    isPersistedPendingIntent = false
                )
            }
        }
    }

    private suspend fun executeResolveOrCommit(
        intent: PendingPaymentIntent,
        student: Student,
        checkFirestoreFirst: Boolean,
        onConfirmed: () -> Unit
    ) {
        try {
            if (checkFirestoreFirst) {
                val lookupResult = repository.fetchPaymentByRequestId(uid, intent.requestId)
                if (lookupResult.isFailure) {
                    val err = lookupResult.exceptionOrNull()!!
                    handleSubmissionFailure(intent, err, forceUncertain = isUncertainNetworkError(err))
                    return
                }

                val existing = lookupResult.getOrNull()
                if (existing != null) {
                    val conflictSummary = BillingCalculator.detectPaymentIntentConflict(intent, existing)
                    if (conflictSummary == null) {
                        markIntentConfirmed(
                            requestId = intent.requestId,
                            message = "Confirmed from Firestore (ID: ${intent.requestId.takeLast(8)})",
                            onConfirmed = onConfirmed
                        )
                    } else {
                        markIntentConflict(intent, conflictSummary)
                    }
                    return
                }
            }

            val commitResult = repository.commitInstallmentPayment(
                teacherUid = uid,
                requestId = intent.requestId,
                student = student,
                billingMonth = intent.billingMonth,
                amount = intent.amount,
                paymentDate = intent.paymentDate,
                mode = intent.mode,
                note = intent.note
            )
            commitResult.fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is PaymentCommitResult.Confirmed -> {
                            markIntentConfirmed(
                                requestId = intent.requestId,
                                message = "Confirmed (ID: ${intent.requestId.takeLast(8)})",
                                onConfirmed = onConfirmed
                            )
                        }
                        is PaymentCommitResult.Conflict -> {
                            markIntentConflict(intent, outcome.mismatchSummary)
                        }
                    }
                },
                onFailure = { err ->
                    handleSubmissionFailure(intent, err, forceUncertain = isUncertainNetworkError(err))
                }
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            handleSubmissionFailure(intent, err, forceUncertain = true)
        }
    }

    private suspend fun markIntentConfirmed(
        requestId: String,
        message: String,
        onConfirmed: () -> Unit
    ) {
        var cleanupFailed = false
        try {
            pendingPaymentStore.removeIntent(uid, requestId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Firestore has already confirmed the payment; do not block confirmation.
            // Any leftover local record retains the same requestId and will reconcile cleanly on restore.
            cleanupFailed = true
        }
        _unresolvedPaymentIntents.value = _unresolvedPaymentIntents.value.filterNot { it.requestId == requestId }
        val finalMessage = if (cleanupFailed) {
            "$message • Payment confirmed; local cleanup will finish on next check."
        } else {
            message
        }
        if (_paymentDraft.value.requestId == requestId) {
            _paymentDraft.value = _paymentDraft.value.copy(
                submissionState = PaymentSubmissionState.CONFIRMED,
                statusMessage = finalMessage,
                conflictDetails = "",
                isPersistedPendingIntent = false
            )
        }
        onConfirmed()
    }

    private suspend fun markIntentConflict(
        intent: PendingPaymentIntent,
        conflictSummary: String
    ) {
        val conflictIntent = intent.copy(
            submissionState = PaymentSubmissionState.CONFLICT,
            statusMessage = conflictSummary,
            conflictDetails = conflictSummary
        )
        persistBestEffortAndPublishIntent(conflictIntent)
        if (_paymentDraft.value.requestId == intent.requestId) {
            _paymentDraft.value = _paymentDraft.value.copy(
                submissionState = PaymentSubmissionState.CONFLICT,
                statusMessage = conflictSummary,
                conflictDetails = conflictSummary,
                isPersistedPendingIntent = true
            )
        }
    }

    private suspend fun handleSubmissionFailure(
        intent: PendingPaymentIntent,
        err: Throwable,
        forceUncertain: Boolean
    ) {
        val nextState = if (forceUncertain) {
            PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION
        } else {
            PaymentSubmissionState.FAILED
        }
        val msg = err.localizedMessage ?: "Failed to save payment"
        val updatedIntent = intent.copy(
            submissionState = nextState,
            statusMessage = msg,
            conflictDetails = ""
        )
        persistBestEffortAndPublishIntent(updatedIntent)
        if (_paymentDraft.value.requestId == intent.requestId) {
            _paymentDraft.value = _paymentDraft.value.copy(
                submissionState = nextState,
                statusMessage = msg,
                conflictDetails = "",
                isPersistedPendingIntent = true
            )
        }
    }

    private suspend fun persistBestEffortAndPublishIntent(intent: PendingPaymentIntent) {
        try {
            pendingPaymentStore.upsertIntent(intent)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Ensure in-memory state still leaves SUBMITTING cleanly even if local write throws
        }
        publishIntentInMemory(intent)
    }

    private fun publishIntentInMemory(intent: PendingPaymentIntent) {
        val currentList = _unresolvedPaymentIntents.value
            .filterNot { it.requestId == intent.requestId }
            .toMutableList()
        currentList.add(0, intent)
        _unresolvedPaymentIntents.value = currentList.sortedByDescending { it.createdAtEpochMs }
    }

    private fun buildLocalWriteErrorMessage(
        error: Throwable,
        mayHaveReachedFirestore: Boolean
    ): String {
        val reason = error.localizedMessage?.takeIf { it.isNotBlank() } ?: "Local storage error"
        return if (mayHaveReachedFirestore) {
            "Local storage update failed ($reason). Previous submission may have reached Firestore—check status & retry without losing this request ID."
        } else {
            "Could not save payment locally before sending ($reason). No changes were sent to Firestore—tap Retry Save to try again."
        }
    }

    fun removeSingleInstallment(
        paymentId: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.deleteSingleInstallment(uid, paymentId)
            onResult(res)
        }
    }

    fun removeAllInstallmentsForStudentMonth(
        studentId: String,
        billingMonth: String,
        installments: List<PaymentRecord>,
        onResult: (Result<Int>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.deleteAllInstallmentsForStudentMonth(
                teacherUid = uid,
                studentId = studentId,
                billingMonth = billingMonth,
                installments = installments
            )
            onResult(res)
        }
    }

    fun adminUpdateApproval(
        targetEmail: String,
        targetTeacherUid: String?,
        newStatus: ApprovalStatus,
        note: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val res = repository.adminSetTeacherApproval(
                adminEmail = normalizedEmail,
                targetEmail = targetEmail,
                targetTeacherUid = targetTeacherUid,
                newStatus = newStatus,
                note = note
            )
            onResult(res)
        }
    }

    fun computeMonthlyLedger(
        students: List<Student>,
        payments: List<PaymentRecord>,
        billingMonth: String,
        monthlyDueDay: Int
    ): MonthlyLedgerSummary {
        return BillingCalculator.calculateMonthlyLedger(
            students = students,
            allPayments = payments,
            billingMonth = billingMonth,
            monthlyDueDay = monthlyDueDay,
            todayDate = _currentLocalDate.value
        )
    }

    fun computeDashboardMetrics(
        students: List<Student>,
        payments: List<PaymentRecord>,
        monthlyDueDay: Int
    ): DashboardMetrics {
        return BillingCalculator.calculateDashboardMetrics(
            students = students,
            allPayments = payments,
            currentBillingMonth = _currentLocalMonth.value,
            todayDate = _currentLocalDate.value,
            monthlyDueDay = monthlyDueDay
        )
    }

    private fun isUncertainNetworkError(error: Throwable): Boolean {
        val fsErr = unwrapFirestoreException(error)
        if (fsErr != null) {
            return fsErr.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                fsErr.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ||
                fsErr.code == FirebaseFirestoreException.Code.ABORTED ||
                fsErr.code == FirebaseFirestoreException.Code.UNKNOWN
        }
        return generateSequence(error) { it.cause }.any {
            it is IOException || it is TimeoutException
        }
    }

    private fun unwrapFirestoreException(error: Throwable): FirebaseFirestoreException? {
        return generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
    }

    private fun isPermissionDenied(error: FirebaseFirestoreException?): Boolean {
        return error?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
    }
}
