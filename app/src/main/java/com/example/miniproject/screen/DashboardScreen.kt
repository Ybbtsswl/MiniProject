package com.example.miniproject.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.miniproject.data.Expense
import com.example.miniproject.data.Income
import com.example.miniproject.repository.ExpenseRepository
import com.example.miniproject.repository.IncomeRepository
import com.example.miniproject.repository.ProfileRepository
import com.example.miniproject.ui.theme.MoneeAmber
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeCream
import com.example.miniproject.ui.theme.MoneeButtonBrush
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeRed
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.MoneeYellowSoft
import com.example.miniproject.ui.theme.MoneeSurface
import com.example.miniproject.ui.theme.MoneeThemeState
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.ui.theme.moneeHero
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

private val CardColor: Color get() = MoneeSurface
private val IncomeOrange = Color(0xFFFF8A1F)
private val IncomeGreen = Color(0xFF2E9E5B)
private val DefaultIncomeCategoryNames = mapOf(
    "INCCAT001" to "Salary",
    "INCCAT002" to "Freelance",
    "INCCAT003" to "Investment",
    "INCCAT004" to "Gift",
    "INCCAT999" to "Others",
)

// Runs a load again (up to 2 more times) when it fails. Right after the phone wakes up the
// network is often not back yet, so the first request can fail even though nothing is wrong.
private suspend fun <T> loadWithRetry(load: suspend () -> Result<T>): Result<T> {
    var result = load()
    var attempt = 0
    while (result.isFailure && attempt < 2) {
        attempt++
        delay(1_500L * attempt)
        result = load()
    }
    return result
}

