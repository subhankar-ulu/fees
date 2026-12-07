package com.example

import com.example.data.FeeTrackerDataSource
import com.example.domain.BillingCalculator
import com.example.domain.CsvExporter
import com.example.domain.MonthlyFeeStatus
import com.example.domain.PdfReportGenerator
import com.example.model.AdminConfig
import com.example.model.ApprovalStatus
import com.example.model.ApprovedEmailRecord
import com.example.model.PaymentCommitResult
import com.example.model.PaymentMode
import com.example.model.PaymentRecord
import com.example.model.PendingPaymentIntent
import com.example.model.Student
import com.example.model.TeacherProfile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * In-memory Fake implementation of [FeeTrackerDataSource] for testing retry-safe idempotency,
 * conflict detection, strict calendar validation, effective-month fee/status history,
 * and end-to-end teacher -> approval -> student -> installment -> ledger flow.
 */
class FakeFeeTrackerDataSource : FeeTrackerDataSource {
    val teachers = mutableMapOf<String, TeacherProfile>()
    val approvals = mutableMapOf<String, ApprovedEmailRecord>()
    val studentsByTeacher = mutableMapOf<String, MutableMap<String, Student>>()
    val paymentsByTeacher = mutableMapOf<String, MutableMap<String, PaymentRecord>>()

    var nextLookupFailure: Throwable? = null
    var nextCommitFailure: Throwable? = null
    var writeBeforeCommitFailure: Boolean = false
    var simulatedCommitDelayMs: Long = 0L
    var fetchByRequestIdCalls: Int = 0
    var commitInstallmentCalls: Int = 0
    val callOrderLog = mutableListOf<String>()

    private val profileFlow = MutableStateFlow<TeacherProfile?>(null)
    private val approvalFlow = MutableStateFlow<ApprovedEmailRecord?>(null)
    private val studentsFlow = MutableStateFlow<List<Student>>(emptyList())
    private val paymentsFlow = MutableStateFlow<List<PaymentRecord>>(emptyList())
    private val allTeachersFlow = MutableStateFlow<List<TeacherProfile>>(emptyList())
    private val allApprovalsFlow = MutableStateFlow<List<ApprovedEmailRecord>>(emptyList())

    override fun observeTeacherProfile(uid: String): Flow<TeacherProfile?> {
        profileFlow.value = teachers[uid]
        return profileFlow
    }

    override fun observeApprovalRecord(normalizedEmail: String): Flow<ApprovedEmailRecord?> {
        approvalFlow.value = approvals[AdminConfig.normalizeEmail(normalizedEmail)]
        return approvalFlow
    }

    override fun observeStudents(teacherUid: String): Flow<List<Student>> {
        studentsFlow.value = studentsByTeacher[teacherUid]?.values?.toList().orEmpty()
        return studentsFlow
    }

    override fun observePayments(teacherUid: String): Flow<List<PaymentRecord>> {
        paymentsFlow.value = paymentsByTeacher[teacherUid]?.values?.toList().orEmpty()
        return paymentsFlow
    }

    override fun observeAllTeachersForAdmin(): Flow<List<TeacherProfile>> {
        allTeachersFlow.value = teachers.values.toList()
        return allTeachersFlow
    }

    override fun observeAllApprovalsForAdmin(): Flow<List<ApprovedEmailRecord>> {
        allApprovalsFlow.value = approvals.values.toList()
        return allApprovalsFlow
    }

    override suspend fun createOrCompleteTeacherProfile(
        uid: String,
        email: String,
        name: String,
        mobile: String,
        centreName: String,
        address: String,
        language: String,
        isPreApprovedOrAdmin: Boolean
    ): Result<Unit> {
        val normEmail = AdminConfig.normalizeEmail(email)
        val profile = TeacherProfile(
            id = uid,
            uid = uid,
            email = normEmail,
            name = name,
            mobile = mobile,
            centreName = centreName,
            address = address,
            currencySymbol = "₹",
            defaultMonthlyFee = 0L,
            monthlyDueDay = 10L,
            language = language,
            status = if (isPreApprovedOrAdmin) ApprovalStatus.APPROVED.name else ApprovalStatus.PENDING.name
        )
        teachers[uid] = profile
        profileFlow.value = profile
        allTeachersFlow.value = teachers.values.toList()
        return Result.success(Unit)
    }

    override suspend fun syncTeacherApprovedStatus(uid: String): Result<Unit> {
        val existing = teachers[uid] ?: return Result.failure(IllegalStateException("Missing profile"))
        val updated = existing.copy(status = ApprovalStatus.APPROVED.name)
        teachers[uid] = updated
        profileFlow.value = updated
        return Result.success(Unit)
    }

    override suspend fun updateTeacherSettings(
        uid: String,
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
        language: String
    ): Result<Unit> {
        val existing = teachers[uid] ?: return Result.failure(IllegalStateException("Missing profile"))
        val updated = existing.copy(
            name = name,
            mobile = mobile,
            centreName = centreName,
            address = address,
            tagline = tagline,
            profilePhotoBase64 = profilePhotoBase64,
            bannerBase64 = bannerBase64,
            currencySymbol = currencySymbol,
            defaultMonthlyFee = defaultMonthlyFee, // 0 stays 0
            monthlyDueDay = monthlyDueDay,
            language = language
        )
        teachers[uid] = updated
        profileFlow.value = updated
        return Result.success(Unit)
    }

