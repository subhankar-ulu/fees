package com.example.domain

import com.example.model.PaymentMode
import com.example.model.PaymentRecord
import com.example.model.PendingPaymentIntent
import com.example.model.Student
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

enum class MonthlyFeeStatus {
    DUE,
    PARTIAL,
    PAID,
    OVERPAID,
    NOT_APPLICABLE // Before admission or inactive in that month
}

data class EffectiveFeeEvaluation(
    val isEligibleInMonth: Boolean,
    val expectedFee: Long,
    val hasIncompleteHistoryFlag: Boolean,
    val ineligibilityReason: String? = null // "BEFORE_ADMISSION" or "INACTIVE"
)

data class StudentMonthLedgerRow(
    val student: Student,
    val billingMonth: String,
    val isEligibleInMonth: Boolean,
    val expectedFee: Long,
    val paidAmount: Long,
    val dueAmount: Long,
    val overpaidAmount: Long,
    val status: MonthlyFeeStatus,
    val isOverdue: Boolean,
    val hasIncompleteHistoryFlag: Boolean,
    val installments: List<PaymentRecord>
)

data class UnmatchedMonthReceipt(
    val studentId: String,
    val studentName: String,
    val studentRoll: String,
    val reason: String, // "OUTSIDE_ELIGIBLE_ROSTER" or "REMOVED_STUDENT"
    val totalCollected: Long,
    val installments: List<PaymentRecord>
)

data class MonthlyLedgerSummary(
    val billingMonth: String,
    val eligibleRows: List<StudentMonthLedgerRow>,
    val outsideRosterReceipts: List<UnmatchedMonthReceipt>,
    val totalExpected: Long,
    val totalCollectedFromEligible: Long,
    val totalCollectedOutsideRoster: Long,
    val totalCollectedAll: Long,
    val totalOutstandingDue: Long,
    val totalOverpaid: Long,
    val dueOrPartialStudentCount: Int,
    val paidOrOverpaidStudentCount: Int
)

data class DashboardMetrics(
    val currentBillingMonth: String,
    val todayDate: String,
    val activeStudentCount: Int,
    val currentMonthCollected: Long,
    val currentMonthOutstandingDue: Long,
    val studentsWithOutstandingDuesCount: Int,
    val todayActualReceiptsTotal: Long,
    val recentFivePayments: List<PaymentRecord>
)

object BillingCalculator {

    private val MONTH_REGEX = Regex("^[0-9]{4}-(0[1-9]|1[0-2])$")
    private val DATE_REGEX = Regex("^[0-9]{4}-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$")

    fun isValidMonth(month: String): Boolean = MONTH_REGEX.matches(month.trim())

    fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> 0
    }

    fun isValidDate(date: String): Boolean {
        val trimmed = date.trim()
        if (!DATE_REGEX.matches(trimmed)) return false
        val year = trimmed.substring(0, 4).toIntOrNull() ?: return false
        val month = trimmed.substring(5, 7).toIntOrNull() ?: return false
        val day = trimmed.substring(8, 10).toIntOrNull() ?: return false
        if (year < 1 || month !in 1..12) return false
        return day in 1..daysInMonth(year, month)
    }

    fun parseDateToUtcMillis(date: String): Long? {
        if (!isValidDate(date)) return null
        val trimmed = date.trim()
        val year = trimmed.substring(0, 4).toInt()
        val month = trimmed.substring(5, 7).toInt()
        val day = trimmed.substring(8, 10).toInt()
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
        }
        return cal.timeInMillis
    }

    fun formatUtcMillisToDate(utcMillis: Long): String {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = utcMillis
        }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun currentLocalDate(calendar: Calendar = Calendar.getInstance()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = calendar.timeZone
        return sdf.format(calendar.time)
    }

    fun currentLocalMonth(calendar: Calendar = Calendar.getInstance()): String {
        val sdf = SimpleDateFormat("yyyy-MM", Locale.US)
        sdf.timeZone = calendar.timeZone
        return sdf.format(calendar.time)
    }

    fun monthFromDate(date: String): String {
        val trimmed = date.trim()
        return if (trimmed.length >= 7 && isValidMonth(trimmed.substring(0, 7))) {
            trimmed.substring(0, 7)
        } else {
            currentLocalMonth()
        }
    }

    fun shiftMonth(billingMonth: String, deltaMonths: Int): String {
        if (!isValidMonth(billingMonth)) return billingMonth
        val parts = billingMonth.split("-")
        val year = parts[0].toInt()
        val month = parts[1].toInt()
        val totalMonths = year * 12 + (month - 1) + deltaMonths
        val newYear = totalMonths / 12
        val newMonth = (totalMonths % 12) + 1
        return String.format(Locale.US, "%04d-%02d", newYear, newMonth)
    }

    private val SHORT_MONTH_NAMES = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    fun formatBillingMonthShort(billingMonth: String): String {
        val trimmed = billingMonth.trim()
        if (!isValidMonth(trimmed)) return trimmed
        val parts = trimmed.split("-")
        val year = parts[0]
        val monthIndex = (parts[1].toIntOrNull() ?: return trimmed) - 1
        val monthName = SHORT_MONTH_NAMES.getOrNull(monthIndex) ?: return trimmed
        return "$monthName $year"
    }

    /**
     * Parses pipe-delimited fee history "YYYY-MM:amount|YYYY-MM:amount" into a chronologically sorted map.
     */
    fun parseFeeHistory(raw: String): List<Pair<String, Long>> {
        if (raw.isBlank()) return emptyList()
        val map = linkedMapOf<String, Long>()
        raw.split("|").forEach { entry ->
            val trimmed = entry.trim()
            if (trimmed.isNotEmpty()) {
                val parts = trimmed.split(":")
                if (parts.size == 2) {
                    val m = parts[0].trim()
                    val amt = parts[1].trim().toLongOrNull()
                    if (isValidMonth(m) && amt != null && amt >= 0L) {
                        map[m] = amt
                    }
                }
            }
        }
        return map.entries.sortedBy { it.key }.map { it.key to it.value }
    }

    fun serializeFeeHistory(entries: List<Pair<String, Long>>): String {
        val deduplicated = linkedMapOf<String, Long>()
        entries.filter { isValidMonth(it.first) && it.second >= 0L }
            .sortedBy { it.first }
            .forEach { deduplicated[it.first] = it.second }
        return deduplicated.entries.joinToString("|") { "${it.key}:${it.value}" }
    }

    fun appendOrUpdateFeeHistory(existingRaw: String, effectiveMonth: String, newFee: Long): String {
        val current = parseFeeHistory(existingRaw).toMutableList()
        current.add(effectiveMonth.trim() to newFee)
        return serializeFeeHistory(current)
    }

    /**
     * Parses pipe-delimited status history "YYYY-MM:ACTIVE|YYYY-MM:INACTIVE" into a chronologically sorted list.
     */
    fun parseStatusHistory(raw: String): List<Pair<String, Boolean>> {
        if (raw.isBlank()) return emptyList()
        val map = linkedMapOf<String, Boolean>()
        raw.split("|").forEach { entry ->
            val trimmed = entry.trim()
            if (trimmed.isNotEmpty()) {
                val parts = trimmed.split(":")
                if (parts.size == 2) {
                    val m = parts[0].trim()
                    val st = parts[1].trim().uppercase(Locale.US)
                    if (isValidMonth(m) && (st == "ACTIVE" || st == "INACTIVE")) {
                        map[m] = (st == "ACTIVE")
                    }
                }
            }
        }
        return map.entries.sortedBy { it.key }.map { it.key to it.value }
    }

    fun serializeStatusHistory(entries: List<Pair<String, Boolean>>): String {
        val deduplicated = linkedMapOf<String, Boolean>()
        entries.filter { isValidMonth(it.first) }
            .sortedBy { it.first }
            .forEach { deduplicated[it.first] = it.second }
        return deduplicated.entries.joinToString("|") {
            "${it.key}:${if (it.value) "ACTIVE" else "INACTIVE"}"
        }
    }

    fun appendOrUpdateStatusHistory(existingRaw: String, effectiveMonth: String, isActive: Boolean): String {
        val current = parseStatusHistory(existingRaw).toMutableList()
        current.add(effectiveMonth.trim() to isActive)
        return serializeStatusHistory(current)
    }

    /**
     * Evaluates whether a student is eligible for billing in [billingMonth] and their effective monthly fee.
     * Rules:
     * - Never charge for months before admissionMonth.
     * - Never charge for months when the student was INACTIVE according to statusHistory.
     * - Use the latest feeHistory entry with month <= billingMonth.
     * - If an older record lacks feeHistory covering [billingMonth] (even though billingMonth >= admissionMonth),
     *   visibly flag [hasIncompleteHistoryFlag] = true and fall back to the student's current monthlyFee without inventing a fake rate.
     */
    fun evaluateStudentForMonth(student: Student, billingMonth: String): EffectiveFeeEvaluation {
        val admMonth = when {
            isValidMonth(student.admissionMonth) -> student.admissionMonth
            student.admissionDate.length >= 7 && isValidMonth(student.admissionDate.substring(0, 7)) ->
                student.admissionDate.substring(0, 7)
            else -> ""
        }

        val hasIncompleteAdmission = admMonth.isEmpty()
        if (!hasIncompleteAdmission && billingMonth < admMonth) {
            return EffectiveFeeEvaluation(
                isEligibleInMonth = false,
                expectedFee = 0L,
                hasIncompleteHistoryFlag = false,
                ineligibilityReason = "BEFORE_ADMISSION"
            )
        }

        val statusEntries = parseStatusHistory(student.statusHistory)
        var incompleteStatusHistory = false
        val isActiveInMonth = if (statusEntries.isEmpty()) {
            incompleteStatusHistory = true
            student.active
        } else {
            val applicableStatus = statusEntries.lastOrNull { it.first <= billingMonth }
            if (applicableStatus != null) {
                applicableStatus.second
            } else {
                // billingMonth is >= admMonth, yet statusHistory starts after billingMonth
                incompleteStatusHistory = true
                true
            }
        }

        if (!isActiveInMonth) {
            return EffectiveFeeEvaluation(
                isEligibleInMonth = false,
                expectedFee = 0L,
                hasIncompleteHistoryFlag = incompleteStatusHistory || hasIncompleteAdmission,
                ineligibilityReason = "INACTIVE"
            )
        }

        val feeEntries = parseFeeHistory(student.feeHistory)
        var incompleteFeeHistory = false
        val effectiveFee = if (feeEntries.isEmpty()) {
            incompleteFeeHistory = true
            student.monthlyFee.coerceAtLeast(0L)
        } else {
            val applicableFee = feeEntries.lastOrNull { it.first <= billingMonth }
            if (applicableFee != null) {
                applicableFee.second.coerceAtLeast(0L)
            } else {
                // Legacy record whose feeHistory begins after billingMonth
                incompleteFeeHistory = true
                student.monthlyFee.coerceAtLeast(0L)
            }
        }

        return EffectiveFeeEvaluation(
            isEligibleInMonth = true,
            expectedFee = effectiveFee,
            hasIncompleteHistoryFlag = hasIncompleteAdmission || incompleteStatusHistory || incompleteFeeHistory,
            ineligibilityReason = null
        )
    }

    /**
     * Derives whether [student] is active for [billingMonth] using admission month and [Student.statusHistory]
     * effective-month rules. A student scheduled to become inactive in a future month remains active until
     * that effective month begins; scheduled reactivation remains inactive until its effective month begins.
     */
    fun isStudentActiveInMonth(student: Student, billingMonth: String): Boolean {
        return evaluateStudentForMonth(student, billingMonth).isEligibleInMonth
    }

    /**
     * Returns the next scheduled future status transition after [currentBillingMonth], if any,
     * so UI can inform the teacher (e.g. active in 2026-11 with scheduled inactive in 2026-12).
     */
    fun nextScheduledStatusChange(student: Student, currentBillingMonth: String): Pair<String, Boolean>? {
        if (!isValidMonth(currentBillingMonth)) return null
        val currentlyActive = isStudentActiveInMonth(student, currentBillingMonth)
        return parseStatusHistory(student.statusHistory)
            .firstOrNull { (month, status) -> month > currentBillingMonth && status != currentlyActive }
    }

    /**
     * Compares a saved [PendingPaymentIntent] against an existing Firestore [PaymentRecord] for the same requestId.
     * Returns null if all required identity/financial fields match, or a clear human-readable mismatch summary.
     */
    fun detectPaymentIntentConflict(intent: PendingPaymentIntent, existing: PaymentRecord): String? {
        val mismatches = mutableListOf<String>()
        if (existing.studentId != intent.studentId) {
            mismatches.add("student (${existing.studentId} vs ${intent.studentId})")
        }
        if (existing.billingMonth != intent.billingMonth) {
            mismatches.add("billing month (${existing.billingMonth} vs ${intent.billingMonth})")
        }
        if (existing.amount != intent.amount) {
            mismatches.add("amount (${existing.amount} vs ${intent.amount})")
        }
        if (existing.paymentDate != intent.paymentDate) {
            mismatches.add("payment date (${existing.paymentDate} vs ${intent.paymentDate})")
        }
        val existingMode = PaymentMode.fromRaw(existing.mode)
        if (existingMode != intent.mode) {
            mismatches.add("mode (${existingMode.name} vs ${intent.mode.name})")
        }
        return if (mismatches.isEmpty()) {
            null
        } else {
            "Existing payment differs in ${mismatches.joinToString(", ")}"
        }
    }

    /**
     * Determines if a billing month with a positive due amount is overdue relative to [todayDate] (YYYY-MM-DD)
     * and the teacher's configured [monthlyDueDay] (1..31).
     */
    fun isMonthOverdue(
        billingMonth: String,
        dueAmount: Long,
        monthlyDueDay: Int,
        todayDate: String
    ): Boolean {
        if (dueAmount <= 0L) return false
        if (!isValidMonth(billingMonth) || !isValidDate(todayDate)) return false
        val todayMonth = todayDate.substring(0, 7)
        if (billingMonth < todayMonth) return true
        if (billingMonth > todayMonth) return false
        val todayDay = todayDate.substring(8, 10).toIntOrNull() ?: 1
        val clampedDueDay = monthlyDueDay.coerceIn(1, 31)
        return todayDay > clampedDueDay
    }

    /**
     * Computes the full monthly ledger for [billingMonth].
     * - One student's overpayment NEVER reduces another student's due.
     * - Installments for students outside the selected month's eligible roster (e.g. inactive in that month,
     *   before admission, or deleted student records) are separated into [outsideRosterReceipts] so that all
     *   money received is reconciled without distorting other students' dues.
     */
    fun calculateMonthlyLedger(
        students: List<Student>,
        allPayments: List<PaymentRecord>,
        billingMonth: String,
        monthlyDueDay: Int = 10,
        todayDate: String = currentLocalDate()
    ): MonthlyLedgerSummary {
        val monthPayments = allPayments.filter { it.billingMonth == billingMonth && it.amount > 0L }
            .sortedWith(compareBy<PaymentRecord> { it.paymentDate }.thenBy { it.createdAt?.seconds ?: 0L }.thenBy { it.id })

        val paymentsByStudent = monthPayments.groupBy { it.studentId }
        val studentMap = students.associateBy { it.id }

        val eligibleRows = mutableListOf<StudentMonthLedgerRow>()
        val outsideRosterReceipts = mutableListOf<UnmatchedMonthReceipt>()

        var totalExpected = 0L
        var totalCollectedFromEligible = 0L
        var totalOutstandingDue = 0L
        var totalOverpaid = 0L
        var dueOrPartialCount = 0
        var paidOrOverpaidCount = 0

        val sortedStudents = students.sortedWith(
            compareBy<Student> { it.rollNumber.padStart(12, '0') }.thenBy { it.name.lowercase(Locale.ROOT) }
        )

        for (student in sortedStudents) {
            val eval = evaluateStudentForMonth(student, billingMonth)
            val studentInstallments = paymentsByStudent[student.id].orEmpty()
            val paidSum = studentInstallments.sumOf { it.amount }

            if (eval.isEligibleInMonth) {
                val expected = eval.expectedFee
                val due = (expected - paidSum).coerceAtLeast(0L)
                val overpaid = (paidSum - expected).coerceAtLeast(0L)

                val status = when {
                    paidSum > expected -> MonthlyFeeStatus.OVERPAID
                    paidSum == expected -> MonthlyFeeStatus.PAID
                    paidSum > 0L && paidSum < expected -> MonthlyFeeStatus.PARTIAL
                    else -> MonthlyFeeStatus.DUE
                }

                val overdue = isMonthOverdue(
                    billingMonth = billingMonth,
                    dueAmount = due,
                    monthlyDueDay = monthlyDueDay,
                    todayDate = todayDate
                )

                eligibleRows.add(
                    StudentMonthLedgerRow(
                        student = student,
                        billingMonth = billingMonth,
                        isEligibleInMonth = true,
                        expectedFee = expected,
                        paidAmount = paidSum,
                        dueAmount = due,
                        overpaidAmount = overpaid,
                        status = status,
                        isOverdue = overdue,
                        hasIncompleteHistoryFlag = eval.hasIncompleteHistoryFlag,
                        installments = studentInstallments
                    )
                )

                totalExpected += expected
                totalCollectedFromEligible += paidSum
                totalOutstandingDue += due
                totalOverpaid += overpaid

                if (status == MonthlyFeeStatus.DUE || status == MonthlyFeeStatus.PARTIAL) {
                    dueOrPartialCount++
                } else {
                    paidOrOverpaidCount++
                }
            } else if (studentInstallments.isNotEmpty()) {
                outsideRosterReceipts.add(
                    UnmatchedMonthReceipt(
                        studentId = student.id,
                        studentName = student.name,
                        studentRoll = student.rollNumber,
                        reason = eval.ineligibilityReason ?: "OUTSIDE_ELIGIBLE_ROSTER",
                        totalCollected = paidSum,
                        installments = studentInstallments
                    )
                )
            }
        }

        // Also include payments for studentIds no longer in the student directory (permanently removed students)
        for ((studentId, installments) in paymentsByStudent) {
            if (!studentMap.containsKey(studentId) && installments.isNotEmpty()) {
                val first = installments.first()
                val paidSum = installments.sumOf { it.amount }
                outsideRosterReceipts.add(
                    UnmatchedMonthReceipt(
                        studentId = studentId,
                        studentName = first.studentNameSnapshot.ifBlank { "Former Student" },
                        studentRoll = first.studentRollSnapshot,
                        reason = "REMOVED_STUDENT",
                        totalCollected = paidSum,
                        installments = installments
                    )
                )
            }
        }

        val totalCollectedOutside = outsideRosterReceipts.sumOf { it.totalCollected }

        return MonthlyLedgerSummary(
            billingMonth = billingMonth,
            eligibleRows = eligibleRows,
            outsideRosterReceipts = outsideRosterReceipts,
            totalExpected = totalExpected,
            totalCollectedFromEligible = totalCollectedFromEligible,
            totalCollectedOutsideRoster = totalCollectedOutside,
            totalCollectedAll = totalCollectedFromEligible + totalCollectedOutside,
            totalOutstandingDue = totalOutstandingDue,
            totalOverpaid = totalOverpaid,
            dueOrPartialStudentCount = dueOrPartialCount,
            paidOrOverpaidStudentCount = paidOrOverpaidCount
        )
    }

    /**
     * Computes Dashboard metrics distinguishing:
     * - Amount collected toward [currentBillingMonth] (regardless of when it was paid).
     * - Number of students with outstanding dues in [currentBillingMonth], including partial payers.
     * - Today's actual receipts across ALL billing months (where paymentDate == [todayDate]).
     * - Five most recent payments ordered by actual paymentDate descending.
     */
    fun calculateDashboardMetrics(
        students: List<Student>,
        allPayments: List<PaymentRecord>,
        currentBillingMonth: String,
        todayDate: String,
        monthlyDueDay: Int = 10
    ): DashboardMetrics {
        val activeStudents = students.count { isStudentActiveInMonth(it, currentBillingMonth) }
        val monthLedger = calculateMonthlyLedger(
            students = students,
            allPayments = allPayments,
            billingMonth = currentBillingMonth,
            monthlyDueDay = monthlyDueDay,
            todayDate = todayDate
        )

        val validPayments = allPayments.filter { it.amount > 0L }
        val todayReceipts = validPayments
            .filter { it.paymentDate == todayDate }
            .sumOf { it.amount }

        val recentFive = validPayments.sortedWith(
            compareByDescending<PaymentRecord> { it.paymentDate }
                .thenByDescending { it.createdAt?.seconds ?: 0L }
                .thenByDescending { it.id }
        ).take(5)

        return DashboardMetrics(
            currentBillingMonth = currentBillingMonth,
            todayDate = todayDate,
            activeStudentCount = activeStudents,
            currentMonthCollected = monthLedger.totalCollectedAll,
            currentMonthOutstandingDue = monthLedger.totalOutstandingDue,
            studentsWithOutstandingDuesCount = monthLedger.dueOrPartialStudentCount,
            todayActualReceiptsTotal = todayReceipts,
            recentFivePayments = recentFive
        )
    }
}
