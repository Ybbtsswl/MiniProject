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
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.miniproject.data.Expense
import com.example.miniproject.data.Income
import com.example.miniproject.data.IncomeCategory
import com.example.miniproject.notification.BudgetNotificationScheduler
import com.example.miniproject.offline.OfflineStatus
import com.example.miniproject.offline.OfflineSync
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
import com.example.miniproject.screen.management.MoneeDateField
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
    val amount: String = "",
    val description: String = "",
    val date: String = LocalDate.now().toString(),
    val categoryId: String? = null,
    val repeat: Boolean = false,
    val frequency: String = "Monthly",
)

private fun incomeDraftIsValid(draft: IncomeDraft): Boolean =
    amountLimitError(draft.amount) == null &&
        draft.amount.toDoubleOrNull()?.let { it > 0.0 } == true &&
        runCatching { LocalDate.parse(draft.date) }.isSuccess &&
        draft.categoryId != null &&
        draft.description.length <= 30

// addExpense reports back through a callback; this lets us save several one after another
private suspend fun ExpenseViewModel.addExpenseAndWait(expense: Expense): Pair<Boolean, String> =
    suspendCancellableCoroutine { cont ->
        addExpense(expense) { success, message ->
            if (cont.isActive) cont.resume(success to message)
        }
    }

// A date that is after today (the device's date) is in the future
private fun isFutureDate(date: LocalDate?): Boolean = date != null && date.isAfter(LocalDate.now())

// Supabase stores amounts as numeric(12, 2): at most 10 digits before the
// decimal point and 2 digits after it (12 digits of precision in total).
private fun amountLimitError(value: String): String? {
    val parts = value.split('.')
    val integerDigits = parts.firstOrNull()?.trimStart('0')?.length ?: 0
    val decimalDigits = parts.getOrNull(1)?.length ?: 0
    return if (integerDigits > 10 || decimalDigits > 2) {
        "Amount cannot exceed 12 digits (maximum 10 before the decimal)"
    } else null
}