    override suspend fun addStudent(
        teacherUid: String,
        name: String,
        rollNumber: String,
        className: String,
        batch: String,
        guardianPhone: String,
        monthlyFee: Long,
        admissionDate: String,
        active: Boolean,
        photoBase64: String
    ): Result<String> {
        if (!BillingCalculator.isValidDate(admissionDate)) {
            return Result.failure(IllegalArgumentException("Admission date must be a valid calendar date (YYYY-MM-DD)"))
        }
        val map = studentsByTeacher.getOrPut(teacherUid) { linkedMapOf() }
        val stuId = "stu_${map.size + 1}"
        val admMonth = BillingCalculator.monthFromDate(admissionDate)
        val student = Student(
            id = stuId,
            teacherUid = teacherUid,
            name = name,
            rollNumber = rollNumber,
            className = className,
            batch = batch,
            guardianPhone = guardianPhone,
            monthlyFee = monthlyFee,
            admissionDate = admissionDate.trim(),
            admissionMonth = admMonth,
            active = active,
            photoBase64 = photoBase64,
            feeHistory = BillingCalculator.serializeFeeHistory(listOf(admMonth to monthlyFee)),
            statusHistory = BillingCalculator.serializeStatusHistory(listOf(admMonth to active))
        )
        map[stuId] = student
        studentsFlow.value = map.values.toList()
        return Result.success(stuId)
    }

    override suspend fun updateStudent(
        teacherUid: String,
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
        photoBase64: String
    ): Result<Unit> {
        if (!BillingCalculator.isValidDate(admissionDate)) {
            return Result.failure(IllegalArgumentException("Admission date must be a valid calendar date (YYYY-MM-DD)"))
        }
        val map = studentsByTeacher.getOrPut(teacherUid) { linkedMapOf() }
        val admMonth = BillingCalculator.monthFromDate(admissionDate)
        val feeHistory = if (newMonthlyFee != student.monthlyFee) {
            BillingCalculator.appendOrUpdateFeeHistory(student.feeHistory, feeEffectiveMonth, newMonthlyFee)
        } else {
            student.feeHistory
        }
        val currentEffectiveForStatusMonth = BillingCalculator.isStudentActiveInMonth(student, statusEffectiveMonth)
        val currentEffectiveNow = BillingCalculator.isStudentActiveInMonth(student, BillingCalculator.currentLocalMonth())
        val statusHistory = if (
            newActive != currentEffectiveForStatusMonth ||
            newActive != currentEffectiveNow ||
            student.statusHistory.isBlank()
        ) {
            BillingCalculator.appendOrUpdateStatusHistory(student.statusHistory, statusEffectiveMonth, newActive)
        } else {
            student.statusHistory
        }
        val syncedActive = BillingCalculator.isStudentActiveInMonth(
            student.copy(admissionMonth = admMonth, active = newActive, statusHistory = statusHistory),
            BillingCalculator.currentLocalMonth()
        )
        val updated = student.copy(
            name = name,
            rollNumber = rollNumber,
            className = className,
            batch = batch,
            guardianPhone = guardianPhone,
            monthlyFee = newMonthlyFee,
            admissionDate = admissionDate.trim(),
            admissionMonth = admMonth,
            active = syncedActive,
            photoBase64 = photoBase64,
            feeHistory = feeHistory,
            statusHistory = statusHistory
        )
        map[student.id] = updated
        studentsFlow.value = map.values.toList()
        return Result.success(Unit)
    }

    override suspend fun toggleStudentActiveStatus(
        teacherUid: String,
        student: Student,
        newActive: Boolean,
        effectiveMonth: String
    ): Result<Unit> {
        val map = studentsByTeacher.getOrPut(teacherUid) { linkedMapOf() }
        val updatedHistory = BillingCalculator.appendOrUpdateStatusHistory(
            student.statusHistory,
            effectiveMonth,
            newActive
        )
        val syncedActive = BillingCalculator.isStudentActiveInMonth(
            student.copy(active = newActive, statusHistory = updatedHistory),
            BillingCalculator.currentLocalMonth()
        )
        val updated = student.copy(active = syncedActive, statusHistory = updatedHistory)
        map[student.id] = updated
        studentsFlow.value = map.values.toList()
        return Result.success(Unit)
    }

    override suspend fun permanentlyDeleteStudent(teacherUid: String, studentId: String): Result<Unit> {
        val map = studentsByTeacher[teacherUid] ?: return Result.success(Unit)
        map.remove(studentId)
        studentsFlow.value = map.values.toList()
        return Result.success(Unit)
    }

    override suspend fun fetchPaymentByRequestId(
        teacherUid: String,
        requestId: String
    ): Result<PaymentRecord?> {
        fetchByRequestIdCalls++
        callOrderLog.add("lookup:$requestId")
        val failure = nextLookupFailure
        if (failure != null) {
            nextLookupFailure = null
            return Result.failure(failure)
        }
        val record = paymentsByTeacher[teacherUid]?.get(requestId.trim())
        return Result.success(record)
    }

