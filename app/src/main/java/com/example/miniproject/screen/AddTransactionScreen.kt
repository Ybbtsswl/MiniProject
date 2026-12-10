package com.example.miniproject.screen

import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.miniproject.data.Expense
import com.example.miniproject.data.Income
import com.example.miniproject.data.IncomeCategory
import com.example.miniproject.notification.BudgetNotificationScheduler
import com.example.miniproject.repository.IncomeRepository
import com.example.miniproject.receipt.ReceiptData
import com.example.miniproject.receipt.ReceiptScanButton
import com.example.miniproject.ui.theme.MiniProjectTheme
import com.example.miniproject.ui.theme.MoneeAmber
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeButtonBrush
import com.example.miniproject.ui.theme.MoneeChip
import com.example.miniproject.ui.theme.MoneeGradientButton
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.MoneeYellowSoft
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.ui.theme.moneeFieldColors
import com.example.miniproject.ui.theme.moneeHero
import com.example.miniproject.viewmodel.ExpenseViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.UUID
import androidx.compose.material.icons.filled.Close
import com.example.miniproject.ui.theme.MoneeTextDark

// One scanned receipt waiting to become an expense (everything stays editable)
private data class ReceiptDraft(
    val id: String = UUID.randomUUID().toString(),
    val description: String = "",
    val amount: String = "",
    val date: String = LocalDate.now().toString(),   // yyyy-MM-dd
    val categoryId: String? = null,
    val manual: Boolean = false                      // added with "Add another expense"
)

private data class IncomeDraft(
    val id: String = UUID.randomUUID().toString(),
    val description: String = "",
    val amount: String = "",
    val date: String = LocalDate.now().toString(),
    val categoryId: String? = null,
    val repeatIncome: Boolean = false,
    val recurringFrequency: String = "Monthly"
)

// addExpense reports back through a callback; this lets us save several one after another
private suspend fun ExpenseViewModel.addExpenseAndWait(expense: Expense): Pair<Boolean, String> =
    suspendCancellableCoroutine { cont ->
        addExpense(expense) { success, message ->
            if (cont.isActive) cont.resume(success to message)
        }
    }

// A date that is after today (the device's date) is in the future
private fun isFutureDate(date: LocalDate?): Boolean = date != null && date.isAfter(LocalDate.now())

