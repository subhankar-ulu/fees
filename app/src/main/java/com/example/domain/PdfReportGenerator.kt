package com.example.domain

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.model.Student
import com.example.model.TeacherProfile
import java.io.File
import java.io.FileOutputStream

object PdfReportGenerator {

    // A4 page size in PostScript points (72 dpi)
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 32f
    private const val CONTENT_WIDTH = PAGE_WIDTH - (2 * MARGIN)
    private const val FOOTER_Y = PAGE_HEIGHT - 24f
    private const val SAFE_BOTTOM_Y = PAGE_HEIGHT - 46f

    private fun createTextPaint(
        color: Int = Color.rgb(20, 35, 40),
        sizeSp: Float = 9.5f,
        isBold: Boolean = false
    ): TextPaint {
        return TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color
            this.textSize = sizeSp
            this.typeface = if (isBold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
        }
    }

    /**
     * Renders complex Unicode text (including Bengali/Hindi joined glyphs and multi-line wrapping)
     * inside a bounded column width using Android's StaticLayout (HarfBuzz).
     */
    private fun buildLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL
    ): StaticLayout {
        val safeWidth = widthPx.coerceAtLeast(16)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, safeWidth)
            .setAlignment(alignment)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.05f)
            .build()
    }

    private fun drawLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    data class GeneratedPdfResult(
        val file: File,
        val pageCount: Int
    )

    /**
     * Generates a paginated Monthly Fee Report PDF matching the Fees screen ledger results.
     * Separates receipts from students outside the selected month's eligible roster so all money
     * received is reconciled without reducing other students' dues.
     */
    fun generateMonthlyFeeReportPdf(
        outputFile: File,
        teacher: TeacherProfile?,
        ledger: MonthlyLedgerSummary,
        generatedDate: String
    ): GeneratedPdfResult {
        val currency = teacher?.currencySymbol?.ifBlank { "₹" } ?: "₹"
        val centreName = teacher?.centreName?.ifBlank { "Fee Tracker Tuition Centre" } ?: "Fee Tracker Tuition Centre"
        val teacherName = teacher?.name?.ifBlank { "Teacher" } ?: "Teacher"

        val doc = PdfDocument()
        var pageNumber = 1
        var currentPage = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
        var canvas = currentPage.canvas
        var y = MARGIN

        val titlePaint = createTextPaint(Color.rgb(15, 82, 87), 16f, isBold = true)
        val subtitlePaint = createTextPaint(Color.rgb(60, 75, 80), 10f, isBold = false)
        val sectionPaint = createTextPaint(Color.rgb(15, 82, 87), 11.5f, isBold = true)
        val headerTextPaint = createTextPaint(Color.WHITE, 9f, isBold = true)
        val cellTextPaint = createTextPaint(Color.rgb(25, 35, 40), 8.8f, isBold = false)
        val cellBoldPaint = createTextPaint(Color.rgb(25, 35, 40), 8.8f, isBold = true)
        val footerPaint = createTextPaint(Color.rgb(110, 120, 125), 8.5f, isBold = false)

        val headerBgPaint = Paint().apply { color = Color.rgb(15, 82, 87) }
        val summaryBgPaint = Paint().apply { color = Color.rgb(238, 246, 246) }
        val zebraBgPaint = Paint().apply { color = Color.rgb(248, 250, 251) }
        val borderPaint = Paint().apply {
            color = Color.rgb(210, 220, 224)
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }

        // Column widths summing to CONTENT_WIDTH (531f)
        // Roll (46), Student Name & Class (155), Expected (65), Collected & Installments (130), Due / Overpaid (70), Status (65)
        val colWidths = floatArrayOf(46f, 155f, 65f, 130f, 70f, 65f)
        val headers = listOf("Roll", "Student (Class/Batch)", "Expected", "Installments Paid", "Due / +Over", "Status")

        fun drawFooter(c: Canvas, pNum: Int) {
            val footerText = "Fee Tracker • $centreName • Month ${ledger.billingMonth} • Page $pNum"
            val layout = buildLayout(footerText, footerPaint, CONTENT_WIDTH.toInt(), Layout.Alignment.ALIGN_CENTER)
            drawLayout(c, layout, MARGIN, FOOTER_Y - 10f)
        }

        fun drawTableHeader(c: Canvas, topY: Float): Float {
            val rowHeight = 24f
            c.drawRect(MARGIN, topY, MARGIN + CONTENT_WIDTH, topY + rowHeight, headerBgPaint)
            var x = MARGIN
            for (i in headers.indices) {
                val layout = buildLayout(headers[i], headerTextPaint, (colWidths[i] - 8f).toInt())
                drawLayout(c, layout, x + 4f, topY + 5f)
                x += colWidths[i]
            }
            return topY + rowHeight
        }

        fun startNewPage(drawMainTableHeader: Boolean = true) {
            drawFooter(canvas, pageNumber)
            doc.finishPage(currentPage)
            pageNumber++
            currentPage = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            canvas = currentPage.canvas
            y = MARGIN
            val contLayout = buildLayout(
                "$centreName — Monthly Fee Report (${ledger.billingMonth}) [Continued]",
                subtitlePaint,
                CONTENT_WIDTH.toInt()
            )
            drawLayout(canvas, contLayout, MARGIN, y)
            y += contLayout.height + 8f
            if (drawMainTableHeader) {
                y = drawTableHeader(canvas, y)
            }
        }

        // Page 1 Banner Header
        val titleLayout = buildLayout("$centreName — Monthly Fee Report", titlePaint, CONTENT_WIDTH.toInt())
        drawLayout(canvas, titleLayout, MARGIN, y)
        y += titleLayout.height + 4f

        val metaText = "Teacher: $teacherName  |  Billing Month: ${ledger.billingMonth}  |  Generated: $generatedDate"
        val metaLayout = buildLayout(metaText, subtitlePaint, CONTENT_WIDTH.toInt())
        drawLayout(canvas, metaLayout, MARGIN, y)
        y += metaLayout.height + 10f

        // Reconciled Summary Box
        val summaryText = buildString {
            append("Eligible Students: ${ledger.eligibleRows.size}   |   ")
            append("Expected Fee: $currency${ledger.totalExpected}   |   ")
            append("Collected (Roster): $currency${ledger.totalCollectedFromEligible}   |   ")
            append("Outstanding Due: $currency${ledger.totalOutstandingDue}\n")
            append("Overpaid Total: $currency${ledger.totalOverpaid}   |   ")
            append("Outside-Roster Receipts: $currency${ledger.totalCollectedOutsideRoster}   |   ")
            append("Total Reconciled Receipts: $currency${ledger.totalCollectedAll}")
        }
        val summaryLayout = buildLayout(summaryText, cellBoldPaint, (CONTENT_WIDTH - 16f).toInt())
        val summaryBoxHeight = summaryLayout.height + 14f
        canvas.drawRect(MARGIN, y, MARGIN + CONTENT_WIDTH, y + summaryBoxHeight, summaryBgPaint)
        canvas.drawRect(MARGIN, y, MARGIN + CONTENT_WIDTH, y + summaryBoxHeight, borderPaint)
        drawLayout(canvas, summaryLayout, MARGIN + 8f, y + 7f)
        y += summaryBoxHeight + 12f

        // Main Eligible Roster Table
        y = drawTableHeader(canvas, y)

        if (ledger.eligibleRows.isEmpty()) {
            val emptyLayout = buildLayout("No eligible active students for ${ledger.billingMonth}.", cellTextPaint, CONTENT_WIDTH.toInt())
            drawLayout(canvas, emptyLayout, MARGIN + 6f, y + 8f)
            y += emptyLayout.height + 16f
        } else {
            ledger.eligibleRows.forEachIndexed { index, row ->
                val studentLabel = buildString {
                    append(row.student.name)
                    append("\n(${row.student.className} • ${row.student.batch})")
                    if (row.hasIncompleteHistoryFlag) {
                        append("\n*History Flagged")
                    }
                }
                val installmentsText = if (row.installments.isEmpty()) {
                    "$currency" + "0 (None)"
                } else {
                    val details = row.installments.joinToString(", ") {
                        "$currency${it.amount} ${it.mode} (${it.paymentDate})"
                    }
                    "$currency${row.paidAmount}\n[$details]"
                }
                val dueOrOverText = when {
                    row.overpaidAmount > 0L -> "+$currency${row.overpaidAmount} (Over)"
                    else -> "$currency${row.dueAmount}"
                }
                val statusText = buildString {
                    append(row.status.name)
                    if (row.isOverdue) append("\n(OVERDUE)")
                }

                val cellTexts = listOf(
                    row.student.rollNumber,
                    studentLabel,
                    "$currency${row.expectedFee}",
                    installmentsText,
                    dueOrOverText,
                    statusText
                )

                val layouts = cellTexts.mapIndexed { colIdx, txt ->
                    val paint = if (colIdx == 1 || colIdx == 5) cellBoldPaint else cellTextPaint
                    buildLayout(txt, paint, (colWidths[colIdx] - 8f).toInt())
                }

                val rowHeight = (layouts.maxOf { it.height } + 10f).coerceAtLeast(22f)
                if (y + rowHeight > SAFE_BOTTOM_Y) {
                    startNewPage(drawMainTableHeader = true)
                }

                if (index % 2 == 1) {
                    canvas.drawRect(MARGIN, y, MARGIN + CONTENT_WIDTH, y + rowHeight, zebraBgPaint)
                }
                canvas.drawRect(MARGIN, y, MARGIN + CONTENT_WIDTH, y + rowHeight, borderPaint)

                var x = MARGIN
                for (colIdx in layouts.indices) {
                    drawLayout(canvas, layouts[colIdx], x + 4f, y + 5f)
                    x += colWidths[colIdx]
                }
                y += rowHeight
            }
        }

        // Outside-Roster Receipts Section (if any exist for this month)
        if (ledger.outsideRosterReceipts.isNotEmpty()) {
            y += 14f
            if (y + 60f > SAFE_BOTTOM_Y) {
                startNewPage(drawMainTableHeader = false)
            }
            val secLayout = buildLayout(
                "Receipts Outside Eligible Month Roster (Reconciled Separately — Does Not Reduce Roster Dues)",
                sectionPaint,
                CONTENT_WIDTH.toInt()
            )
            drawLayout(canvas, secLayout, MARGIN, y)
            y += secLayout.height + 6f

            for (item in ledger.outsideRosterReceipts) {
                val instSummary = item.installments.joinToString(", ") {
                    "$currency${it.amount} ${it.mode} on ${it.paymentDate}"
                }
                val line = "Roll ${item.studentRoll.ifBlank { "-" }} • ${item.studentName} (${item.reason}): $currency${item.totalCollected} [$instSummary]"
                val itemLayout = buildLayout(line, cellTextPaint, (CONTENT_WIDTH - 12f).toInt())
                val h = itemLayout.height + 8f
                if (y + h > SAFE_BOTTOM_Y) {
                    startNewPage(drawMainTableHeader = false)
                }
                canvas.drawRect(MARGIN, y, MARGIN + CONTENT_WIDTH, y + h, borderPaint)
                drawLayout(canvas, itemLayout, MARGIN + 6f, y + 4f)
                y += h
            }
        }

        drawFooter(canvas, pageNumber)
        doc.finishPage(currentPage)

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { out ->
            doc.writeTo(out)
        }
        doc.close()

        return GeneratedPdfResult(outputFile, pageNumber)
    }

    fun filterActiveMasterListStudents(
        students: List<Student>,
        billingMonth: String
    ): List<Student> {
        return students.filter {
            BillingCalculator.isStudentActiveInMonth(it, billingMonth)
        }.sortedWith(
            compareBy<Student> { it.rollNumber.padStart(12, '0') }.thenBy { it.name }
        )
    }

    /**
     * Generates a paginated Active Student Master List PDF with full student details and monthly fees.
     */
    fun generateActiveStudentMasterListPdf(
        outputFile: File,
        teacher: TeacherProfile?,
        students: List<Student>,
        generatedDate: String,
        billingMonth: String = BillingCalculator.monthFromDate(generatedDate)
    ): GeneratedPdfResult {
        val currency = teacher?.currencySymbol?.ifBlank { "₹" } ?: "₹"
        val centreName = teacher?.centreName?.ifBlank { "Fee Tracker Tuition Centre" } ?: "Fee Tracker Tuition Centre"
        val teacherName = teacher?.name?.ifBlank { "Teacher" } ?: "Teacher"

        val activeStudents = filterActiveMasterListStudents(students, billingMonth)

        val doc = PdfDocument()
        var pageNumber = 1
        var currentPage = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
        var canvas = currentPage.canvas
        var y = MARGIN

        val titlePaint = createTextPaint(Color.rgb(15, 82, 87), 16f, isBold = true)
        val subtitlePaint = createTextPaint(Color.rgb(60, 75, 80), 10f, isBold = false)
        val headerTextPaint = createTextPaint(Color.WHITE, 9f, isBold = true)
        val cellTextPaint = createTextPaint(Color.rgb(25, 35, 40), 9f, isBold = false)
        val cellBoldPaint = createTextPaint(Color.rgb(25, 35, 40), 9f, isBold = true)
        val footerPaint = createTextPaint(Color.rgb(110, 120, 125), 8.5f, isBold = false)

        val headerBgPaint = Paint().apply { color = Color.rgb(15, 82, 87) }
        val zebraBgPaint = Paint().apply { color = Color.rgb(248, 250, 251) }
        val borderPaint = Paint().apply {
            color = Color.rgb(210, 220, 224)
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }

        // Columns summing to 531f: Roll (50), Name (145), Class (66), Batch (75), Guardian Phone (85), Admission (60), Fee (50)
        val colWidths = floatArrayOf(50f, 145f, 66f, 75f, 85f, 60f, 50f)
        val headers = listOf("Roll", "Student Name", "Class", "Batch", "Guardian Phone", "Admission", "Fee")

        fun drawFooter(c: Canvas, pNum: Int) {
            val footerText = "Fee Tracker • $centreName • Active Student Master List • Page $pNum"
            val layout = buildLayout(footerText, footerPaint, CONTENT_WIDTH.toInt(), Layout.Alignment.ALIGN_CENTER)
            drawLayout(c, layout, MARGIN, FOOTER_Y - 10f)
        }

        fun drawTableHeader(c: Canvas, topY: Float): Float {
            val rowHeight = 24f
            c.drawRect(MARGIN, topY, MARGIN + CONTENT_WIDTH, topY + rowHeight, headerBgPaint)
            var x = MARGIN
            for (i in headers.indices) {
                val layout = buildLayout(headers[i], headerTextPaint, (colWidths[i] - 8f).toInt())
                drawLayout(c, layout, x + 4f, topY + 5f)
                x += colWidths[i]
            }
            return topY + rowHeight
        }

        fun startNewPage() {
            drawFooter(canvas, pageNumber)
            doc.finishPage(currentPage)
            pageNumber++
            currentPage = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            canvas = currentPage.canvas
            y = MARGIN
            val contLayout = buildLayout(
                "$centreName — Active Student Master List [Continued]",
                subtitlePaint,
                CONTENT_WIDTH.toInt()
            )
            drawLayout(canvas, contLayout, MARGIN, y)
            y += contLayout.height + 8f
            y = drawTableHeader(canvas, y)
        }

        val titleLayout = buildLayout("$centreName — Active Student Master List", titlePaint, CONTENT_WIDTH.toInt())
        drawLayout(canvas, titleLayout, MARGIN, y)
        y += titleLayout.height + 4f

        val totalMonthlyExpected = activeStudents.sumOf {
            BillingCalculator.evaluateStudentForMonth(it, billingMonth).expectedFee
        }
        val metaText = "Teacher: $teacherName  |  Active ($billingMonth): ${activeStudents.size}  |  Total Monthly Fee: $currency$totalMonthlyExpected  |  Date: $generatedDate"
        val metaLayout = buildLayout(metaText, subtitlePaint, CONTENT_WIDTH.toInt())
        drawLayout(canvas, metaLayout, MARGIN, y)
        y += metaLayout.height + 12f

        y = drawTableHeader(canvas, y)

        if (activeStudents.isEmpty()) {
            val emptyLayout = buildLayout("No active students enrolled for $billingMonth.", cellTextPaint, CONTENT_WIDTH.toInt())
            drawLayout(canvas, emptyLayout, MARGIN + 6f, y + 8f)
            y += emptyLayout.height + 16f
        } else {
            activeStudents.forEachIndexed { index, student ->
                val effectiveFee = BillingCalculator.evaluateStudentForMonth(student, billingMonth).expectedFee
                val cells = listOf(
                    student.rollNumber,
                    student.name,
                    student.className,
                    student.batch,
                    student.guardianPhone,
                    student.admissionDate,
                    "$currency$effectiveFee"
                )

                val layouts = cells.mapIndexed { colIdx, txt ->
                    val paint = if (colIdx == 1 || colIdx == 6) cellBoldPaint else cellTextPaint
                    buildLayout(txt, paint, (colWidths[colIdx] - 8f).toInt())
                }

                val rowHeight = (layouts.maxOf { it.height } + 10f).coerceAtLeast(22f)
                if (y + rowHeight > SAFE_BOTTOM_Y) {
                    startNewPage()
                }

                if (index % 2 == 1) {
                    canvas.drawRect(MARGIN, y, MARGIN + CONTENT_WIDTH, y + rowHeight, zebraBgPaint)
                }
                canvas.drawRect(MARGIN, y, MARGIN + CONTENT_WIDTH, y + rowHeight, borderPaint)

                var x = MARGIN
                for (colIdx in layouts.indices) {
                    drawLayout(canvas, layouts[colIdx], x + 4f, y + 5f)
                    x += colWidths[colIdx]
                }
                y += rowHeight
            }
        }

        drawFooter(canvas, pageNumber)
        doc.finishPage(currentPage)

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { out ->
            doc.writeTo(out)
        }
        doc.close()

        return GeneratedPdfResult(outputFile, pageNumber)
    }
}