// A draft can be saved when its amount, date, category and description are all valid
private fun draftIsValid(d: ReceiptDraft): Boolean {
    val date = runCatching { LocalDate.parse(d.date) }.getOrNull()
    return amountLimitError(d.amount) == null &&
            d.amount.toDoubleOrNull()?.let { it > 0.0 } == true &&
            date != null && !isFutureDate(date) &&
            d.categoryId != null &&
            d.description.length <= 30
}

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
    var amountError by remember { mutableStateOf<String?>(null) }
    var amountTooLong by remember { mutableStateOf(false) }
    var categoryError by remember { mutableStateOf<String?>(null) }
    var showDraftErrors by remember { mutableStateOf(false) }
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
    var showIncomeDraftErrors by remember { mutableStateOf(false) }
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

    // A description longer than 30 can come from a scanned receipt's name
    val descTooLong = description.length > 30

    // Checks every field of the form and shows an error under each one that is wrong
    fun validateForm(): Boolean {
        val v = amount.toDoubleOrNull()
        amountError = when {
            amount.isBlank() -> "Enter an amount"
            amountTooLong || amountLimitError(amount) != null ->
                "Amount cannot exceed 12 digits (maximum 10 before the decimal)"
            v == null -> "Enter a valid amount"
            v <= 0.0 -> "Amount must be greater than 0"
            else -> null
        }
        categoryError = if (
            (isExpense && selectedCategoryId == null) ||
            (!isExpense && selectedIncomeCategoryId == null)
        ) "Please select a category" else null
        mainDescriptionError = descTooLong
        val dateBad = isExpense && isFutureDate(formDate())
        return amountError == null && categoryError == null && !descTooLong && !dateBad
    }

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
            .onFailure {
                incomeCategoryError = if (OfflineSync.isOnlineNow()) {
                    "Unable to load income categories. Please try again."
                } else {
                    "No income categories saved on this phone yet."
                }
            }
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
            showDraftErrors = false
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

            OfflineStatus(Modifier.padding(top = 8.dp))

            Spacer(modifier = Modifier.height(24.dp))

            // Income / Expense toggle
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .weight(1f)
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
                                        categoryError = null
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (isExpense) "ENTER EXPENSE AMOUNT" else "ENTER INCOME AMOUNT",
                            fontSize = 12.sp,
                            color = MoneeMuted,
                            fontWeight = FontWeight.Medium
                        )
                        InfoTip(
                            title = "Amount",
                            message = "Total in RM, e.g. 12.50. Max 2 decimals, 12 digits.")
                    }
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
                                when {
                                    it.matches(Regex("^\\d*\\.?\\d*$")) && amountLimitError(it) != null -> {
                                        amountTooLong = true
                                        amountError = "Amount cannot exceed 12 digits (maximum 10 before the decimal)"
                                    }
                                    it.matches(Regex("^\\d*\\.?\\d{0,2}$")) -> {
                                        amount = it
                                        amountTooLong = false
                                        amountError = null
                                    }
                                    it.matches(Regex("^\\d*\\.?\\d*$")) -> amountError = "Maximum 2 decimal places"
                                    else -> amountError = "Enter numbers only"
                                }
                            },
                            isError = amountError != null,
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
                                errorContainerColor = Color.White,   // white only while there is an error
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                errorIndicatorColor = Color.Transparent,
                                cursorColor = MoneeAmber,
                                errorCursorColor = MoneeAmber,
                                focusedTextColor = MoneeInk,
                                unfocusedTextColor = MoneeInk,
                                errorTextColor = MoneeInk,
                                focusedPlaceholderColor = MoneeMuted.copy(alpha = 0.5f),
                                unfocusedPlaceholderColor = MoneeMuted.copy(alpha = 0.5f),
                                errorPlaceholderColor = MoneeMuted.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .widthIn(min = 120.dp)
                                .clip(RoundedCornerShape(12.dp))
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

            amountError?.let {
                Text(
                    text = it,
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Category",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneeInk,
                    )
                    InfoTip(
                        title = "Category",
                        message = "Tap one to group this record. Swipe for more.")
                }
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
                    onSelect = {
                        selectedCategoryId = it.categoryId
                        categoryError = null
                    },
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
                                incomeCategoryError ?: "No income categories found. Tap Add category to create one.",
                                fontSize = 13.sp,
                                color = MoneeMuted
                            )
                            AddIncomeCategoryChip(onClick = {
                                incomeCategorySaveError = null
                                incomeCategoryTargetDraftId = null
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
                                    categoryError = null
                                }
                            )
                        }
                        item {
                            AddIncomeCategoryChip(onClick = {
                                incomeCategorySaveError = null
                                incomeCategoryTargetDraftId = null
                                showAddIncomeCategory = true
                            })
                        }
                    }
                }
            }

            categoryError?.let {
                Text(
                    text = it,
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = description,
                onValueChange = {
                    // typing is blocked past 30; deleting is always allowed
                    if (it.length <= 30 || it.length < description.length) {
                        description = it
                        mainDescriptionError = false
                    } else {
                        mainDescriptionError = true
                    }
                },
                label = { Text("Description") },
                placeholder = { Text("What was this for?", color = MoneeMuted.copy(alpha = 0.5f)) },
                singleLine = true,
                isError = mainDescriptionError || descTooLong,
                supportingText = {
                    if (mainDescriptionError || descTooLong) {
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

            Row(verticalAlignment = Alignment.Top) {
                Box(modifier = Modifier.weight(1f)) {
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Repeat this income",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            InfoTip(
                                title = "Repeat this income",
                                message = "For regular income like salary. Added automatically.")
                        }
                        Text(
                            text = "Automatically log this amount monthly",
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
                    Text("Payment schedule", fontSize = 12.sp, color = MoneeMuted)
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

            if (!isExpense && incomeDrafts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "More income (${incomeDrafts.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = { incomeDrafts = emptyList() }) {
                        Text("Clear all", color = MoneeAmber)
                    }
                }
                incomeDrafts.forEach { draft ->
                    key(draft.id) {
                        IncomeDraftCard(
                            draft = draft,
                            categories = incomeCategories,
                            enabled = !isSavingAll,
                            showErrors = showIncomeDraftErrors,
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
                            },
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }

            if (!isExpense) {
                Spacer(modifier = Modifier.height(if (incomeDrafts.isEmpty()) 16.dp else 0.dp))
                OutlinedButton(
                    onClick = {
                        showIncomeDraftErrors = false
                        incomeDrafts = incomeDrafts + IncomeDraft(
                            categoryId = selectedIncomeCategoryId,
                        )
                        error = null
                    },
                    enabled = !isSavingAll,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(50.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk),
                ) {
                    Text("+ Add another income", fontWeight = FontWeight.SemiBold)
                }
            }

            if (isExpense) {
                Spacer(modifier = Modifier.height(24.dp))

                // Real receipt scanning: fills in amount, description and date for review
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        ReceiptScanButton(
                            onResult = { applyReceipts(listOf(it)) },
                            onResults = { applyReceipts(it) },
                            allowMultiple = true,
                            onError = { scanError = it }
                        )
                    }
                }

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
                            showErrors = showDraftErrors,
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            showDraftErrors = false
                            drafts = drafts + ReceiptDraft(manual = true)
                            error = null
                        },
                        enabled = !isSavingAll,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(50.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                    ) {
                        Text("+ Add another expense", fontWeight = FontWeight.SemiBold)
                    }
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

            Row(verticalAlignment = Alignment.CenterVertically) {
                MoneeGradientButton(
                    onClick = {
                        val value = amount.toDoubleOrNull()
                        // Expense mode with scanned receipts: save the form (if it is filled in) and every receipt
                        if (isExpense && drafts.isNotEmpty()) {
                            val includeForm = amount.isNotBlank()
                            showDraftErrors = true
                            val formOk = if (includeForm) validateForm() else true
                            val draftsOk = drafts.all { draftIsValid(it) }
                            val problem = when {
                                userId == null -> "User not logged in"
                                !formOk || !draftsOk -> "Please fix the errors above"
                                else -> null
                            }
                            if (problem != null) {
                                error = problem
                            } else if (userId != null && !isSavingAll) {
                                val ownerId = userId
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
                            showIncomeDraftErrors = true
                            val formOk = if (includeForm) validateForm() else true
                            val draftsOk = incomeDrafts.all { incomeDraftIsValid(it) }
                            val problem = when {
                                userId == null -> "User not logged in"
                                !formOk || !draftsOk -> "Please fix the errors above"
                                else -> null
                            }
                            if (problem != null) {
                                error = problem
                            } else if (userId != null && !isSavingAll) {
                                error = null
                                isSavingAll = true
                                saveScope.launch {
                                    suspend fun saveIncomeDraft(draft: IncomeDraft): Result<Unit> {
                                        val value = draft.amount.toDouble()
                                        val base = Income(
                                            userId = userId,
                                            amount = value,
                                            categoryId = draft.categoryId,
                                            incomeDate = draft.date,
                                            description = draft.description.trim(),
                                        )
                                        val income = if (draft.repeat) {
                                            incomeRepository.addRecurringIncomeOfflineAware(
                                                userId = userId,
                                                categoryId = draft.categoryId,
                                                amount = value,
                                                startDate = draft.date,
                                                frequency = draft.frequency,
                                            ).map { recurring ->
                                                base.copy(recurringIncomeId = recurring.recurringIncomeId)
                                            }
                                        } else {
                                            Result.success(base)
                                        }
                                        return income
                                            .fold(
                                                onSuccess = { incomeRepository.addIncomeOfflineAware(it) },
                                                onFailure = { Result.failure(it) },
                                            )
                                            .map { Unit }
                                    }

                                    val pending = mutableListOf<IncomeDraft>()
                                    var saved = 0
                                    var firstError: String? = null
                                    val mainDraft = if (includeForm) {
                                        val formattedDate = runCatching {
                                            LocalDate.parse(
                                                displayDate,
                                                DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy"),
                                            ).toString()
                                        }.getOrDefault(displayDate)
                                        IncomeDraft(
                                            amount = amount,
                                            description = description,
                                            date = formattedDate,
                                            categoryId = selectedIncomeCategoryId,
                                            repeat = repeatIncome,
                                            frequency = recurringFrequency,
                                        )
                                    } else null

                                    val allIncomeDrafts = listOfNotNull(mainDraft) + incomeDrafts
                                    allIncomeDrafts.forEach { draft ->
                                        saveIncomeDraft(draft)
                                            .onSuccess { saved++ }
                                            .onFailure {
                                                if (draft.id != mainDraft?.id) pending += draft
                                                if (firstError == null) firstError = it.message
                                            }
                                    }

                                    incomeDrafts = pending
                                    isSavingAll = false
                                    if (pending.isEmpty() && firstError == null) {
                                        Toast.makeText(
                                            context,
                                            "$saved income${if (saved == 1) "" else "s"} saved",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        onSaveSuccess()
                                    } else {
                                        error = "$saved saved, ${pending.size + if (mainDraft != null && firstError != null) 1 else 0} failed" +
                                            (firstError?.let { ": $it" } ?: "") +
                                            ". Fix them and save again."
                                    }
                                }
                            }
                            return@MoneeGradientButton
                        }
                        when {
                            value == null || value <= 0.0 -> {
                                validateForm()
                                error = "Please fix the errors above"
                            }
                            !validateForm() -> error = "Please fix the errors above"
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
                                            Toast.makeText(
                                                context,
                                                if (message.startsWith("Saved offline")) message else "Expense saved",
                                                Toast.LENGTH_SHORT
                                            ).show()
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
                                            incomeRepository.addRecurringIncomeOfflineAware(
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
                                            onSuccess = { income -> incomeRepository.addIncomeOfflineAware(income) },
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
                        .weight(1f)
                        .height(56.dp)
                ) {
                    val count = drafts.size + if (drafts.isNotEmpty() && amount.isNotBlank()) 1 else 0
                    Text(
                        text = when {
                            isExpense && isSavingAll -> "Saving..."
                            isExpense && drafts.isNotEmpty() -> "✓ Save $count Expenses"
                            isExpense -> "✓ Save Expense"
                            else -> "✓ Save Income"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showDatePicker) {
        // A small, fixed year range (and a start date inside it) keeps the calendar stable when
        // switching between the keyboard (pen) mode and the calendar: the default 1900-2100
        // range made it jump around for a few seconds.
        val thisYear = LocalDate.now().year
        val minYear = 2000
        val maxYear = if (isExpense) thisYear else thisYear + 10
        val pickerStart = formDate()
            ?.takeIf { it.year in minYear..maxYear }
            ?.let { if (isExpense && it.isAfter(LocalDate.now())) LocalDate.now() else it }
            ?: LocalDate.now()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = pickerStart
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli(),
            yearRange = minYear..maxYear,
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


    if (showAddIncomeCategory) {
        AddCategoryDialog(
            title = "Add income category",
            isSaving = isSavingIncomeCategory,
            error = incomeCategorySaveError,
            onDismiss = {
                if (!isSavingIncomeCategory) {
                    showAddIncomeCategory = false
                    incomeCategoryTargetDraftId = null
                }
            },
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
                                val targetId = incomeCategoryTargetDraftId
                                if (targetId == null) {
                                    selectedIncomeCategoryId = saved.incomeCategoryId
                                } else {
                                    incomeDrafts = incomeDrafts.map { draft ->
                                        if (draft.id == targetId) {
                                            draft.copy(categoryId = saved.incomeCategoryId)
                                        } else draft
                                    }
                                }
                                showAddIncomeCategory = false
                                incomeCategoryTargetDraftId = null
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
            title = "Add category",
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

// A small (i) icon: press and hold it to see a short tip in a small bubble; let go and it disappears
@Composable
internal fun InfoTip(title: String, message: String, modifier: Modifier = Modifier) {
    var show by remember { mutableStateOf(false) }
    val gapPx = with(LocalDensity.current) { 8.dp.roundToPx() }
    val positionProvider = remember(gapPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                // centred above the icon, kept inside the screen; below the icon if there is no room above
                val maxX = (windowSize.width - popupContentSize.width - gapPx).coerceAtLeast(gapPx)
                val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(gapPx, maxX)
                val above = anchorBounds.top - popupContentSize.height - gapPx
                val y = if (above >= gapPx) above else anchorBounds.bottom + gapPx
                return IntOffset(x, y)
            }
        }
    }
    Box(
        modifier = modifier
            .size(32.dp)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        show = true
                        tryAwaitRelease()   // true when the finger lifts, false when the touch is cancelled
                        show = false
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.Info,
            contentDescription = "Hint: $title",
            tint = MoneeMuted,
            modifier = Modifier.size(18.dp)
        )
        if (show) {
            Popup(popupPositionProvider = positionProvider) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MoneeInk,
                    shadowElevation = 4.dp
                ) {
                    Text(
                        text = message,
                        color = Color.White,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier
                            .widthIn(max = 200.dp)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun IncomeDraftCard(
    draft: IncomeDraft,
    categories: List<IncomeCategory>,
    enabled: Boolean,
    showErrors: Boolean,
    onChange: (IncomeDraft) -> Unit,
    onRemove: () -> Unit,
    onAddCategory: () -> Unit,
) {
    val amountInvalid = showErrors &&
        (draft.amount.toDoubleOrNull()?.let { it > 0.0 } != true || amountLimitError(draft.amount) != null)
    val categoryInvalid = showErrors && draft.categoryId == null
    val descriptionInvalid = showErrors && draft.description.length > 30
    val dateInvalid = showErrors && runCatching { LocalDate.parse(draft.date) }.isFailure

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = androidx.compose.foundation.BorderStroke(1.dp, MoneeBorder),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Income", fontWeight = FontWeight.SemiBold, color = MoneeInk)
                IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Remove income")
                }
            }
            OutlinedTextField(
                value = draft.description,
                onValueChange = { onChange(draft.copy(description = it.take(30))) },
                label = { Text("Description") },
                supportingText = { Text("${draft.description.length}/30") },
                singleLine = true,
                isError = descriptionInvalid,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.amount,
                    onValueChange = { value ->
                        if (value.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                            onChange(draft.copy(amount = value))
                        }
                    },
                    label = { Text("Amount") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amountInvalid,
                    enabled = enabled,
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                MoneeDateField(
                    value = draft.date,
                    onDateSelected = { onChange(draft.copy(date = it)) },
                    label = "Date",
                    isError = dateInvalid,
                    supportingText = if (dateInvalid) "Enter a valid date." else "Tap to select",
                    modifier = Modifier.weight(1f),
                )
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories, key = { it.incomeCategoryId }) { category ->
                    IncomeCategoryChip(
                        label = category.name,
                        icon = category.icon,
                        selected = draft.categoryId == category.incomeCategoryId,
                        onClick = { onChange(draft.copy(categoryId = category.incomeCategoryId)) },
                    )
                }
                item {
                    AddIncomeCategoryChip(onClick = onAddCategory)
                }
            }
            if (categoryInvalid) {
                Text("Please select a category", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onChange(draft.copy(repeat = !draft.repeat)) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Repeat this income", fontSize = 12.sp, color = MoneeInk)
                Switch(
                    checked = draft.repeat,
                    onCheckedChange = { onChange(draft.copy(repeat = it)) },
                    enabled = enabled,
                )
            }
            if (draft.repeat) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Monthly", "Weekly").forEach { frequency ->
                        MoneeChip(
                            selected = draft.frequency == frequency,
                            onClick = { onChange(draft.copy(frequency = frequency)) },
                        ) { Text(frequency, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiptDraftCard(
    draft: ReceiptDraft,
    categories: List<com.example.miniproject.data.Category>,
    enabled: Boolean,
    showErrors: Boolean,
    onChange: (ReceiptDraft) -> Unit,
    onRemove: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    var amountTooLong by remember { mutableStateOf(false) }
    var descriptionError by remember { mutableStateOf(false) }  // ✅ Moved HERE

    val categoryName = categories.find { it.categoryId == draft.categoryId }?.name
    val parsedDate = runCatching { LocalDate.parse(draft.date) }.getOrNull()
    val descTooLong = draft.description.length > 30
    val amountErrorText = if (amountTooLong || amountLimitError(draft.amount) != null) {
        "Amount cannot exceed 12 digits (maximum 10 before the decimal)"
    }
    else if (showErrors && draft.amount.toDoubleOrNull()?.let { it > 0.0 } != true) {
        if (draft.amount.isBlank()) "Enter an amount" else "Must be above 0"
    } else null
    val dateErrorText = when {
        isFutureDate(parsedDate) -> "Can't be in the future"
        parsedDate == null && (showErrors || draft.date.length >= 10) -> "Use yyyy-MM-dd"
        else -> null
    }
    val categoryMissing = showErrors && draft.categoryId == null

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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (draft.manual) "Expense" else "Receipt", fontWeight = FontWeight.SemiBold, color = MoneeInk)
                }
                IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Remove receipt", tint = MoneeMuted)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            // ✅ Description field — now with proper state
            OutlinedTextField(
                value = draft.description,
                onValueChange = {
                    if (it.length <= 30 || it.length < draft.description.length) {
                        onChange(draft.copy(description = it))
                        descriptionError = false
                    } else {
                        descriptionError = true
                    }
                },
                label = { Text("Description") },
                singleLine = true,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                colors = moneeFieldColors(),
                isError = descriptionError || descTooLong,
                supportingText = {
                    if (descriptionError || descTooLong) {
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
                        if (it.matches(Regex("^\\d*\\.?\\d*$")) && amountLimitError(it) != null) {
                            amountTooLong = true
                        } else if (it.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                            amountTooLong = false
                            onChange(draft.copy(amount = it))
                        }
                    },
                    label = { Text("Amount") },
                    prefix = { Text("RM ") },
                    isError = amountErrorText != null,
                    supportingText = amountErrorText?.let { msg -> { Text(msg) } },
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
                    isError = dateErrorText != null,
                    supportingText = dateErrorText?.let { msg -> { Text(msg) } },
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
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (categoryMissing) MaterialTheme.colorScheme.error else MoneeBorder
                    ),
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
            if (categoryMissing) {
                Text(
                    text = "Pick a category",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                )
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