private fun draftFromReceipt(r: ReceiptData): ReceiptDraft {
    val total = r.total
        ?: r.items.takeIf { it.isNotEmpty() }?.let { found ->
            (r.subtotal ?: found.sumOf { it.lineTotal }) +
                    (r.sstAmount ?: 0.0) + (r.serviceChargeAmount ?: 0.0)
        }
    // A scanned date in the future (misread digits) is ignored: the draft starts on today
    val validDate = r.date?.takeIf { iso ->
        val parsed = runCatching { LocalDate.parse(iso) }.getOrNull()
        parsed != null && !isFutureDate(parsed)
    }
    return ReceiptDraft(
        description = r.merchant ?: "",
        amount = total?.let { String.format(Locale.US, "%.2f", it) } ?: "",
        date = validDate ?: LocalDate.now().toString()
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTransactionScreen(
    userId: String? = null,
    onBack: () -> Unit = {},
    onSaveSuccess: () -> Unit = {},
    initialIsExpense: Boolean = true,
    viewModel: ExpenseViewModel = viewModel()
) {
    var isExpense by remember { mutableStateOf(initialIsExpense) }
    var amount by remember { mutableStateOf("") }
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }
    var selectedIncomeCategoryId by remember { mutableStateOf<String?>(null) }
    var incomeCategories by remember { mutableStateOf<List<IncomeCategory>>(emptyList()) }
    var isLoadingIncomeCategories by remember { mutableStateOf(true) }
    var incomeCategoryError by remember { mutableStateOf<String?>(null) }
    var description by remember { mutableStateOf("") }
    var mainDescriptionError by remember { mutableStateOf(false) }
    var displayDate by remember {
        mutableStateOf(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")))
    }
    var error by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    var repeatIncome by remember { mutableStateOf(false) }
    var recurringFrequency by remember { mutableStateOf("Monthly") }
    var scanNotes by remember { mutableStateOf<List<String>>(emptyList()) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var drafts by remember { mutableStateOf<List<ReceiptDraft>>(emptyList()) }
    var incomeDrafts by remember { mutableStateOf<List<IncomeDraft>>(emptyList()) }
    var isSavingAll by remember { mutableStateOf(false) }
    var showAddCategory by remember { mutableStateOf(false) }
    var isSavingCategory by remember { mutableStateOf(false) }
    var categorySaveError by remember { mutableStateOf<String?>(null) }
    var showAddIncomeCategory by remember { mutableStateOf(false) }
    var incomeCategoryTargetDraftId by remember { mutableStateOf<String?>(null) }
    var isSavingIncomeCategory by remember { mutableStateOf(false) }
    var incomeCategorySaveError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val incomeRepository = remember { IncomeRepository() }
    val saveScope = rememberCoroutineScope()

    // The date shown in the form as a LocalDate (null if it can't be read)
    fun formDate(): LocalDate? = runCatching {
        LocalDate.parse(displayDate, DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy"))
    }.getOrNull()

    // Load categories from ViewModel
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val isLoadingCategories by viewModel.isLoadingCategories.collectAsStateWithLifecycle()

    // ✅ Load categories when screen opens
    LaunchedEffect(userId) {
        viewModel.loadCategories(userId)
    }

    LaunchedEffect(Unit) {
        incomeRepository.getIncomeCategories()
            .onSuccess { incomeCategories = it }
            .onFailure { incomeCategoryError = it.message ?: "Failed to load income categories" }
        isLoadingIncomeCategories = false
    }

    // Pre-fill the form from a scanned receipt. Nothing is saved: the user reviews and edits first.
    fun applyReceipt(r: ReceiptData) {
        scanError = null

        // The receipt's own total is what was actually paid; rebuild it only if it could not be read
        val total = r.total
            ?: r.items.takeIf { it.isNotEmpty() }?.let { found ->
                (r.subtotal ?: found.sumOf { it.lineTotal }) +
                        (r.sstAmount ?: 0.0) + (r.serviceChargeAmount ?: 0.0)
            }
        total?.let { amount = String.format(Locale.US, "%.2f", it) }

        r.merchant?.let { if (description.isBlank()) description = it }

        r.date?.let { iso ->
            try {
                val scanned = LocalDate.parse(iso)
                // a scanned date in the future is a misread: keep the current date instead
                if (!isFutureDate(scanned)) {
                    displayDate = scanned.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy"))
                }
            } catch (e: Exception) {
                // keep the current date if the scanned one cannot be used
            }
        }

        scanNotes = r.warnings + "Check the amount and date, then pick a category before saving."
        Toast.makeText(context, "Receipt scanned. Please review the details", Toast.LENGTH_SHORT).show()
    }

    // One receipt into an empty form keeps the old behaviour (fills the form).
    // Several receipts, or a receipt when the form is already in use, become a list of
    // expenses that are all saved together.
    fun applyReceipts(list: List<ReceiptData>) {
        val formEmpty = amount.isBlank() && description.isBlank()
        if (list.size == 1 && formEmpty && drafts.isEmpty()) {
            applyReceipt(list.first())
        } else {
            scanError = null
            drafts = drafts + list.map { draftFromReceipt(it) }
            scanNotes = listOf("Pick a category for each receipt below and check the amounts, then save.")
            Toast.makeText(context, "${list.size} receipt(s) added", Toast.LENGTH_SHORT).show()
        }
    }

    val scheme = MaterialTheme.colorScheme
    val fieldShape = RoundedCornerShape(12.dp)

    Surface(
        modifier = Modifier.fillMaxSize().moneeBackground(),
        color = Color.Transparent
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Box(Modifier.fillMaxWidth()) {
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(
                    text = "Add Transaction",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MoneeInk,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Income / Expense toggle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50.dp))
                    .background(scheme.surface)
                    .border(1.dp, MoneeBorder, RoundedCornerShape(50.dp))
                    .padding(4.dp)
            ) {
                Row {
                    listOf("Income", "Expense").forEach { label ->
                        val selected = if (label == "Expense") isExpense else !isExpense
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(50.dp))
                                .then(
                                    if (selected) Modifier.background(MoneeButtonBrush)
                                    else Modifier.background(Color.Transparent)
                                )
                                .clickable {
                                    isExpense = label == "Expense"
                                    selectedCategoryId = null
                                    selectedIncomeCategoryId = null
                                    // an income may be dated ahead, an expense may not
                                    if (isExpense && isFutureDate(formDate())) {
                                        displayDate = LocalDate.now()
                                            .format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy"))
                                        Toast.makeText(
                                            context,
                                            "An expense can't be in the future. Date set to today",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) MoneeInk else MoneeMuted
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Amount card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .moneeHero(RoundedCornerShape(20.dp))
                    .padding(vertical = 28.dp, horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isExpense) "ENTER EXPENSE AMOUNT" else "ENTER INCOME AMOUNT",
                        fontSize = 12.sp,
                        color = MoneeMuted,
                        fontWeight = FontWeight.Medium
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "RM ",
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = MoneeInk
                        )
                        TextField(
                            value = amount,
                            onValueChange = {
                                if (it.matches(Regex("^\\d*\\.?\\d{0,2}$"))) amount = it
                            },
                            placeholder = { Text("0.00", fontSize = 28.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = androidx.compose.ui.text.TextStyle(
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                cursorColor = MoneeAmber,
                                focusedTextColor = MoneeInk,
                                unfocusedTextColor = MoneeInk,
                                focusedPlaceholderColor = MoneeMuted.copy(alpha = 0.5f),
                                unfocusedPlaceholderColor = MoneeMuted.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.widthIn(min = 120.dp)
                        )
                    }
                    Text(
                        text = "Malaysian Ringgit (MYR)",
                        fontSize = 11.sp,
                        color = MoneeMuted,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Category",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MoneeInk,
                )
                val selectedLabel = if (isExpense)
                    categories.find { it.categoryId == selectedCategoryId }?.name
                else incomeCategories.find {
                    it.incomeCategoryId == selectedIncomeCategoryId
                }?.name

                if (selectedLabel != null) {
                    Text(
                        text = "Selected: $selectedLabel",
                        fontSize = 12.sp,
                        color = MoneeAmber,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (isExpense) {
                CategorySelector(
                    categories = categories,
                    selectedCategoryId = selectedCategoryId,
                    isLoading = isLoadingCategories,
                    onSelect = { selectedCategoryId = it.categoryId },
                    onAddCategory = {
                        categorySaveError = null
                        showAddCategory = true
                    },
                )
            } else {
                when {
                    isLoadingIncomeCategories -> {
                        Text("Loading income categories...", fontSize = 13.sp, color = MoneeMuted)
                    }
                    incomeCategories.isEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                incomeCategoryError ?: "No income categories found",
                                fontSize = 13.sp,
                                color = MoneeMuted
                            )
                            AddIncomeCategoryChip(onClick = {
                                incomeCategoryTargetDraftId = null
                                incomeCategorySaveError = null
                                showAddIncomeCategory = true
                            })
                        }
                    }
                    else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(incomeCategories) { category ->
                            IncomeCategoryChip(
                                label = category.name,
                                icon = category.icon,
                                selected = selectedIncomeCategoryId == category.incomeCategoryId,
                                onClick = {
                                    selectedIncomeCategoryId = category.incomeCategoryId
                                }
                            )
                        }
                        item {
                            AddIncomeCategoryChip(onClick = {
                                incomeCategoryTargetDraftId = null
                                incomeCategorySaveError = null
                                showAddIncomeCategory = true
                            })
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = description,
                onValueChange = {
                    if (it.length <= 30) {
                        description = it
                        // Keep the limit error visible after the rejected 31st character.
                        // Clear it when the user deletes characters below the limit.
                        if (it.length < 30) mainDescriptionError = false
                    } else {
                        mainDescriptionError = true
                    }
                },
                label = { Text("Description") },
                placeholder = { Text("What was this for?", color = MoneeMuted.copy(alpha = 0.5f)) },
                singleLine = true,
                isError = mainDescriptionError,
                supportingText = {
                    if (mainDescriptionError) {
                        Text("Description cannot exceed 30 characters", color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("${description.length}/30")
                    }
                },
                shape = fieldShape,
                colors = moneeFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))

            Box {
                OutlinedTextField(
                    value = displayDate,
                    onValueChange = {},
                    readOnly = true,
                    leadingIcon = {
                        Icon(Icons.Default.DateRange, contentDescription = null, tint = MoneeAmber)
                    },
                    isError = isExpense && isFutureDate(formDate()),
                    supportingText = if (isExpense && isFutureDate(formDate())) {
                        { Text("An expense can't be in the future") }
                    } else null,
                    shape = fieldShape,
                    colors = moneeFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable { showDatePicker = true }
                )
            }

            if (!isExpense) {
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { repeatIncome = !repeatIncome }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Repeat this income",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Automatically add this income based on your chosen frequency",
                            style = MaterialTheme.typography.bodySmall,
                            color = MoneeMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = repeatIncome,
                        onCheckedChange = { repeatIncome = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MoneeYellow,
                            checkedBorderColor = MoneeYellow,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = MoneeBorder,
                            uncheckedBorderColor = MoneeBorder
                        )
                    )
                }
                if (repeatIncome) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Frequency", fontSize = 12.sp, color = MoneeMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Monthly", "Weekly").forEach { frequency ->
                            MoneeChip(
                                selected = recurringFrequency == frequency,
                                onClick = { recurringFrequency = frequency }
                            ) { Text(frequency, fontSize = 12.sp) }
                        }
                    }
                }
            }

            if (isExpense) {
                Spacer(modifier = Modifier.height(24.dp))

                // Real receipt scanning: fills in amount, description and date for review
                ReceiptScanButton(
                    onResult = { applyReceipts(listOf(it)) },
                    onResults = { applyReceipts(it) },
                    allowMultiple = true,
                    onError = { scanError = it }
                )

                scanError?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = scheme.error, style = MaterialTheme.typography.bodySmall)
                }

                if (scanNotes.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MoneeYellowSoft),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Please review", fontWeight = FontWeight.SemiBold, color = MoneeInk)
                            scanNotes.forEach {
                                Text("• $it", style = MaterialTheme.typography.bodySmall, color = MoneeInk)
                            }
                            TextButton(onClick = { scanNotes = emptyList() }) {
                                Text("Dismiss", color = MoneeAmber)
                            }
                        }
                    }
                }
            }

            if (isExpense && drafts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "More expenses (${drafts.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = { drafts = emptyList() }, enabled = !isSavingAll) {
                        Text("Clear all", color = MoneeAmber)
                    }
                }
                drafts.forEach { draft ->
                    key(draft.id) {
                        ReceiptDraftCard(
                            draft = draft,
                            categories = categories,
                            enabled = !isSavingAll,
                            onChange = { updated ->
                                drafts = drafts.map { if (it.id == updated.id) updated else it }
                            },
                            onRemove = { drafts = drafts.filterNot { it.id == draft.id } }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }

            if (isExpense) {
                Spacer(modifier = Modifier.height(if (drafts.isEmpty()) 16.dp else 0.dp))
                OutlinedButton(
                    onClick = {
                        drafts = drafts + ReceiptDraft(manual = true)
                        error = null
                    },
                    enabled = !isSavingAll,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(50.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                ) {
                    Text("+ Add another expense", fontWeight = FontWeight.SemiBold)
                }
            }

            if (!isExpense) {
                if (incomeDrafts.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "More income (${incomeDrafts.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        TextButton(onClick = { incomeDrafts = emptyList() }, enabled = !isSavingAll) {
                            Text("Clear all", color = MoneeAmber)
                        }
                    }
                    incomeDrafts.forEach { draft ->
                        key(draft.id) {
                            IncomeDraftCard(
                                draft = draft,
                                categories = incomeCategories,
                                enabled = !isSavingAll,
                                onChange = { updated ->
                                    incomeDrafts = incomeDrafts.map {
                                        if (it.id == updated.id) updated else it
                                    }
                                },
                                onRemove = {
                                    incomeDrafts = incomeDrafts.filterNot { it.id == draft.id }
                                },
                                onAddCategory = {
                                    incomeCategoryTargetDraftId = draft.id
                                    incomeCategorySaveError = null
                                    showAddIncomeCategory = true
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }

                Spacer(modifier = Modifier.height(if (incomeDrafts.isEmpty()) 16.dp else 0.dp))
                OutlinedButton(
                    onClick = {
                        incomeDrafts = incomeDrafts + IncomeDraft()
                        error = null
                    },
                    enabled = !isSavingAll,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(50.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                ) {
                    Text("+ Add another income", fontWeight = FontWeight.SemiBold)
                }
            }

            error?.let {
                Text(
                    text = it,
                    color = scheme.error,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            MoneeGradientButton(
                onClick = {
                    val value = amount.toDoubleOrNull()
                    // Expense mode with scanned receipts: save the form (if it is filled in) and every receipt
                    if (isExpense && drafts.isNotEmpty()) {
                        val includeForm = amount.isNotBlank()
                        val problem = when {
                            userId == null -> "User not logged in"
                            includeForm && (value == null || value <= 0.0) -> "Enter a valid amount"
                            includeForm && selectedCategoryId == null -> "Pick a category"
                            includeForm && isFutureDate(formDate()) -> "An expense can't be dated in the future"
                            else -> drafts.firstNotNullOfOrNull { d ->
                                val label = d.description.ifBlank { if (d.manual) "an expense" else "a receipt" }
                                val parsedDate = runCatching { LocalDate.parse(d.date) }.getOrNull()
                                when {
                                    d.amount.toDoubleOrNull()?.let { it > 0.0 } != true ->
                                        "Enter a valid amount for $label"
                                    parsedDate == null ->
                                        "Use the date format yyyy-MM-dd for $label"
                                    isFutureDate(parsedDate) ->
                                        "The date for $label can't be in the future"
                                    d.categoryId == null -> "Pick a category for $label"
                                    else -> null
                                }
                            }
                        }
                        if (problem != null) {
                            error = problem
                        } else if (userId != null && !isSavingAll) {
                            error = null
                            isSavingAll = true
                            saveScope.launch {
                                var saved = 0
                                var firstError: String? = null
                                var formSaved = !includeForm

                                if (includeForm && value != null) {
                                    val cat = categories.find { it.categoryId == selectedCategoryId }
                                    val (ok, msg) = viewModel.addExpenseAndWait(
                                        Expense(
                                            userId = userId,
                                            amount = value,
                                            categoryId = selectedCategoryId ?: "",
                                            category = cat?.name ?: "",
                                            description = description.trim(),
                                            date = runCatching {
                                                LocalDate.parse(
                                                    displayDate,
                                                    DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")
                                                ).toString()
                                            }.getOrDefault(displayDate)
                                        )
                                    )
                                    if (ok) { saved++; formSaved = true } else firstError = msg
                                }

                                val failed = mutableListOf<ReceiptDraft>()
                                drafts.forEach { d ->
                                    val cat = categories.find { it.categoryId == d.categoryId }
                                    val (ok, msg) = viewModel.addExpenseAndWait(
                                        Expense(
                                            userId = userId,
                                            amount = d.amount.toDouble(),
                                            categoryId = d.categoryId ?: "",
                                            category = cat?.name ?: "",
                                            description = d.description.trim(),
                                            date = d.date
                                        )
                                    )
                                    if (ok) saved++ else { failed += d; if (firstError == null) firstError = msg }
                                }

                                drafts = failed          // keep only the ones that did not save
                                if (formSaved && includeForm) { amount = ""; description = "" }
                                isSavingAll = false

                                if (failed.isEmpty() && formSaved) {
                                    Toast.makeText(
                                        context,
                                        if (saved == 1) "Expense saved" else "$saved expenses saved",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    onSaveSuccess()
                                } else {
                                    error = "$saved saved, ${failed.size + if (formSaved) 0 else 1} failed" +
                                            (firstError?.let { ": $it" } ?: "") +
                                            ". Fix them and save again."
                                }
                            }
                        }
                        return@MoneeGradientButton
                    }

                    if (!isExpense && incomeDrafts.isNotEmpty()) {
                        val includeForm = amount.isNotBlank()
                        val problem = when {
                            userId == null -> "User not logged in"
                            includeForm && (value == null || value <= 0.0) -> "Enter a valid amount"
                            includeForm && selectedIncomeCategoryId == null -> "Pick a category"
                            else -> incomeDrafts.firstNotNullOfOrNull { draft ->
                                val label = draft.description.ifBlank { "an income" }
                                val parsedDate = runCatching { LocalDate.parse(draft.date) }.getOrNull()
                                when {
                                    draft.amount.toDoubleOrNull()?.let { it > 0.0 } != true ->
                                        "Enter a valid amount for $label"
                                    parsedDate == null ->
                                        "Use the date format yyyy-MM-dd for $label"
                                    draft.categoryId == null ->
                                        "Pick a category for $label"
                                    else -> null
                                }
                            }
                        }
                        if (problem != null) {
                            error = problem
                        } else if (userId != null && !isSavingAll) {
                            error = null
                            isSavingAll = true
                            saveScope.launch {
                                var saved = 0
                                var mainSaved = !includeForm
                                var firstError: String? = null

                                if (includeForm && value != null && selectedIncomeCategoryId != null) {
                                    val mainIncome = Income(
                                        userId = userId,
                                        amount = value,
                                        categoryId = selectedIncomeCategoryId,
                                        incomeDate = runCatching {
                                            LocalDate.parse(
                                                displayDate,
                                                DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")
                                            ).toString()
                                        }.getOrDefault(displayDate),
                                        description = description.trim().ifEmpty { "" }
                                    )
                                    val result = if (repeatIncome) {
                                        incomeRepository.addRecurringIncome(
                                            userId = userId,
                                            categoryId = selectedIncomeCategoryId,
                                            amount = value,
                                            startDate = mainIncome.incomeDate,
                                            frequency = recurringFrequency
                                        ).fold(
                                            onSuccess = { recurring ->
                                                incomeRepository.addIncome(
                                                    mainIncome.copy(recurringIncomeId = recurring.recurringIncomeId)
                                                )
                                            },
                                            onFailure = { Result.failure(it) }
                                        )
                                    } else {
                                        incomeRepository.addIncome(mainIncome)
                                    }
                                    result.onSuccess { saved++; mainSaved = true }
                                        .onFailure { firstError = it.message }
                                }

                                val failed = mutableListOf<IncomeDraft>()
                                incomeDrafts.forEach { draft ->
                                    val draftIncome = Income(
                                        userId = userId,
                                        amount = draft.amount.toDouble(),
                                        categoryId = draft.categoryId,
                                        incomeDate = draft.date,
                                        description = draft.description.trim()
                                    )
                                    val result = if (draft.repeatIncome) {
                                        incomeRepository.addRecurringIncome(
                                            userId = userId,
                                            categoryId = draft.categoryId,
                                            amount = draft.amount.toDouble(),
                                            startDate = draft.date,
                                            frequency = draft.recurringFrequency
                                        ).fold(
                                            onSuccess = { recurring ->
                                                incomeRepository.addIncome(
                                                    draftIncome.copy(recurringIncomeId = recurring.recurringIncomeId)
                                                )
                                            },
                                            onFailure = { Result.failure(it) }
                                        )
                                    } else {
                                        incomeRepository.addIncome(draftIncome)
                                    }
                                    result.onSuccess { saved++ }
                                        .onFailure {
                                            failed += draft
                                            if (firstError == null) firstError = it.message
                                        }
                                }

                                incomeDrafts = failed
                                if (mainSaved && includeForm) {
                                    amount = ""
                                    description = ""
                                }
                                isSavingAll = false

                                if (failed.isEmpty() && mainSaved) {
                                    Toast.makeText(
                                        context,
                                        if (saved == 1) "Income saved" else "$saved incomes saved",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    onSaveSuccess()
                                } else {
                                    error = "$saved saved, ${failed.size + if (mainSaved) 0 else 1} failed" +
                                            (firstError?.let { ": $it" } ?: "") +
                                            ". Fix them and save again."
                                }
                            }
                        }
                        return@MoneeGradientButton
                    }

                    when {
                        value == null || value <= 0.0 -> error = "Enter a valid amount"
                        isExpense && selectedCategoryId == null -> error = "Pick a category"
                        isExpense && isFutureDate(formDate()) -> error = "An expense can't be dated in the future"
                        !isExpense && selectedIncomeCategoryId == null -> error = "Pick a category"
                        userId == null -> error = "User not logged in"
                        else -> {
                            error = null
                            val formattedDate = try {
                                val localDate = LocalDate.parse(
                                    displayDate,
                                    DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")
                                )
                                localDate.toString()
                            } catch (e: Exception) {
                                displayDate
                            }

                            if (isExpense) {
                                val selectedCat = categories.find { it.categoryId == selectedCategoryId }

                                val newExpense = Expense(
                                    userId = userId,
                                    amount = value,
                                    categoryId = selectedCategoryId ?: "",
                                    category = selectedCat?.name ?: "",
                                    description = description.trim().ifEmpty { "" },
                                    date = formattedDate
                                )
                                viewModel.addExpense(newExpense) { success, message ->
                                    if (success) {
                                        BudgetNotificationScheduler.checkNow(context, userId)
                                        Toast.makeText(context, "Expense saved", Toast.LENGTH_SHORT).show()
                                        onSaveSuccess()
                                    } else {
                                        error = message
                                    }
                                }
                            } else {
                                val newIncome = Income(
                                    userId = userId,
                                    amount = value,
                                    categoryId = selectedIncomeCategoryId,
                                    incomeDate = formattedDate,
                                    description = description.trim().ifEmpty { "" }
                                )
                                saveScope.launch {
                                    val incomeToSave = if (repeatIncome) {
                                        incomeRepository.addRecurringIncome(
                                            userId = userId,
                                            categoryId = selectedIncomeCategoryId,
                                            amount = value,
                                            startDate = formattedDate,
                                            frequency = recurringFrequency
                                        ).fold(
                                            onSuccess = { recurring ->
                                                Result.success(newIncome.copy(recurringIncomeId = recurring.recurringIncomeId))
                                            },
                                            onFailure = { Result.failure(it) }
                                        )
                                    } else {
                                        Result.success(newIncome)
                                    }

                                    incomeToSave.fold(
                                        onSuccess = { income -> incomeRepository.addIncome(income) },
                                        onFailure = { Result.failure<Income>(it) }
                                    )
                                        .onSuccess {
                                            Toast.makeText(
                                                context,
                                                if (repeatIncome) "Recurring income saved" else "Income saved",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            onSaveSuccess()
                                        }
                                        .onFailure {
                                            error = it.message ?: "Failed to save income"
                                        }
                                }
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                val count = drafts.size + if (drafts.isNotEmpty() && amount.isNotBlank()) 1 else 0
                Text(
                    text = when {
                        isExpense && isSavingAll -> "Saving..."
                        isExpense && drafts.isNotEmpty() -> "✓ Save $count Expenses"
                        isExpense -> "✓ Save Expense"
                        isSavingAll -> "Saving..."
                        incomeDrafts.isNotEmpty() -> "✓ Save ${incomeDrafts.size + if (amount.isNotBlank()) 1 else 0} Incomes"
                        else -> "✓ Save Income"
                    },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = try {
                LocalDate.parse(
                    displayDate,
                    DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")
                )
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            } catch (e: Exception) {
                LocalDate.now()
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            },
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    if (!isExpense) return true
                    val day = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    return !day.isAfter(LocalDate.now())
                }
                override fun isSelectableYear(year: Int): Boolean =
                    !isExpense || year <= LocalDate.now().year
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        val selectedLocalDate = Instant
                            .ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                        displayDate = selectedLocalDate.format(
                            DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")
                        )
                    }
                    showDatePicker = false
                }) {
                    Text("OK", fontWeight = FontWeight.SemiBold, color = MoneeYellow)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel", color = MoneeMuted)
                }
            },
            colors = DatePickerDefaults.colors(containerColor = Color.White)
        ) {
            DatePicker(
                state = pickerState,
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


    if (showAddIncomeCategory) {
        AddIncomeCategoryDialog(
            isSaving = isSavingIncomeCategory,
            error = incomeCategorySaveError,
            onDismiss = { if (!isSavingIncomeCategory) showAddIncomeCategory = false },
            onSave = { name, icon ->
                val ownerId = userId
                if (ownerId == null) {
                    incomeCategorySaveError = "Please sign in before adding a category."
                } else if (name.trim().length > 30) {
                    incomeCategorySaveError = "Category name must be 30 characters or fewer."
                } else {
                    isSavingIncomeCategory = true
                    incomeCategorySaveError = null
                    saveScope.launch {
                        incomeRepository.addIncomeCategory(ownerId, name, icon)
                            .onSuccess { saved ->
                                incomeCategories = (incomeCategories + saved)
                                    .distinctBy { it.incomeCategoryId }
                                if (incomeCategoryTargetDraftId == null) {
                                    selectedIncomeCategoryId = saved.incomeCategoryId
                                } else {
                                    incomeDrafts = incomeDrafts.map { draft ->
                                        if (draft.id == incomeCategoryTargetDraftId) {
                                            draft.copy(categoryId = saved.incomeCategoryId)
                                        } else draft
                                    }
                                }
                                incomeCategoryTargetDraftId = null
                                showAddIncomeCategory = false
                            }
                            .onFailure {
                                incomeCategorySaveError = it.message ?: "Unable to add category."
                            }
                        isSavingIncomeCategory = false
                    }
                }
            },
        )
    }
    if (showAddCategory) {
        AddCategoryDialog(
            isSaving = isSavingCategory,
            error = categorySaveError,
            onDismiss = { if (!isSavingCategory) showAddCategory = false },
            onSave = { name, icon ->
                val ownerId = userId
                if (ownerId == null) {
                    categorySaveError = "Please sign in before adding a category."
                } else if (name.trim().length > 30) {
                    categorySaveError = "Category name must be 30 characters or fewer."
                } else {
                    isSavingCategory = true
                    categorySaveError = null
                    viewModel.addCategory(ownerId, name, icon) { result ->
                        isSavingCategory = false
                        result
                            .onSuccess { saved ->
                                selectedCategoryId = saved.categoryId
                                showAddCategory = false
                            }
                            .onFailure {
                                categorySaveError = it.message ?: "Unable to add category."
                            }
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IncomeDraftCard(
    draft: IncomeDraft,
    categories: List<IncomeCategory>,
    enabled: Boolean,
    onChange: (IncomeDraft) -> Unit,
    onRemove: () -> Unit,
    onAddCategory: () -> Unit
) {
    val fieldShape = RoundedCornerShape(12.dp)
    var showDatePicker by remember(draft.id) { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Income", fontWeight = FontWeight.SemiBold, color = MoneeInk)
                IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Remove income", tint = MoneeMuted)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.description,
                onValueChange = { onChange(draft.copy(description = it.take(30))) },
                label = { Text("Description") },
                supportingText = { Text("${draft.description.length}/30") },
                singleLine = true,
                enabled = enabled,
                shape = fieldShape,
                colors = moneeFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = draft.amount,
                    onValueChange = { value ->
                        if (value.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                            onChange(draft.copy(amount = value))
                        }
                    },
                    label = { Text("Amount") },
                    singleLine = true,
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = fieldShape,
                    colors = moneeFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Box(modifier = Modifier.weight(1f)) {
                    OutlinedTextField(
                        value = draft.date,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Date") },
                        singleLine = true,
                        enabled = enabled,
                        leadingIcon = {
                            Icon(Icons.Default.DateRange, contentDescription = "Select date", tint = MoneeAmber)
                        },
                        shape = fieldShape,
                        colors = moneeFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clickable(enabled = enabled) { showDatePicker = true }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            if (categories.isEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("No income categories available", color = MoneeMuted, fontSize = 13.sp)
                    AddIncomeCategoryChip(onClick = onAddCategory)
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { category ->
                        IncomeCategoryChip(
                            label = category.name,
                            icon = category.icon,
                            selected = draft.categoryId == category.incomeCategoryId,
                            onClick = { if (enabled) onChange(draft.copy(categoryId = category.incomeCategoryId)) }
                        )
                    }
                    item { AddIncomeCategoryChip(onClick = onAddCategory) }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Repeat this income", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    Text("Automatically log this income", color = MoneeMuted, fontSize = 11.sp)
                }
                Switch(
                    checked = draft.repeatIncome,
                    onCheckedChange = { if (enabled) onChange(draft.copy(repeatIncome = it)) },
                    enabled = enabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = MoneeYellow,
                        checkedBorderColor = MoneeYellow,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = MoneeBorder,
                        uncheckedBorderColor = MoneeBorder
                    )
                )
            }
            if (draft.repeatIncome) {
                Spacer(modifier = Modifier.height(6.dp))
                Text("Frequency", fontSize = 12.sp, color = MoneeMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Monthly", "Weekly").forEach { frequency ->
                        MoneeChip(
                            selected = draft.recurringFrequency == frequency,
                            onClick = {
                                if (enabled) onChange(draft.copy(recurringFrequency = frequency))
                            }
                        ) { Text(frequency, fontSize = 12.sp) }
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = runCatching {
                LocalDate.parse(draft.date)
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        val selectedDate = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                        onChange(draft.copy(date = selectedDate.toString()))
                    }
                    showDatePicker = false
                }) { Text("OK", color = MoneeYellow) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel", color = MoneeMuted)
                }
            },
            colors = DatePickerDefaults.colors(containerColor = Color.White)
        ) {
            DatePicker(
                state = pickerState,
                colors = DatePickerDefaults.colors(
                    containerColor = Color.White,
                    selectedDayContainerColor = MoneeYellow,
                    selectedDayContentColor = Color.White,
                    todayDateBorderColor = MoneeYellow,
                    navigationContentColor = MoneeYellow
                )
            )
        }
    }
}

@Composable
private fun ReceiptDraftCard(
    draft: ReceiptDraft,
    categories: List<com.example.miniproject.data.Category>,
    enabled: Boolean,
    onChange: (ReceiptDraft) -> Unit,
    onRemove: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    var descriptionError by remember { mutableStateOf(false) }  // ✅ Moved HERE

    val categoryName = categories.find { it.categoryId == draft.categoryId }?.name
    val dateInFuture = isFutureDate(runCatching { LocalDate.parse(draft.date) }.getOrNull())

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (draft.manual) "Expense" else "Receipt", fontWeight = FontWeight.SemiBold, color = MoneeInk)
                IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Remove receipt", tint = MoneeMuted)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            // ✅ Description field — now with proper state
            OutlinedTextField(
                value = draft.description,
                onValueChange = {
                    if (it.length <= 30) {
                        onChange(draft.copy(description = it))
                        if (it.length < 30) descriptionError = false
                    } else {
                        descriptionError = true
                    }
                },
                label = { Text("Description") },
                singleLine = true,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                colors = moneeFieldColors(),
                isError = descriptionError,
                supportingText = {
                    if (descriptionError) {
                        Text("Description cannot exceed 30 characters", color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("Maximum 30 characters")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = draft.amount,
                    onValueChange = {
                        if (it.matches(Regex("^\\d*\\.?\\d{0,2}$"))) onChange(draft.copy(amount = it))
                    },
                    label = { Text("Amount") },
                    prefix = { Text("RM ") },
                    singleLine = true,
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(10.dp),
                    colors = moneeFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = draft.date,
                    onValueChange = { onChange(draft.copy(date = it.trim())) },
                    label = { Text("Date (yyyy-MM-dd)") },
                    singleLine = true,
                    enabled = enabled,
                    isError = dateInFuture,
                    supportingText = if (dateInFuture) {
                        { Text("Can't be in the future") }
                    } else null,
                    shape = RoundedCornerShape(10.dp),
                    colors = moneeFieldColors(),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Box {
                OutlinedButton(
                    onClick = { menuOpen = true },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                ) {
                    Text(categoryName?.let { "Category: $it" } ?: "Pick a category")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    categories.forEach { cat ->
                        DropdownMenuItem(
                            text = { Text("${cat.icon ?: "•"}  ${cat.name}") },
                            onClick = {
                                menuOpen = false
                                onChange(draft.copy(categoryId = cat.categoryId))
                            }
                        )
                    }
                }
            }
        }
    }
}



@Composable
private fun IncomeCategoryChip(
    label: String,
    icon: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    MoneeChip(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(text = icon ?: "•", fontSize = 16.sp)
        Text(
            text = label,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun AddIncomeCategoryChip(onClick: () -> Unit) {
    MoneeChip(
        selected = false,
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(text = "+", fontSize = 18.sp)
        Text("Add category", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun AddTransactionScreenPreview() {
    MiniProjectTheme {
        AddTransactionScreen(
            userId = null,
            onBack = {},
            onSaveSuccess = {}
        )
    }
}