@Composable
fun DashboardScreen(
    userId: String? = null,
    initialTab: Int = 0,
    onAdd: () -> Unit = {},
    onAddIncome: () -> Unit = {},
    onExpense: () -> Unit = {},
    onSplitBill: () -> Unit = {},
    onAddSplitBill: () -> Unit = {},
    onSeeAllTransactions: () -> Unit = {},
    onSeeAllSplitBills: () -> Unit = {},
    onBillClick: (String) -> Unit = {},
    onBudget: () -> Unit = {},
    onSavings: () -> Unit = {},
    onReports: () -> Unit = {},
    onDashboardTabChanged: (Int) -> Unit = {},
    onSignOut: () -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(initialTab) }
    LaunchedEffect(initialTab) { selectedTab = initialTab }
    var expenses by remember { mutableStateOf<List<Expense>>(emptyList()) }
    var incomes by remember { mutableStateOf<List<Income>>(emptyList()) }
    var incomeCategoryNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // "Today" is read again every time the app comes back, so the charts, the balance and the
    // "This Month" label follow the date even when the app stayed open overnight
    var today by remember { mutableStateOf(LocalDate.now()) }
    val repository = remember { ExpenseRepository() }
    val incomeRepository = remember { IncomeRepository() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var userName by remember { mutableStateOf<String?>(null) }
    var selectedTransaction by remember { mutableStateOf<TransactionRow?>(null) }

    // Always use the authenticated user's full_name from the profiles table.
    LaunchedEffect(userId) {
        userName = userId?.let { ProfileRepository().getByIdOfflineAware(it).getOrNull()?.fullName }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    // Reload every time the screen is shown again (also after the phone screen was off)
    LaunchedEffect(userId, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            today = LocalDate.now()
            if (userId == null) {
                expenses = emptyList()
                incomes = emptyList()
            } else {
                coroutineScope {
                    val expensesJob = async { loadWithRetry { repository.getExpenses(userId) } }
                    val incomesJob = async { loadWithRetry { incomeRepository.getIncomeOfflineAware(userId) } }
                    val incomeCategoriesJob = async { loadWithRetry { incomeRepository.getIncomeCategories() } }
                    // If a load still fails, keep what is on screen instead of blanking it
                    expensesJob.await().getOrNull()?.let { expenses = it }
                    incomesJob.await().getOrNull()?.let { incomes = it }
                    incomeCategoriesJob.await().getOrNull()?.let { categories ->
                        incomeCategoryNames = categories.associate { it.incomeCategoryId to it.name }
                    }
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().moneeBackground()) {
        Scaffold(
            containerColor = Color.Transparent,
            // Status bar + camera cut-out: the Scaffold pads for both ...
            contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
            bottomBar = {
                DashboardBottomBar(
                    selectedTab = selectedTab,
                    onTabSelected = {
                        if (it == 1) onReports()
                        else {
                            selectedTab = it
                            onDashboardTabChanged(it)
                        }
                    },
                    onAdd = onAdd
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    // ... and tells the tabs inside it (Split Bill / Profile have their own
                    // TopAppBar) that those insets are already handled, so nothing is added twice
                    .consumeWindowInsets(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> DashboardContent(
                        userName = userName,
                        expenses = expenses,
                        incomes = incomes,
                        incomeCategoryNames = incomeCategoryNames,
                        today = today,
                        onAddIncome = onAddIncome,
                        onExpense = onExpense,
                        onSplitBill = onSplitBill,
                        onBudget = onBudget,
                        onSavings = onSavings,
                        onReports = onReports,
                        onSeeAllTransactions = onSeeAllTransactions,
                        onTransactionClick = { selectedTransaction = it }
                    )
                    1 -> FinancialReportScreen(userId = userId, onBack = { selectedTab = 0 })
                    2 -> SplitBillScreen(
                        userId = userId ?: "",
                        viewModel = viewModel(),
                        onBillClick = onBillClick,
                        onCreateClick = onAddSplitBill,
                        onBack = { selectedTab = 0 },
                        onSeeAllClick = onSeeAllSplitBills
                    )
                    3 -> ProfileScreen(
                        userId = userId,
                        onSignOut = onSignOut
                    )
                }
            }
        }
    }

    selectedTransaction?.let { t ->
        TransactionDetailDialog(t = t, onDismiss = { selectedTransaction = null })
    }
}

@Composable
private fun DashboardContent(
    userName: String?,
    expenses: List<Expense>,
    incomes: List<Income>,
    incomeCategoryNames: Map<String, String>,
    today: LocalDate,
    onAddIncome: () -> Unit,
    onExpense: () -> Unit,
    onSplitBill: () -> Unit,
    onBudget: () -> Unit,
    onSavings: () -> Unit,
    onReports: () -> Unit,
    onSeeAllTransactions: () -> Unit,
    onTransactionClick: (TransactionRow) -> Unit
) {
    // Total balance is OVERALL: every income minus every expense up to today (not just this month)
    val todayKey = today.toString()
    val monthStartKey = today.withDayOfMonth(1).toString()
    val balance = incomes.filter { it.incomeDate.take(10) <= todayKey }.sumOf { it.amount } -
            expenses.filter { it.date.take(10) <= todayKey }.sumOf { it.amount }

    // Change vs last month = overall balance now compared with the overall balance
    // at the end of last month (everything before the 1st of this month)
    val prevBalance = incomes.filter { it.incomeDate.take(10) < monthStartKey }.sumOf { it.amount } -
            expenses.filter { it.date.take(10) < monthStartKey }.sumOf { it.amount }
    val balanceChange: Double? =
        if (prevBalance != 0.0) (balance - prevBalance) / abs(prevBalance) * 100 else null

    // All expense + income records merged into one list, newest first
    val transactions = remember(expenses, incomes, incomeCategoryNames) {
        buildTransactions(expenses, incomes, incomeCategoryNames)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        DashboardHeader(userName = userName)
        Spacer(modifier = Modifier.height(22.dp))
        BalanceCard(balance = balance, change = balanceChange)
        Spacer(modifier = Modifier.height(18.dp))
        MonthlyOverview(allExpenses = expenses, allIncomes = incomes, today = today)
        Spacer(modifier = Modifier.height(24.dp))

        QuickActionGrid(
            onIncome = onAddIncome,
            onExpense = onExpense,
            onSplitBill = onSplitBill,
            onBudget = onBudget,
            onSavings = onSavings,
            onReports = onReports
        )
        Spacer(modifier = Modifier.height(24.dp))

        TransactionList(
            transactions = transactions,
            onSeeAll = onSeeAllTransactions,
            onItemClick = onTransactionClick
        )
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun DashboardHeader(userName: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Monee",
            color = MoneeInk,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.width(10.dp))
        Spacer(modifier = Modifier.width(2.dp))
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(MoneeYellowSoft)
                .border(2.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center
        ) { Text(text = "🙂", fontSize = 16.sp) }
    }
    Column(modifier = Modifier.padding(top = 20.dp)) {
        Text(
            text = "Hello, ${userName ?: "there"}! 👋",
            color = MoneeInk,
            fontSize = 23.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Here's your financial overview",
            color = MoneeMuted,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun BalanceCard(balance: Double, change: Double?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (MoneeThemeState.isDark) {
                    // dark mode: calm charcoal card with a thin border instead of the yellow gradient
                    Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF2B2A25), Color(0xFF1F1E1A))))
                        .border(1.dp, MoneeBorder, RoundedCornerShape(22.dp))
                } else {
                    Modifier.moneeHero(RoundedCornerShape(22.dp))
                }
            )
            .padding(horizontal = 18.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(text = "Total Balance", color = MoneeMuted, fontSize = 12.sp)
            Text(
                text = formatCurrency(balance),
                color = MoneeInk,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(
                    if (MoneeThemeState.isDark) Color.White.copy(alpha = 0.08f)   // light text stays readable
                    else Color.White.copy(alpha = 0.75f)
                )
                .padding(horizontal = 11.dp, vertical = 7.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = when {
                        change == null -> "–"
                        change >= 0 -> "↗ " + String.format(Locale.US, "%+.1f%%", change)
                        else -> "↘ " + String.format(Locale.US, "%.1f%%", change)
                    },
                    color = MoneeInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (change == null) "no last month data" else "vs last month",
                    color = MoneeMuted,
                    fontSize = 9.sp
                )
            }
        }
    }
}

@Composable
private fun MonthlyOverview(allExpenses: List<Expense>, allIncomes: List<Income>, today: LocalDate) {
    val shape = RoundedCornerShape(22.dp)

    // The month shown here can be changed by tapping the month label
    val currentMonth = YearMonth.from(today)
    var selectedKey by rememberSaveable { mutableStateOf(currentMonth.toString()) }   // "yyyy-MM"
    var showPicker by remember { mutableStateOf(false) }
    val month = YearMonth.parse(selectedKey)
    val monthLabel = month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
    val expenses = allExpenses.filter { it.date.startsWith(selectedKey) }.sumOf { it.amount }
    val income = allIncomes.filter { it.incomeDate.startsWith(selectedKey) }.sumOf { it.amount }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CardColor)
            .border(1.dp, MoneeBorder, shape)
            .padding(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (month == currentMonth) "This Month" else "Monthly Summary",
                color = MoneeInk, fontSize = 16.sp, fontWeight = FontWeight.Bold
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(MoneeYellowSoft)
                    .clickable(role = Role.Button) { showPicker = true }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) { Text(text = "$monthLabel  ▾", color = MoneeInk, fontSize = 11.sp, fontWeight = FontWeight.Medium) }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MonthlyMetric("Income", formatCurrency(income), IncomeOrange, Modifier.weight(1f))
            MonthlyMetric("Expenses", formatCurrency(expenses), MoneeYellow, Modifier.weight(1f), amountColor = MoneeRed)
        }
        Spacer(modifier = Modifier.height(16.dp))
        SpendingChart(expenses = allExpenses, incomes = allIncomes, month = month, today = today)
    }

    if (showPicker) {
        MonthPickerDialog(
            selected = month,
            latest = currentMonth,
            onPick = { selectedKey = it.toString(); showPicker = false },
            onDismiss = { showPicker = false }
        )
    }
}

