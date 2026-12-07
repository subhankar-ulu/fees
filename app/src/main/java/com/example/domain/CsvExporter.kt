package com.example.domain

import com.example.model.PaymentRecord
import com.example.model.Student

object CsvExporter {

    private val STUDENT_HEADERS = listOf(
        "Student ID",
        "Roll Number",
        "Name",
        "Class",
        "Batch",
        "Guardian Phone",
        "Monthly Fee",
        "Admission Date",
        "Admission Month",
        "Status",
        "Fee History",
        "Status History"
    )

    private val PAYMENT_HEADERS = listOf(
        "Payment ID",
        "Request ID",
        "Student ID",
        "Roll Number",
        "Student Name",
        "Billing Month",
        "Amount",
        "Actual Payment Date",
        "Mode",
        "Note"
    )

    /**
     * Quotes a CSV field per RFC 4180 while preserving exact text values (such as leading zeroes in roll numbers
     * and phone numbers, commas, quotes, and newlines).
     */
    fun escapeCsvField(raw: String): String {
        val escaped = raw.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    /**
     * Generates a UTF-8 CSV (with UTF-8 BOM so spreadsheet software opens Bengali/Hindi and ₹ cleanly)
     * for the student roster. Roll numbers and guardian phone numbers are preserved as exact strings.
     */
    fun generateStudentsCsv(students: List<Student>): String {
        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM
        sb.append(STUDENT_HEADERS.joinToString(",") { escapeCsvField(it) }).append("\r\n")

        val sorted = students.sortedWith(
            compareBy<Student> { it.rollNumber.padStart(12, '0') }.thenBy { it.name }
        )

        for (s in sorted) {
            val row = listOf(
                s.id,
                s.rollNumber,
                s.name,
                s.className,
                s.batch,
                s.guardianPhone,
                s.monthlyFee.toString(),
                s.admissionDate,
                s.admissionMonth,
                if (s.active) "ACTIVE" else "INACTIVE",
                s.feeHistory,
                s.statusHistory
            )
            sb.append(row.joinToString(",") { escapeCsvField(it) }).append("\r\n")
        }
        return sb.toString()
    }

    /**
     * Generates a UTF-8 CSV for payment installments.
     * Uses the live student record's name/roll if available, or falls back to the saved
     * [studentNameSnapshot] / [studentRollSnapshot] when a student record is unavailable.
     */
    fun generatePaymentsCsv(
        payments: List<PaymentRecord>,
        studentsById: Map<String, Student>
    ): String {
        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM
        sb.append(PAYMENT_HEADERS.joinToString(",") { escapeCsvField(it) }).append("\r\n")

        val sorted = payments.sortedWith(
            compareByDescending<PaymentRecord> { it.paymentDate }
                .thenByDescending { it.billingMonth }
                .thenBy { it.id }
        )

        for (p in sorted) {
            val student = studentsById[p.studentId]
            val resolvedName = student?.name?.takeIf { it.isNotBlank() }
                ?: p.studentNameSnapshot.ifBlank { "Unknown Student" }
            val resolvedRoll = student?.rollNumber?.takeIf { it.isNotBlank() }
                ?: p.studentRollSnapshot

            val row = listOf(
                p.id,
                p.requestId.ifBlank { p.id },
                p.studentId,
                resolvedRoll,
                resolvedName,
                p.billingMonth,
                p.amount.toString(),
                p.paymentDate,
                p.mode,
                p.note
            )
            sb.append(row.joinToString(",") { escapeCsvField(it) }).append("\r\n")
        }
        return sb.toString()
    }
}
