package com.example.miniproject.screen

import android.widget.Toast
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import android.annotation.SuppressLint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.miniproject.data.GroupMember
import com.example.miniproject.data.ParticipantGroup
import kotlinx.coroutines.launch
import com.example.miniproject.data.SplitAllocation
import com.example.miniproject.data.SplitBill
import com.example.miniproject.data.SplitItem
import com.example.miniproject.data.SplitMember
import com.example.miniproject.offline.OfflineStatus
import com.example.miniproject.repository.ProfileRepository
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.receipt.ReceiptData
import com.example.miniproject.receipt.ReceiptScanButton
import com.example.miniproject.ui.theme.MiniProjectTheme
import com.example.miniproject.ui.theme.MoneeAmber
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeChip
import com.example.miniproject.ui.theme.MoneeCream
import com.example.miniproject.ui.theme.MoneeGradientButton
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.MoneeYellowSoft
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.ui.theme.moneeCardColors
import com.example.miniproject.ui.theme.moneeFieldColors
import com.example.miniproject.ui.theme.moneeHero
import com.example.miniproject.ui.theme.moneeTopInsets
import com.example.miniproject.viewmodel.SplitBillViewModel
import com.example.miniproject.viewmodel.UserResult
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

// ==========================================
// DATA CLASSES
// ==========================================
data class ExpenseItemState(
    val item: SplitItem,
    val assignedMemberIds: List<String>,
    val splitMode: String,                 // "equal" | "custom" (= percentage) | "amount"
    val percentages: Map<String, Double>,
    val amounts: Map<String, Double> = emptyMap()
)

// Each assignee's share of one item (before SST / service charge)
// "Group saved" -> "Group saved offline. It will sync when you're back online" while there is no internet.
// forceOffline is for results already known to be queued (e.g. a bill with a temporary "local-" id).
internal fun savedMessage(done: String, forceOffline: Boolean = false): String =
    if (forceOffline || !OfflineSync.isOnlineNow()) "$done offline. It will sync when you're back online" else done

// A section title with a small (i) icon: press and hold it to read a short hint
@Composable
internal fun HintTitle(
    text: String,
    hint: String,
    fontWeight: FontWeight = FontWeight.SemiBold,
    fontSize: androidx.compose.ui.unit.TextUnit = 16.sp
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = fontSize, fontWeight = fontWeight, color = MoneeInk)
        InfoTip(title = text, message = hint)
    }
}

// Splits totalUnits (cents, or hundredths of a percent) over the weights: whole units, the leftover goes to
// the biggest remainders. All weights 0 = an equal split.
private fun distribute(totalUnits: Long, weights: List<Double>): List<Long> {
    if (weights.isEmpty()) return emptyList()
    val sum = weights.sum()
    val raw = if (sum > 0) weights.map { totalUnits * it / sum } else weights.map { totalUnits.toDouble() / weights.size }
    val floors = raw.map { Math.floor(it).toLong() }
    var left = totalUnits - floors.sum()
    val result = floors.toMutableList()
    for (i in raw.indices.sortedByDescending { raw[it] - floors[it] }) {
        if (left <= 0) break
        result[i] += 1
        left--
    }
    return result
}

// One person's value was typed: the others share what is left of the total, in proportion to what they had
// (base = their values before this edit started). Used for RM amounts (total = item total) and % (total = 100).
private fun rebalance(
    base: Map<String, Double>,
    ids: List<String>,
    changedId: String,
    newValue: Double,
    total: Double
): Map<String, Double> {
    val totalU = Math.round(total * 100)
    val newU = Math.round(newValue * 100).coerceIn(0L, totalU)
    val out = mutableMapOf(changedId to newU / 100.0)
    val others = ids.filter { it != changedId }
    if (others.isEmpty()) return out
    val shares = distribute(totalU - newU, others.map { (base[it] ?: 0.0).coerceAtLeast(0.0) })
    others.forEachIndexed { i, id -> out[id] = shares[i] / 100.0 }
    return out
}

// The item price or quantity changed while splitting by RM amount: keep the same proportions on the new total
private fun rescaleAmounts(st: ExpenseItemState): ExpenseItemState {
    if (st.splitMode != "amount" || st.assignedMemberIds.isEmpty() || st.amounts.isEmpty()) return st
    val ids = st.assignedMemberIds
    val totalU = Math.round(st.item.amount * st.item.quantity * 100)
    val shares = distribute(totalU, ids.map { st.amounts[it] ?: 0.0 })
    return st.copy(amounts = ids.mapIndexed { i, id -> id to shares[i] / 100.0 }.toMap())
}