    /**
     * Retry-safe idempotent payment commit: keyed by [requestId], with 5-field conflict checking
     * and strict calendar date validation.
     */
    override suspend fun commitInstallmentPayment(
        teacherUid: String,
        requestId: String,
        student: Student,
        billingMonth: String,
        amount: Long,
        paymentDate: String,
        mode: PaymentMode,
        note: String
    ): Result<PaymentCommitResult> {
        commitInstallmentCalls++
        callOrderLog.add("commit:$requestId")
        if (!BillingCalculator.isValidDate(paymentDate)) {
            return Result.failure(IllegalArgumentException("Payment date must be a valid calendar date (YYYY-MM-DD)"))
        }
        if (simulatedCommitDelayMs > 0L) {
            delay(simulatedCommitDelayMs)
        }

        val map = paymentsByTeacher.getOrPut(teacherUid) { linkedMapOf() }
        val failure = nextCommitFailure
        if (failure != null) {
            nextCommitFailure = null
            if (writeBeforeCommitFailure) {
                writeBeforeCommitFailure = false
                if (!map.containsKey(requestId)) {
                    map[requestId] = PaymentRecord(
                        id = requestId,
                        teacherUid = teacherUid,
                        requestId = requestId,
                        studentId = student.id,
                        studentNameSnapshot = student.name,
                        studentRollSnapshot = student.rollNumber,
                        billingMonth = billingMonth.trim(),
                        amount = amount,
                        paymentDate = paymentDate.trim(),
                        mode = mode.name,
                        note = note.trim()
                    )
                    paymentsFlow.value = map.values.toList()
                }
            }
            return Result.failure(failure)
        }

        val existing = map[requestId]
        if (existing != null) {
            val intent = PendingPaymentIntent(
                teacherUid = teacherUid,
                requestId = requestId,
                studentId = student.id,
                studentNameSnapshot = student.name,
                studentRollSnapshot = student.rollNumber,
                billingMonth = billingMonth.trim(),
                amount = amount,
                paymentDate = paymentDate.trim(),
                mode = mode,
                note = note.trim()
            )
            val conflict = BillingCalculator.detectPaymentIntentConflict(intent, existing)
            return if (conflict != null) {
                Result.success(PaymentCommitResult.Conflict(existing, conflict))
            } else {
                Result.success(PaymentCommitResult.Confirmed(alreadyExisted = true))
            }
        }

        map[requestId] = PaymentRecord(
            id = requestId,
            teacherUid = teacherUid,
            requestId = requestId,
            studentId = student.id,
            studentNameSnapshot = student.name,
            studentRollSnapshot = student.rollNumber,
            billingMonth = billingMonth.trim(),
            amount = amount,
            paymentDate = paymentDate.trim(),
            mode = mode.name,
            note = note.trim()
        )
        paymentsFlow.value = map.values.toList()
        return Result.success(PaymentCommitResult.Confirmed(alreadyExisted = false))
    }

    override suspend fun deleteSingleInstallment(teacherUid: String, paymentId: String): Result<Unit> {
        val map = paymentsByTeacher[teacherUid] ?: return Result.success(Unit)
        map.remove(paymentId)
        paymentsFlow.value = map.values.toList()
        return Result.success(Unit)
    }

    override suspend fun deleteAllInstallmentsForStudentMonth(
        teacherUid: String,
        studentId: String,
        billingMonth: String,
        installments: List<PaymentRecord>
    ): Result<Int> {
        val map = paymentsByTeacher[teacherUid] ?: return Result.success(0)
        var removed = 0
        installments.forEach {
            if (map.remove(it.id) != null) removed++
        }
        paymentsFlow.value = map.values.toList()
        return Result.success(removed)
    }

    override suspend fun adminSetTeacherApproval(
        adminEmail: String,
        targetEmail: String,
        targetTeacherUid: String?,
        newStatus: ApprovalStatus,
        note: String
    ): Result<Unit> {
        val normTarget = AdminConfig.normalizeEmail(targetEmail)
        if (normTarget in AdminConfig.ADMIN_EMAILS && newStatus != ApprovalStatus.APPROVED) {
            return Result.failure(IllegalArgumentException("Protected administrator accounts cannot be rejected or revoked."))
        }
        val rec = ApprovedEmailRecord(
            id = normTarget,
            email = normTarget,
            status = newStatus.name,
            updatedBy = AdminConfig.normalizeEmail(adminEmail),
            note = note
        )
        approvals[normTarget] = rec
        approvalFlow.value = rec
        allApprovalsFlow.value = approvals.values.toList()
        if (!targetTeacherUid.isNullOrBlank()) {
            val t = teachers[targetTeacherUid]
            if (t != null) {
                val updated = t.copy(status = newStatus.name)
                teachers[targetTeacherUid] = updated
                profileFlow.value = updated
            }
        }
        return Result.success(Unit)
    }
}

class ExampleUnitTest {

