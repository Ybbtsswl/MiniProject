package com.example.miniproject.screen.management

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

data class PdfExpenseRow(
    val date: String,
    val category: String,
    val description: String,
    val amount: Double,
)

data class PdfGroupChallengeRow(
    val challengeName: String,
    val memberCount: Int,
    val yourShare: Double,
    val groupTotal: Double,
    val status: String,
)

/** Two-page report renderer based on the supplied PDF design. */
object MoneePdfExporter {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 28f

    private val bg = Color.parseColor("#FFF9E6")
    private val charcoal = Color.parseColor("#1F2937")
    private val gold = Color.parseColor("#FACC15")
    private val white = Color.WHITE
    private val dark = Color.parseColor("#111827")
    private val muted = Color.parseColor("#6B7280")
    private val border = Color.parseColor("#E5E7EB")
    private val green = Color.parseColor("#10B981")
    private val coral = Color.parseColor("#EF4444")
    private val blue = Color.parseColor("#3B82F6")
    private val orange = Color.parseColor("#F59E0B")
    private val teal = Color.parseColor("#0F766E")
    private val mint = Color.parseColor("#D1FAE5")
    private val burntOrange = Color.parseColor("#C2410C")
    private val peach = Color.parseColor("#FFEDD5")
    private val royalBlue = Color.parseColor("#2563EB")
    private val sky = Color.parseColor("#DBEAFE")
    private val purple = Color.parseColor("#7E22CE")
    private val lavender = Color.parseColor("#F3E8FF")

    private fun formatRM(amount: Double): String = "RM ${formatNum(amount)}"

    private fun formatNum(amount: Double): String =
        NumberFormat.getNumberInstance(Locale.US).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(amount)

    fun exportFinancialReportToPdf(
        context: Context,
        report: FinancialReport,
        budgets: List<Budget>,
        expenses: List<PdfExpenseRow>,
        personalGoals: List<SavingGoal>,
        groupChallenges: List<PdfGroupChallengeRow>,
    ): File {
        val document = PdfDocument()
        val pages = 2
        val gap = 14f
        val halfWidth = (PAGE_WIDTH - (MARGIN * 2) - gap) / 2f
        val kpiHeight = 68f
        val dateFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
        val period =
            "${report.reportType.lowercase().replaceFirstChar { it.uppercase() }} Report — " +
                "${report.startDate.format(dateFormatter)} to ${report.endDate.format(dateFormatter)}"

        val page1 = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create())
        val canvas1 = page1.canvas
        drawBackground(canvas1)
        drawHeader(canvas1, "MONEE FINANCIAL REPORT", period, "Page 1 of $pages")

        var y = 104f
        val budgetLimit = budgets.sumOf { it.amountLimit }
        val budgetSpent = budgets.sumOf { it.totalSpent }
        val budgetUsed = if (budgetLimit > 0) budgetSpent / budgetLimit * 100 else 0.0
        drawKpi(canvas1, MARGIN, y, halfWidth, kpiHeight, green, "Total Income", formatRM(report.totalIncome))
        drawKpi(canvas1, MARGIN + halfWidth + gap, y, halfWidth, kpiHeight, coral, "Total Expenses", formatRM(report.totalExpenses))
        y += kpiHeight + 12f
        drawKpi(canvas1, MARGIN, y, halfWidth, kpiHeight, blue, "Net Savings", formatRM(report.totalSavings))
        drawKpi(canvas1, MARGIN + halfWidth + gap, y, halfWidth, kpiHeight, orange, "Budget Used", String.format(Locale.US, "%.1f%%", budgetUsed))
        y += kpiHeight + 22f