private fun trimmedNumber(v: Double, decimals: Int = 2): String =
    String.format(java.util.Locale.US, "%.${decimals}f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }

// SST / service charge: type a percentage of the subtotal, or the RM amount straight from the receipt
@Composable
private fun ChargeRow(
    label: String,
    subtotal: Double,
    isAmount: Boolean,
    onModeChange: (Boolean) -> Unit,
    percentText: String,
    onPercentChange: (String) -> Unit,
    amountText: String,
    onAmountChange: (String) -> Unit
) {
    var amountTooLong by remember { mutableStateOf(false) }
    var percentTooBig by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MoneeChip(selected = !isAmount, onClick = { onModeChange(false) }) { Text("%", fontSize = 13.sp) }
                MoneeChip(selected = isAmount, onClick = { onModeChange(true) }) { Text("RM", fontSize = 13.sp) }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        if (isAmount) {
            val amt = amountText.toDoubleOrNull() ?: 0.0
            OutlinedTextField(
                value = amountText,
                onValueChange = {
                    if (it.matches(DECIMAL_REGEX)) {
                        if (digitCount(it) > MAX_AMOUNT_DIGITS) {
                            amountTooLong = true          // 13th digit is blocked
                        } else {
                            amountTooLong = false
                            onAmountChange(it)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                prefix = { Text("RM ") },
                singleLine = true,
                isError = amountTooLong,
                supportingText = {
                    Text(
                        when {
                            amountTooLong -> "Max 12 digits"
                            subtotal > 0 -> "= ${trimmedNumber(amt / subtotal * 100.0)}% of the subtotal"
                            else -> "Add items first"
                        }
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = moneeFieldColors()
            )
        } else {
            val pct = percentText.toDoubleOrNull() ?: 0.0
            OutlinedTextField(
                value = percentText,
                onValueChange = {
                    if (it.matches(DECIMAL_REGEX)) {
                        if ((it.toDoubleOrNull() ?: 0.0) > MAX_PERCENT) {
                            percentTooBig = true          // above 100% is blocked
                        } else {
                            percentTooBig = false
                            onPercentChange(it)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                suffix = { Text("%") },
                singleLine = true,
                isError = percentTooBig || pct > MAX_PERCENT,
                supportingText = {
                    Text(
                        if (percentTooBig || pct > MAX_PERCENT) "Percentage cannot exceed 100%"
                        else "= RM %.2f".format(subtotal * pct / 100.0)
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = moneeFieldColors()
            )
        }
    }
}

private fun itemShares(st: ExpenseItemState): Map<String, Double> {
    val ids = st.assignedMemberIds
    if (ids.isEmpty()) return emptyMap()
    val total = st.item.amount * st.item.quantity
    return when (st.splitMode) {
        "amount" -> ids.associateWith { st.amounts[it] ?: 0.0 }
        "custom" -> ids.associateWith { total * (st.percentages[it] ?: 0.0) / 100.0 }
        else -> ids.associateWith { total / ids.size }
    }
}

// An item can only be saved when its split adds up
private fun isSplitValid(st: ExpenseItemState): Boolean {
    if (st.assignedMemberIds.isEmpty()) return false
    val total = st.item.amount * st.item.quantity
    return when (st.splitMode) {
        "amount" -> kotlin.math.abs(itemShares(st).values.sum() - total) <= 0.01
        "custom" -> st.assignedMemberIds.sumOf { st.percentages[it] ?: 0.0 } in 99.9..100.1
        else -> true
    }
}

// Equal amounts rounded to cents; the leftover cents go to the first people
private fun equalAmounts(ids: List<String>, total: Double): Map<String, Double> {
    if (ids.isEmpty()) return emptyMap()
    val cents = Math.round(total * 100)
    val base = cents / ids.size
    val extra = (cents % ids.size).toInt()
    return ids.mapIndexed { i, id -> id to (base + if (i < extra) 1 else 0) / 100.0 }.toMap()
}

data class TempParticipant(
    val id: String,
    val name: String,
    val isUser: Boolean,
    val userId: String? = null
)

// Which page the manage dialog opens on
enum class ManageStart { ADD_PEOPLE, EDIT_GROUP, CREATE_GROUP }

private enum class ManagePage { ADD_PEOPLE, EDIT_GROUP, NEW_GROUP }

private val DECIMAL_REGEX = Regex("^\\d*\\.?\\d*$")
private const val MAX_AMOUNT_DIGITS = 12   // every price / amount: at most 12 digits in total
private const val MAX_TEXT_LENGTH = 30     // bill title and item name
private const val MAX_QTY_DIGITS = 3
private const val MAX_PERCENT = 100.0

// A User ID is the account's UUID
private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
private fun isValidUserId(id: String): Boolean = UUID_REGEX.matches(id)

private fun digitCount(text: String): Int = text.count { it.isDigit() }

private fun billBlankError(text: String, show: Boolean): Boolean = show && text.isBlank()

// Runs [onBlur] when the field loses focus after having had it (used to show "required" errors
// only after the user tapped the field and left it)
private fun Modifier.onBlur(onBlur: () -> Unit): Modifier = composed {
    var hadFocus by remember { mutableStateOf(false) }
    onFocusChanged {
        if (it.isFocused) hadFocus = true
        else if (hadFocus) {
            hadFocus = false
            onBlur()
        }
    }
}

// One key per real person, so the same friend isn't listed twice when he is in several groups
private fun personKey(p: TempParticipant): String =
    p.userId ?: ("guest:" + p.name.trim().lowercase())

private fun memberKey(m: GroupMember): String =
    m.userId ?: ("guest:" + m.name.trim().lowercase())

// ==========================================
// MAIN SCREEN
// ==========================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSplitBillScreen(
    userId: String,
    viewModel: SplitBillViewModel,
    onBack: () -> Unit,
    onSuccess: () -> Unit,
    editBillId: String? = null            // set = edit this bill instead of creating a new one
) {
    val uiState by viewModel.uiState.collectAsState()
    // Receipt scanning needs the internet (the AI reads the receipt on the server)

    // Load saved groups when screen opens
    LaunchedEffect(Unit) {
        viewModel.loadGroups(userId)
    }

    var billTitle by remember { mutableStateOf("") }
    var titleTooLong by remember { mutableStateOf(false) }
    var titleTouched by remember { mutableStateOf(false) }
    var showErrors by remember { mutableStateOf(false) }   // turned on when Create / Save is tapped with errors
    var selectedGroup by remember { mutableStateOf("") }
    var selectedGroupId by remember { mutableStateOf("") }
    var showManageDialog by remember { mutableStateOf(false) }
    var dialogStart by remember { mutableStateOf(ManageStart.ADD_PEOPLE) }
    var groupMenuOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    var groupButtonWidth by remember { mutableStateOf(0.dp) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var participants by remember {
        mutableStateOf(
            listOf(TempParticipant(id = "m_$userId", name = "You", isUser = true, userId = userId))
        )
    }
    // The creator is shown as "You" on this screen, but the bill is saved with the real username
    // so everyone else sees who paid ("You" would be wrong on their phones)
    var myName by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(userId) {
        myName = runCatching {
            ProfileRepository().getByIdOfflineAware(userId).getOrNull()?.fullName
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }
    var expenseItems by remember { mutableStateOf(listOf<ExpenseItemState>()) }
    var sstPercent by remember { mutableStateOf("6") }
    var serviceChargePercent by remember { mutableStateOf("10") }
    // each charge can be a % of the subtotal or a fixed RM amount
    var sstIsAmount by remember { mutableStateOf(false) }
    var sstAmountText by remember { mutableStateOf("") }
    var serviceIsAmount by remember { mutableStateOf(false) }
    var serviceAmountText by remember { mutableStateOf("") }
    var scanNotes by remember { mutableStateOf<List<String>>(emptyList()) }
    var scanError by remember { mutableStateOf<String?>(null) }

    // ----- edit mode: load the saved bill into the form -----
    val isEdit = editBillId != null
    var editLoaded by remember { mutableStateOf(!isEdit) }
    var editBill by remember { mutableStateOf<SplitBill?>(null) }
    var paidKeys by remember { mutableStateOf(setOf<String>()) }   // people who already paid (userId or name)
    var editError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(editBillId) {
        if (editBillId == null) return@LaunchedEffect
        viewModel.loadBillDetail(editBillId, userId)
            .onSuccess { d ->
                editBill = d.bill
                billTitle = d.bill.title

                val me = d.members.firstOrNull { it.userId == userId }
                    ?: d.members.firstOrNull { it.isMe }
                fun pid(m: SplitMember): String =
                    if (m.splitMemberId == me?.splitMemberId) "m_$userId"
                    else m.userId ?: "n_${m.splitMemberId}"

                val ordered = listOfNotNull(me) + d.members.filter { it.splitMemberId != me?.splitMemberId }
                participants = ordered.map { m ->
                    TempParticipant(
                        id = pid(m),
                        name = if (m.splitMemberId == me?.splitMemberId) "You" else m.name,
                        isUser = m.userId != null,
                        userId = m.userId
                    )
                }
                val idMap = d.members.associate { it.splitMemberId to pid(it) }

                paidKeys = d.members
                    .filter { it.splitMemberId != me?.splitMemberId }
                    .filter { m ->
                        val mine = d.allocations.filter { it.splitMemberId == m.splitMemberId }
                        mine.isNotEmpty() && mine.all { it.isPaid }
                    }
                    .map { it.userId ?: it.name }
                    .toSet()
                // Locked: someone already marked their share as paid
                if (paidKeys.isNotEmpty()) {
                    editError = "This bill can't be edited because someone has already marked their share as paid."
                }

                expenseItems = d.items.map { item ->
                    val allocs = d.allocations.filter { it.splitItemId == item.splitItemId }
                    val mode = allocs.firstOrNull()?.contributionType ?: "equal"
                    // contributionValue is a percentage, or the RM amount in amount mode
                    val values = allocs.mapNotNull { a ->
                        idMap[a.splitMemberId]?.let { id -> id to (a.contributionValue ?: 0.0) }
                    }.toMap()
                    val itemTotal = item.amount * item.quantity
                    ExpenseItemState(
                        item = item,
                        assignedMemberIds = allocs.mapNotNull { idMap[it.splitMemberId] },
                        splitMode = mode,
                        percentages = if (mode == "amount")
                            values.mapValues { if (itemTotal > 0) it.value / itemTotal * 100.0 else 0.0 }
                        else values,
                        amounts = if (mode == "amount") values else emptyMap()
                    )
                }

                // Tax and service charge are not stored separately: show them as one combined %
                val sub = d.items.sumOf { it.amount * it.quantity }
                val extra = if (sub > 0) (d.bill.totalAmount / sub - 1.0) * 100.0 else 0.0
                sstPercent = String.format(java.util.Locale.US, "%.4f", extra.coerceAtLeast(0.0))
                    .trimEnd('0').trimEnd('.').ifEmpty { "0" }
                serviceChargePercent = "0"
            }
            .onFailure { editError = it.message ?: "Could not load the bill" }
        editLoaded = true
    }

    // Pre-fill the form from a scanned receipt. Nothing is saved: the user reviews and edits first.
    fun applyReceipt(r: ReceiptData) {
        scanError = null
        r.merchant?.let { if (billTitle.isBlank()) billTitle = it }

        fun newItem(name: String, unitPrice: Double, qty: Int) = ExpenseItemState(
            item = SplitItem(
                splitItemId = UUID.randomUUID().toString(),
                splitBillId = "",
                description = name,
                amount = unitPrice,
                quantity = qty,
                payerId = null
            ),
            assignedMemberIds = emptyList(),   // who shared what is for the user to decide
            splitMode = "equal",
            percentages = emptyMap()
        )

        var scanned = r.items.map { newItem(it.name, it.unitPrice, it.quantity) }
        // Nothing itemised but a total was read: one line, so there is still something to split
        val receiptTotal = r.total
        if (scanned.isEmpty() && receiptTotal != null) {
            val base = r.subtotal ?: (receiptTotal - (r.sstAmount ?: 0.0) - (r.serviceChargeAmount ?: 0.0))
            scanned = listOf(newItem("Receipt total", base, 1))
        }

        val untouched = expenseItems.all { it.item.description.isBlank() && it.item.amount == 0.0 }
        expenseItems = if (untouched) scanned else expenseItems + scanned

        // Use the receipt's own tax figures (0 when it has none) so the total matches the receipt
        fun pctText(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()
        // a percentage when the receipt shows one, otherwise the RM amount it printed
        val receiptSst = r.sstAmount ?: 0.0
        if (r.sstPercent == null && receiptSst > 0.0) {
            sstIsAmount = true
            sstAmountText = String.format(java.util.Locale.US, "%.2f", receiptSst)
        } else {
            sstIsAmount = false
            sstPercent = pctText(r.sstPercent ?: 0.0)
        }
        val receiptService = r.serviceChargeAmount ?: 0.0
        if (r.serviceChargePercent == null && receiptService > 0.0) {
            serviceIsAmount = true
            serviceAmountText = String.format(java.util.Locale.US, "%.2f", receiptService)
        } else {
            serviceIsAmount = false
            serviceChargePercent = pctText(r.serviceChargePercent ?: 0.0)
        }

        scanNotes = r.warnings + "Assign each item to the people who shared it, then check the amounts."
        Toast.makeText(context, "Receipt scanned. Please review the details", Toast.LENGTH_SHORT).show()
    }

    // Pick a saved group from the dropdown: you + that group's members become the participants
    fun selectGroup(groupId: String, groupName: String, announce: Boolean = true) {
        scope.launch {
            viewModel.loadGroupMembers(groupId, userId).onSuccess { saved ->
                // A group shared by a friend: its owner is not in the member list, so add them too
                val ownerId = uiState.groups.find { it.groupId == groupId }?.userId
                    ?.takeIf { it.isNotEmpty() && it != userId }
                val owner = ownerId?.let {
                    TempParticipant(it, viewModel.userDisplayName(it) ?: "Group owner", true, it)
                }
                val people = listOfNotNull(owner) + saved
                    .filter { it.userId != userId && it.userId != ownerId }
                    .map { m ->
                        if (m.userId != null) TempParticipant(m.userId, m.name, true, m.userId)
                        else TempParticipant("n_${m.groupMemberId}", m.name, false)
                    }
                val me = participants.first { it.id == "m_$userId" }
                participants = listOf(me) + people
                val keep = participants.map { it.id }.toSet()
                // people who left the list can't keep their item assignments
                expenseItems = expenseItems.map { st ->
                    st.copy(
                        assignedMemberIds = st.assignedMemberIds.filter { it in keep },
                        percentages = st.percentages.filterKeys { it in keep }
                    )
                }
                selectedGroup = groupName
                selectedGroupId = groupId
                if (announce) Toast.makeText(context, "Group selected", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Totals
    val subtotal = expenseItems.sumOf { it.item.amount * it.item.quantity }
    val sstAmount =
        if (sstIsAmount) (sstAmountText.toDoubleOrNull() ?: 0.0)
        else subtotal * (sstPercent.toDoubleOrNull() ?: 0.0) / 100
    val serviceChargeAmount =
        if (serviceIsAmount) (serviceAmountText.toDoubleOrNull() ?: 0.0)
        else subtotal * (serviceChargePercent.toDoubleOrNull() ?: 0.0) / 100
    val totalAmount = subtotal + sstAmount + serviceChargeAmount

    // Spread SST + service charge proportionally across every share
    val taxFactor = if (subtotal > 0) totalAmount / subtotal else 1.0

    // What each person has to pay (their items + their part of SST / service charge)
    val shareByMember: Map<String, Double> = run {
        val result = mutableMapOf<String, Double>()
        expenseItems.forEach { st ->
            itemShares(st).forEach { (id, share) ->
                result[id] = (result[id] ?: 0.0) + share * taxFactor
            }
        }
        result
    }
    val unassignedAmount = totalAmount - shareByMember.values.sum()

    val chargesValid =
        (sstIsAmount || (sstPercent.toDoubleOrNull() ?: 0.0) <= MAX_PERCENT) &&
                (serviceIsAmount || (serviceChargePercent.toDoubleOrNull() ?: 0.0) <= MAX_PERCENT)

    val canCreate = billTitle.isNotBlank() &&
            billTitle.length <= MAX_TEXT_LENGTH &&
            participants.size >= 2 &&
            expenseItems.isNotEmpty() &&
            chargesValid &&
            expenseItems.all {
                it.item.description.isNotBlank() &&
                        it.item.description.length <= MAX_TEXT_LENGTH &&
                        it.item.amount > 0 &&
                        it.item.quantity in 1..999 &&
                        isSplitValid(it)
            } &&
            editLoaded &&
            !(isEdit && paidKeys.isNotEmpty()) &&
            !uiState.isCreating

    fun createBill() {
        if (!canCreate) return

        val existing = editBill
        val newBill = existing?.copy(
            title = billTitle,
            totalAmount = totalAmount,
            participantCount = participants.size
        ) ?: SplitBill(
            splitBillId = UUID.randomUUID().toString(),
            title = billTitle,
            totalAmount = totalAmount,
            userId = userId,
            billDate = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
            status = "ACTIVE",
            participantCount = participants.size
        )

        // Fresh member id per bill: reusing "m_<userId>" collides on the primary key
        // as soon as the same person is in a second bill.
        val memberIdMap = participants.associate { it.id to UUID.randomUUID().toString() }
        val myMemberId = memberIdMap.getValue("m_$userId")

        val members = participants.map { p ->
            SplitMember(
                splitMemberId = memberIdMap.getValue(p.id),
                splitBillId = "",
                userId = if (p.isUser) p.userId else null,
                name = if (p.id == "m_$userId") (myName ?: p.name) else p.name,
                joinedAt = LocalDate.now().toString(),
                isMe = p.id == "m_$userId"
            )
        }

        // The creator paid, so they are the payer (the ViewModel's owe/owed maths needs this)
        val items = expenseItems.map { it.item.copy(splitBillId = "", payerId = myMemberId) }

        val allocations = mutableListOf<SplitAllocation>()
        expenseItems.forEach { state ->
            val ids = state.assignedMemberIds

            itemShares(state).forEach { (memberId, share) ->
                // stored value: the percentage, or the RM amount in amount mode
                val stored = when (state.splitMode) {
                    "amount" -> share
                    "custom" -> state.percentages[memberId] ?: 0.0
                    else -> 100.0 / ids.size
                }
                // keep "paid" for people who already settled when editing a bill
                val person = participants.first { it.id == memberId }
                val alreadyPaid = isEdit && (person.userId ?: person.name) in paidKeys
                allocations.add(
                    SplitAllocation(
                        splitAllocationId = UUID.randomUUID().toString(),
                        splitItemId = state.item.splitItemId,
                        splitMemberId = memberIdMap.getValue(memberId),
                        shareAmount = share * taxFactor,
                        isPaid = alreadyPaid,
                        paidAt = null,
                        payerId = null,
                        contributionType = state.splitMode,
                        contributionValue = stored
                    )
                )
            }
        }

        if (editBillId != null) {
            viewModel.updateSplitBill(
                billId = editBillId,
                bill = newBill,
                members = members,
                items = items,
                allocations = allocations,
                onSuccess = {
                    Toast.makeText(context, savedMessage("Split bill updated"), Toast.LENGTH_LONG).show()
                    onSuccess()
                },
                onError = { }
            )
        } else {
            viewModel.createSplitBill(
                bill = newBill,
                members = members,
                items = items,
                allocations = allocations,
                onSuccess = { billId ->
                    // a bill made without internet has a temporary "local-" id until it syncs
                    val offline = billId.startsWith(OfflineSync.LOCAL_PREFIX)
                    Toast.makeText(
                        context,
                        if (offline) savedMessage("Split bill created", forceOffline = true) else "Split bill created",
                        Toast.LENGTH_LONG
                    ).show()
                    onSuccess()
                },
                onError = { }
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize().moneeBackground()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text(if (isEdit) "Edit Split Bill" else "Create Split Bill") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    },
                    windowInsets = moneeTopInsets(),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent,
                        titleContentColor = MoneeInk,
                        navigationIconContentColor = MoneeInk
                    )
                )
            }
        ) { padding ->
            if (!editLoaded) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator(color = MoneeAmber) }
                return@Scaffold
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                item {
                    OfflineStatus(Modifier)
                    val titleError: String? = when {
                        titleTooLong || billTitle.length > MAX_TEXT_LENGTH -> "Max 30 characters"
                        billBlankError(billTitle, titleTouched || showErrors) -> "Bill title is required"
                        else -> null
                    }
                    OutlinedTextField(
                        value = billTitle,
                        onValueChange = {
                            if (it.length > MAX_TEXT_LENGTH && it.length > billTitle.length) {
                                titleTooLong = true       // typing past 30 is blocked
                            } else {
                                titleTooLong = false
                                billTitle = it
                            }
                        },
                        label = { Text("Bill Title") },
                        modifier = Modifier.fillMaxWidth().onBlur { titleTouched = true },
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        isError = titleError != null,
                        supportingText = if (titleError != null) { { Text(titleError) } } else null,
                        colors = moneeFieldColors()
                    )
                }

                item {
                    Column {
                        ReceiptScanButton(
                            onResult = { applyReceipt(it) },
                            onError = { scanError = it }
                        )
                        scanError?.let {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        if (scanNotes.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MoneeYellowSoft),
                                border = BorderStroke(1.dp, MoneeBorder)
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
                }

                item {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HintTitle("Participants", "Everyone sharing this bill. You are always included. Pick a saved group or tap Manage to add people.")
                            TextButton(onClick = {
                                dialogStart = ManageStart.ADD_PEOPLE
                                showManageDialog = true
                            }) {
                                Text(
                                    "Manage",
                                    color = MoneeAmber,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                            }
                        }

                        // Saved groups: pick one from the dropdown (same width as the button)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { groupButtonWidth = with(density) { it.width.toDp() } }
                        ) {
                            OutlinedButton(
                                onClick = { groupMenuOpen = true },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, MoneeBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                            ) {
                                Text(if (selectedGroup.isNotEmpty()) "Group: $selectedGroup" else "Select a saved group")
                            }
                            DropdownMenu(
                                expanded = groupMenuOpen,
                                onDismissRequest = { groupMenuOpen = false },
                                modifier = if (groupButtonWidth > 0.dp) Modifier.width(groupButtonWidth) else Modifier,
                                containerColor = MoneeCream
                            ) {
                                when {
                                    uiState.isLoadingGroups -> DropdownMenuItem(
                                        text = { Text("Loading groups...", color = MoneeMuted) },
                                        onClick = {},
                                        enabled = false
                                    )
                                    uiState.groups.isEmpty() -> DropdownMenuItem(
                                        text = { Text("No saved groups yet", color = MoneeMuted) },
                                        onClick = {},
                                        enabled = false
                                    )
                                    else -> uiState.groups.forEach { group ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    // groups shared by a friend can be used but not changed
                                                    group.name + if (group.userId != userId) " (shared)" else "",
                                                    fontWeight = if (group.groupId == selectedGroupId) FontWeight.SemiBold else FontWeight.Normal
                                                )
                                            },
                                            trailingIcon = if (group.userId != userId) null else {
                                                {
                                                    IconButton(
                                                        onClick = {
                                                            viewModel.deleteGroup(group.groupId, userId)
                                                            if (group.groupId == selectedGroupId) {
                                                                selectedGroupId = ""
                                                                selectedGroup = ""
                                                            }
                                                            Toast.makeText(context, savedMessage("Group deleted"), Toast.LENGTH_LONG).show()
                                                        },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(Icons.Default.Close, "Delete group", tint = MoneeMuted, modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                            },
                                            onClick = {
                                                groupMenuOpen = false
                                                selectGroup(group.groupId, group.name)
                                            }
                                        )
                                    }
                                }
                                HorizontalDivider(color = MoneeBorder)
                                // Creating a group starts here, from the dropdown
                                DropdownMenuItem(
                                    text = { Text("+ Create new group", color = MoneeAmber, fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        groupMenuOpen = false
                                        dialogStart = ManageStart.CREATE_GROUP
                                        showManageDialog = true
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))

                        WrapParticipantsChips(participants = participants)
                        if (showErrors && participants.size < 2) {
                            Text(
                                "Add at least one more person to split with",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                            )
                        }
                    }
                }

                item {
                    Column {
                        HintTitle("Expense Items", "Add each item with its price and quantity, then choose who shares it and how.")
                        Spacer(modifier = Modifier.height(8.dp))

                        expenseItems.forEachIndexed { index, itemState ->
                            key(itemState.item.splitItemId) {
                                ExpenseItemCard(
                                    itemState = itemState,
                                    participants = participants,
                                    showErrors = showErrors,
                                    onRemove = { expenseItems = expenseItems.filterIndexed { i, _ -> i != index } },
                                    onUpdate = { updated ->
                                        expenseItems = expenseItems.toMutableList().also { it[index] = updated }
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        MoneeGradientButton(
                            onClick = {
                                val newItem = ExpenseItemState(
                                    item = SplitItem(
                                        splitItemId = UUID.randomUUID().toString(),
                                        splitBillId = "",
                                        description = "",
                                        amount = 0.0,
                                        quantity = 1,
                                        payerId = null
                                    ),
                                    assignedMemberIds = emptyList(),
                                    splitMode = "equal",
                                    percentages = emptyMap()
                                )
                                expenseItems = expenseItems + newItem
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.Add, null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Add Item", fontWeight = FontWeight.SemiBold)
                        }
                        if (showErrors && expenseItems.isEmpty()) {
                            Text(
                                "Add at least one item",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                            )
                        }
                    }
                }

                item {
                    Column {
                        HintTitle("Tax & Charges", "SST and service charge are added on top of the subtotal and shared in proportion to each person's items. Enter each as a % or as the RM amount printed on the receipt.")
                        Spacer(modifier = Modifier.height(8.dp))

                        ChargeRow(
                            label = "SST",
                            subtotal = subtotal,
                            isAmount = sstIsAmount,
                            onModeChange = { toAmount ->
                                // keep the same charge when switching between % and RM
                                if (toAmount && !sstIsAmount) sstAmountText = trimmedNumber(sstAmount)
                                if (!toAmount && sstIsAmount && subtotal > 0) sstPercent = trimmedNumber(sstAmount / subtotal * 100.0, 4)
                                sstIsAmount = toAmount
                            },
                            percentText = sstPercent,
                            onPercentChange = { sstPercent = it },
                            amountText = sstAmountText,
                            onAmountChange = { sstAmountText = it }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        ChargeRow(
                            label = "Service Charge",
                            subtotal = subtotal,
                            isAmount = serviceIsAmount,
                            onModeChange = { toAmount ->
                                if (toAmount && !serviceIsAmount) serviceAmountText = trimmedNumber(serviceChargeAmount)
                                if (!toAmount && serviceIsAmount && subtotal > 0) serviceChargePercent = trimmedNumber(serviceChargeAmount / subtotal * 100.0, 4)
                                serviceIsAmount = toAmount
                            },
                            percentText = serviceChargePercent,
                            onPercentChange = { serviceChargePercent = it },
                            amountText = serviceAmountText,
                            onAmountChange = { serviceAmountText = it }
                        )
                    }
                }

                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .moneeHero(RoundedCornerShape(16.dp))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Subtotal")
                                Text("RM %.2f".format(subtotal))
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("SST")
                                Text("RM %.2f".format(sstAmount))
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Service Charge")
                                Text("RM %.2f".format(serviceChargeAmount))
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = Color.White.copy(alpha = 0.7f))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Total", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Text("RM %.2f".format(totalAmount), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }

                // Who pays what
                if (expenseItems.isNotEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = moneeCardColors(),
                            border = BorderStroke(1.dp, MoneeBorder)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                HintTitle("Who pays what", "Each person's total including their part of SST and service charge. \"Not assigned yet\" means some items have nobody chosen.")
                                Text(
                                    "Each person's share, including SST and service charge",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MoneeMuted
                                )
                                Spacer(modifier = Modifier.height(10.dp))

                                participants.forEach { p ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(p.name, fontWeight = FontWeight.Medium)
                                        Text(
                                            "RM %.2f".format(shareByMember[p.id] ?: 0.0),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MoneeInk
                                        )
                                    }
                                }

                                if (unassignedAmount > 0.005) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MoneeBorder)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("Not assigned yet", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "RM %.2f".format(unassignedAmount),
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    MoneeGradientButton(
                        onClick = {
                            if (canCreate) createBill() else showErrors = true   // show what is missing
                        },
                        enabled = editLoaded && !uiState.isCreating,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        if (uiState.isCreating) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MoneeInk, strokeWidth = 2.dp)
                        } else {
                            Text(
                                if (isEdit) "✓ Save Changes" else "✓ Create Split Bill",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                    }

                    if (showErrors && !canCreate) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Please fix the errors above",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    (editError ?: uiState.error)?.let { error ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    if (showManageDialog) {
        ManageGroupDialog(
            viewModel = viewModel,
            currentUserId = userId,
            currentParticipants = participants,
            start = dialogStart,
            onDismiss = { showManageDialog = false },
            // The dialog stays open after adding someone, so several people can be added in a row
            onAddUser = { user ->
                if (participants.none { it.id == user.id || it.userId == user.id }) {
                    participants = participants + TempParticipant(id = user.id, name = user.name, isUser = true, userId = user.id)
                    Toast.makeText(context, "${user.name} added", Toast.LENGTH_SHORT).show()
                }
            },
            onAddNonUser = { name ->
                participants = participants + TempParticipant(id = "n_${System.currentTimeMillis()}", name = name, isUser = false)
                Toast.makeText(context, "$name added", Toast.LENGTH_SHORT).show()
            },
            onRemoveParticipant = { id ->
                if (id != "m_$userId") {
                    participants = participants.filterNot { it.id == id }
                    Toast.makeText(context, "Participant removed", Toast.LENGTH_SHORT).show()
                    // drop removed person from item assignments
                    expenseItems = expenseItems.map { st ->
                        st.copy(
                            assignedMemberIds = st.assignedMemberIds - id,
                            percentages = st.percentages - id
                        )
                    }
                }
            },
            // The group in use was edited: reload its people so the bill matches
            onGroupChanged = { groupId, name ->
                if (groupId == selectedGroupId) selectGroup(groupId, name, announce = false)
            }
        )
    }
}

// ==========================================
// MANAGE DIALOG: add people / edit a group / create a group
// ==========================================
@Composable
fun ManageGroupDialog(
    viewModel: SplitBillViewModel,
    currentUserId: String,
    currentParticipants: List<TempParticipant>,
    start: ManageStart,
    onDismiss: () -> Unit,
    onAddUser: (UserResult) -> Unit,
    onAddNonUser: (String) -> Unit,
    onRemoveParticipant: (String) -> Unit,
    onGroupChanged: (groupId: String, groupName: String) -> Unit = { _, _ -> }
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Opened from "+ Create new group": New Group | Add People.  Otherwise: Add People | Edit Group.
    val pages = if (start == ManageStart.CREATE_GROUP)
        listOf(ManagePage.NEW_GROUP, ManagePage.ADD_PEOPLE)
    else
        listOf(ManagePage.ADD_PEOPLE, ManagePage.EDIT_GROUP)
    var page by remember {
        mutableStateOf(
            when (start) {
                ManageStart.ADD_PEOPLE -> ManagePage.ADD_PEOPLE
                ManageStart.EDIT_GROUP -> ManagePage.EDIT_GROUP
                ManageStart.CREATE_GROUP -> ManagePage.NEW_GROUP
            }
        )
    }

    // Add People page
    var searchUserId by remember { mutableStateOf("") }
    var nonUserName by remember { mutableStateOf("") }
    var userIdError by remember { mutableStateOf<String?>(null) }      // shown after tapping Search with a bad ID
    var guestNameTooLong by remember { mutableStateOf(false) }          // a 31st character was blocked

    // Members of every saved group, so we know everyone the user has added before
    var groupMembers by remember { mutableStateOf<Map<String, List<GroupMember>>>(emptyMap()) }
    LaunchedEffect(uiState.groups) {
        val loaded = mutableMapOf<String, List<GroupMember>>()
        uiState.groups.forEach { g ->
            viewModel.loadGroupMembers(g.groupId, currentUserId).onSuccess { loaded[g.groupId] = it }
        }
        groupMembers = loaded
    }

    // Everyone added before = people in this bill + people from all saved groups (no duplicates)
    val knownPeople: List<TempParticipant> = remember(currentParticipants, groupMembers) {
        val result = LinkedHashMap<String, TempParticipant>()
        currentParticipants
            .filter { it.id != "m_$currentUserId" }
            .forEach { result.putIfAbsent(personKey(it), it) }
        groupMembers.values.flatten()
            .filter { it.userId != currentUserId }
            .forEach { m ->
                val person = if (m.userId != null) TempParticipant(m.userId, m.name, true, m.userId)
                else TempParticipant("n_${m.groupMemberId}", m.name, false)
                result.putIfAbsent(personKey(person), person)
            }
        result.values.toList()
    }

    // New group form
    var newName by remember { mutableStateOf("") }
    var newSelected by remember { mutableStateOf(setOf<String>()) }

    // Edit group page
    var editingGroup by remember { mutableStateOf<ParticipantGroup?>(null) }
    var editName by remember { mutableStateOf("") }
    var editSelected by remember { mutableStateOf(setOf<String>()) }

    var saving by remember { mutableStateOf(false) }

    fun buildMembers(groupId: String, selected: Set<String>): List<GroupMember> =
        knownPeople.filter { personKey(it) in selected }.map { p ->
            GroupMember(
                groupMemberId = UUID.randomUUID().toString(),
                groupId = groupId,
                userId = if (p.isUser) p.userId else null,
                name = p.name
            )
        }

    fun startEditing(group: ParticipantGroup) {
        scope.launch {
            val members = groupMembers[group.groupId]
                ?: viewModel.loadGroupMembers(group.groupId, currentUserId).getOrNull().orEmpty()
            editingGroup = group
            editName = group.name
            editSelected = members.filter { it.userId != currentUserId }.map { memberKey(it) }.toSet()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MoneeCream),
            border = BorderStroke(1.dp, MoneeBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    if (start == ManageStart.CREATE_GROUP) "Create Group" else "Add People / Edit Group",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MoneeInk
                )
                Spacer(modifier = Modifier.height(16.dp))

                TabRow(
                    selectedTabIndex = pages.indexOf(page).coerceAtLeast(0),
                    containerColor = Color.Transparent,
                    contentColor = MoneeInk
                ) {
                    pages.forEach { p ->
                        Tab(
                            selected = page == p,
                            onClick = { page = p },
                            selectedContentColor = MoneeInk,
                            unselectedContentColor = MoneeMuted,
                            text = {
                                Text(
                                    when (p) {
                                        ManagePage.ADD_PEOPLE -> "Add People"
                                        ManagePage.EDIT_GROUP -> "Edit Group"
                                        ManagePage.NEW_GROUP -> "New Group"
                                    }
                                )
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                when (page) {
                    // ===== Search & add a registered user, or add a guest =====
                    ManagePage.ADD_PEOPLE -> {
                        HintTitle("Search Registered User", "Find a Monee user by their User ID. Needs internet.", FontWeight.Medium)
                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = searchUserId,
                            onValueChange = {
                                searchUserId = it
                                userIdError = null
                            },
                            label = { Text("Enter User ID") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("e.g., 123e4567-e89b-12d3-a456-426614174000") },
                            isError = userIdError != null,
                            supportingText = if (userIdError != null) { { Text(userIdError!!) } } else null,
                            colors = moneeFieldColors()
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        MoneeGradientButton(
                            onClick = {
                                val id = searchUserId.trim()
                                if (isValidUserId(id)) {
                                    userIdError = null
                                    viewModel.searchUserById(id)
                                } else {
                                    userIdError = "Invalid User ID. It must be a UUID like 123e4567-e89b-12d3-a456-426614174000"
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            enabled = searchUserId.isNotBlank() && !uiState.isSearching
                        ) {
                            if (uiState.isSearching) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MoneeInk)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(if (uiState.isSearching) "Searching..." else "Search User", fontWeight = FontWeight.SemiBold)
                        }

                        uiState.searchedUser?.let { user ->
                            Spacer(modifier = Modifier.height(12.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MoneeYellowSoft),
                                border = BorderStroke(1.dp, MoneeBorder)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("User Found!", fontWeight = FontWeight.SemiBold, color = MoneeInk)
                                    Text("Name: ${user.name}", color = MoneeInk)
                                    Text("ID: ${user.id}", color = MoneeInk)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    MoneeGradientButton(
                                        onClick = {
                                            onAddUser(user)
                                            viewModel.clearSearch()
                                            searchUserId = ""
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(44.dp)
                                    ) {
                                        Text("+ Add to Bill", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        uiState.searchError?.let { error ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(error, color = MaterialTheme.colorScheme.error)
                        }

                        Spacer(modifier = Modifier.height(20.dp))
                        HorizontalDivider(color = MoneeBorder)
                        Spacer(modifier = Modifier.height(16.dp))

                        HintTitle("Add Guest (No Account)", "For someone without the app. Guests are counted in the split but cannot see the bill themselves.", FontWeight.Medium)
                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = nonUserName,
                            onValueChange = {
                                if (it.length > MAX_TEXT_LENGTH && it.length > nonUserName.length) {
                                    guestNameTooLong = true       // typing past 30 is blocked
                                } else {
                                    guestNameTooLong = false
                                    nonUserName = it
                                }
                            },
                            label = { Text("Name") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("Enter guest name") },
                            isError = guestNameTooLong || nonUserName.length > MAX_TEXT_LENGTH,
                            supportingText = if (guestNameTooLong || nonUserName.length > MAX_TEXT_LENGTH) { { Text("Max 30 characters") } } else null,
                            colors = moneeFieldColors()
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        MoneeGradientButton(
                            onClick = {
                                if (nonUserName.isNotBlank() && nonUserName.trim().length <= MAX_TEXT_LENGTH) {
                                    onAddNonUser(nonUserName.trim())
                                    nonUserName = ""
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            enabled = nonUserName.isNotBlank()
                        ) {
                            Text("+ Add Guest", fontWeight = FontWeight.SemiBold)
                        }

                        // Current participants with remove buttons
                        Spacer(modifier = Modifier.height(20.dp))
                        HorizontalDivider(color = MoneeBorder)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Current Participants", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        currentParticipants.forEach { p ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(p.name)
                                if (p.id != "m_$currentUserId") {
                                    IconButton(onClick = { onRemoveParticipant(p.id) }) {
                                        Icon(Icons.Default.Close, "Remove", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }

                    // ===== Edit a saved group: rename it, add or remove people =====
                    ManagePage.EDIT_GROUP -> {
                        val group = editingGroup
                        if (group == null) {
                            HintTitle("Your Saved Groups", "Groups you created. Groups shared with you can be used but not edited.", FontWeight.Medium)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Tap a group to change its name or people.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MoneeMuted
                            )
                            Spacer(modifier = Modifier.height(12.dp))

                            when {
                                uiState.isLoadingGroups -> Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                    contentAlignment = Alignment.Center
                                ) { CircularProgressIndicator(color = MoneeYellow) }

                                uiState.groups.none { it.userId == currentUserId } -> Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "No saved groups yet.\nUse \"+ Create new group\" in the group dropdown.",
                                        color = MoneeMuted,
                                        textAlign = TextAlign.Center
                                    )
                                }

                                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    // only your own groups can be edited
                                    uiState.groups.filter { it.userId == currentUserId }.forEach { g ->
                                        val count = groupMembers[g.groupId]?.size
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { startEditing(g) },
                                            colors = moneeCardColors(),
                                            border = BorderStroke(1.dp, MoneeBorder)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column {
                                                    Text(g.name, fontWeight = FontWeight.SemiBold, color = MoneeInk)
                                                    if (count != null) {
                                                        Text(
                                                            "$count ${if (count == 1) "person" else "people"} + you",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MoneeMuted
                                                        )
                                                    }
                                                }
                                                Text("Edit", color = MoneeAmber, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            TextButton(onClick = { editingGroup = null }) {
                                Text("‹ All groups", color = MoneeAmber, fontWeight = FontWeight.SemiBold)
                            }
                            GroupForm(
                                name = editName,
                                onNameChange = { editName = it },
                                people = knownPeople,
                                selected = editSelected,
                                onToggle = { key ->
                                    editSelected = if (key in editSelected) editSelected - key else editSelected + key
                                },
                                saveLabel = "Save Changes",
                                saving = saving,
                                onSave = {
                                    val updated = group.copy(name = editName.trim())
                                    val members = buildMembers(group.groupId, editSelected)
                                    saving = true
                                    viewModel.updateGroup(
                                        group = updated,
                                        members = members,
                                        onSuccess = {
                                            saving = false
                                            groupMembers = groupMembers + (group.groupId to members)
                                            editingGroup = null
                                            Toast.makeText(context, savedMessage("Group updated"), Toast.LENGTH_LONG).show()
                                            onGroupChanged(group.groupId, updated.name)
                                        },
                                        onError = { saving = false }
                                    )
                                }
                            )
                        }
                    }

                    // ===== Create a new group (opened from the group dropdown) =====
                    ManagePage.NEW_GROUP -> {
                        GroupForm(
                            name = newName,
                            onNameChange = { newName = it },
                            people = knownPeople,
                            selected = newSelected,
                            onToggle = { key ->
                                newSelected = if (key in newSelected) newSelected - key else newSelected + key
                            },
                            saveLabel = "Save Group",
                            saving = saving,
                            onSave = {
                                val newGroup = ParticipantGroup(
                                    groupId = UUID.randomUUID().toString(),
                                    userId = currentUserId,
                                    name = newName.trim()
                                )
                                saving = true
                                viewModel.createGroup(
                                    group = newGroup,
                                    members = buildMembers(newGroup.groupId, newSelected),
                                    onSuccess = {
                                        saving = false
                                        Toast.makeText(context, savedMessage("Group saved"), Toast.LENGTH_LONG).show()
                                        newName = ""
                                        newSelected = emptySet()
                                        onDismiss()   // the new group now shows in the dropdown
                                    },
                                    onError = { saving = false }
                                )
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                // Show the real error (e.g. a Supabase/RLS message) instead of failing silently
                uiState.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MoneeBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                ) {
                    Text("Close")
                }
            }
        }
    }
}

// Name field + everyone you have added before, with ticks to add / remove them from the group
@Composable
private fun GroupForm(
    name: String,
    onNameChange: (String) -> Unit,
    people: List<TempParticipant>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    saveLabel: String,
    saving: Boolean,
    onSave: () -> Unit
) {
    val selectedCount = people.count { personKey(it) in selected }
    var nameTooLong by remember { mutableStateOf(false) }     // a 31st character was blocked
    var nameTouched by remember { mutableStateOf(false) }     // tapped the field and left it
    var showErrors by remember { mutableStateOf(false) }      // Save was tapped with problems
    val nameError: String? = when {
        nameTooLong || name.length > MAX_TEXT_LENGTH -> "Max 30 characters"
        (nameTouched || showErrors) && name.isBlank() -> "Group name is required"
        else -> null
    }

    Column {
        OutlinedTextField(
            value = name,
            onValueChange = {
                if (it.length > MAX_TEXT_LENGTH && it.length > name.length) {
                    nameTooLong = true            // typing past 30 is blocked
                } else {
                    nameTooLong = false
                    onNameChange(it)
                }
            },
            label = { Text("Group Name") },
            modifier = Modifier.fillMaxWidth().onBlur { nameTouched = true },
            singleLine = true,
            placeholder = { Text("e.g., Roommates, Dinner Friends") },
            isError = nameError != null,
            supportingText = if (nameError != null) { { Text(nameError) } } else null,
            colors = moneeFieldColors()
        )
        Spacer(modifier = Modifier.height(16.dp))

        Text("People added", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Text(
            "Everyone you've added before. Tick to add, untick to remove. You're always included.",
            style = MaterialTheme.typography.bodySmall,
            color = MoneeMuted
        )
        Spacer(modifier = Modifier.height(4.dp))

        if (people.isEmpty()) {
            Text(
                "No people yet. Add people in the \"Add People\" tab first.",
                color = MoneeMuted,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            people.forEach { p ->
                val key = personKey(p)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggle(key) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = key in selected,
                        onCheckedChange = { onToggle(key) },
                        colors = CheckboxDefaults.colors(
                            checkedColor = MoneeYellow,
                            checkmarkColor = MoneeInk,
                            uncheckedColor = MoneeMuted
                        )
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(p.name)
                        if (!p.isUser) {
                            Text("Guest", style = MaterialTheme.typography.bodySmall, color = MoneeMuted)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text("$selectedCount selected", style = MaterialTheme.typography.bodySmall, color = MoneeMuted)
        if (showErrors && selectedCount == 0) {
            Text(
                "Select at least one person",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(modifier = Modifier.height(12.dp))

        MoneeGradientButton(
            onClick = {
                val valid = name.isNotBlank() && name.trim().length <= MAX_TEXT_LENGTH && selectedCount > 0
                if (valid) onSave() else showErrors = true      // show what is missing
            },
            enabled = !saving,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            if (saving) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MoneeInk)
            } else {
                Text(saveLabel, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WrapParticipantsChips(participants: List<TempParticipant>) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        participants.forEach { member ->
            // You / registered users get the yellow gradient, guests the plain white chip
            MoneeChip(selected = member.isUser) {
                Text(member.name, fontSize = 14.sp)
            }
        }
    }
}

// ==========================================
// EXPENSE ITEM CARD
// ==========================================
@SuppressLint("DefaultLocale")
@Composable
fun ExpenseItemCard(
    itemState: ExpenseItemState,
    participants: List<TempParticipant>,
    onRemove: () -> Unit,
    onUpdate: (ExpenseItemState) -> Unit,
    showErrors: Boolean = false
) {
    var showAssignDropdown by remember { mutableStateOf(false) }
    // Error state: "too long" flags are set when a key press is blocked; "touched" = tapped and left
    var descTooLong by remember(itemState.item.splitItemId) { mutableStateOf(false) }
    var descTouched by remember(itemState.item.splitItemId) { mutableStateOf(false) }
    var priceTooLong by remember(itemState.item.splitItemId) { mutableStateOf(false) }
    var priceTouched by remember(itemState.item.splitItemId) { mutableStateOf(false) }
    var qtyTooLong by remember(itemState.item.splitItemId) { mutableStateOf(false) }
    var qtyTouched by remember(itemState.item.splitItemId) { mutableStateOf(false) }
    var shareError by remember(itemState.item.splitItemId) { mutableStateOf<String?>(null) }
    val itemId = itemState.item.splitItemId

    var amountText by remember(itemId) {
        mutableStateOf(if (itemState.item.amount == 0.0) "" else itemState.item.amount.toString())
    }
    var quantityText by remember(itemId) { mutableStateOf(itemState.item.quantity.toString()) }

    // Which person's box is being typed in (its text is kept as typed), and everyone's values when that edit began
    var editingId by remember(itemId) { mutableStateOf<String?>(null) }
    var editText by remember(itemId) { mutableStateOf("") }
    var baseValues by remember(itemId) { mutableStateOf<Map<String, Double>>(emptyMap()) }

    val assignees = itemState.assignedMemberIds
    val itemTotal = itemState.item.amount * itemState.item.quantity

    fun equalPercentages(ids: List<String>): Map<String, Double> =
        if (ids.isEmpty()) emptyMap() else ids.associateWith { 100.0 / ids.size }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = moneeCardColors(),
        border = BorderStroke(1.dp, MoneeBorder)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header: total + remove
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                HintTitle("Item", "Equal: everyone shares the same. Percent or Amount: change one person and the others adjust automatically so the total still matches.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("RM %.2f".format(itemTotal), fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Close, "Remove item", tint = MoneeMuted)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Editable description / amount / quantity
            val descError: String? = when {
                descTooLong || itemState.item.description.length > MAX_TEXT_LENGTH -> "Max 30 characters"
                (descTouched || showErrors) && itemState.item.description.isBlank() -> "Item name is required"
                else -> null
            }
            OutlinedTextField(
                value = itemState.item.description,
                onValueChange = {
                    if (it.length > MAX_TEXT_LENGTH && it.length > itemState.item.description.length) {
                        descTooLong = true            // typing past 30 is blocked
                    } else {
                        descTooLong = false
                        onUpdate(itemState.copy(item = itemState.item.copy(description = it)))
                    }
                },
                label = { Text("Description") },
                modifier = Modifier.fillMaxWidth().onBlur { descTouched = true },
                singleLine = true,
                isError = descError != null,
                supportingText = if (descError != null) { { Text(descError) } } else null,
                shape = RoundedCornerShape(8.dp),
                colors = moneeFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                val priceError: String? = when {
                    priceTooLong -> "Max 12 digits"
                    (priceTouched || showErrors) && itemState.item.amount <= 0.0 -> "Enter a price above 0"
                    else -> null
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { text ->
                        if (text.matches(DECIMAL_REGEX)) {
                            if (digitCount(text) > MAX_AMOUNT_DIGITS) {
                                priceTooLong = true   // 13th digit is blocked
                            } else {
                                priceTooLong = false
                                amountText = text
                                onUpdate(rescaleAmounts(itemState.copy(item = itemState.item.copy(amount = text.toDoubleOrNull() ?: 0.0))))
                            }
                        }
                    },
                    label = { Text("Unit price") },
                    prefix = { Text("RM ") },
                    modifier = Modifier.weight(2f).onBlur { priceTouched = true },
                    singleLine = true,
                    isError = priceError != null,
                    supportingText = if (priceError != null) { { Text(priceError) } } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(8.dp),
                    colors = moneeFieldColors()
                )
                val qtyError: String? = when {
                    qtyTooLong -> "Max 3 digits"
                    (qtyTouched || showErrors) && itemState.item.quantity < 1 -> "Min 1"
                    else -> null
                }
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { text ->
                        if (text.all { it.isDigit() }) {
                            if (text.length > MAX_QTY_DIGITS) {
                                qtyTooLong = true     // 4th digit is blocked
                            } else {
                                qtyTooLong = false
                                quantityText = text
                                // blank or 0 stays invalid (0) until the user fixes it
                                val q = text.toIntOrNull() ?: 0
                                onUpdate(rescaleAmounts(itemState.copy(item = itemState.item.copy(quantity = q))))
                            }
                        }
                    },
                    label = { Text("Qty") },
                    modifier = Modifier.weight(1f).onBlur { qtyTouched = true },
                    singleLine = true,
                    isError = qtyError != null,
                    supportingText = if (qtyError != null) { { Text(qtyError) } } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(8.dp),
                    colors = moneeFieldColors()
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Assign to
            Text(
                "Assigned to",
                style = MaterialTheme.typography.labelMedium,
                color = MoneeMuted
            )
            Spacer(modifier = Modifier.height(4.dp))
            Box {
                OutlinedButton(
                    onClick = { showAssignDropdown = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MoneeBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                ) {
                    val names = assignees.joinToString(", ") { id ->
                        participants.find { it.id == id }?.name ?: "Unknown"
                    }
                    Text(names.ifEmpty { "Select people" })
                }
                DropdownMenu(
                    expanded = showAssignDropdown,
                    onDismissRequest = { showAssignDropdown = false },
                    containerColor = MoneeCream
                ) {
                    participants.forEach { p ->
                        val selected = assignees.contains(p.id)
                        DropdownMenuItem(
                            text = { Text(if (selected) "✓ ${p.name}" else p.name) },
                            onClick = {
                                val newAssignees =
                                    if (selected) assignees - p.id else assignees + p.id
                                // Reset to an equal split whenever the assignees change
                                onUpdate(
                                    itemState.copy(
                                        assignedMemberIds = newAssignees,
                                        splitMode = "equal",
                                        percentages = equalPercentages(newAssignees),
                                        amounts = emptyMap()
                                    )
                                )
                            }
                        )
                    }
                }
            }

            if (showErrors && assignees.isEmpty()) {
                Text(
                    "Select at least one person",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                )
            }

            if (assignees.isEmpty()) return@Column

            Spacer(modifier = Modifier.height(12.dp))

            // Split mode toggle
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                MoneeChip(
                    selected = itemState.splitMode == "equal",
                    onClick = {
                        onUpdate(
                            itemState.copy(
                                splitMode = "equal",
                                percentages = equalPercentages(assignees)
                            )
                        )
                    }
                ) { Text("Equal", fontSize = 13.sp) }
                MoneeChip(
                    selected = itemState.splitMode == "custom",
                    onClick = {
                        val pcts =
                            if (assignees.all { itemState.percentages.containsKey(it) }) itemState.percentages
                            else equalPercentages(assignees)
                        onUpdate(itemState.copy(splitMode = "custom", percentages = pcts))
                    }
                ) { Text("Percent", fontSize = 13.sp) }
                MoneeChip(
                    selected = itemState.splitMode == "amount",
                    onClick = {
                        // start from an equal split in RM; the user then adjusts the amounts
                        val amts =
                            if (assignees.all { itemState.amounts.containsKey(it) }) itemState.amounts
                            else equalAmounts(assignees, itemTotal)
                        onUpdate(itemState.copy(splitMode = "amount", amounts = amts))
                    }
                ) { Text("Amount", fontSize = 13.sp) }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (itemState.splitMode == "equal") {
                val equalPct = 100.0 / assignees.size
                val share = itemTotal / assignees.size
                assignees.forEach { memberId ->
                    val member = participants.find { it.id == memberId }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(member?.name ?: "")
                        Text(
                            "%.1f%%  RM %.2f".format(equalPct, share),
                            fontWeight = FontWeight.Medium,
                            color = MoneeAmber
                        )
                    }
                }
            } else if (itemState.splitMode == "amount") {
                val assigned = assignees.sumOf { itemState.amounts[it] ?: 0.0 }
                val remaining = itemTotal - assigned

                assignees.forEach { memberId ->
                    val member = participants.find { it.id == memberId }
                    val amt = itemState.amounts[memberId] ?: 0.0
                    val pct = if (itemTotal > 0) amt / itemTotal * 100.0 else 0.0
                    // The box being typed in keeps its own text (so "5." stays); the others follow the rebalanced values
                    val textValue =
                        if (editingId == memberId) editText else String.format(java.util.Locale.US, "%.2f", amt)

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(member?.name ?: "", modifier = Modifier.weight(1f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = textValue,
                                onValueChange = { newText ->
                                    if (newText.matches(DECIMAL_REGEX) && digitCount(newText) > MAX_AMOUNT_DIGITS) {
                                        shareError = "Max 12 digits"
                                    } else if (newText.matches(DECIMAL_REGEX)) {
                                        shareError = null
                                        if (editingId != memberId) {
                                            baseValues = assignees.associateWith { itemState.amounts[it] ?: 0.0 }
                                            editingId = memberId
                                        }
                                        editText = newText
                                        // the others share what is left of the item total
                                        val newAmts = rebalance(
                                            baseValues, assignees, memberId,
                                            newText.toDoubleOrNull() ?: 0.0, itemTotal
                                        )
                                        onUpdate(itemState.copy(amounts = itemState.amounts + newAmts))
                                    }
                                },
                                isError = editingId == memberId &&
                                        (editText.toDoubleOrNull() ?: 0.0) > itemTotal + 0.005,
                                modifier = Modifier
                                    .width(130.dp)
                                    .onFocusChanged { if (!it.isFocused && editingId == memberId) editingId = null },
                                prefix = { Text("RM ") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                shape = RoundedCornerShape(8.dp),
                                textStyle = TextStyle(fontSize = 14.sp),
                                colors = moneeFieldColors()
                            )
                            Text(
                                "%.1f%%".format(pct),
                                modifier = Modifier.width(52.dp),
                                textAlign = TextAlign.End,
                                fontSize = 13.sp,
                                color = MoneeMuted
                            )
                        }
                    }
                }

                shareError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(modifier = Modifier.height(4.dp))
                val ok = kotlin.math.abs(remaining) <= 0.01
                Text(
                    "Assigned: RM %.2f of RM %.2f".format(assigned, itemTotal),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ok) MoneeMuted else MaterialTheme.colorScheme.error
                )
                if (!ok) {
                    Text(
                        if (remaining > 0) "⚠️ RM %.2f still to assign".format(remaining)
                        else "⚠️ RM %.2f over the item total".format(-remaining),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else {
                val totalPct = assignees.sumOf { itemState.percentages[it] ?: 0.0 }

                assignees.forEach { memberId ->
                    val member = participants.find { it.id == memberId }
                    val pctValue = itemState.percentages[memberId] ?: 0.0
                    val amount = itemTotal * pctValue / 100.0
                    val textValue = if (editingId == memberId) editText else trimmedNumber(pctValue)

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(member?.name ?: "", modifier = Modifier.weight(1f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = textValue,
                                onValueChange = { newText ->
                                    if (newText.matches(DECIMAL_REGEX) && (newText.toDoubleOrNull() ?: 0.0) > MAX_PERCENT) {
                                        shareError = "Percentage cannot exceed 100%"
                                    } else if (newText.matches(DECIMAL_REGEX)) {
                                        shareError = null
                                        if (editingId != memberId) {
                                            baseValues = assignees.associateWith { itemState.percentages[it] ?: 0.0 }
                                            editingId = memberId
                                        }
                                        editText = newText
                                        // the others share what is left of 100%
                                        val newPcts = rebalance(
                                            baseValues, assignees, memberId,
                                            newText.toDoubleOrNull() ?: 0.0, 100.0
                                        )
                                        onUpdate(itemState.copy(percentages = itemState.percentages + newPcts))
                                    }
                                },
                                isError = editingId == memberId && (editText.toDoubleOrNull() ?: 0.0) > 100.0,
                                modifier = Modifier
                                    .width(100.dp)
                                    .onFocusChanged { if (!it.isFocused && editingId == memberId) editingId = null },
                                suffix = { Text("%") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                shape = RoundedCornerShape(8.dp),
                                textStyle = TextStyle(fontSize = 14.sp),
                                colors = moneeFieldColors()
                            )
                            Text(
                                "RM %.2f".format(amount),
                                modifier = Modifier.width(80.dp),
                                textAlign = TextAlign.End,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                shareError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(modifier = Modifier.height(4.dp))
                val ok = totalPct in 99.9..100.1
                Text(
                    "Total: %.1f%%".format(totalPct),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ok) MoneeMuted else MaterialTheme.colorScheme.error
                )
                if (!ok) {
                    Text(
                        "⚠️ Total should equal 100%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

// ==========================================
// PREVIEW (the full screen needs a ViewModel, so preview the pieces)
// ==========================================
@Preview(showBackground = true, name = "Participants chips")
@Composable
fun ParticipantsChipsPreview() {
    MiniProjectTheme {
        WrapParticipantsChips(
            listOf(
                TempParticipant("m_1", "You", true, "1"),
                TempParticipant("n_1", "Aisyah", false)
            )
        )
    }
}