    // Acceptance Case 1:
    // "A ₹500 fee with ₹200 Cash leaves ₹300 due. A second ₹300 UPI installment makes it Paid with exactly two records."
    @Test
    fun `500 fee with 200 Cash leaves 300 due and second 300 UPI installment makes it Paid with two records`() {
        val student = Student(
            id = "stu_1",
            teacherUid = "t_1",
            name = "অরিজিৎ সেন (Arijit Sen)",
            rollNumber = "007",
            className = "10",
            batch = "Morning",
            guardianPhone = "09830011223",
            monthlyFee = 500L,
            admissionDate = "2026-11-01",
            admissionMonth = "2026-11",
            active = true,
            feeHistory = "2026-11:500",
            statusHistory = "2026-11:ACTIVE"
        )

        val inst1 = PaymentRecord(
            id = "req_1",
            teacherUid = "t_1",
            requestId = "req_1",
            studentId = "stu_1",
            studentNameSnapshot = student.name,
            studentRollSnapshot = student.rollNumber,
            billingMonth = "2026-11",
            amount = 200L,
            paymentDate = "2026-11-05",
            mode = PaymentMode.CASH.name
        )

        val afterFirst = BillingCalculator.calculateMonthlyLedger(
            students = listOf(student),
            allPayments = listOf(inst1),
            billingMonth = "2026-11",
            monthlyDueDay = 10,
            todayDate = "2026-11-05"
        )

        assertEquals(1, afterFirst.eligibleRows.size)
        val row1 = afterFirst.eligibleRows.first()
        assertEquals(500L, row1.expectedFee)
        assertEquals(200L, row1.paidAmount)
        assertEquals(300L, row1.dueAmount)
        assertEquals(MonthlyFeeStatus.PARTIAL, row1.status)
        assertEquals(1, afterFirst.dueOrPartialStudentCount)

        val inst2 = PaymentRecord(
            id = "req_2",
            teacherUid = "t_1",
            requestId = "req_2",
            studentId = "stu_1",
            studentNameSnapshot = student.name,
            studentRollSnapshot = student.rollNumber,
            billingMonth = "2026-11",
            amount = 300L,
            paymentDate = "2026-11-12",
            mode = PaymentMode.UPI.name
        )

        val afterSecond = BillingCalculator.calculateMonthlyLedger(
            students = listOf(student),
            allPayments = listOf(inst1, inst2),
            billingMonth = "2026-11",
            monthlyDueDay = 10,
            todayDate = "2026-11-12"
        )

        val row2 = afterSecond.eligibleRows.first()
        assertEquals(500L, row2.expectedFee)
        assertEquals(500L, row2.paidAmount)
        assertEquals(0L, row2.dueAmount)
        assertEquals(MonthlyFeeStatus.PAID, row2.status)
        assertEquals(2, row2.installments.size)
        assertEquals(0, afterSecond.dueOrPartialStudentCount)
        assertEquals(1, afterSecond.paidOrOverpaidStudentCount)
    }

    // Acceptance Case 2:
    // "A double tap, retry, or rotation during submission does not duplicate a payment."
    @Test
    fun `double tap or retry with same requestId commits strictly one installment while new requestId creates second`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        val student = Student(
            id = "stu_1",
            teacherUid = "t_1",
            name = "Priya Sharma",
            rollNumber = "01",
            className = "9",
            batch = "Evening",
            guardianPhone = "09123456789",
            monthlyFee = 600L,
            admissionDate = "2026-10-01",
            admissionMonth = "2026-10",
            active = true,
            feeHistory = "2026-10:600",
            statusHistory = "2026-10:ACTIVE"
        )

        val stableRequestId = "req_intent_abc123"
        // Simulate double tap + network retry + rotation re-submit with the same requestId
        repo.commitInstallmentPayment("t_1", stableRequestId, student, "2026-11", 300L, "2026-11-10", PaymentMode.CASH, "")
        repo.commitInstallmentPayment("t_1", stableRequestId, student, "2026-11", 300L, "2026-11-10", PaymentMode.CASH, "")
        repo.commitInstallmentPayment("t_1", stableRequestId, student, "2026-11", 300L, "2026-11-10", PaymentMode.CASH, "")

        val paymentsAfterRetries = repo.paymentsByTeacher["t_1"]?.values?.toList().orEmpty()
        assertEquals(1, paymentsAfterRetries.size)
        assertEquals(300L, paymentsAfterRetries.sumOf { it.amount })

        // Genuinely new installment gets a new requestId
        val secondRequestId = "req_intent_def456"
        repo.commitInstallmentPayment("t_1", secondRequestId, student, "2026-11", 300L, "2026-11-18", PaymentMode.UPI, "")

