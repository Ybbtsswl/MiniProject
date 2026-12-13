package com.example.miniproject.screen

import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.miniproject.data.Expense
import com.example.miniproject.ui.theme.MoneeAmber
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeRed
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.ui.theme.moneeFieldColors
import com.example.miniproject.viewmodel.ExpenseViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale


@Composable
fun AllExpensesScreen(
    userId: String?,
    onBack: () -> Unit,
    viewModel: ExpenseViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var fromDate by rememberSaveable { mutableStateOf<String?>(null) }   // yyyy-MM-dd
    var toDate by rememberSaveable { mutableStateOf<String?>(null) }     // yyyy-MM-dd
    var selectedExpense by remember { mutableStateOf<Expense?>(null) }
    var editingExpense by remember { mutableStateOf<Expense?>(null) }
    val context = LocalContext.current

    LaunchedEffect(userId) {
        userId?.let {
            viewModel.loadCategories(it)   // needed by the edit dialog
            viewModel.loadExpenses(it)     // loads every month
        }
    }

    val expenses = uiState.expenses
    val results = remember(expenses, query, fromDate, toDate) {
        val q = query.trim()
        val matches = expenses.filter { e ->
            val day = e.date.take(10)   // yyyy-MM-dd sorts correctly as text
            val inPeriod = (fromDate == null || day >= fromDate!!) &&
                    (toDate == null || day <= toDate!!)
            val matchesText = q.isEmpty() ||
                    e.description.contains(q, ignoreCase = true) ||
                    e.category.contains(q, ignoreCase = true) ||
                    e.date.contains(q) ||
                    String.format(Locale.US, "%.2f", e.amount).contains(q)
            inPeriod && matchesText
        }
        // Newest expense date first; on the same date, the most recently created one first
        matches.sortedWith(
            compareByDescending<Expense> { it.date.take(10) }
                .thenByDescending { createdAtMillis(it.createdAt) }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .moneeBackground()
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Box(Modifier.fillMaxWidth()) {
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MoneeInk
                    )
                }
                Text(
                    text = "All Expenses",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MoneeInk,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search description, category, date or amount") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MoneeMuted) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", tint = MoneeMuted)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = moneeFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            PeriodFilter(
                from = fromDate,
                to = toDate,
                onFromChange = { picked ->
                    fromDate = picked
                    // keep the period valid: To can't be before From
                    if (toDate != null && picked > toDate!!) toDate = picked
                },
                onToChange = { picked ->
                    toDate = picked
                    if (fromDate != null && picked < fromDate!!) fromDate = picked
                },
                onClear = { fromDate = null; toDate = null }
            )

            Spacer(modifier = Modifier.height(12.dp))

            when {
                uiState.isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MoneeYellow)
                    }
                }

                uiState.error != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = uiState.error ?: "Error loading data",
                            color = MoneeRed,
                            fontSize = 14.sp
                        )
                    }
                }

                expenses.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "No expenses yet.", color = MoneeMuted, fontSize = 14.sp)
                    }
                }

                else -> {
                    Text(
                        text = "${results.size} record${if (results.size == 1) "" else "s"} · " +
                                formatExpenseAmount(results.sumOf { it.amount }),
                        fontSize = 12.sp,
                        color = MoneeMuted
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    if (results.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (query.isNotBlank()) "No expenses match \"${query.trim()}\""
                                else "No expenses in this period",
                                color = MoneeMuted,
                                fontSize = 13.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(results) { exp ->
                                ExpenseItemRow(exp = exp, onItemClick = { selectedExpense = exp })
                            }
                        }
                    }
                }
            }
        }
    }

    selectedExpense?.let { expense ->
        ExpenseDetailDialog(
            expense = expense,
            onDismiss = { selectedExpense = null },
            onEdit = {
                selectedExpense = null
                editingExpense = expense
            },
            onDelete = {
                selectedExpense = null
                viewModel.deleteExpense(expense.expenseId) { success, _, _ ->
                    if (success) {
                        Toast.makeText(context, "Expense deleted", Toast.LENGTH_SHORT).show()
                        userId?.let { viewModel.loadExpenses(it) }   // keep showing every month
                    }
                }
            }
        )
    }

    editingExpense?.let { expense ->
        EditExpenseDialog(
            expense = expense,
            categories = categories,
            onDismiss = { editingExpense = null },
            onSave = { updated ->
                editingExpense = null
                viewModel.updateExpense(updated) { success, _ ->
                    if (success) {
                        Toast.makeText(context, "Expense updated", Toast.LENGTH_SHORT).show()
                        userId?.let { viewModel.loadExpenses(it) }
                    }
                }
            }
        )
    }
}

// created_at arrives as an ISO timestamp; records without one sort last
private fun createdAtMillis(raw: String?): Long =
    raw?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L

// ===== Period filter: two dates, records between them (inclusive) =====
@Composable
private fun PeriodFilter(
    from: String?,
    to: String?,
    onFromChange: (String) -> Unit,
    onToChange: (String) -> Unit,
    onClear: () -> Unit
) {
    var picking by remember { mutableStateOf(0) }   // 0 = none, 1 = From, 2 = To

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PeriodDateButton(
                label = "From",
                value = from,
                onClick = { picking = 1 },
                modifier = Modifier.weight(1f)
            )
            PeriodDateButton(
                label = "To",
                value = to,
                onClick = { picking = 2 },
                modifier = Modifier.weight(1f)
            )
        }
        if (from != null || to != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClear) {
                    Text("Clear period", color = MoneeAmber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (picking != 0) {
        PeriodDatePicker(
            initial = if (picking == 1) from else to,
            onPick = { date ->
                if (picking == 1) onFromChange(date) else onToChange(date)
                picking = 0
            },
            onDismiss = { picking = 0 }
        )
    }
}

@Composable
private fun PeriodDateButton(
    label: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MoneeBorder),
        contentPadding = PaddingValues(horizontal = 12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
    ) {
        Icon(Icons.Default.DateRange, contentDescription = null, tint = MoneeAmber, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value?.let { "$label: $it" } ?: label,
            fontSize = 13.sp,
            color = if (value == null) MoneeMuted else MoneeInk,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodDatePicker(
    initial: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // Expenses can't be in the future, so neither can the period
    val today = LocalDate.now()
    val startDate = initial?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.takeIf { !it.isAfter(today) && it.year >= 2000 } ?: today
    val state = rememberDatePickerState(
        initialSelectedDateMillis = startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        // small fixed year range keeps the calendar stable after using the pen (keyboard) mode
        yearRange = 2000..today.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val day = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                return !day.isAfter(LocalDate.now())
            }

            override fun isSelectableYear(year: Int): Boolean = year <= LocalDate.now().year
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { millis ->
                    onPick(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString())
                } ?: onDismiss()
            }) {
                Text("OK", fontWeight = FontWeight.SemiBold, color = MoneeAmber)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = MoneeMuted) }
        },
        colors = DatePickerDefaults.colors(containerColor = Color.White)
    ) {
        DatePicker(
            state = state,
            showModeToggle = false,   // no pen icon: switching modes made the calendar shake
            colors = DatePickerDefaults.colors(
                // Header / Top bar
                titleContentColor = MoneeInk,
                headlineContentColor = MoneeInk,
                // Calendar grid
                selectedDayContainerColor = MoneeYellow,
                selectedDayContentColor = Color.White,
                todayDateBorderColor = MoneeYellow,
                todayContentColor = MoneeYellow,
                // Month / Year selector
                navigationContentColor = MoneeYellow,
                // Backgrounds
                containerColor = Color.White,
                disabledDayContentColor = Color.Gray
            )
        )
    }
}