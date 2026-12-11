package com.example.miniproject.screen

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.miniproject.data.Income
import com.example.miniproject.data.IncomeCategory
import com.example.miniproject.repository.IncomeRepository
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeSurface
import com.example.miniproject.ui.theme.MoneeAmber
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.ui.theme.moneeFieldColors
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun AllIncomeScreen(
    userId: String,
    initialMonth: String,
    onBack: () -> Unit,
    onAddIncome: () -> Unit
) {
    var incomes by remember { mutableStateOf<List<Income>>(emptyList()) }
    var categories by remember { mutableStateOf<List<IncomeCategory>>(emptyList()) }
    var selectedMonth by remember(initialMonth) { mutableStateOf(initialMonth) }
    var query by rememberSaveable { mutableStateOf("") }
    var fromDate by rememberSaveable { mutableStateOf<String?>(null) }
    var toDate by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedIncome by remember { mutableStateOf<Income?>(null) }
    var editingIncome by remember { mutableStateOf<Income?>(null) }
    val repository = remember { IncomeRepository() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(userId, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            incomes = repository.getIncomeOfflineAware(userId).getOrDefault(emptyList())
            categories = repository.getIncomeCategories().getOrDefault(emptyList())
        }
    }

    val categoryName: (Income) -> String = { income ->
        categories.firstOrNull { it.incomeCategoryId == income.categoryId }?.name ?: "Other"
    }
    val categoryIcon: (Income) -> String = { income ->
        categories.firstOrNull { it.incomeCategoryId == income.categoryId }?.icon ?: "💰"
    }
    val monthIncomes = remember(incomes, query, fromDate, toDate, selectedMonth, categories) {
        val q = query.trim()
        incomes.filter { income ->
            val day = income.incomeDate.take(10)
            val inPeriod = (fromDate == null || day >= fromDate!!) &&
                (toDate == null || day <= toDate!!)
            val inMonth = fromDate != null || toDate != null || day.startsWith(selectedMonth)
            val matchesText = q.isEmpty() ||
                income.description.contains(q, ignoreCase = true) ||
                income.incomeDate.contains(q) ||
                String.format(Locale.US, "%.2f", income.amount).contains(q) ||
                categoryName(income).contains(q, ignoreCase = true)
            inMonth && inPeriod && matchesText
        }.sortedWith(
            compareByDescending<Income> { it.incomeDate }
                .thenByDescending { it.createdAt }
        )
    }
    val displayMonth = runCatching {
        LocalDate.parse("$selectedMonth-01")
            .format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    }.getOrDefault(selectedMonth)
    val grouped = monthIncomes.groupBy { allIncomeDisplayDate(it.incomeDate) }

    Box(Modifier.fillMaxSize().moneeBackground()) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 20.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MoneeInk)
                }
                Text("All Income", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MoneeInk)
                Spacer(Modifier.width(48.dp))
            }

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("‹", fontSize = 24.sp, color = MoneeMuted, modifier = Modifier.clickable {
                    selectedMonth = YearMonth.parse(selectedMonth).minusMonths(1).toString()
                })
                Text(displayMonth, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MoneeInk)
                Text("›", fontSize = 24.sp, color = MoneeMuted, modifier = Modifier.clickable {
                    selectedMonth = YearMonth.parse(selectedMonth).plusMonths(1).toString()
                })
            }

            Spacer(Modifier.height(18.dp))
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
            Spacer(Modifier.height(8.dp))
            IncomePeriodFilter(
                from = fromDate,
                to = toDate,
                onFromChange = { picked ->
                    fromDate = picked
                    if (toDate != null && picked > toDate!!) toDate = picked
                },
                onToChange = { picked ->
                    toDate = picked
                    if (fromDate != null && picked < fromDate!!) fromDate = picked
                },
                onClear = { fromDate = null; toDate = null }
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "${monthIncomes.size} record${if (monthIncomes.size == 1) "" else "s"} · ${formatIncomeAmount(monthIncomes.sumOf { it.amount })}",
                fontSize = 12.sp,
                color = MoneeMuted
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                if (monthIncomes.isEmpty()) {
                    item {
                        Text(
                            if (query.isNotBlank()) "No income matches \"${query.trim()}\"" else "No income records for this period",
                            color = MoneeMuted,
                            modifier = Modifier.padding(vertical = 40.dp)
                        )
                    }
                } else {
                    grouped.forEach { (date, dateIncomes) ->
                        item {
                            Text(date, fontSize = 12.sp, color = MoneeMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                        items(dateIncomes) { income ->
                            AllIncomeRow(income, categoryName(income), categoryIcon(income)) { selectedIncome = income }
                        }
                    }
                }
            }

            Button(
                onClick = onAddIncome,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp).height(56.dp),
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD84D), contentColor = Color(0xFF2D2D2D))
            ) { Text("+ Add Income", fontWeight = FontWeight.SemiBold) }
        }
    }

    selectedIncome?.let { income ->
        IncomeDetailDialog(
            income = income,
            categoryName = categoryName(income),
            onDismiss = { selectedIncome = null },
            onEdit = {
                selectedIncome = null
                editingIncome = income
            },
            onDelete = {
                selectedIncome = null
                scope.launch {
                    repository.deleteIncomeOfflineAware(income)
                        .onSuccess {
                            incomes = incomes.filterNot { it.incomeId == income.incomeId }
                            Toast.makeText(
                                context,
                                if (income.incomeId.startsWith("local-")) "Income deleted offline" else "Income deleted",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        .onFailure {
                            Toast.makeText(context, it.message ?: "Unable to delete income", Toast.LENGTH_LONG).show()
                        }
                }
            }
        )
    }

    editingIncome?.let { income ->
        EditIncomeDialog(
            income = income,
            categories = categories,
            onDismiss = { editingIncome = null },
            onSave = { updated ->
                editingIncome = null
                scope.launch {
                    repository.updateIncomeOfflineAware(updated)
                        .onSuccess { saved ->
                            incomes = incomes.map { if (it.incomeId == saved.incomeId) saved else it }
                            Toast.makeText(
                                context,
                                if (saved.incomeId.startsWith("local-")) "Income updated offline" else "Income updated",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        .onFailure {
                            Toast.makeText(context, it.message ?: "Unable to update income", Toast.LENGTH_LONG).show()
                        }
                }
            }
        )
    }
}

@Composable
private fun IncomePeriodFilter(
    from: String?,
    to: String?,
    onFromChange: (String) -> Unit,
    onToChange: (String) -> Unit,
    onClear: () -> Unit
) {
    var picking by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IncomePeriodDateButton("From", from, { picking = 1 }, Modifier.weight(1f))
            IncomePeriodDateButton("To", to, { picking = 2 }, Modifier.weight(1f))
        }
        if (from != null || to != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClear) {
                    Text("Clear period", color = MoneeAmber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    if (picking != 0) {
        IncomePeriodDatePicker(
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
private fun IncomePeriodDateButton(
    label: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier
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
        Spacer(Modifier.width(8.dp))
        Text(
            value?.let { "$label: $it" } ?: label,
            fontSize = 13.sp,
            color = if (value == null) MoneeMuted else MoneeInk,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IncomePeriodDatePicker(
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
            }) { Text("OK", fontWeight = FontWeight.SemiBold, color = MoneeAmber) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = MoneeMuted) } }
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

@Composable
private fun AllIncomeRow(income: Income, categoryName: String, categoryIcon: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MoneeSurface),
        border = BorderStroke(1.dp, MoneeBorder)
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0xFFFFF1C2)),
                contentAlignment = Alignment.Center
            ) { Text(categoryIcon, fontSize = 18.sp) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(income.description.ifBlank { "Income" }, color = MoneeInk, fontWeight = FontWeight.SemiBold)
                Text(
                    "$categoryName · ${income.incomeDate.take(10)}",
                    color = MoneeMuted,
                    fontSize = 12.sp
                )
            }
            Text("+${formatIncomeAmount(income.amount)}", color = MoneeInk, fontWeight = FontWeight.Bold)
        }
    }
}

private fun allIncomeDisplayDate(dateString: String): String = try {
    val date = LocalDate.parse(dateString)
    val today = LocalDate.now()
    when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEEE, d MMM yyyy"))
    }
} catch (_: Exception) {
    dateString
}