        val budgetRows = budgets.take(6).map { budget ->
            val pct = if (budget.amountLimit > 0) budget.totalSpent / budget.amountLimit * 100 else 0.0
            val status = when {
                pct >= 100 -> "Exceeded"
                pct >= 80 -> "Near Limit"
                else -> "On Track"
            }
            listOf(budget.budgetName, formatNum(budget.amountLimit), formatNum(budget.totalSpent), status)
        }
        y = drawTableCard(
            canvas1, y, "1. Budget vs. Actual Spending", teal, mint,
            listOf("Category", "Limit RM", "Spent RM", "Status"),
            listOf(0.36f, 0.22f, 0.22f, 0.20f),
            listOf(Paint.Align.LEFT, Paint.Align.RIGHT, Paint.Align.RIGHT, Paint.Align.RIGHT),
            budgetRows,
            if (budgetRows.isNotEmpty()) listOf("Total", formatNum(budgetLimit), formatNum(budgetSpent), String.format(Locale.US, "%.1f%%", budgetUsed)) else null,
            "No budget records available for this period.",
        )
        drawTableCard(
            canvas1, y + 22f, "2. Complete Expense History", burntOrange, peach,
            listOf("Date", "Category", "Description", "Amount RM"),
            listOf(0.22f, 0.24f, 0.34f, 0.20f),
            listOf(Paint.Align.LEFT, Paint.Align.LEFT, Paint.Align.LEFT, Paint.Align.RIGHT),
            expenses.take(8).map { listOf(it.date, it.category, it.description, formatNum(it.amount)) },
            if (expenses.isNotEmpty()) listOf("Total Expenses", "", "", formatNum(expenses.sumOf { it.amount })) else null,
            "No expense transactions recorded for this period.",
        )
        drawFooter(canvas1, "Generated by Monee App", "Page 1 of $pages")
        document.finishPage(page1)