// Pick any month up to the current one: year arrows + a 12-month grid
@Composable
private fun MonthPickerDialog(
    selected: YearMonth,
    latest: YearMonth,
    onPick: (YearMonth) -> Unit,
    onDismiss: () -> Unit
) {
    var year by remember { mutableIntStateOf(selected.year) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MoneeCream,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "‹",
                        fontSize = 26.sp,
                        color = MoneeInk,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { year-- }
                            .padding(horizontal = 14.dp)
                    )
                    Text(
                        text = year.toString(),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MoneeInk
                    )
                    val canGoForward = year < latest.year
                    Text(
                        text = "›",
                        fontSize = 26.sp,
                        color = if (canGoForward) MoneeInk else MoneeMuted.copy(alpha = 0.35f),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = canGoForward) { year++ }
                            .padding(horizontal = 14.dp)
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))

                (1..12).chunked(3).forEach { rowMonths ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowMonths.forEach { m ->
                            val ym = YearMonth.of(year, m)
                            val enabled = !ym.isAfter(latest)
                            val isSelected = ym == selected
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isSelected) MoneeYellow
                                        else MoneeYellowSoft.copy(alpha = if (enabled) 0.6f else 0.25f)
                                    )
                                    .clickable(enabled = enabled) { onPick(ym) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = ym.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (enabled) MoneeInk else MoneeMuted.copy(alpha = 0.5f)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { onPick(latest) }) {
                        Text("This month", color = MoneeAmber, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = MoneeMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthlyMetric(
    label: String, amount: String, dotColor: Color,
    modifier: Modifier = Modifier, amountColor: Color = MoneeInk
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MoneeYellowSoft.copy(alpha = 0.5f))
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Text(text = "  $label", color = MoneeMuted, fontSize = 11.sp)
        }
        Text(
            text = amount,
            color = amountColor,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun SpendingChart(
    expenses: List<Expense>,
    incomes: List<Income>,
    month: YearMonth,
    today: LocalDate
) {
    // One bar per day of the chosen month (1 .. 28/29/30/31). Each bar is stacked:
    // expenses (yellow) at the bottom, income (orange) on top.
    val daysInMonth = month.lengthOfMonth()
    val days = remember(month) { (1..daysInMonth).map { month.atDay(it) } }
    // day of the month that is "today", or null when another month is shown
    val todayDay: Int? = if (YearMonth.from(today) == month) today.dayOfMonth else null

    val expenseTotals = days.map { d ->
        val key = d.toString()
        expenses.filter { it.date.startsWith(key) }.sumOf { it.amount }
    }
    val incomeTotals = days.map { d ->
        val key = d.toString()
        incomes.filter { it.incomeDate.startsWith(key) }.sumOf { it.amount }
    }
    val maxTotal = days.indices.maxOfOrNull { expenseTotals[it] + incomeTotals[it] } ?: 0.0
    val maxBar = 72f

    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = "Daily · 1 – $daysInMonth", color = MoneeMuted, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(IncomeOrange))
            Text(text = "  Income    ", color = MoneeMuted, fontSize = 11.sp)
            Box(Modifier.size(8.dp).clip(CircleShape).background(MoneeYellow))
            Text(text = "  Expenses", color = MoneeMuted, fontSize = 11.sp)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(116.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        days.forEachIndexed { i, day ->
            val dayNumber = i + 1
            val exp = expenseTotals[i]
            val inc = incomeTotals[i]
            val isToday = day == today
            val expH = if (maxTotal > 0.0 && exp > 0.0) maxOf(3f, (exp / maxTotal).toFloat() * maxBar) else 0f
            val incH = if (maxTotal > 0.0 && inc > 0.0) maxOf(3f, (inc / maxTotal).toFloat() * maxBar) else 0f
            // Print 1, every 5th day and the LAST day of the month. A number too close to the
            // last day (e.g. 30 next to 31) is skipped so the two never overlap.
            val standardLabel = dayNumber == 1 || dayNumber == daysInMonth ||
                    (dayNumber % 5 == 0 && daysInMonth - dayNumber >= 3)
            // Today's number is always printed (bold and larger); a neighbouring number is
            // dropped on the rare days it would touch it.
            val showLabel = isToday || (standardLabel && (todayDay == null || abs(dayNumber - todayDay) > 1))

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(if (isToday) 0.9f else 0.6f)
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                ) {
                    if (expH == 0f && incH == 0f) {
                        Box(Modifier.fillMaxWidth().height(2.dp).background(MoneeBorder))
                    }
                    if (incH > 0f) {
                        Box(Modifier.fillMaxWidth().height(incH.dp).background(IncomeOrange))
                    }
                    if (expH > 0f) {
                        Box(Modifier.fillMaxWidth().height(expH.dp).background(MoneeYellow))
                    }
                }
                Box(
                    modifier = Modifier
                        .height(20.dp)
                        .padding(top = 4.dp)
                        .wrapContentWidth(unbounded = true),
                    contentAlignment = Alignment.Center
                ) {
                    if (showLabel) {
                        Text(
                            text = dayNumber.toString(),
                            color = MoneeInk,
                            fontSize = if (isToday) 13.sp else 11.sp,
                            fontWeight = if (isToday) FontWeight.ExtraBold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

private fun formatCurrency(amount: Double): String {
    val f = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return "RM ${f.format(amount)}"
}

// ==========================================
// QUICK ACTIONS (smaller buttons + working scroll bar)
// ==========================================
@Composable
private fun QuickActionGrid(
    onIncome: () -> Unit,
    onExpense: () -> Unit,
    onSplitBill: () -> Unit,
    onBudget: () -> Unit,
    onSavings: () -> Unit,
    onReports: () -> Unit
) {
    val quickActionsState = rememberLazyListState()
    LazyRow(
        state = quickActionsState,
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(horizontal = 4.dp)
    ) {
        item { QuickAction("\uD83D\uDCB0", "Income", Color(0xFFFFE58A), onClick = onIncome) }
        item { QuickAction("\uD83D\uDCB8", "Expenses", Color(0xFFBDE3F4), onClick = onExpense) }
        item { QuickAction("📈", "Analytics", Color(0xFFF7B3AC), onClick = onReports) }
        item { QuickAction("📋", "Split Bill", Color(0xFFE8CC78), onClick = onSplitBill) }
        item { QuickAction("🐷", "Savings", Color(0xFFFFE9A6), onClick = onSavings) }
        item { QuickAction("\uD83D\uDCA1", "Budget", Color(0xFFE6E6E6), onClick = onBudget) }
    }
    QuickActionScrollBar(state = quickActionsState)
}

private data class ScrollMetrics(
    val progress: Float,       // 0..1 position of the thumb
    val thumbFraction: Float,  // thumb width as a fraction of the track
    val maxScroll: Float       // total scrollable distance in px
)

@Composable
private fun QuickActionScrollBar(state: LazyListState) {
    val scope = rememberCoroutineScope()

    // Derived from the real scroll position, so the thumb follows the list
    val metrics by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isEmpty() || info.totalItemsCount == 0) {
                null
            } else {
                val first = visible.first()
                val span = if (visible.size > 1) visible[1].offset - first.offset else first.size
                val viewport = (info.viewportSize.width - info.beforeContentPadding - info.afterContentPadding).toFloat()
                val content = span.toFloat() * info.totalItemsCount - (span - first.size)
                val maxScroll = content - viewport
                if (maxScroll <= 1f || viewport <= 0f) {
                    null
                } else {
                    val scrolled = first.index * span.toFloat() + state.firstVisibleItemScrollOffset
                    ScrollMetrics(
                        progress = (scrolled / maxScroll).coerceIn(0f, 1f),
                        thumbFraction = (viewport / content).coerceIn(0.1f, 1f),
                        maxScroll = maxScroll
                    )
                }
            }
        }
    }
    val currentMetrics by rememberUpdatedState(metrics)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(20.dp)
            // dragging the thumb scrolls the list
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dragAmount ->
                    val m = currentMetrics ?: return@detectHorizontalDragGestures
                    change.consume()
                    val trackPx = size.width.toFloat()
                    val movablePx = (trackPx * (1f - m.thumbFraction)).coerceAtLeast(1f)
                    scope.launch { state.scrollBy(dragAmount * m.maxScroll / movablePx) }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val m = metrics
        val thumbFraction = m?.thumbFraction ?: 1f
        val thumbWidth = maxWidth * thumbFraction
        val thumbOffset = (maxWidth - thumbWidth) * (m?.progress ?: 0f)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFFE5E5E5))
        )
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(thumbWidth)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF8D8D8D))
        )
    }
}

