package com.example

import com.example.data.FilePendingPaymentStore
import com.example.data.InMemoryPendingPaymentStore
import com.example.data.PendingPaymentStore
import com.example.domain.BillingCalculator
import com.example.domain.CsvExporter
import com.example.domain.MonthlyFeeStatus
import com.example.i18n.LocalizationCatalog
import com.example.model.AdminConfig
import com.example.model.AppLanguage
import com.example.model.ApprovalStatus
import com.example.model.PaymentMode
import com.example.model.PaymentRecord
import com.example.model.PaymentSubmissionState
import com.example.model.PendingPaymentIntent
import com.example.model.Student
import com.example.model.UiState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import com.example.ui.FeeTrackerViewModel
import com.example.ui.theme.ContentStateBucket
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.contentStateBucketFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ExampleRobolectricTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `merged manifest and build configuration contain no microphone permission broad storage permission or AI integration`() {
        val manifestFile = File("src/main/AndroidManifest.xml").let {
            if (it.exists()) it else File("app/src/main/AndroidManifest.xml")
        }
        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())
        val manifestContent = manifestFile.readText(Charsets.UTF_8)

        assertFalse("Manifest must not request RECORD_AUDIO", manifestContent.contains("RECORD_AUDIO"))
        assertFalse("Manifest must not request READ_EXTERNAL_STORAGE", manifestContent.contains("READ_EXTERNAL_STORAGE"))
        assertFalse("Manifest must not request WRITE_EXTERNAL_STORAGE", manifestContent.contains("WRITE_EXTERNAL_STORAGE"))
        assertFalse("Manifest must not request READ_MEDIA_IMAGES", manifestContent.contains("READ_MEDIA_IMAGES"))

        val buildGradleFile = File("build.gradle.kts").let {
            if (it.exists() && it.readText().contains("applicationId")) it else File("app/build.gradle.kts")
        }
        assertTrue("app/build.gradle.kts must exist", buildGradleFile.exists())
        val activeDependencies = buildGradleFile.readLines()
            .map { it.trim() }
            .filter { !it.startsWith("//") }
            .joinToString("\n")
        assertFalse("Active dependencies must not include firebase.ai", activeDependencies.contains("libs.firebase.ai"))
    }

    @Test
    fun `end-to-end flow teacher signs up verifies email admin approves adds student records two installments and sees matching figures`() = runTest {
        val fakeRepo = FakeFeeTrackerDataSource()
        val teacherUid = "teacher_uid_101"
        val teacherEmail = "ananya.tuition@example.com"
        val adminEmail = "admin-one@example.invalid"
        val currentMonth = BillingCalculator.currentLocalMonth()
        val todayDate = BillingCalculator.currentLocalDate()

        // Step 1: Teacher registers and completes profile (initially unverified / pending)
        val unverifiedVm = FeeTrackerViewModel(
            repository = fakeRepo,
            uid = teacherUid,
            email = teacherEmail,
            isEmailVerified = false
        )
        unverifiedVm.completeTeacherProfile(
            name = "অনন্যা সেন (Ananya Sen)",
            mobile = "09830011223",
            centreName = "বিদ্যামন্দির কোচিং (Vidya Mandir)",
            address = "Kolkata"
        )

        val savedProfile = fakeRepo.teachers[teacherUid]!!
        assertEquals(ApprovalStatus.PENDING, savedProfile.approvalStatus)
        assertFalse("Unapproved teacher workspace must remain locked", unverifiedVm.isWorkspaceUnlocked(savedProfile, null, false))

        // Step 2: Admin approves the teacher's email atomically
        val adminVm = FeeTrackerViewModel(
            repository = fakeRepo,
            uid = "admin_uid_1",
            email = adminEmail,
            isEmailVerified = true
        )
        assertTrue(adminVm.isVerifiedAdmin)
        adminVm.adminUpdateApproval(
            targetEmail = teacherEmail,
            targetTeacherUid = teacherUid,
            newStatus = ApprovalStatus.APPROVED,
            note = "Verified teacher"
        )

        // Step 3: Teacher has verified email and approval record is APPROVED -> workspace unlocks
        val approvedVm = FeeTrackerViewModel(
            repository = fakeRepo,
            uid = teacherUid,
            email = teacherEmail,
            isEmailVerified = true
        )
        val approvalRec = fakeRepo.approvals[teacherEmail]
        assertTrue(
            "Verified & approved teacher workspace must unlock",
            approvedVm.isWorkspaceUnlocked(fakeRepo.teachers[teacherUid], approvalRec, true)
        )

        // Step 4: Teacher manually adds one student with ₹500 fee
        approvedVm.addStudent(
            name = "রোহন দাস (Rohan Das)",
            rollNumber = "001",
            className = "10",
            batch = "Morning",
            guardianPhone = "09811122233",
            monthlyFee = 500L,
            admissionDate = "$currentMonth-01",
            active = true,
            photoBase64 = ""
        )

        val students = (approvedVm.studentsState.value as UiState.Success).data
        assertEquals(1, students.size)
        val student = students.first()
        assertEquals("001", student.rollNumber)

        // Step 5: Teacher records Installment #1 (₹200 Cash) via retry-safe draft
        approvedVm.openNewPaymentIntent(student, currentMonth, suggestedAmount = 500L)
        approvedVm.updatePaymentDraftField(amountText = "200", paymentDate = todayDate, mode = PaymentMode.CASH)
        val firstReqId = approvedVm.paymentDraft.value.requestId
        approvedVm.submitPaymentDraft(student)
        assertEquals(PaymentSubmissionState.CONFIRMED, approvedVm.paymentDraft.value.submissionState)

        // Step 6: Teacher records Installment #2 (₹300 UPI) via a genuinely new payment intent
        approvedVm.openNewPaymentIntent(student, currentMonth, suggestedAmount = 300L)
        val secondReqId = approvedVm.paymentDraft.value.requestId
        assertNotEquals("Genuinely new installment must get a new request ID", firstReqId, secondReqId)
        approvedVm.updatePaymentDraftField(amountText = "300", paymentDate = todayDate, mode = PaymentMode.UPI)
        approvedVm.submitPaymentDraft(student)
        assertEquals(PaymentSubmissionState.CONFIRMED, approvedVm.paymentDraft.value.submissionState)

        // Step 7: Verify matching figures across Fees ledger, Dashboard metrics, and CSV exports
        val payments = (approvedVm.paymentsState.value as UiState.Success).data
        assertEquals(2, payments.size)

        val feesLedger = approvedVm.computeMonthlyLedger(students, payments, currentMonth, monthlyDueDay = 10)
        assertEquals(500L, feesLedger.totalExpected)
        assertEquals(500L, feesLedger.totalCollectedAll)
        assertEquals(0L, feesLedger.totalOutstandingDue)
        assertEquals(0, feesLedger.dueOrPartialStudentCount)
        assertEquals(1, feesLedger.paidOrOverpaidStudentCount)
        assertEquals(MonthlyFeeStatus.PAID, feesLedger.eligibleRows.first().status)

        val dashboard = approvedVm.computeDashboardMetrics(students, payments, monthlyDueDay = 10)
        assertEquals(1, dashboard.activeStudentCount)
        assertEquals(500L, dashboard.currentMonthCollected)
        assertEquals(0, dashboard.studentsWithOutstandingDuesCount)
        assertEquals(500L, dashboard.todayActualReceiptsTotal)
        assertEquals(2, dashboard.recentFivePayments.size)

        // Step 8: Verify Bengali, English, and Hindi localization catalogs and CSV export
        assertEquals("বকেয়া (DUE)", LocalizationCatalog.forLanguage(AppLanguage.BENGALI).statusDue)
        assertEquals("बकाया (DUE)", LocalizationCatalog.forLanguage(AppLanguage.HINDI).statusDue)
        assertEquals("DUE", LocalizationCatalog.forLanguage(AppLanguage.ENGLISH).statusDue)

        val studentsCsv = CsvExporter.generateStudentsCsv(students)
        val paymentsCsv = CsvExporter.generatePaymentsCsv(payments, students.associateBy { it.id })
        assertTrue(studentsCsv.contains("\"রোহন দাস (Rohan Das)\""))
        assertTrue(paymentsCsv.contains("\"200\""))
        assertTrue(paymentsCsv.contains("\"300\""))
    }

    private fun sampleStudent(
        id: String = "stu_1",
        teacherUid: String = "teacher_uid_1",
        name: String = "Arjun Sen",
        fee: Long = 500L,
        admissionDate: String = "2026-10-01",
        statusHistory: String = "2026-10:ACTIVE"
    ): Student = Student(
        id = id,
        teacherUid = teacherUid,
        name = name,
        rollNumber = "007",
        className = "10",
        batch = "Morning",
        guardianPhone = "09830011223",
        monthlyFee = fee,
        admissionDate = admissionDate,
        admissionMonth = BillingCalculator.monthFromDate(admissionDate),
        active = true,
        feeHistory = "${BillingCalculator.monthFromDate(admissionDate)}:$fee",
        statusHistory = statusHistory
    )

    private fun newTempStoreDir(): File =
        File(System.getProperty("java.io.tmpdir"), "fee_tracker_pending_test_${System.nanoTime()}").apply {
            mkdirs()
        }

    // Phase 1 Fix 1 Test A: Lost response keeps intent locally in UNCERTAIN_NEEDS_CONFIRMATION
    @Test
    fun `lost response persists pending payment intent locally in uncertain state`() = runTest {
        val tempDir = newTempStoreDir()
        try {
            val store = FilePendingPaymentStore(tempDir, testDispatcher)
            val repo = FakeFeeTrackerDataSource()
            val uid = "teacher_lost_resp"
            val student = sampleStudent(teacherUid = uid)
            repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

            repo.nextCommitFailure = IOException("Connection reset while waiting for Firestore response")

            val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true, store)
            vm.openNewPaymentIntent(student, "2026-11", 500L)
            vm.updatePaymentDraftField(amountText = "250", paymentDate = "2026-11-12", mode = PaymentMode.UPI)
            val reqId = vm.paymentDraft.value.requestId

            var confirmedCalled = false
            vm.submitPaymentDraft(student) { confirmedCalled = true }

            assertFalse(confirmedCalled)
            assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm.paymentDraft.value.submissionState)
            assertEquals(1, vm.unresolvedPaymentIntents.value.size)
            assertEquals(reqId, vm.unresolvedPaymentIntents.value.first().requestId)

            val persistedOnDisk = store.loadForTeacher(uid)
            assertEquals(1, persistedOnDisk.size)
            assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, persistedOnDisk.first().submissionState)
            assertEquals(250L, persistedOnDisk.first().amount)
            assertEquals(PaymentMode.UPI, persistedOnDisk.first().mode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // Phase 1 Fix 1 Test B: Process death / app restart restores intent and checks Firestore before retrying
    @Test
    fun `retry after process recreation restores intent checks Firestore first and commits without duplicate`() = runTest {
        val tempDir = newTempStoreDir()
        try {
            val store1 = FilePendingPaymentStore(tempDir, testDispatcher)
            val repo = FakeFeeTrackerDataSource()
            val uid = "teacher_restart"
            val student = sampleStudent(teacherUid = uid)
            repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

            // Initial attempt loses response BEFORE write reaches server
            repo.nextCommitFailure = IOException("Timed out")
            val vmBeforeRestart = FeeTrackerViewModel(repo, uid, "t@example.com", true, store1)
            vmBeforeRestart.openNewPaymentIntent(student, "2026-11", 500L)
            vmBeforeRestart.updatePaymentDraftField(amountText = "300", paymentDate = "2026-11-14", mode = PaymentMode.CASH)
            val originalRequestId = vmBeforeRestart.paymentDraft.value.requestId
            vmBeforeRestart.submitPaymentDraft(student)
            assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vmBeforeRestart.paymentDraft.value.submissionState)
            assertTrue(repo.paymentsByTeacher[uid].isNullOrEmpty())

            // Simulate process death & cold restart: brand-new ViewModel + FilePendingPaymentStore on same dir
            repo.callOrderLog.clear()
            val store2 = FilePendingPaymentStore(tempDir, testDispatcher)
            val vmAfterRestart = FeeTrackerViewModel(repo, uid, "t@example.com", true, store2)
            assertEquals(1, vmAfterRestart.unresolvedPaymentIntents.value.size)
            val restored = vmAfterRestart.unresolvedPaymentIntents.value.first()
            assertEquals(originalRequestId, restored.requestId)
            assertEquals(300L, restored.amount)

            var confirmed = false
            vmAfterRestart.resolveOrRetryPendingIntent(originalRequestId) { confirmed = true }

            assertTrue(confirmed)
            // Must query Firestore for requestId BEFORE committing retry with unchanged requestId
            assertEquals(listOf("lookup:$originalRequestId", "commit:$originalRequestId"), repo.callOrderLog)
            val savedPayments = repo.paymentsByTeacher[uid]?.values?.toList().orEmpty()
            assertEquals(1, savedPayments.size)
            assertEquals(originalRequestId, savedPayments.first().requestId)
            assertEquals(300L, savedPayments.first().amount)
            assertTrue(vmAfterRestart.unresolvedPaymentIntents.value.isEmpty())
            assertTrue(store2.loadForTeacher(uid).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // Phase 1 Fix 1 Test C: Matching existing payment (write actually landed despite lost response)
    @Test
    fun `retry confirms existing matching payment from Firestore without duplicate write`() = runTest {
        val tempDir = newTempStoreDir()
        try {
            val store = FilePendingPaymentStore(tempDir, testDispatcher)
            val repo = FakeFeeTrackerDataSource()
            val uid = "teacher_match"
            val student = sampleStudent(teacherUid = uid)
            repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

            // Server actually persisted the doc before network response was lost
            repo.writeBeforeCommitFailure = true
            repo.nextCommitFailure = IOException("Response dropped after write")

            val vm1 = FeeTrackerViewModel(repo, uid, "t@example.com", true, store)
            vm1.openNewPaymentIntent(student, "2026-11", 500L)
            vm1.updatePaymentDraftField(amountText = "500", paymentDate = "2026-11-10", mode = PaymentMode.UPI)
            val reqId = vm1.paymentDraft.value.requestId
            vm1.submitPaymentDraft(student)
            assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm1.paymentDraft.value.submissionState)
            assertEquals(1, repo.commitInstallmentCalls)

            // App restarts, teacher taps Check Status & Retry -> lookup finds exact 5-field match -> confirms without second commit
            repo.callOrderLog.clear()
            val vm2 = FeeTrackerViewModel(repo, uid, "t@example.com", true, FilePendingPaymentStore(tempDir, testDispatcher))
            var confirmed = false
            vm2.resolveOrRetryPendingIntent(reqId) { confirmed = true }

            assertTrue(confirmed)
            assertEquals(listOf("lookup:$reqId"), repo.callOrderLog)
            assertEquals(1, repo.commitInstallmentCalls)
            assertEquals(1, repo.paymentsByTeacher[uid]?.size)
            assertTrue(vm2.unresolvedPaymentIntents.value.isEmpty())
            assertTrue(store.loadForTeacher(uid).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // Phase 1 Fix 1 Test D: Conflicting existing payment must never report success or overwrite
    @Test
    fun `conflicting existing payment for same requestId surfaces conflict and never reports success`() = runTest {
        val tempDir = newTempStoreDir()
        try {
            val store = FilePendingPaymentStore(tempDir, testDispatcher)
            val repo = FakeFeeTrackerDataSource()
            val uid = "teacher_conflict"
            val student = sampleStudent(teacherUid = uid)
            repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

            val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true, store)
            vm.openNewPaymentIntent(student, "2026-11", 500L)
            vm.updatePaymentDraftField(amountText = "400", paymentDate = "2026-11-10", mode = PaymentMode.CASH)
            val reqId = vm.paymentDraft.value.requestId

            // Simulate lost response first so intent is unresolved
            repo.nextCommitFailure = IOException("Network dropped")
            vm.submitPaymentDraft(student)
            assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm.paymentDraft.value.submissionState)

            // Seed a conflicting Firestore record with the same requestId (different amount & mode)
            repo.paymentsByTeacher.getOrPut(uid) { linkedMapOf() }[reqId] = PaymentRecord(
                id = reqId,
                teacherUid = uid,
                requestId = reqId,
                studentId = student.id,
                studentNameSnapshot = student.name,
                studentRollSnapshot = student.rollNumber,
                billingMonth = "2026-11",
                amount = 250L,
                paymentDate = "2026-11-10",
                mode = PaymentMode.UPI.name
            )

            var confirmed = false
            vm.resolveOrRetryPendingIntent(reqId) { confirmed = true }

            assertFalse("Conflict must never invoke onConfirmed", confirmed)
            assertEquals(PaymentSubmissionState.CONFLICT, vm.paymentDraft.value.submissionState)
            assertTrue(vm.paymentDraft.value.conflictDetails.contains("amount", ignoreCase = true))
            assertTrue(vm.paymentDraft.value.conflictDetails.contains("mode", ignoreCase = true))
            assertEquals(PaymentSubmissionState.CONFLICT, vm.unresolvedPaymentIntents.value.first().submissionState)
            // Existing Firestore record stays untouched
            assertEquals(250L, repo.paymentsByTeacher[uid]!![reqId]!!.amount)

            // Explicit discard removes it
            vm.discardPendingIntent(reqId)
            assertTrue(vm.unresolvedPaymentIntents.value.isEmpty())
            assertTrue(store.loadForTeacher(uid).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // Phase 1 Fix 1 Test E: Changing core intent fields forks a new requestId, keeping original uncertain intent,
    // and intentional second installment commits with a distinct requestId
    @Test
    fun `changing payment details forks new intent preserving uncertain intent and allows intentional second installment`() = runTest {
        val tempDir = newTempStoreDir()
        try {
            val store = FilePendingPaymentStore(tempDir, testDispatcher)
            val repo = FakeFeeTrackerDataSource()
            val uid = "teacher_fork"
            val studentA = sampleStudent(id = "stu_a", teacherUid = uid, name = "Student A")
            val studentB = sampleStudent(id = "stu_b", teacherUid = uid, name = "Student B")
            repo.studentsByTeacher[uid] = linkedMapOf(studentA.id to studentA, studentB.id to studentB)

            val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true, store)
            vm.openNewPaymentIntent(studentA, "2026-11", 500L)
            vm.updatePaymentDraftField(amountText = "200", paymentDate = "2026-11-05", mode = PaymentMode.CASH)
            val uncertainReqId = vm.paymentDraft.value.requestId

            repo.nextCommitFailure = IOException("Timeout")
            vm.submitPaymentDraft(studentA)
            assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm.paymentDraft.value.submissionState)

            // Changing each of the 5 core fields forks a brand new requestId without deleting original uncertain intent
            vm.updatePaymentDraftField(amountText = "300")
            val reqAfterAmountEdit = vm.paymentDraft.value.requestId
            assertNotEquals(uncertainReqId, reqAfterAmountEdit)
            assertEquals(PaymentSubmissionState.IDLE, vm.paymentDraft.value.submissionState)
            assertEquals(1, vm.unresolvedPaymentIntents.value.size)
            assertEquals(uncertainReqId, vm.unresolvedPaymentIntents.value.first().requestId)

            // Submit the edited installment cleanly
            var confirmedSecond = false
            vm.submitPaymentDraft(studentA) { confirmedSecond = true }
            assertTrue(confirmedSecond)
            assertEquals(PaymentSubmissionState.CONFIRMED, vm.paymentDraft.value.submissionState)

            // Resolve the original uncertain intent too -> both installments exist cleanly!
            var confirmedOriginal = false
            vm.resolveOrRetryPendingIntent(uncertainReqId) { confirmedOriginal = true }
            assertTrue(confirmedOriginal)

            val allPayments = repo.paymentsByTeacher[uid]?.values?.toList().orEmpty()
            assertEquals(2, allPayments.size)
            assertEquals(500L, allPayments.sumOf { it.amount })

            // Verify editing date, mode, billingMonth, or student also forks requestId when persisted/confirmed
            vm.openExistingPendingIntent(
                com.example.model.PendingPaymentIntent(
                    teacherUid = uid,
                    requestId = "req_uncertain_base",
                    studentId = studentA.id,
                    studentNameSnapshot = studentA.name,
                    studentRollSnapshot = studentA.rollNumber,
                    billingMonth = "2026-11",
                    amount = 100L,
                    paymentDate = "2026-11-01",
                    mode = PaymentMode.CASH
                )
            )
            vm.updatePaymentDraftField(paymentDate = "2026-11-02")
            assertNotEquals("req_uncertain_base", vm.paymentDraft.value.requestId)

            vm.openExistingPendingIntent(
                com.example.model.PendingPaymentIntent(
                    teacherUid = uid,
                    requestId = "req_uncertain_mode",
                    studentId = studentA.id,
                    studentNameSnapshot = studentA.name,
                    studentRollSnapshot = studentA.rollNumber,
                    billingMonth = "2026-11",
                    amount = 100L,
                    paymentDate = "2026-11-01",
                    mode = PaymentMode.CASH
                )
            )
            vm.updatePaymentDraftField(mode = PaymentMode.UPI)
            assertNotEquals("req_uncertain_mode", vm.paymentDraft.value.requestId)

            vm.openExistingPendingIntent(
                com.example.model.PendingPaymentIntent(
                    teacherUid = uid,
                    requestId = "req_uncertain_month",
                    studentId = studentA.id,
                    studentNameSnapshot = studentA.name,
                    studentRollSnapshot = studentA.rollNumber,
                    billingMonth = "2026-11",
                    amount = 100L,
                    paymentDate = "2026-11-01",
                    mode = PaymentMode.CASH
                )
            )
            vm.updatePaymentDraftField(billingMonth = "2026-12")
            assertNotEquals("req_uncertain_month", vm.paymentDraft.value.requestId)

            vm.openExistingPendingIntent(
                com.example.model.PendingPaymentIntent(
                    teacherUid = uid,
                    requestId = "req_uncertain_student",
                    studentId = studentA.id,
                    studentNameSnapshot = studentA.name,
                    studentRollSnapshot = studentA.rollNumber,
                    billingMonth = "2026-11",
                    amount = 100L,
                    paymentDate = "2026-11-01",
                    mode = PaymentMode.CASH
                )
            )
            vm.updatePaymentDraftField(student = studentB)
            assertNotEquals("req_uncertain_student", vm.paymentDraft.value.requestId)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // Phase 1 Fix 1 Test F: Double-tap concurrency guard + Sign-out clears locally stored payment data
    @Test
    fun `double tap submits once and sign out clears local pending payment store across accounts`() = runTest {
        val tempDir = newTempStoreDir()
        val standardDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(standardDispatcher)
        try {
            val store = FilePendingPaymentStore(tempDir, standardDispatcher)
            val repo = FakeFeeTrackerDataSource()
            val uidA = "teacher_account_a"
            val uidB = "teacher_account_b"
            val student = sampleStudent(teacherUid = uidA)
            repo.studentsByTeacher[uidA] = linkedMapOf(student.id to student)
            repo.simulatedCommitDelayMs = 150L

            val vmA = FeeTrackerViewModel(repo, uidA, "a@example.com", true, store)
            advanceUntilIdle()

            vmA.openNewPaymentIntent(student, "2026-11", 500L)
            vmA.updatePaymentDraftField(amountText = "500", paymentDate = "2026-11-10", mode = PaymentMode.CASH)

            // Double tap back-to-back before coroutine finishes
            vmA.submitPaymentDraft(student)
            vmA.submitPaymentDraft(student)
            advanceUntilIdle()

            assertEquals(1, repo.commitInstallmentCalls)
            assertEquals(1, repo.paymentsByTeacher[uidA]?.size)

            // Create an unresolved intent on Account A, then sign out
            repo.simulatedCommitDelayMs = 0L
            repo.nextCommitFailure = IOException("Offline")
            vmA.openNewPaymentIntent(student, "2026-11", 200L)
            vmA.updatePaymentDraftField(amountText = "200", paymentDate = "2026-11-15", mode = PaymentMode.UPI)
            vmA.submitPaymentDraft(student)
            advanceUntilIdle()
            assertEquals(1, store.loadForTeacher(uidA).size)

            vmA.signOutAndClearLocalData()
            advanceUntilIdle()

            assertTrue(vmA.unresolvedPaymentIntents.value.isEmpty())
            assertTrue(store.loadForTeacher(uidA).isEmpty())

            // Another teacher account starts up on the same storage -> zero intents visible
            val vmB = FeeTrackerViewModel(repo, uidB, "b@example.com", true, FilePendingPaymentStore(tempDir, standardDispatcher))
            advanceUntilIdle()
            assertTrue(vmB.unresolvedPaymentIntents.value.isEmpty())
        } finally {
            Dispatchers.setMain(testDispatcher)
            tempDir.deleteRecursively()
        }
    }

    // Phase 1 Fix 3 ViewModel month boundary test
    @Test
    fun `viewmodel refreshes current month on resume and excludes future deactivated student starting effective month`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        val uid = "teacher_boundary"
        val student = sampleStudent(
            id = "stu_boundary",
            teacherUid = uid,
            admissionDate = "2026-10-01",
            statusHistory = "2026-10:ACTIVE|2026-12:INACTIVE"
        )
        repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

        val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true)
        vm.refreshLocalDateAndMonth(date = "2026-11-30", month = "2026-11")
        vm.selectBillingMonth("2026-11")

        // Before December 2026 begins: active count in Dashboard & Students filter is 1
        val novMetrics = vm.computeDashboardMetrics(listOf(student), emptyList(), monthlyDueDay = 10)
        assertEquals(1, novMetrics.activeStudentCount)
        assertTrue(BillingCalculator.isStudentActiveInMonth(student, vm.currentLocalMonth.value))

        // App resumes on Dec 1, 2026: active count flips to 0, while Nov 2026 ledger remains active & consistent
        vm.refreshLocalDateAndMonth(date = "2026-12-01", month = "2026-12")
        assertEquals("2026-12", vm.currentLocalMonth.value)
        assertEquals("2026-12", vm.selectedBillingMonth.value)
        val decMetrics = vm.computeDashboardMetrics(listOf(student), emptyList(), monthlyDueDay = 10)
        assertEquals(0, decMetrics.activeStudentCount)
        assertFalse(BillingCalculator.isStudentActiveInMonth(student, vm.currentLocalMonth.value))

        val novHistoricalLedger = vm.computeMonthlyLedger(listOf(student), emptyList(), "2026-11", monthlyDueDay = 10)
        assertEquals(1, novHistoricalLedger.eligibleRows.size)
        assertEquals(500L, novHistoricalLedger.totalExpected)
    }

    private class FaultyPendingPaymentStore(
        private val delegate: PendingPaymentStore = InMemoryPendingPaymentStore()
    ) : PendingPaymentStore {
        var upsertFailure: Throwable? = null
        var removeFailure: Throwable? = null
        var loadFailure: Throwable? = null

        override suspend fun loadForTeacher(teacherUid: String): List<PendingPaymentIntent> {
            loadFailure?.let { throw it }
            return delegate.loadForTeacher(teacherUid)
        }

        override suspend fun upsertIntent(intent: PendingPaymentIntent) {
            upsertFailure?.let { throw it }
            delegate.upsertIntent(intent)
        }

        override suspend fun removeIntent(teacherUid: String, requestId: String) {
            removeFailure?.let { throw it }
            delegate.removeIntent(teacherUid, requestId)
        }

        override suspend fun clearForTeacher(teacherUid: String) {
            delegate.clearForTeacher(teacherUid)
        }

        override suspend fun clearAll() {
            delegate.clearAll()
        }
    }

    // Stage 1 Regression Test 1: Local storage write throws before Firestore begins
    @Test
    fun `local storage write failure exits SUBMITTING preserves draft and requestId makes zero Firestore calls and retries on recovery`() = runTest {
        val delegate = InMemoryPendingPaymentStore()
        val faultyStore = FaultyPendingPaymentStore(delegate)
        val repo = FakeFeeTrackerDataSource()
        val uid = "teacher_local_write_fail"
        val student = sampleStudent(teacherUid = uid)
        repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

        faultyStore.upsertFailure = IOException("Disk full")

        val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true, faultyStore)
        vm.openNewPaymentIntent(student, "2026-11", 500L)
        vm.updatePaymentDraftField(
            amountText = "350",
            paymentDate = "2026-11-18",
            mode = PaymentMode.UPI,
            note = "November partial"
        )
        val originalRequestId = vm.paymentDraft.value.requestId

        var confirmed = false
        vm.submitPaymentDraft(student) { confirmed = true }

        // Must exit SUBMITTING immediately, preserve details + same requestId, show error, and make 0 Firestore calls
        assertFalse(confirmed)
        assertEquals(PaymentSubmissionState.FAILED, vm.paymentDraft.value.submissionState)
        assertNotEquals(PaymentSubmissionState.SUBMITTING, vm.paymentDraft.value.submissionState)
        assertEquals(originalRequestId, vm.paymentDraft.value.requestId)
        assertEquals("350", vm.paymentDraft.value.amountText)
        assertEquals("2026-11-18", vm.paymentDraft.value.paymentDate)
        assertEquals(PaymentMode.UPI, vm.paymentDraft.value.mode)
        assertEquals("November partial", vm.paymentDraft.value.note)
        assertTrue(vm.paymentDraft.value.statusMessage.contains("Disk full"))
        assertEquals(0, repo.fetchByRequestIdCalls)
        assertEquals(0, repo.commitInstallmentCalls)
        assertTrue(repo.paymentsByTeacher[uid].isNullOrEmpty())

        // Recover local storage and retry with unchanged draft -> commits cleanly using the exact same requestId
        faultyStore.upsertFailure = null
        vm.submitPaymentDraft(student) { confirmed = true }

        assertTrue(confirmed)
        assertEquals(PaymentSubmissionState.CONFIRMED, vm.paymentDraft.value.submissionState)
        assertEquals(1, repo.commitInstallmentCalls)
        val saved = repo.paymentsByTeacher[uid]?.values?.toList().orEmpty()
        assertEquals(1, saved.size)
        assertEquals(originalRequestId, saved.first().requestId)
        assertEquals(350L, saved.first().amount)
        assertEquals(PaymentMode.UPI.name, saved.first().mode)
        assertTrue(delegate.loadForTeacher(uid).isEmpty())
    }

    // Stage 1 Regression Test 2: Local write failure during retry of earlier uncertain attempt preserves UNCERTAIN state
    @Test
    fun `local write failure during retry of uncertain intent preserves uncertain state makes zero Firestore calls and checks Firestore upon recovery`() = runTest {
        val delegate = InMemoryPendingPaymentStore()
        val faultyStore = FaultyPendingPaymentStore(delegate)
        val repo = FakeFeeTrackerDataSource()
        val uid = "teacher_uncertain_local_fail"
        val student = sampleStudent(teacherUid = uid)
        repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

        val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true, faultyStore)
        vm.openNewPaymentIntent(student, "2026-11", 500L)
        vm.updatePaymentDraftField(amountText = "400", paymentDate = "2026-11-12", mode = PaymentMode.CASH)
        val reqId = vm.paymentDraft.value.requestId

        // First attempt reached Firestore boundary and timed out -> UNCERTAIN_NEEDS_CONFIRMATION
        repo.nextCommitFailure = IOException("Network timeout")
        vm.submitPaymentDraft(student)
        assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm.paymentDraft.value.submissionState)

        // Now local storage fails on retry before touching Firestore
        repo.callOrderLog.clear()
        repo.fetchByRequestIdCalls = 0
        repo.commitInstallmentCalls = 0
        faultyStore.upsertFailure = IOException("Read-only filesystem")

        vm.resolveOrRetryPendingIntent(reqId)
        assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm.unresolvedPaymentIntents.value.first().submissionState)
        assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm.paymentDraft.value.submissionState)
        assertEquals(reqId, vm.paymentDraft.value.requestId)
        assertTrue(vm.paymentDraft.value.isPersistedPendingIntent)
        assertEquals(0, repo.fetchByRequestIdCalls)
        assertEquals(0, repo.commitInstallmentCalls)

        // Also verify sheet retry button path preserves UNCERTAIN_NEEDS_CONFIRMATION and calls zero Firestore
        vm.submitPaymentDraft(student)
        assertEquals(PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION, vm.paymentDraft.value.submissionState)
        assertEquals(0, repo.fetchByRequestIdCalls)
        assertEquals(0, repo.commitInstallmentCalls)

        // Recover local storage -> retry must check Firestore BEFORE attempting commit
        faultyStore.upsertFailure = null
        var confirmed = false
        vm.resolveOrRetryPendingIntent(reqId) { confirmed = true }

        assertTrue(confirmed)
        assertEquals(listOf("lookup:$reqId", "commit:$reqId"), repo.callOrderLog)
        assertEquals(PaymentSubmissionState.CONFIRMED, vm.paymentDraft.value.submissionState)
    }

    // Stage 1 Regression Test 3: Local cleanup failure after Firestore confirmation keeps CONFIRMED outcome and reconciles by requestId on restart
    @Test
    fun `local cleanup failure after Firestore confirmation keeps confirmed state and leftover record reconciles on restart`() = runTest {
        val tempDir = newTempStoreDir()
        try {
            val fileStore = FilePendingPaymentStore(tempDir, testDispatcher)
            val faultyStore = FaultyPendingPaymentStore(fileStore)
            faultyStore.removeFailure = IOException("Delete blocked")

            val repo = FakeFeeTrackerDataSource()
            val uid = "teacher_cleanup_fail"
            val student = sampleStudent(teacherUid = uid)
            repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

            val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true, faultyStore)
            vm.openNewPaymentIntent(student, "2026-11", 500L)
            vm.updatePaymentDraftField(amountText = "500", paymentDate = "2026-11-10", mode = PaymentMode.CASH)
            val reqId = vm.paymentDraft.value.requestId

            var confirmed = false
            vm.submitPaymentDraft(student) { confirmed = true }

            // Even though local removeIntent failed, Firestore confirmed so outcome stays CONFIRMED
            assertTrue(confirmed)
            assertEquals(PaymentSubmissionState.CONFIRMED, vm.paymentDraft.value.submissionState)
            assertEquals(1, repo.paymentsByTeacher[uid]?.size)
            assertEquals(reqId, fileStore.loadForTeacher(uid).single().requestId)

            // Simulate app restart after storage recovers: leftover record restores with same requestId and reconciles without duplicate write
            faultyStore.removeFailure = null
            repo.callOrderLog.clear()
            val vmAfterRestart = FeeTrackerViewModel(repo, uid, "t@example.com", true, fileStore)
            assertEquals(1, vmAfterRestart.unresolvedPaymentIntents.value.size)
            assertEquals(reqId, vmAfterRestart.unresolvedPaymentIntents.value.first().requestId)
            assertEquals(
                PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION,
                vmAfterRestart.unresolvedPaymentIntents.value.first().submissionState
            )

            var reconciledConfirmed = false
            vmAfterRestart.resolveOrRetryPendingIntent(reqId) { reconciledConfirmed = true }

            assertTrue(reconciledConfirmed)
            assertEquals(listOf("lookup:$reqId"), repo.callOrderLog)
            assertEquals(1, repo.paymentsByTeacher[uid]?.size)
            assertTrue(vmAfterRestart.unresolvedPaymentIntents.value.isEmpty())
            assertTrue(fileStore.loadForTeacher(uid).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // Stage 1 Regression Test 4: CancellationException is not swallowed and guard is always released
    @Test
    fun `cancellation during local write rethrows CancellationException and releases submission guard`() = runTest {
        val delegate = InMemoryPendingPaymentStore()
        val faultyStore = FaultyPendingPaymentStore(delegate)
        val repo = FakeFeeTrackerDataSource()
        val uid = "teacher_cancel"
        val student = sampleStudent(teacherUid = uid)
        repo.studentsByTeacher[uid] = linkedMapOf(student.id to student)

        faultyStore.upsertFailure = CancellationException("Parent scope cancelled write")
        val vm = FeeTrackerViewModel(repo, uid, "t@example.com", true, faultyStore)
        vm.openNewPaymentIntent(student, "2026-11", 500L)
        vm.updatePaymentDraftField(amountText = "250", paymentDate = "2026-11-11", mode = PaymentMode.CASH)
        vm.submitPaymentDraft(student)

        // CancellationException must not be converted into a non-cancellation storage FAILED message,
        // and isSubmissionInFlight must be released so subsequent submissions succeed.
        assertEquals(0, repo.commitInstallmentCalls)
        assertFalse(vm.paymentDraft.value.statusMessage.contains("Could not save payment locally"))

        faultyStore.upsertFailure = null
        vm.openNewPaymentIntent(student, "2026-11", 500L)
        vm.updatePaymentDraftField(amountText = "250", paymentDate = "2026-11-11", mode = PaymentMode.CASH)
        var confirmed = false
        vm.submitPaymentDraft(student) { confirmed = true }
        assertTrue(confirmed)
        assertEquals(PaymentSubmissionState.CONFIRMED, vm.paymentDraft.value.submissionState)
    }

    // Stage 2 Motion Test 1: Respects ANIMATOR_DURATION_SCALE = 0f and scales normal durations cleanly
    @Test
    fun `motion tokens snap cleanly when animator scale is zero and scale normally otherwise`() {
        assertEquals(0, MotionTokens.scaledDuration(MotionTokens.DURATION_TAB_FADE_MS, 0f))
        assertEquals(0, MotionTokens.scaledDuration(MotionTokens.DURATION_STANDARD_MS, -1f))
        assertEquals(180, MotionTokens.scaledDuration(180, 1f))
        assertEquals(90, MotionTokens.scaledDuration(180, 0.5f))

        assertTrue(MotionTokens.tweenOrSnap<Float>(180, 0f) is SnapSpec)
        assertTrue(MotionTokens.tweenOrSnap<Float>(180, 1f) is TweenSpec)

        assertEquals(EnterTransition.None, MotionTokens.tabFadeEnter(0f))
        assertEquals(ExitTransition.None, MotionTokens.tabFadeExit(0f))
        assertEquals(EnterTransition.None, MotionTokens.inlineExpandEnter(0f))
        assertEquals(ExitTransition.None, MotionTokens.inlineShrinkExit(0f))

        val noAnimTransform = MotionTokens.directionalContentTransform(forward = true, scale = 0f)
        assertEquals(EnterTransition.None, noAnimTransform.targetContentEnter)
        assertEquals(ExitTransition.None, noAnimTransform.initialContentExit)

        assertNotEquals(EnterTransition.None, MotionTokens.tabFadeEnter(1f))
        assertNotEquals(ExitTransition.None, MotionTokens.tabFadeExit(1f))
    }

    // Stage 2 Motion Test 2: ContentStateBucket remains CONTENT across Firestore snapshot updates
    @Test
    fun `content state bucket stays CONTENT across repeated live data emissions`() {
        val loadingStudents: UiState<List<Student>> = UiState.Loading
        val loadedPayments: UiState<List<PaymentRecord>> = UiState.Success(emptyList())
        assertEquals(
            ContentStateBucket.LOADING,
            contentStateBucketFor(loadingStudents, loadedPayments)
        )

        val snapshot1 = UiState.Success(listOf(sampleStudent(id = "s1")))
        val snapshot2 = UiState.Success(listOf(sampleStudent(id = "s1"), sampleStudent(id = "s2")))
        assertEquals(
            ContentStateBucket.CONTENT,
            contentStateBucketFor(snapshot1, loadedPayments)
        )
        assertEquals(
            ContentStateBucket.CONTENT,
            contentStateBucketFor(snapshot2, loadedPayments)
        )

        val erroredStudents: UiState<List<Student>> = UiState.Error("Offline")
        assertEquals(
            ContentStateBucket.ERROR,
            contentStateBucketFor(erroredStudents, loadedPayments)
        )
    }

    @Test
    fun `formatBillingMonthShort formats valid YYYY-MM months compactly and preserves invalid inputs`() {
        assertEquals("Jan 2026", BillingCalculator.formatBillingMonthShort("2026-01"))
        assertEquals("Jun 2026", BillingCalculator.formatBillingMonthShort("2026-06"))
        assertEquals("Dec 2026", BillingCalculator.formatBillingMonthShort("2026-12"))
        assertEquals("Dec 2026", BillingCalculator.formatBillingMonthShort(" 2026-12 "))
        assertEquals("2026-13", BillingCalculator.formatBillingMonthShort("2026-13"))
        assertEquals("invalid", BillingCalculator.formatBillingMonthShort("invalid"))
    }

    @Test
    fun `localization catalogs provide concise single-line search hints and full accessible descriptions`() {
        AppLanguage.entries.forEach { lang ->
            val strings = LocalizationCatalog.forLanguage(lang)
            assertTrue(strings.searchStudentsHint.isNotBlank())
            assertTrue(strings.searchTeachersHint.isNotBlank())
            assertTrue(strings.searchNameOrRollHint.isNotBlank())
            assertTrue(strings.searchTeachersA11y.isNotBlank())
        }
        assertEquals("Search students", LocalizationCatalog.forLanguage(AppLanguage.ENGLISH).searchStudentsHint)
        assertEquals("Search teachers", LocalizationCatalog.forLanguage(AppLanguage.ENGLISH).searchTeachersHint)
    }
}
