package com.example.miniproject.screen

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.miniproject.data.Income
import com.example.miniproject.data.IncomeCategory
import com.example.miniproject.data.RecurringIncome
import com.example.miniproject.repository.IncomeRepository
import com.example.miniproject.offline.OfflineStatus
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.ui.theme.MoneeAmber
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeButtonBrush
import com.example.miniproject.ui.theme.MoneeCream
import com.example.miniproject.ui.theme.MoneeGreen
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeRed
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.ui.theme.moneeHero
import com.example.miniproject.ui.theme.MoneeChip
import com.example.miniproject.ui.theme.MoneeGradientButton
import com.example.miniproject.ui.theme.moneeFieldColors
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import com.example.miniproject.ui.theme.MoneeYellowSoft
import com.example.miniproject.ui.theme.MoneeSurface
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

@Composable
fun IncomeScreen(
    userId: String,
    onBack: () -> Unit,
    onAddIncome: () -> Unit,
    onSeeAll: (String) -> Unit = {},
    showAllHistory: Boolean = false
) {
    var selectedMonth by remember { mutableStateOf(YearMonth.now().toString()) }
    var showMonthPicker by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableStateOf("All") }
    var incomes by remember { mutableStateOf<List<Income>>(emptyList()) }
    var categories by remember { mutableStateOf<List<IncomeCategory>>(emptyList()) }
    var recurringIncomes by remember { mutableStateOf<List<RecurringIncome>>(emptyList()) }
    var selectedIncome by remember { mutableStateOf<Income?>(null) }
    var editingIncome by remember { mutableStateOf<Income?>(null) }
    var recurringToStop by remember { mutableStateOf<RecurringIncome?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val incomeRepository = remember { IncomeRepository() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(userId, selectedMonth, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val incomeResult = incomeRepository.getIncomeOfflineAware(userId)
            incomes = incomeResult.getOrDefault(emptyList())
            loadError = incomeResult.exceptionOrNull()?.let {
                if (OfflineSync.isOnlineNow()) "Unable to load income records. Please try again."
                else "No internet. This month is not saved on your phone yet, so it cannot be shown."
            }
            categories = incomeRepository.getIncomeCategories().getOrDefault(emptyList())
            recurringIncomes = incomeRepository.getActiveRecurringIncome(userId).getOrDefault(emptyList())
        }
    }

    val displayMonth = runCatching {
        LocalDate.parse("$selectedMonth-01").format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    }.getOrDefault(selectedMonth)
    val monthIncomes = if (showAllHistory) incomes
    else incomes.filter { it.incomeDate.startsWith(selectedMonth) }
    val monthlyTotal = monthIncomes.sumOf { it.amount }
    val categoryName: (Income) -> String = { income ->
        categories.firstOrNull { it.incomeCategoryId == income.categoryId }?.name
            ?: income.categoryId?.takeIf { it.isNotBlank() }?.take(8)
            ?: "Other"
    }
    val categoryIcon: (Income) -> String = { income ->
        categories.firstOrNull { it.incomeCategoryId == income.categoryId }?.icon ?: "💰"
    }
    val categoryTotals = monthIncomes.groupBy(categoryName)
        .mapValues { (_, values) -> values.sumOf { it.amount } }
        .toList().sortedByDescending { it.second }
    val tabNames = listOf("All") + categoryTotals.map { it.first }
    val filteredIncomes = (if (selectedTab == "All") monthIncomes
    else monthIncomes.filter { categoryName(it) == selectedTab })
        .sortedWith(
            compareByDescending<Income> { it.incomeDate }
                .thenByDescending { it.createdAt }
        )

    Box(modifier = Modifier.fillMaxSize().moneeBackground()) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.systemBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(64.dp))
            OfflineStatus(Modifier.padding(bottom = 8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("‹", fontSize = 24.sp, color = MoneeMuted, modifier = Modifier.clickable {
                    selectedMonth = YearMonth.parse(selectedMonth).minusMonths(1).toString()
                })
                Text(
                    displayMonth,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MoneeInk,
                    modifier = Modifier.clickable { showMonthPicker = true }
                )
                Text("›", fontSize = 24.sp, color = MoneeMuted, modifier = Modifier.clickable {
                    selectedMonth = YearMonth.parse(selectedMonth).plusMonths(1).toString()
                })
            }

            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier.fillMaxWidth().moneeHero(RoundedCornerShape(20.dp))
                    .padding(vertical = 24.dp, horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("TOTAL INCOME THIS MONTH", fontSize = 12.sp, color = MoneeMuted, fontWeight = FontWeight.Medium)
                    Text(formatIncomeAmount(monthlyTotal), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = MoneeInk, modifier = Modifier.padding(top = 8.dp))
                    Text(incomeChangeText(incomes, selectedMonth), fontSize = 12.sp, color = MoneeGreen, modifier = Modifier.padding(top = 8.dp))
                }
            }

            if (loadError != null) {
                Text(
                    text = loadError!!,
                    color = MoneeRed,
                    fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 76.dp, bottom = 250.dp)
                )
            } else {
            Spacer(modifier = Modifier.height(24.dp))
            Text("Summary by category", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MoneeInk)
            Text("Shown transactions · ${formatIncomeAmount(monthlyTotal)}", fontSize = 11.sp, color = MoneeMuted, modifier = Modifier.padding(top = 2.dp))
            Spacer(modifier = Modifier.height(10.dp))
            categoryTotals.take(3).forEach { (name, amount) -> IncomeCategoryBar(name, amount, monthlyTotal) }

            if (recurringIncomes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(18.dp))
                Text("Recurring income", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MoneeInk)
                Spacer(modifier = Modifier.height(8.dp))
                recurringIncomes.forEach { recurring ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MoneeSurface),
                        border = BorderStroke(1.dp, MoneeBorder)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(formatIncomeAmount(recurring.amount), fontWeight = FontWeight.SemiBold, color = MoneeInk)
                                Text(
                                    "${recurring.frequency.replaceFirstChar { it.uppercase() }} · Next ${recurring.nextDate}",
                                    fontSize = 12.sp,
                                    color = MoneeMuted
                                )
                            }
                            TextButton(onClick = { recurringToStop = recurring }) {
                                Text("Stop", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (showAllHistory) "All income history" else "Income history",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MoneeInk
                )
                if (!showAllHistory) {
                    Text(
                        "See all",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneeAmber,
                        modifier = Modifier.clickable { onSeeAll(selectedMonth) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(tabNames) { tab ->
                    Surface(onClick = { selectedTab = tab }, shape = RoundedCornerShape(18.dp), color = if (selectedTab == tab) MoneeYellow else MoneeSurface) {
                        Text(tab, color = MoneeInk, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 100.dp)
            ) {
                if (loadError != null) {
                    Text(loadError!!, color = MoneeRed, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp))
                } else if (filteredIncomes.isEmpty()) {
                    Text("No income records for this month", color = MoneeMuted, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp))
                } else {
                    val grouped = filteredIncomes.groupBy { incomeDisplayDate(it.incomeDate) }
                    grouped.forEach { (date, itemsList) ->
                        Text(text = date, fontSize = 12.sp, color = MoneeMuted, modifier = Modifier.padding(top = 8.dp))
                        itemsList.forEach { income ->
                            IncomeItemRow(income, categoryName(income), categoryIcon(income)) { selectedIncome = income }
                        }
                    }
                }
            }
            }
        }

        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.systemBars.union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    )
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MoneeInk)
                }
                Text("Income", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MoneeInk)
                Spacer(modifier = Modifier.width(48.dp))
            }
        }

        Box(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, MoneeSurface)))
                .navigationBarsPadding().padding(top = 24.dp, bottom = 16.dp)
        ) {
            MoneeGradientButton(
                onClick = onAddIncome,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp),
            ) { Text("+ Add Income", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
    }

    if (showMonthPicker) {
        MonthPickerDialog(
            initialSelection = YearMonth.parse(selectedMonth),
            onDismissRequest = { showMonthPicker = false },
            onMonthSelected = { month ->
                selectedMonth = month.toString()
                showMonthPicker = false
            }
        )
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
                    incomeRepository.deleteIncomeOfflineAware(income)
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
                    incomeRepository.updateIncomeOfflineAware(updated)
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

    recurringToStop?.let { recurring ->
        AlertDialog(
            onDismissRequest = { recurringToStop = null },
            title = { Text("Stop recurring income?") },
            text = { Text("Future ${recurring.frequency} income entries will stop. Existing history will remain.") },
            confirmButton = {
                TextButton(onClick = {
                    recurringToStop = null
                    scope.launch {
                        incomeRepository.stopRecurringIncome(recurring.recurringIncomeId, userId)
                            .onSuccess {
                                recurringIncomes = recurringIncomes.filterNot {
                                    it.recurringIncomeId == recurring.recurringIncomeId
                                }
                                Toast.makeText(context, "Recurring income stopped", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure {
                                Toast.makeText(context, it.message ?: "Unable to stop recurring income", Toast.LENGTH_LONG).show()
                            }
                    }
                }) { Text("Stop", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { recurringToStop = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun IncomeCategoryBar(label: String, amount: Double, total: Double) {
    val percentage = if (total > 0) (amount / total * 100).toInt().coerceIn(5, 100) else 0
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 13.sp, color = MoneeInk)
            Text(formatIncomeAmount(amount), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MoneeInk)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(modifier = Modifier.fillMaxWidth().height(8.dp).background(MoneeSurface, RoundedCornerShape(8.dp))) {
            Box(modifier = Modifier.fillMaxWidth(percentage / 100f).fillMaxHeight().background(MoneeButtonBrush, RoundedCornerShape(8.dp)))
        }
    }
}

@Composable
private fun IncomeItemRow(income: Income, categoryName: String, categoryIcon: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MoneeSurface),
        border = BorderStroke(1.dp, MoneeBorder)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(MoneeYellowSoft),
                contentAlignment = Alignment.Center
            ) { Text(categoryIcon, fontSize = 18.sp) }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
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

private fun incomeDisplayDate(dateString: String): String {
    return try {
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
}

@Composable
internal fun IncomeDetailDialog(
    income: Income,
    categoryName: String,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = MoneeCream,
            title = { Text("Delete income?", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "${income.description.ifEmpty { categoryName }} (${formatIncomeAmount(income.amount)}) " +
                        "will be deleted. This can't be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDelete()
                }) {
                    Text("Delete", color = MoneeRed, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = MoneeMuted)
                }
            }
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            shape = RoundedCornerShape(24.dp),
            color = MoneeSurface
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Income Details",
                        modifier = Modifier.weight(1f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneeInk
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = MoneeInk)
                    }
                }
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MoneeYellowSoft)
                        .padding(vertical = 22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            formatIncomeAmount(income.amount),
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoneeAmber
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(categoryName, color = MoneeMuted)
                    }
                }
                Spacer(Modifier.height(18.dp))
                DetailRow("Description", income.description.ifBlank { "–" })
                DetailRow("Date", income.incomeDate)
                Spacer(Modifier.height(22.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onEdit,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MoneeYellow,
                            contentColor = MoneeInk
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("✎  Edit", fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFFE3E0),
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("▣  Delete", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = MoneeMuted, fontSize = 13.sp)
        Text(value, color = MoneeInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditIncomeDialog(
    income: Income,
    categories: List<IncomeCategory>,
    onDismiss: () -> Unit,
    onSave: (Income) -> Unit
) {
    var amount by remember { mutableStateOf(income.amount.toString()) }
    var description by remember { mutableStateOf(income.description) }
    var date by remember { mutableStateOf(income.incomeDate) }
    var selectedCategoryId by remember { mutableStateOf(income.categoryId) }
    var showDatePicker by remember { mutableStateOf(false) }
    val valid = amount.toDoubleOrNull()?.let { it > 0 } == true &&
        date.isNotBlank() && selectedCategoryId != null

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            shape = RoundedCornerShape(24.dp),
            color = MoneeSurface
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Edit Income",
                        modifier = Modifier.weight(1f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneeInk
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = MoneeInk)
                    }
                }
                EditIncomeField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = "Amount",
                    leading = "RM",
                    keyboardType = KeyboardType.Decimal
                )
                Spacer(Modifier.height(12.dp))
                Text("Category", color = MoneeMuted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(categories) { category ->
                        MoneeChip(
                            selected = selectedCategoryId == category.incomeCategoryId,
                            onClick = { selectedCategoryId = category.incomeCategoryId }
                        ) { Text("${category.icon ?: "•"} ${category.name}") }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = date,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Date") },
                        singleLine = true,
                        trailingIcon = {
                            Icon(
                                Icons.Default.DateRange,
                                contentDescription = "Select date",
                                tint = MoneeAmber
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = moneeFieldColors(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clickable { showDatePicker = true }
                    )
                }
                Spacer(Modifier.height(12.dp))
                EditIncomeField(
                    value = description,
                    onValueChange = { description = it },
                    label = "Description (Optional)",
                    placeholder = "What was this for?",
                    keyboardType = KeyboardType.Text
                )
                Spacer(Modifier.height(22.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE8DDAA),
                            contentColor = MoneeInk
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Cancel") }
                    Button(
                        onClick = {
                            onSave(
                                income.copy(
                                    amount = amount.toDouble(),
                                    categoryId = selectedCategoryId,
                                    incomeDate = date,
                                    description = description.trim()
                                )
                            )
                        },
                        enabled = valid,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MoneeYellow,
                            contentColor = MoneeInk
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Save", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }

    if (showDatePicker) {
        val startDate = runCatching { LocalDate.parse(date) }.getOrNull() ?: LocalDate.now()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = startDate.atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        date = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                            .toString()
                    }
                    showDatePicker = false
                }) {
                    Text("OK", fontWeight = FontWeight.SemiBold, color = MoneeAmber)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel", color = MoneeMuted)
                }
            }
        ) {
            DatePicker(
                state = pickerState,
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
}

@Composable
private fun EditIncomeField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    leading: String? = null,
    placeholder: String? = null,
    keyboardType: KeyboardType
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        leadingIcon = leading?.let { { Text(it) } },
        placeholder = placeholder?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        colors = moneeFieldColors(),
        shape = RoundedCornerShape(12.dp)
    )
}

private fun incomeChangeText(incomes: List<Income>, month: String): String {
    val current = incomes.filter { it.incomeDate.startsWith(month) }.sumOf { it.amount }
    val previousMonth = runCatching { YearMonth.parse(month).minusMonths(1).toString() }.getOrDefault(month)
    val previous = incomes.filter { it.incomeDate.startsWith(previousMonth) }.sumOf { it.amount }
    if (previous <= 0.0) return "No income last month"
    val change = (current - previous) / previous * 100
    return if (change >= 0) "↑ ${String.format(Locale.US, "%.1f", change)}% more than last month"
    else "↓ ${String.format(Locale.US, "%.1f", abs(change))}% less than last month"
}

internal fun formatIncomeAmount(amount: Double): String {
    val format = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return "RM ${format.format(amount)}"
}