@Composable
private fun QuickAction(
    icon: String,
    label: String,
    iconBackground: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .width(70.dp)
            .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(iconBackground),
            contentAlignment = Alignment.Center
        ) {
            Text(
                icon,
                color = MoneeAmber,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            color = MoneeInk,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

// ==========================================
// TRANSACTION LIST (expenses + income)
// ==========================================
internal data class TransactionRow(
    val title: String,
    val subtitle: String,
    val date: String,
    val amount: Double,
    val isIncome: Boolean,
    val isSplit: Boolean,
    val description: String = "",   // what the user typed (may be empty)
    val category: String = "",      // expenses only
    val createdAt: String? = null   // when the record was created (orders records of the same date)
)

// Expenses + income merged into one list, newest first (shared with AllTransactionsScreen)
internal fun buildTransactions(
    expenses: List<Expense>,
    incomes: List<Income>,
    incomeCategoryNames: Map<String, String> = emptyMap(),
): List<TransactionRow> {
    val fromExpenses = expenses.map {
        TransactionRow(
            title = it.description.ifBlank { it.category.ifBlank { "Expense" } },
            subtitle = it.category.ifBlank { "Expense" },
            date = it.date,
            amount = it.amount,
            isIncome = false,
            isSplit = it.isFromSplit,
            description = it.description,
            category = it.category,
            createdAt = it.createdAt
        )
    }
    val fromIncomes = incomes.map {
        val categoryId = it.categoryId?.trim()
        val incomeCategory = categoryId?.let { id ->
            incomeCategoryNames.entries.firstOrNull { entry -> entry.key.trim() == id }?.value
                ?: DefaultIncomeCategoryNames[id]
        } ?: "Income"
        TransactionRow(
            title = it.description.ifBlank { "Income" },
            subtitle = incomeCategory,
            date = it.incomeDate,
            amount = it.amount,
            isIncome = true,
            isSplit = false,
            description = it.description,
            category = incomeCategory,
            createdAt = it.createdAt
        )
    }
    // Newest date first; on the same date, the most recently created record first
    return (fromExpenses + fromIncomes).sortedWith(
        compareByDescending<TransactionRow> { it.date.take(10) }
            .thenByDescending { createdAtMillis(it.createdAt) }
    )
}

// created_at arrives as an ISO timestamp; records without one sort last within their date
private fun createdAtMillis(raw: String?): Long =
    raw?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L

@Composable
private fun TransactionList(
    transactions: List<TransactionRow>,
    onSeeAll: () -> Unit,
    onItemClick: (TransactionRow) -> Unit
) {
    val shape = RoundedCornerShape(22.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CardColor)
            .border(1.dp, MoneeBorder, shape)
            .padding(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "Transactions", color = MoneeInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            TextButton(
                onClick = onSeeAll,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Text("See All", color = MoneeAmber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        // Dashboard shows only the latest few; the full list is on the See All screen
        val latest = transactions.take(5)
        if (latest.isEmpty()) {
            Text(
                text = "No transactions yet",
                color = MoneeMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 16.dp)
            )
        } else {
            latest.forEachIndexed { index, t ->
                TransactionItem(t, onClick = { onItemClick(t) })
                if (index != latest.lastIndex) {
                    HorizontalDivider(color = MoneeBorder.copy(alpha = 0.6f))
                }
            }
        }
    }
}

@Composable
internal fun TransactionItem(t: TransactionRow, onClick: (() -> Unit)? = null) {
    val icon = when {
        t.isIncome -> "💰"
        t.isSplit -> "📋"
        else -> "🧾"
    }
    val amountColor = if (t.isIncome) IncomeGreen else MoneeRed
    val sign = if (t.isIncome) "+" else "-"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onClick)
                } else Modifier
            )
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (t.isIncome) Color(0xFFDDF3E4) else MoneeYellowSoft),
            contentAlignment = Alignment.Center
        ) { Text(icon, fontSize = 18.sp) }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = t.title,
                color = MoneeInk,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${formatDate(t.date)} · ${t.subtitle}",
                color = MoneeMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = "$sign${formatCurrency(t.amount)}",
            color = amountColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