        val paymentsAfterNew = repo.paymentsByTeacher["t_1"]?.values?.toList().orEmpty()
        assertEquals(2, paymentsAfterNew.size)
        assertEquals(600L, paymentsAfterNew.sumOf { it.amount })
    }

    // Acceptance Case 3:
    // "A December fee change from ₹500 to ₹650 leaves November at ₹500."
    @Test
    fun `December fee change from 500 to 650 leaves November at 500`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        val stuId = repo.addStudent(
            teacherUid = "t_1",
            name = "Rohan Das",
            rollNumber = "002",
            className = "11",
            batch = "Batch A",
            guardianPhone = "09800000001",
            monthlyFee = 500L,
            admissionDate = "2026-10-05",
            active = true,
            photoBase64 = ""
        ).getOrThrow()

        val initialStudent = repo.studentsByTeacher["t_1"]!![stuId]!!
        // Teacher updates fee to 650 effective from December (2026-12)
        repo.updateStudent(
            teacherUid = "t_1",
            student = initialStudent,
            name = initialStudent.name,
            rollNumber = initialStudent.rollNumber,
            className = initialStudent.className,
            batch = initialStudent.batch,
            guardianPhone = initialStudent.guardianPhone,
            newMonthlyFee = 650L,
            feeEffectiveMonth = "2026-12",
            admissionDate = initialStudent.admissionDate,
            newActive = true,
            statusEffectiveMonth = "2026-10",
            photoBase64 = ""
        )

        val updatedStudent = repo.studentsByTeacher["t_1"]!![stuId]!!

        val novEval = BillingCalculator.evaluateStudentForMonth(updatedStudent, "2026-11")
        assertTrue(novEval.isEligibleInMonth)
        assertEquals(500L, novEval.expectedFee)

        val decEval = BillingCalculator.evaluateStudentForMonth(updatedStudent, "2026-12")
        assertTrue(decEval.isEligibleInMonth)
        assertEquals(650L, decEval.expectedFee)

        val janEval = BillingCalculator.evaluateStudentForMonth(updatedStudent, "2027-01")
        assertTrue(janEval.isEligibleInMonth)
        assertEquals(650L, janEval.expectedFee)
    }

    // Acceptance Case 4:
    // "Admission, deactivation, and reactivation affect only the applicable billing months."
    @Test
    fun `admission deactivation and reactivation affect only the applicable billing months`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        // Admitted in 2026-09 at 400
        val stuId = repo.addStudent(
            teacherUid = "t_1",
            name = "Suman Roy",
            rollNumber = "015",
            className = "8",
            batch = "Morning",
            guardianPhone = "09988776655",
            monthlyFee = 400L,
            admissionDate = "2026-09-10",
            active = true,
            photoBase64 = ""
        ).getOrThrow()

        var student = repo.studentsByTeacher["t_1"]!![stuId]!!
        // Deactivated starting 2026-11
        repo.toggleStudentActiveStatus("t_1", student, newActive = false, effectiveMonth = "2026-11")
        student = repo.studentsByTeacher["t_1"]!![stuId]!!
        // Reactivated starting 2027-01
        repo.toggleStudentActiveStatus("t_1", student, newActive = true, effectiveMonth = "2027-01")
        student = repo.studentsByTeacher["t_1"]!![stuId]!!

        // Before admission (2026-08): not charged
        val aug = BillingCalculator.evaluateStudentForMonth(student, "2026-08")
        assertFalse(aug.isEligibleInMonth)
        assertEquals(0L, aug.expectedFee)

        // Active months (2026-09 and 2026-10): charged 400
        assertTrue(BillingCalculator.evaluateStudentForMonth(student, "2026-09").isEligibleInMonth)
        assertEquals(400L, BillingCalculator.evaluateStudentForMonth(student, "2026-09").expectedFee)
        assertTrue(BillingCalculator.evaluateStudentForMonth(student, "2026-10").isEligibleInMonth)

        // Inactive months (2026-11 and 2026-12): not charged
        assertFalse(BillingCalculator.evaluateStudentForMonth(student, "2026-11").isEligibleInMonth)
        assertFalse(BillingCalculator.evaluateStudentForMonth(student, "2026-12").isEligibleInMonth)

        // Reactivated month (2027-01): charged 400 again
        val jan = BillingCalculator.evaluateStudentForMonth(student, "2027-01")
        assertTrue(jan.isEligibleInMonth)
        assertEquals(400L, jan.expectedFee)
    }

    // Acceptance Case 5:
    // "A zero-fee student and a saved default fee of zero both remain zero."
    @Test
    fun `zero fee student and saved default fee of zero both remain zero`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        repo.createOrCompleteTeacherProfile(
            uid = "t_1",
            email = "teacher@example.com",
            name = "Teacher",
            mobile = "09000000000",
            centreName = "Centre",
            address = "",
            language = "en",
            isPreApprovedOrAdmin = true
        )
        repo.updateTeacherSettings(
            uid = "t_1",
            name = "Teacher",
            mobile = "09000000000",
            centreName = "Centre",
            address = "",
            tagline = "",
            profilePhotoBase64 = "",
            bannerBase64 = "",
            currencySymbol = "₹",
            defaultMonthlyFee = 0L,
            monthlyDueDay = 10L,
            language = "en"
        )
        assertEquals(0L, repo.teachers["t_1"]!!.defaultMonthlyFee)

        val stuId = repo.addStudent(
            teacherUid = "t_1",
            name = "Scholarship Student",
            rollNumber = "001",
            className = "12",
            batch = "A",
            guardianPhone = "09111111111",
            monthlyFee = 0L,
            admissionDate = "2026-11-01",
            active = true,
            photoBase64 = ""
        ).getOrThrow()

        val student = repo.studentsByTeacher["t_1"]!![stuId]!!
        assertEquals(0L, student.monthlyFee)

        val ledger = BillingCalculator.calculateMonthlyLedger(
            students = listOf(student),
            allPayments = emptyList(),
            billingMonth = "2026-11"
        )
        val row = ledger.eligibleRows.first()
        assertEquals(0L, row.expectedFee)
        assertEquals(0L, row.dueAmount)
        assertEquals(MonthlyFeeStatus.PAID, row.status)
    }

    // Acceptance Case 6:
    // "An overpayment never clears another student’s outstanding balance."
    @Test
    fun `overpayment never clears another students outstanding balance`() {
        val studentA = Student(
            id = "stu_a",
            teacherUid = "t_1",
            name = "Student A",
            rollNumber = "01",
            className = "10",
            batch = "A",
            guardianPhone = "09000000001",
            monthlyFee = 500L,
            admissionDate = "2026-11-01",
            admissionMonth = "2026-11",
            active = true,
            feeHistory = "2026-11:500",
            statusHistory = "2026-11:ACTIVE"
        )
        val studentB = Student(
            id = "stu_b",
            teacherUid = "t_1",
            name = "Student B",
            rollNumber = "02",
            className = "10",
            batch = "A",
            guardianPhone = "09000000001", // Two siblings sharing guardian phone number
            monthlyFee = 500L,
            admissionDate = "2026-11-01",
            admissionMonth = "2026-11",
            active = true,
            feeHistory = "2026-11:500",
            statusHistory = "2026-11:ACTIVE"
        )

        // Student A overpays ₹800 on a ₹500 fee (+₹300 overpaid)
        val overPaymentA = PaymentRecord(
            id = "req_over",
            teacherUid = "t_1",
            requestId = "req_over",
            studentId = "stu_a",
            studentNameSnapshot = "Student A",
            studentRollSnapshot = "01",
            billingMonth = "2026-11",
            amount = 800L,
            paymentDate = "2026-11-05",
            mode = PaymentMode.CASH.name
        )

        val ledger = BillingCalculator.calculateMonthlyLedger(
            students = listOf(studentA, studentB),
            allPayments = listOf(overPaymentA),
            billingMonth = "2026-11"
        )

        val rowA = ledger.eligibleRows.first { it.student.id == "stu_a" }
        val rowB = ledger.eligibleRows.first { it.student.id == "stu_b" }

        assertEquals(MonthlyFeeStatus.OVERPAID, rowA.status)
        assertEquals(300L, rowA.overpaidAmount)
        assertEquals(0L, rowA.dueAmount)

        // Student B still owes their full ₹500
        assertEquals(MonthlyFeeStatus.DUE, rowB.status)
        assertEquals(500L, rowB.dueAmount)
        assertEquals(500L, ledger.totalOutstandingDue)
        assertEquals(1, ledger.dueOrPartialStudentCount)
    }

    // Acceptance Case 7:
    // "A prior month’s fee paid today appears in today’s receipts."
    @Test
    fun `prior months fee paid today contributes to prior billing month collection and todays actual receipts`() {
        val student = Student(
            id = "stu_1",
            teacherUid = "t_1",
            name = "Kunal Verma",
            rollNumber = "005",
            className = "10",
            batch = "Morning",
            guardianPhone = "09876543210",
            monthlyFee = 500L,
            admissionDate = "2026-10-01",
            admissionMonth = "2026-10",
            active = true,
            feeHistory = "2026-10:500",
            statusHistory = "2026-10:ACTIVE"
        )

        // October (2026-10) fee paid on November 30 (2026-11-30)
        val octoberFeePaidInNovember = PaymentRecord(
            id = "req_oct_in_nov",
            teacherUid = "t_1",
            requestId = "req_oct_in_nov",
            studentId = "stu_1",
            studentNameSnapshot = "Kunal Verma",
            studentRollSnapshot = "005",
            billingMonth = "2026-10",
            amount = 500L,
            paymentDate = "2026-11-30",
            mode = PaymentMode.UPI.name
        )

        val octLedger = BillingCalculator.calculateMonthlyLedger(
            students = listOf(student),
            allPayments = listOf(octoberFeePaidInNovember),
            billingMonth = "2026-10",
            todayDate = "2026-11-30"
        )
        assertEquals(500L, octLedger.totalCollectedAll)
        assertEquals(0L, octLedger.totalOutstandingDue)

        val novDashboard = BillingCalculator.calculateDashboardMetrics(
            students = listOf(student),
            allPayments = listOf(octoberFeePaidInNovember),
            currentBillingMonth = "2026-11",
            todayDate = "2026-11-30"
        )
        // Current billing month (2026-11) collection is 0, while today's (2026-11-30) actual receipts is 500
        assertEquals(0L, novDashboard.currentMonthCollected)
        assertEquals(500L, novDashboard.todayActualReceiptsTotal)
        assertEquals(1, novDashboard.recentFivePayments.size)
    }

    // Acceptance Case 8:
    // Administrator recognition & CSV export leading zeroes + saved student name fallback
    @Test
    fun `verified administrator check and CSV exports preserve roll leading zeroes and deleted student names`() {
        assertTrue(AdminConfig.isVerifiedAdmin("admin-one@example.invalid", emailVerified = true))
        assertTrue(AdminConfig.isVerifiedAdmin("admin-two@example.invalid ", emailVerified = true))
        assertFalse(AdminConfig.isVerifiedAdmin("admin-one@example.invalid", emailVerified = false))
        assertFalse(AdminConfig.isVerifiedAdmin("other@gmail.com", emailVerified = true))

        val student = Student(
            id = "stu_1",
            teacherUid = "t_1",
            name = "দেবশ্রী চ্যাটার্জী",
            rollNumber = "0042",
            className = "10",
            batch = "Morning",
            guardianPhone = "03324567890",
            monthlyFee = 550L,
            admissionDate = "2026-11-01",
            admissionMonth = "2026-11",
            active = true
        )
        val stuCsv = CsvExporter.generateStudentsCsv(listOf(student))
        assertTrue(stuCsv.contains("\"0042\""))
        assertTrue(stuCsv.contains("\"03324567890\""))
        assertTrue(stuCsv.contains("\"দেবশ্রী চ্যাটার্জী\""))

        // Payment whose student record was later permanently removed still exports the saved studentNameSnapshot
        val orphanedPayment = PaymentRecord(
            id = "req_99",
            teacherUid = "t_1",
            requestId = "req_99",
            studentId = "deleted_stu_id",
            studentNameSnapshot = "Former Student Rahul",
            studentRollSnapshot = "009",
            billingMonth = "2026-11",
            amount = 450L,
            paymentDate = "2026-11-14",
            mode = "CASH"
        )
        val payCsv = CsvExporter.generatePaymentsCsv(listOf(orphanedPayment), emptyMap())
        assertTrue(payCsv.contains("\"Former Student Rahul\""))
        assertTrue(payCsv.contains("\"009\""))
    }

    // Phase 1 Fix 2: Strict calendar date validation (month lengths & leap years)
    @Test
    fun `strict calendar validation enforces month lengths and leap years`() {
        // Invalid calendar dates that pass naive YYYY-MM-DD regex
        assertFalse(BillingCalculator.isValidDate("2026-02-31"))
        assertFalse(BillingCalculator.isValidDate("2026-02-29"))
        assertFalse(BillingCalculator.isValidDate("2026-04-31"))
        assertFalse(BillingCalculator.isValidDate("2026-06-31"))
        assertFalse(BillingCalculator.isValidDate("2026-09-31"))
        assertFalse(BillingCalculator.isValidDate("2026-11-31"))
        assertFalse(BillingCalculator.isValidDate("2027-02-29"))
        assertFalse(BillingCalculator.isValidDate("1900-02-29")) // century non-leap year
        assertFalse(BillingCalculator.isValidDate("2026-00-10"))
        assertFalse(BillingCalculator.isValidDate("2026-13-01"))
        assertFalse(BillingCalculator.isValidDate("2026-11-00"))

        // Valid calendar dates across month lengths & leap years
        assertTrue(BillingCalculator.isValidDate("2026-01-31"))
        assertTrue(BillingCalculator.isValidDate("2026-02-28"))
        assertTrue(BillingCalculator.isValidDate("2026-03-31"))
        assertTrue(BillingCalculator.isValidDate("2026-04-30"))
        assertTrue(BillingCalculator.isValidDate("2026-07-31"))
        assertTrue(BillingCalculator.isValidDate("2026-08-31"))
        assertTrue(BillingCalculator.isValidDate("2026-12-31"))
        assertTrue(BillingCalculator.isValidDate("2024-02-29"))
        assertTrue(BillingCalculator.isValidDate("2028-02-29"))
        assertTrue(BillingCalculator.isValidDate("2000-02-29")) // 400-year leap year

        // UTC date picker round-trip preserves exact YYYY-MM-DD without timezone drift
        val leapMillis = BillingCalculator.parseDateToUtcMillis("2028-02-29")
        assertTrue(leapMillis != null)
        assertEquals("2028-02-29", BillingCalculator.formatUtcMillisToDate(leapMillis!!))
        assertNull(BillingCalculator.parseDateToUtcMillis("2027-02-29"))
    }

    @Test
    fun `repository validation rejects invalid calendar admission dates and payment dates`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        val badStudentRes = repo.addStudent(
            teacherUid = "t_1",
            name = "Invalid Date Student",
            rollNumber = "101",
            className = "10",
            batch = "A",
            guardianPhone = "09800000001",
            monthlyFee = 500L,
            admissionDate = "2027-02-29",
            active = true,
            photoBase64 = ""
        )
        assertTrue(badStudentRes.isFailure)
        assertTrue(repo.studentsByTeacher["t_1"].isNullOrEmpty())

        val validStudent = Student(
            id = "stu_valid",
            teacherUid = "t_1",
            name = "Valid Student",
            rollNumber = "102",
            className = "10",
            batch = "A",
            guardianPhone = "09800000002",
            monthlyFee = 500L,
            admissionDate = "2028-02-29",
            admissionMonth = "2028-02",
            active = true
        )
        val badPaymentRes = repo.commitInstallmentPayment(
            teacherUid = "t_1",
            requestId = "req_bad_date",
            student = validStudent,
            billingMonth = "2026-04",
            amount = 500L,
            paymentDate = "2026-04-31",
            mode = PaymentMode.CASH,
            note = ""
        )
        assertTrue(badPaymentRes.isFailure)
        assertTrue(repo.paymentsByTeacher["t_1"].isNullOrEmpty())
    }

    // Phase 1 Fix 3: Current-month active status derivation across Dashboard, Students filter, and PDF/history
    @Test
    fun `future deactivation keeps student active until effective month across dashboard active filter and monthly ledger`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        val stuId = repo.addStudent(
            teacherUid = "t_1",
            name = "Anirban Ghosh",
            rollNumber = "010",
            className = "10",
            batch = "Morning",
            guardianPhone = "09830099887",
            monthlyFee = 600L,
            admissionDate = "2026-10-01",
            active = true,
            photoBase64 = ""
        ).getOrThrow()

        val initial = repo.studentsByTeacher["t_1"]!![stuId]!!
        // Marked inactive starting December 2026 (future month relative to November 2026)
        repo.toggleStudentActiveStatus("t_1", initial, newActive = false, effectiveMonth = "2026-12")
        val updated = repo.studentsByTeacher["t_1"]!![stuId]!!

        // During November 2026: active in Dashboard count, Students active filter, and Active Student Master List PDF
        assertTrue(BillingCalculator.isStudentActiveInMonth(updated, "2026-11"))
        assertEquals(listOf(updated), PdfReportGenerator.filterActiveMasterListStudents(listOf(updated), "2026-11"))
        val novScheduled = BillingCalculator.nextScheduledStatusChange(updated, "2026-11")
        assertEquals("2026-12" to false, novScheduled)
        val novDash = BillingCalculator.calculateDashboardMetrics(
            students = listOf(updated),
            allPayments = emptyList(),
            currentBillingMonth = "2026-11",
            todayDate = "2026-11-30"
        )
        assertEquals(1, novDash.activeStudentCount)
        assertEquals(600L, novDash.currentMonthOutstandingDue)

        // Month boundary -> December 2026 begins: excluded from Dashboard count, active filter, and Active Student Master List PDF
        assertFalse(BillingCalculator.isStudentActiveInMonth(updated, "2026-12"))
        assertTrue(PdfReportGenerator.filterActiveMasterListStudents(listOf(updated), "2026-12").isEmpty())
        val decDash = BillingCalculator.calculateDashboardMetrics(
            students = listOf(updated),
            allPayments = emptyList(),
            currentBillingMonth = "2026-12",
            todayDate = "2026-12-01"
        )
        assertEquals(0, decDash.activeStudentCount)
        assertEquals(0L, decDash.currentMonthOutstandingDue)

        // Historical November ledger & fees remain consistent
        val novLedger = BillingCalculator.calculateMonthlyLedger(
            students = listOf(updated),
            allPayments = emptyList(),
            billingMonth = "2026-11",
            todayDate = "2026-12-01"
        )
        assertEquals(1, novLedger.eligibleRows.size)
        assertEquals(600L, novLedger.totalExpected)
    }

    @Test
    fun `current month deactivation and future reactivation follow effective month rules cleanly`() = runTest {
        val repo = FakeFeeTrackerDataSource()
        val stuId = repo.addStudent(
            teacherUid = "t_1",
            name = "Meera Nair",
            rollNumber = "021",
            className = "9",
            batch = "Evening",
            guardianPhone = "09700011223",
            monthlyFee = 700L,
            admissionDate = "2026-09-05",
            active = true,
            photoBase64 = ""
        ).getOrThrow()

        var student = repo.studentsByTeacher["t_1"]!![stuId]!!
        // Deactivated effective November 2026 (current-month deactivation)
        repo.toggleStudentActiveStatus("t_1", student, newActive = false, effectiveMonth = "2026-11")
        student = repo.studentsByTeacher["t_1"]!![stuId]!!

        assertTrue(BillingCalculator.isStudentActiveInMonth(student, "2026-10"))
        assertFalse(BillingCalculator.isStudentActiveInMonth(student, "2026-11"))
        val novDash = BillingCalculator.calculateDashboardMetrics(
            students = listOf(student),
            allPayments = emptyList(),
            currentBillingMonth = "2026-11",
            todayDate = "2026-11-15"
        )
        assertEquals(0, novDash.activeStudentCount)

        // Scheduled reactivation starting January 2027
        repo.toggleStudentActiveStatus("t_1", student, newActive = true, effectiveMonth = "2027-01")
        student = repo.studentsByTeacher["t_1"]!![stuId]!!

        // Still inactive in Nov and Dec 2026, active again in Jan 2027
        assertFalse(BillingCalculator.isStudentActiveInMonth(student, "2026-11"))
        assertFalse(BillingCalculator.isStudentActiveInMonth(student, "2026-12"))
        assertEquals("2027-01" to true, BillingCalculator.nextScheduledStatusChange(student, "2026-12"))
        assertTrue(BillingCalculator.isStudentActiveInMonth(student, "2027-01"))

        val janDash = BillingCalculator.calculateDashboardMetrics(
            students = listOf(student),
            allPayments = emptyList(),
            currentBillingMonth = "2027-01",
            todayDate = "2027-01-01"
        )
        assertEquals(1, janDash.activeStudentCount)
        assertEquals(700L, janDash.currentMonthOutstandingDue)
    }
}
