package com.example.miniproject.screen.management

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import com.example.miniproject.SupabaseClient
import com.example.miniproject.data.SavingGroupData
import com.example.miniproject.data.FinancialReport as ReportRecord
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.repository.*
import io.github.jan.supabase.auth.auth
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs

class FinancialReportViewModel : ViewModel() {
    private val initialMonth = YearMonth.now()

    private fun userId() =
        SupabaseClient.instance.auth.currentUserOrNull()?.id
            ?: OfflineSync.offlineUserId()
            ?: error("Please sign in.")

    val currentUserId
        get() = userId()

    var currentUserName by mutableStateOf("")
    val repository = FinancialReportRepository()
    var analyticsPeriod by mutableStateOf(AnalyticsPeriod.MONTHLY)
    var selectedMonth by mutableStateOf(initialMonth.toString())
    var reportStartDate by mutableStateOf(initialMonth.atDay(1).toString())
    var reportEndDate by mutableStateOf(initialMonth.atEndOfMonth().toString())
    var customRangeApplied by mutableStateOf(false)
    private var periodAnchorDate: LocalDate = initialMonth.atDay(1)
    var generatedReport by mutableStateOf<FinancialReport?>(null)
    private var incomes by mutableStateOf<List<com.example.miniproject.data.Income>>(emptyList())
    private var expenses by mutableStateOf<List<com.example.miniproject.data.Expense>>(emptyList())

    private fun offlineNow(): Boolean = OfflineSync.ready && !OfflineSync.isOnlineNow()

    suspend fun load() {
        val uid = userId()
        if (!offlineNow()) syncPendingReports(uid)
        incomes = IncomeRepository().getIncomeOfflineAware(uid).getOrDefault(emptyList())
        expenses = ExpenseRepository().getExpensesOfflineAware(uid).getOrDefault(emptyList())
    }

    private suspend fun syncPendingReports(uid: String) {
        for (pending in OfflineSync.readPendingFinancialReports(uid)) {
            val result = repository.createReport(
                uid,
                pending.reportType,
                pending.startDate,
                pending.endDate,
            )
            if (result.isSuccess) {
                OfflineSync.clearPendingFinancialReport(uid, pending.reportId)
            } else {
                return
            }
        }
    }

    fun updateMonthSelection(value: String) {
        selectedMonth = value
        val month = YearMonth.parse(value)
        periodAnchorDate = month.atDay(1)
        reportStartDate = month.atDay(1).toString()
        reportEndDate = month.atEndOfMonth().toString()
        customRangeApplied = false
    }

    fun updateCustomDateRange(start: String, end: String): Result<String> {
        reportStartDate = start
        reportEndDate = end
        customRangeApplied = true
        return Result.success("Dates updated")
    }

    fun selectPeriod(value: AnalyticsPeriod) {
        analyticsPeriod = value
        val today = LocalDate.now()
        periodAnchorDate = today
        val start =
            when (value) {
                AnalyticsPeriod.DAILY -> today
                AnalyticsPeriod.WEEKLY -> today.minusDays((today.dayOfWeek.value - 1).toLong())
                AnalyticsPeriod.MONTHLY -> today.withDayOfMonth(1)
                AnalyticsPeriod.YEARLY -> today.withDayOfYear(1)
            }
        val end =
            when (value) {
                AnalyticsPeriod.DAILY -> start
                AnalyticsPeriod.WEEKLY -> start.plusDays(6)
                AnalyticsPeriod.MONTHLY -> start.plusMonths(1).minusDays(1)
                AnalyticsPeriod.YEARLY -> start.plusYears(1).minusDays(1)
            }
        reportStartDate = start.toString()
        reportEndDate = end.toString()
        customRangeApplied = false
    }