        val page2 = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 2).create())
        val canvas2 = page2.canvas
        drawBackground(canvas2)
        drawHeader(canvas2, "MONEE FINANCIAL REPORT — SAVINGS", "Personal & Group Savings Breakdown", "Page 2 of $pages")

        var y2 = 104f
        val personalSaved = personalGoals.sumOf { it.currentAmount }
        val groupSaved = groupChallenges.sumOf { it.yourShare }
        drawKpi(canvas2, MARGIN, y2, halfWidth, kpiHeight, royalBlue, "Total Personal Savings", formatRM(personalSaved))
        drawKpi(canvas2, MARGIN + halfWidth + gap, y2, halfWidth, kpiHeight, purple, "Total Group Savings", formatRM(groupSaved))
        y2 += kpiHeight + 24f

        val personalTarget = personalGoals.sumOf { it.targetAmount }
        val personalPct = if (personalTarget > 0) personalSaved / personalTarget * 100 else 0.0
        y2 = drawTableCard(
            canvas2, y2, "3. Personal Savings Goals & History", royalBlue, sky,
            listOf("Goal Name", "Target RM", "Saved RM", "Progress", "Deadline"),
            listOf(0.28f, 0.20f, 0.20f, 0.14f, 0.18f),
            listOf(Paint.Align.LEFT, Paint.Align.RIGHT, Paint.Align.RIGHT, Paint.Align.CENTER, Paint.Align.RIGHT),
            personalGoals.take(7).map { goal ->
                listOf(goal.goalName, formatNum(goal.targetAmount), formatNum(goal.currentAmount), "${goal.progressPercentage.toInt()}%", goal.deadline)
            },
            if (personalGoals.isNotEmpty()) listOf("Total Personal", formatNum(personalTarget), formatNum(personalSaved), "${personalPct.toInt()}%", "—") else null,
            "No personal savings goals created yet.",
        )
        drawTableCard(
            canvas2, y2 + 24f, "4. Group Savings Challenges & Contributions", purple, lavender,
            listOf("Challenge Name", "Members", "Your Share", "Group Total", "Status"),
            listOf(0.28f, 0.13f, 0.20f, 0.21f, 0.18f),
            listOf(Paint.Align.LEFT, Paint.Align.CENTER, Paint.Align.RIGHT, Paint.Align.RIGHT, Paint.Align.RIGHT),
            groupChallenges.take(7).map { listOf(it.challengeName, it.memberCount.toString(), formatNum(it.yourShare), formatNum(it.groupTotal), it.status) },
            if (groupChallenges.isNotEmpty()) listOf("Total Group", "—", formatNum(groupSaved), formatNum(groupChallenges.sumOf { it.groupTotal }), "—") else null,
            "No group savings challenges joined yet.",
        )
        drawFooter(canvas2, "Generated by Monee App", "Page 2 of $pages")
        document.finishPage(page2)

        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        val file = File(dir, "Monee_Report_${report.reportId}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }

    private fun paint(color: Int, size: Float, bold: Boolean = false): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.DEFAULT
    }

    private fun drawBackground(canvas: Canvas) = canvas.drawColor(bg)

    private fun drawHeader(canvas: Canvas, title: String, subtitle: String, page: String) {
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 80f, paint(charcoal, 10f))
        canvas.drawRect(0f, 80f, PAGE_WIDTH.toFloat(), 85f, paint(gold, 10f))
        canvas.drawText(title, MARGIN, 34f, paint(gold, 14f, true))
        canvas.drawText(subtitle, MARGIN, 58f, paint(white, 13f))
        val pagePaint = paint(Color.parseColor("#D1D5DB"), 10f).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText(page, PAGE_WIDTH - MARGIN, 58f, pagePaint)
    }

    private fun drawKpi(canvas: Canvas, x: Float, y: Float, width: Float, height: Float, accent: Int, label: String, value: String) {
        canvas.drawRoundRect(RectF(x, y, x + width, y + height), 12f, 12f, paint(white, 10f))
        canvas.drawRoundRect(RectF(x + 8f, y, x + width - 8f, y + 4.5f), 3f, 3f, paint(accent, 10f))
        canvas.drawText(label, x + 14f, y + 26f, paint(muted, 10f))
        canvas.drawText(value, x + 14f, y + 51f, paint(dark, 17f, true))
    }

    private fun drawTableCard(
        canvas: Canvas,
        startY: Float,
        title: String,
        accent: Int,
        alternate: Int,
        headers: List<String>,
        weights: List<Float>,
        aligns: List<Paint.Align>,
        rows: List<List<String>>,
        total: List<String>?,
        empty: String,
    ): Float {
        val width = PAGE_WIDTH - MARGIN * 2
        val pad = 14f
        val tableWidth = width - pad * 2
        val rowHeight = 24f
        val headerHeight = 24f
        val pillHeight = 26f
        val cardTop = startY + pillHeight / 2f
        val rowCount = if (rows.isEmpty()) 1 else rows.size + if (total != null) 1 else 0
        val cardHeight = 26f + headerHeight + rowCount * rowHeight + 12f
        val card = RectF(MARGIN, cardTop, MARGIN + width, cardTop + cardHeight)
        canvas.drawRoundRect(card, 14f, 14f, paint(white, 10f))
        canvas.drawRoundRect(card, 14f, 14f, paint(border, 10f).apply { style = Paint.Style.STROKE; strokeWidth = 1f })

        val pillPaint = paint(white, 11.5f, true)
        val pillWidth = pillPaint.measureText(title) + 28f
        canvas.drawRoundRect(RectF(MARGIN, startY, MARGIN + pillWidth, startY + pillHeight), 13f, 13f, paint(accent, 10f))
        canvas.drawText(title, MARGIN + 14f, startY + 17f, pillPaint)

        var rowY = cardTop + 26f
        drawRow(canvas, MARGIN + pad, rowY, tableWidth, headers, weights, aligns, paint(dark, 10f, true))
        rowY += headerHeight
        if (rows.isEmpty()) {
            val emptyPaint = paint(muted, 10f).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC) }
            canvas.drawText(empty, MARGIN + width / 2f, rowY + 8f, emptyPaint)
        } else {
            rows.forEachIndexed { index, row ->
                if (index % 2 == 0) canvas.drawRoundRect(RectF(MARGIN + pad - 4f, rowY - 15f, MARGIN + width - pad + 4f, rowY + 8f), 4f, 4f, paint(alternate, 10f))
                drawRow(canvas, MARGIN + pad, rowY, tableWidth, row, weights, aligns, paint(dark, 9.5f))
                rowY += rowHeight
            }
            total?.let { drawRow(canvas, MARGIN + pad, rowY + 2f, tableWidth, it, weights, aligns, paint(dark, 10f, true)) }
        }
        return cardTop + cardHeight
    }

    private fun drawRow(canvas: Canvas, startX: Float, baseline: Float, width: Float, cells: List<String>, weights: List<Float>, aligns: List<Paint.Align>, paint: Paint) {
        var x = startX
        cells.forEachIndexed { index, text ->
            val colWidth = width * weights[index]
            paint.textAlign = aligns[index]
            val drawX = when (aligns[index]) {
                Paint.Align.LEFT -> x
                Paint.Align.CENTER -> x + colWidth / 2f
                Paint.Align.RIGHT -> x + colWidth
            }
            canvas.drawText(text.take(30), drawX, baseline, paint)
            x += colWidth
        }
        paint.textAlign = Paint.Align.LEFT
    }

    private fun drawFooter(canvas: Canvas, left: String, right: String) {
        canvas.drawText(left, MARGIN, PAGE_HEIGHT - 22f, paint(muted, 9f))
        canvas.drawText(right, PAGE_WIDTH - MARGIN, PAGE_HEIGHT - 22f, paint(muted, 9f).apply { textAlign = Paint.Align.RIGHT })
    }
}
