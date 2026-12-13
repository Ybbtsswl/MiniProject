package com.example.miniproject.screen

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
import androidx.compose.ui.window.Dialog
import com.example.miniproject.data.Expense
import com.example.miniproject.data.Income
import com.example.miniproject.repository.ExpenseRepository
import com.example.miniproject.repository.IncomeRepository
import com.example.miniproject.ui.theme.MoneeAmber
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeRed
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.ui.theme.moneeFieldColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

// View-only list of every expense and income record
@Composable
fun AllTransactionsScreen(
    userId: String?,
    onBack: () -> Unit,
    onAddTransaction: () -> Unit
) {
    val expenseRepository = remember { ExpenseRepository() }
    val incomeRepository = remember { IncomeRepository() }

    var expenses by remember { mutableStateOf<List<Expense>>(emptyList()) }
    var incomes by remember { mutableStateOf<List<Income>>(emptyList()) }
    var incomeCategoryNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedTransaction by remember { mutableStateOf<TransactionRow?>(null) }

    var query by rememberSaveable { mutableStateOf("") }
    var fromDate by rememberSaveable { mutableStateOf<String?>(null) }   // yyyy-MM-dd
    var toDate by rememberSaveable { mutableStateOf<String?>(null) }     // yyyy-MM-dd

    LaunchedEffect(userId) {
        if (userId == null) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        error = null
        val e = expenseRepository.getExpenses(userId)
        val i = incomeRepository.getIncomeOfflineAware(userId)
        // Use the same category source as IncomeScreen so existing income records
        // resolve their saved income_category_id to the correct category name.
        val incomeCategories = incomeRepository.getIncomeCategories()
        e.onSuccess { expenses = it }
        i.onSuccess { incomes = it }
        incomeCategories.onSuccess { categories ->
            incomeCategoryNames = categories.associate { it.incomeCategoryId to it.name }
        }
        error = e.exceptionOrNull()?.message ?: i.exceptionOrNull()?.message
        isLoading = false
    }

    val all = remember(expenses, incomes, incomeCategoryNames) {
        buildTransactions(expenses, incomes, incomeCategoryNames)
    }

    val results = remember(all, query, fromDate, toDate) {
        val q = query.trim()
        all.filter { t ->
            val day = t.date.take(10)   // yyyy-MM-dd sorts correctly as text
            val inPeriod = (fromDate == null || day >= fromDate!!) &&
                    (toDate == null || day <= toDate!!)
            val matchesText = q.isEmpty() ||
                    t.title.contains(q, ignoreCase = true) ||
                    t.subtitle.contains(q, ignoreCase = true) ||
                    t.date.contains(q) ||
                    String.format(Locale.US, "%.2f", t.amount).contains(q)
            inPeriod && matchesText
        }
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
                    text = "All Transactions",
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

            TxPeriodFilter(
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
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MoneeYellow)
                    }
                }

                error != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = error ?: "Error loading data",
                            color = MoneeRed,
                            fontSize = 14.sp
                        )
                    }
                }

                all.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "No transactions yet.", color = MoneeMuted, fontSize = 14.sp)
                    }
                }

                else -> {
                    val incomeTotal = results.filter { it.isIncome }.sumOf { it.amount }
                    val expenseTotal = results.filter { !it.isIncome }.sumOf { it.amount }
                    Text(
                        text = "Income +RM %.2f · Expenses -RM %.2f".format(Locale.US, incomeTotal, expenseTotal),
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
                                text = if (query.isNotBlank()) "No transactions match \"${query.trim()}\""
                                else "No transactions in this period",
                                color = MoneeMuted,
                                fontSize = 13.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(results) { t ->
                                TransactionItem(t, onClick = { selectedTransaction = t })
                                HorizontalDivider(color = MoneeBorder.copy(alpha = 0.6f))
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onAddTransaction,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            containerColor = MoneeYellow,
            contentColor = MoneeInk
        ) {
            Text("+", fontSize = 28.sp, fontWeight = FontWeight.Light)
        }
    }

    selectedTransaction?.let { transaction ->
        Dialog(onDismissRequest = { selectedTransaction = null }) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.84f),
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFFFFFBF5),
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Transaction Details", fontWeight = FontWeight.Bold, color = MoneeInk)
                        IconButton(onClick = { selectedTransaction = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = MoneeInk)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .height(84.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = MoneeYellow.copy(alpha = 0.38f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    "${if (transaction.isIncome) "+RM" else "-RM"} ${String.format(Locale.US, "%.2f", transaction.amount)}",
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (transaction.isIncome) Color(0xFF2E9E5B) else MoneeRed,
                                )
                                Text(
                                    transaction.category.ifBlank { transaction.subtitle },
                                    color = MoneeMuted,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    DetailRow("Type", if (transaction.isIncome) "Income" else "Expense")
                    DetailRow("Category", transaction.category.ifBlank { transaction.subtitle })
                    DetailRow("Date", formatDetailDate(transaction.date))
                    DetailRow("Description", transaction.title)
                    Spacer(Modifier.height(16.dp))
                    TextButton(
                        onClick = { selectedTransaction = null },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text("Close", color = MoneeAmber, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = MoneeMuted, fontSize = 12.sp)
        Text(value.ifBlank { "—" }, color = MoneeInk, fontSize = 12.sp)
    }
}

private fun formatDetailDate(raw: String): String =
    runCatching {
        LocalDate.parse(raw.take(10)).format(
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        )
    }.getOrDefault(raw.take(10))

// ===== Period filter: two dates, records between them (inclusive) =====
@Composable
private fun TxPeriodFilter(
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
            TxDateButton(
                label = "From",
                value = from,
                onClick = { picking = 1 },
                modifier = Modifier.weight(1f)
            )
            TxDateButton(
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
        TxDatePicker(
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
private fun TxDateButton(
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
private fun TxDatePicker(
    initial: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val startDate = initial?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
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
        }
    ) {
        DatePicker(
            state = state,
            colors = DatePickerDefaults.colors(
                selectedDayContainerColor = MoneeYellow,
                selectedDayContentColor = MoneeInk,
                todayDateBorderColor = MoneeYellow,
                titleContentColor = MoneeInk,
                headlineContentColor = MoneeInk
            )
        )
    }
}