// Read-only details of one transaction (tap a row on the dashboard)
@Composable
private fun TransactionDetailDialog(t: TransactionRow, onDismiss: () -> Unit) {
    val amountColor = if (t.isIncome) IncomeGreen else MoneeRed
    val sign = if (t.isIncome) "+" else "-"
    val icon = when {
        t.isIncome -> "💰"
        t.isSplit -> "📋"
        else -> "🧾"
    }
    val type = when {
        t.isIncome -> "Income"
        t.isSplit -> "Expense (from a split bill)"
        else -> "Expense"
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MoneeCream,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(if (t.isIncome) Color(0xFFDDF3E4) else MoneeYellowSoft),
                    contentAlignment = Alignment.Center
                ) { Text(icon, fontSize = 26.sp) }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "$sign${formatCurrency(t.amount)}",
                    color = amountColor,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(20.dp))

                DetailRow("Type", type)
                if (!t.isIncome && t.category.isNotBlank()) DetailRow("Category", t.category)
                DetailRow("Date", formatDate(t.date))
                if (t.description.isNotBlank()) DetailRow("Description", t.description)

                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onDismiss) {
                    Text("Close", color = MoneeAmber, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(text = label, color = MoneeMuted, fontSize = 13.sp)
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = value,
            color = MoneeInk,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun formatDate(raw: String): String =
    try {
        LocalDate.parse(raw.take(10)).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    } catch (e: Exception) {
        raw
    }

@Composable
fun DashboardBottomBar(
    selectedTab: Int, onTabSelected: (Int) -> Unit, onAdd: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().background(CardColor)) {
        HorizontalDivider(color = MoneeBorder)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()          // keep the bar clear of the gesture / nav bar
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomItem("\uD83C\uDFE1", "Home", selectedTab == 0) { onTabSelected(0) }
            BottomItem("\uD83D\uDCC8", "Analytics", selectedTab == 1) { onTabSelected(1) }

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MoneeButtonBrush)
                    .clickable(role = Role.Button, onClick = onAdd),
                contentAlignment = Alignment.Center
            ) {
                Text("+", color = MoneeInk, fontSize = 28.sp, fontWeight = FontWeight.Light)
            }

            BottomItem("⇄", "Split Bill", selectedTab == 2) { onTabSelected(2) }
            BottomItem("\uD83D\uDC64", "Profile", selectedTab == 3) { onTabSelected(3) }
        }
    }
}

@Composable
private fun BottomItem(
    icon: String, label: String, selected: Boolean, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) MoneeYellowSoft else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(icon, fontSize = 20.sp, color = if (selected) MoneeInk else MoneeMuted)
        Text(
            label,
            fontSize = 10.sp,
            color = if (selected) MoneeInk else MoneeMuted,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