    fun selectedPeriodRange(): Pair<LocalDate, LocalDate> {
        return when (analyticsPeriod) {
            AnalyticsPeriod.DAILY -> periodAnchorDate to periodAnchorDate
            AnalyticsPeriod.WEEKLY -> {
                val start = periodAnchorDate.minusDays((periodAnchorDate.dayOfWeek.value - 1).toLong())
                start to start.plusDays(6)
            }
            AnalyticsPeriod.MONTHLY -> {
                val month = YearMonth.from(periodAnchorDate)
                month.atDay(1) to month.atEndOfMonth()
            }
            AnalyticsPeriod.YEARLY -> {
                val year = periodAnchorDate.year
                LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31)
            }
        }
    }

    fun getAnalyticsDataset(budgets: List<Budget>): AnalyticsDataset {
        val start = runCatching { LocalDate.parse(reportStartDate) }.getOrDefault(LocalDate.now())
        val end = runCatching { LocalDate.parse(reportEndDate) }.getOrDefault(start)
        val ins = incomes.filter { it.incomeDate.take(10) in start.toString()..end.toString() }
        val exps = expenses.filter { it.date.take(10) in start.toString()..end.toString() }
        val income = ins.sumOf { it.amount }
        val spent = exps.sumOf { it.amount }
        val cats =
            exps
                .groupBy { it.category.ifBlank { "Other" } }
                .map { (category, rows) ->
                    CategoryComparison(
                        category,
                        budgets
                            .filter {
                                it.category == category &&
                                    it.startDate <= end &&
                                    it.endDate >= start
                            }
                            .sumOf { it.amountLimit },
                        rows.sumOf { it.amount },
                    )
                }
        val dates =
            (0..5).map {
                start.plusDays(
                    java.time.temporal.ChronoUnit.DAYS.between(start, end).coerceAtLeast(0) * it / 6
                )
            }
        val inc =
            dates.mapIndexed { index, date ->
                ins.filter {
                        it.incomeDate.take(10) >= date.toString() &&
                            (index == 5 || it.incomeDate.take(10) < dates[index + 1].toString())
                    }
                    .sumOf { it.amount }
            }
        val exp =
            dates.mapIndexed { index, date ->
                exps
                    .filter {
                        it.date.take(10) >= date.toString() &&
                            (index == 5 || it.date.take(10) < dates[index + 1].toString())
                    }
                    .sumOf { it.amount }
            }
        val labels = dates.map { it.toString().substring(5) }
        val limit =
            budgets.filter { it.startDate <= end && it.endDate >= start }.sumOf { it.amountLimit }
        return AnalyticsDataset(
            "$start – $end",
            income,
            spent,
            income - spent,
            if (limit > 0) spent / limit * 100 else 0.0,
            "N/A",
            cats,
            labels,
            inc,
            exp,
            labels,
            exp,
            inc.zip(exp) { a, b -> a - b },
        )
    }

    suspend fun createFinancialReport(budgets: List<Budget>): Result<FinancialReport> =
        runCatching {
            val start = LocalDate.parse(reportStartDate)
            val end = LocalDate.parse(reportEndDate)
            require(!end.isBefore(start)) { "End date must follow start date." }
            val uid = userId()
            val type = if (customRangeApplied) "CUSTOM" else analyticsPeriod.name
            val saved = if (offlineNow()) {
                val localData = getAnalyticsDataset(budgets)
                val local = ReportRecord(
                    reportId = "local-${java.util.UUID.randomUUID()}",
                    userId = uid,
                    reportType = type,
                    startDate = start.toString(),
                    endDate = end.toString(),
                    totalIncome = localData.income,
                    totalExpenses = localData.expenses,
                    totalSavings = localData.savings,
                    generatedAt = LocalDateTime.now().toString(),
                )
                OfflineSync.saveLocalFinancialReport(uid, local)
                local
            } else {
                val result = repository.createReport(uid, type, start.toString(), end.toString())
                if (result.isFailure && OfflineSync.isNetworkError(result.exceptionOrNull())) {
                    OfflineSync.markReachable(false)
                    val localData = getAnalyticsDataset(budgets)
                    val local = ReportRecord(
                        reportId = "local-${java.util.UUID.randomUUID()}",
                        userId = uid,
                        reportType = type,
                        startDate = start.toString(),
                        endDate = end.toString(),
                        totalIncome = localData.income,
                        totalExpenses = localData.expenses,
                        totalSavings = localData.savings,
                        generatedAt = LocalDateTime.now().toString(),
                    )
                    OfflineSync.saveLocalFinancialReport(uid, local)
                    local
                } else result.getOrThrow().also { fresh ->
                    OfflineSync.cacheFinancialReports(
                        uid,
                        (OfflineSync.readFinancialReports(uid).orEmpty().filterNot { it.reportId == fresh.reportId } + fresh)
                    )
                }
            }
            FinancialReport(
                    saved.reportId, saved.userId, saved.reportType, start, end,
                    saved.totalIncome, saved.totalExpenses, saved.totalSavings,
                )
                .also { generatedReport = it }
        }

    suspend fun exportFinancialReportToPdf(
        context: Context,
        budgets: List<Budget>,
        savingsGoals: List<SavingGoal>,
    ): Result<String> {
        return try {
            val freshUserId = userId()
            incomes = IncomeRepository().getIncomeOfflineAware(freshUserId).getOrDefault(emptyList())
            expenses = ExpenseRepository().getExpensesOfflineAware(freshUserId).getOrDefault(emptyList())
            val report = generatedReport ?: createFinancialReport(budgets).getOrThrow()
            val start = report.startDate
            val end = report.endDate
            val selectedExpenses = expenses
                .filter { row ->
                    val date = runCatching { LocalDate.parse(row.date.take(10)) }.getOrNull()
                    date != null && !date.isBefore(start) && !date.isAfter(end)
                }
                .sortedBy { it.date }
                .map { PdfExpenseRow(it.date.take(10), it.category.ifBlank { "Other" }, it.description.ifBlank { "Expense" }, it.amount) }
            val groupData = runCatching { SavingGroupRepository().load().getOrThrow() }.getOrNull()
            val groupRows = buildPdfGroupRows(groupData, freshUserId).map {
                PdfGroupChallengeRow(it.name, it.members, it.myShare, it.total, it.status)
            }
            val file = MoneePdfExporter.exportFinancialReportToPdf(
                context = context,
                report = report,
                budgets = budgets,
                expenses = selectedExpenses,
                personalGoals = savingsGoals,
                groupChallenges = groupRows,
            )
            if (!offlineNow() && !report.reportId.startsWith(OfflineSync.LOCAL_PREFIX)) {
                repository.updateFilePath(userId(), report.reportId, file.absolutePath).getOrThrow()
            }
            generatedReport = report.copy(file_path = file.absolutePath)
            Result.success("PDF saved: ${file.name}")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

private data class PdfGroupRow(
    val name: String,
    val members: Int,
    val myShare: Double,
    val total: Double,
    val status: String,
)

private fun buildPdfGroupRows(data: SavingGroupData?, userId: String): List<PdfGroupRow> {
    if (data == null) return emptyList()
    val joined = data.members.filter { it.userId == userId }.map { it.groupId }.toSet()
    return data.groups
        .filter { it.ownerId == userId || it.groupId in joined }
        .map { group ->
            val members = data.members.count { it.groupId == group.groupId }
            val contributions = data.contributions.filter { it.groupId == group.groupId }
            val total = contributions.sumOf { it.amount }
            val myShare = contributions.filter { it.userId == userId }.sumOf { it.amount }
            val status = when {
                total >= group.targetAmount && group.targetAmount > 0.0 -> "Completed"
                runCatching { LocalDate.parse(group.deadline).isBefore(LocalDate.now()) }.getOrDefault(false) -> "Closed"
                else -> "Active"
            }
            PdfGroupRow(group.groupName, members, myShare, total, status)
        }
        .sortedBy { it.name.lowercase(Locale.ENGLISH) }
}

private fun pdfPaint(color: Int, size: Float, bold: Boolean = false): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
    }

private fun drawPdfPageOne(
    canvas: Canvas,
    report: FinancialReport,
    data: AnalyticsDataset,
    budgets: List<Budget>,
    expenses: List<com.example.miniproject.data.Expense>,
) {
    val navy = android.graphics.Color.rgb(31, 39, 48)
    val ink = android.graphics.Color.rgb(28, 34, 42)
    val muted = android.graphics.Color.rgb(95, 103, 112)
    val cream = android.graphics.Color.rgb(255, 247, 218)
    val white = android.graphics.Color.WHITE
    val yellow = android.graphics.Color.rgb(244, 198, 54)
    canvas.drawColor(cream)
    drawPdfHeader(canvas, "MONEE FINANCIAL REPORT", "${report.reportType.lowercase().replaceFirstChar { it.uppercase() }} Report — ${report.startDate.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${report.startDate.year}", "Financial overview", 1)

    drawPdfKpi(canvas, 48f, 125f, 238f, 58f, "Total Income", formatRM(report.totalIncome), android.graphics.Color.rgb(71, 176, 108))
    drawPdfKpi(canvas, 309f, 125f, 238f, 58f, "Total Expenses", formatRM(report.totalExpenses), android.graphics.Color.rgb(240, 100, 86))
    drawPdfKpi(canvas, 48f, 194f, 238f, 58f, "Net Savings", formatRM(report.totalSavings), android.graphics.Color.rgb(60, 122, 210))
    drawPdfKpi(canvas, 309f, 194f, 238f, 58f, "Budget Used", String.format(Locale.US, "%.1f%%", data.budgetUtil), android.graphics.Color.rgb(244, 160, 32))

    val budgetSectionTop = 277f
    drawPdfSection(canvas, budgetSectionTop, "1. Budget vs. Actual Spending", android.graphics.Color.rgb(24, 111, 113), 290f)
    drawPdfTableHeader(canvas, budgetSectionTop + 47f, listOf("Category", "Limit RM", "Spent RM", "Status"), listOf(58f, 250f, 362f, 489f), ink)
    val budgetRows = data.categories.take(5)
    budgetRows.forEachIndexed { index, category ->
        val y = budgetSectionTop + 69f + index * 26f
        if (index % 2 == 0) canvas.drawRoundRect(48f, y - 17f, 547f, y + 8f, 5f, 5f, pdfPaint(android.graphics.Color.rgb(215, 242, 232), 9f))
        val status = if (category.actual > category.budget) "Exceeded" else "On Track"
        val statusColor = if (status == "Exceeded") android.graphics.Color.rgb(177, 87, 78) else android.graphics.Color.rgb(74, 157, 114)
        drawPdfCell(canvas, category.category, 58f, y, pdfPaint(ink, 9f))
        drawPdfCell(canvas, formatNumber(category.budget), 250f, y, pdfPaint(ink, 9f), center = true)
        drawPdfCell(canvas, formatNumber(category.actual), 362f, y, pdfPaint(ink, 9f), center = true)
        drawPdfCell(canvas, status, 489f, y, pdfPaint(statusColor, 9f), center = true)
    }
    val budgetTotalY = budgetSectionTop + 69f + budgetRows.size * 26f
    val selectedBudget = budgets.filter { it.startDate <= report.endDate && it.endDate >= report.startDate }.sumOf { it.amountLimit }
    drawPdfCell(canvas, "Total", 58f, budgetTotalY, pdfPaint(ink, 9f, true))
    drawPdfCell(canvas, formatNumber(selectedBudget), 250f, budgetTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfCell(canvas, formatNumber(data.expenses), 362f, budgetTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfCell(canvas, String.format(Locale.US, "%.1f%%", data.budgetUtil), 489f, budgetTotalY, pdfPaint(ink, 9f, true), center = true)

    val expenseSectionTop = budgetTotalY + 45f
    drawPdfSection(canvas, expenseSectionTop, "2. Complete Expense History", android.graphics.Color.rgb(199, 99, 34), 290f)
    drawPdfTableHeader(canvas, expenseSectionTop + 47f, listOf("Date", "Category", "Description", "Amount RM"), listOf(58f, 150f, 320f, 490f), ink)
    val expenseRows = expenses.take(5)
    expenseRows.forEachIndexed { index, expense ->
        val y = expenseSectionTop + 69f + index * 26f
        if (index % 2 == 0) canvas.drawRoundRect(48f, y - 17f, 547f, y + 8f, 5f, 5f, pdfPaint(android.graphics.Color.rgb(255, 226, 207), 9f))
        drawPdfCell(canvas, formatShortDate(expense.date.take(10)), 58f, y, pdfPaint(ink, 8.5f))
        drawPdfCell(canvas, expense.category.ifBlank { "Other" }, 150f, y, pdfPaint(ink, 8.5f))
        drawPdfCell(canvas, expense.description.ifBlank { "Expense" }.take(26), 320f, y, pdfPaint(ink, 8.5f))
        drawPdfCell(canvas, formatNumber(expense.amount), 490f, y, pdfPaint(ink, 8.5f), center = true)
    }
    val expenseTotalY = expenseSectionTop + 69f + expenseRows.size * 26f
    drawPdfCell(canvas, "Total Expenses", 58f, expenseTotalY, pdfPaint(ink, 9f, true))
    drawPdfCell(canvas, formatNumber(report.totalExpenses), 490f, expenseTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfFooter(canvas, 1)
}

private fun drawPdfPageTwo(
    canvas: Canvas,
    report: FinancialReport,
    savingsGoals: List<SavingGoal>,
    groupRows: List<PdfGroupRow>,
) {
    val navy = android.graphics.Color.rgb(31, 39, 48)
    val ink = android.graphics.Color.rgb(28, 34, 42)
    val paleBlue = android.graphics.Color.rgb(239, 248, 255)
    val white = android.graphics.Color.WHITE
    val blue = android.graphics.Color.rgb(49, 101, 193)
    val purple = android.graphics.Color.rgb(137, 35, 200)
    canvas.drawColor(paleBlue)
    drawPdfHeader(canvas, "MONEE FINANCIAL REPORT — SAVINGS", "Personal & Group Savings Breakdown", "Savings overview", 2)

    val personalTotal = savingsGoals.sumOf { it.currentAmount }
    val groupTotal = groupRows.sumOf { it.total }
    drawPdfKpi(canvas, 48f, 125f, 238f, 58f, "Total Personal Savings", formatRM(personalTotal), blue)
    drawPdfKpi(canvas, 309f, 125f, 238f, 58f, "Total Group Savings", formatRM(groupTotal), purple)

    val personalTop = 214f
    drawPdfSection(canvas, personalTop, "3. Personal Savings Goals & History", blue, 360f)
    drawPdfTableHeader(canvas, personalTop + 47f, listOf("Goal Name", "Target RM", "Saved RM", "Progress", "Last Deposit"), listOf(58f, 208f, 310f, 413f, 490f), ink)
    val personalRows = savingsGoals.take(5)
    personalRows.forEachIndexed { index, goal ->
        val y = personalTop + 69f + index * 26f
        if (index % 2 == 0) canvas.drawRoundRect(48f, y - 17f, 547f, y + 8f, 5f, 5f, pdfPaint(android.graphics.Color.rgb(218, 239, 252), 9f))
        val last = goal.contributions.maxByOrNull { it.date }?.date?.take(10)?.let(::formatShortDate) ?: "—"
        drawPdfCell(canvas, goal.goalName.take(22), 58f, y, pdfPaint(ink, 8.5f))
        drawPdfCell(canvas, formatNumber(goal.targetAmount), 208f, y, pdfPaint(ink, 8.5f), center = true)
        drawPdfCell(canvas, formatNumber(goal.currentAmount), 310f, y, pdfPaint(ink, 8.5f), center = true)
        drawPdfCell(canvas, String.format(Locale.US, "%.0f%%", goal.progressPercentage), 413f, y, pdfPaint(ink, 8.5f), center = true)
        drawPdfCell(canvas, last, 490f, y, pdfPaint(ink, 8.5f), center = true)
    }
    val personalTotalY = personalTop + 69f + personalRows.size * 26f
    drawPdfCell(canvas, "Total Personal", 58f, personalTotalY, pdfPaint(ink, 9f, true))
    drawPdfCell(canvas, formatNumber(savingsGoals.sumOf { it.targetAmount }), 208f, personalTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfCell(canvas, formatNumber(personalTotal), 310f, personalTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfCell(canvas, String.format(Locale.US, "%.0f%%", if (savingsGoals.sumOf { it.targetAmount } > 0) personalTotal / savingsGoals.sumOf { it.targetAmount } * 100 else 0.0), 413f, personalTotalY, pdfPaint(ink, 9f, true), center = true)

    val groupTop = personalTotalY + 45f
    drawPdfSection(canvas, groupTop, "4. Group Savings Challenges & Contributions", purple, 410f)
    drawPdfTableHeader(canvas, groupTop + 47f, listOf("Challenge Name", "Members", "Your Share RM", "Group Total RM", "Status"), listOf(58f, 235f, 320f, 430f, 520f), ink)
    val rows = groupRows.take(5)
    rows.forEachIndexed { index, row ->
        val y = groupTop + 69f + index * 26f
        if (index % 2 == 0) canvas.drawRoundRect(48f, y - 17f, 547f, y + 8f, 5f, 5f, pdfPaint(android.graphics.Color.rgb(239, 222, 253), 9f))
        drawPdfCell(canvas, row.name.take(22), 58f, y, pdfPaint(ink, 8.5f))
        drawPdfCell(canvas, row.members.toString(), 235f, y, pdfPaint(ink, 8.5f), center = true)
        drawPdfCell(canvas, formatNumber(row.myShare), 320f, y, pdfPaint(ink, 8.5f), center = true)
        drawPdfCell(canvas, formatNumber(row.total), 430f, y, pdfPaint(ink, 8.5f), center = true)
        drawPdfCell(canvas, row.status, 520f, y, pdfPaint(if (row.status == "Completed") android.graphics.Color.rgb(48, 97, 136) else android.graphics.Color.rgb(76, 104, 40), 8.5f), center = true)
    }
    val groupTotalY = groupTop + 69f + rows.size * 26f
    drawPdfCell(canvas, "Total Group", 58f, groupTotalY, pdfPaint(ink, 9f, true))
    drawPdfCell(canvas, "—", 235f, groupTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfCell(canvas, formatNumber(groupRows.sumOf { it.myShare }), 320f, groupTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfCell(canvas, formatNumber(groupTotal), 430f, groupTotalY, pdfPaint(ink, 9f, true), center = true)
    drawPdfFooter(canvas, 2)
}

private fun drawPdfHeader(canvas: Canvas, title: String, subtitle: String, caption: String, page: Int) {
    val navy = android.graphics.Color.rgb(31, 39, 48)
    val white = android.graphics.Color.WHITE
    val yellow = android.graphics.Color.rgb(244, 198, 54)
    canvas.drawRect(0f, 0f, 595f, 105f, pdfPaint(navy, 10f))
    canvas.drawRect(0f, 101f, 595f, 107f, pdfPaint(yellow, 10f))
    canvas.drawText(title, 48f, 42f, pdfPaint(white, 18f, true))
    canvas.drawText(subtitle, 48f, 70f, pdfPaint(white, 12f))
    canvas.drawText("Page $page of 2", 490f, 38f, pdfPaint(android.graphics.Color.LTGRAY, 9f))
}

private fun drawPdfKpi(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, label: String, value: String, accent: Int) {
    canvas.drawRoundRect(left, top, right, bottom, 13f, 13f, pdfPaint(android.graphics.Color.WHITE, 10f))
    canvas.drawRoundRect(left, top, right, top + 7f, 13f, 13f, pdfPaint(accent, 10f))
    canvas.drawText(label, left + 14f, top + 26f, pdfPaint(android.graphics.Color.rgb(35, 40, 47), 10f))
    canvas.drawText(value, left + 14f, top + 48f, pdfPaint(android.graphics.Color.rgb(35, 40, 47), 17f, true))
}

private fun drawPdfSection(canvas: Canvas, top: Float, title: String, color: Int, width: Float) {
    canvas.drawRoundRect(48f, top, 48f + width, top + 31f, 16f, 16f, pdfPaint(color, 10f))
    canvas.drawText(title, 62f, top + 22f, pdfPaint(android.graphics.Color.WHITE, 13f, true))
    canvas.drawRoundRect(48f, top + 18f, 547f, top + 220f, 12f, 12f, pdfPaint(android.graphics.Color.WHITE, 10f))
}

private fun drawPdfTableHeader(canvas: Canvas, y: Float, labels: List<String>, x: List<Float>, color: Int) {
    labels.forEachIndexed { index, label -> canvas.drawText(label, x[index], y, pdfPaint(color, 9f, true)) }
}

private fun drawPdfCell(canvas: Canvas, value: String, x: Float, y: Float, paint: Paint, center: Boolean = false) {
    if (center) {
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(value, x + 24f, y, paint)
        paint.textAlign = Paint.Align.LEFT
    } else {
        canvas.drawText(value, x, y, paint)
    }
}

private fun drawPdfFooter(canvas: Canvas, page: Int) {
    canvas.drawText("Generated by Monee App", 48f, 815f, pdfPaint(android.graphics.Color.rgb(95, 103, 112), 8.5f))
    canvas.drawText("Page $page of 2", 500f, 815f, pdfPaint(android.graphics.Color.rgb(95, 103, 112), 8.5f))
}

private fun formatNumber(value: Double): String =
    String.format(Locale.US, "%,.2f", value)
