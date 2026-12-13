package com.example.miniproject.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.miniproject.MoneeTab
import com.example.miniproject.screen.management.*
import com.example.miniproject.ui.theme.moneeBackground
import com.example.miniproject.viewmodel.ExpenseViewModel
import com.example.miniproject.offline.DefaultCategories
import com.example.miniproject.offline.OfflineStatus
import com.example.miniproject.offline.OfflineSync
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// Each NavGraph destination opens one management page with its own standard app bar.
@Composable
fun BudgetScreen(userId: String?, onBack: () -> Unit, onManageExpenses: () -> Unit) {
    FinanceManagementScreen(userId, MoneeTab.BUDGET, onBack)
}

@Composable
fun SavingsScreen(userId: String?, onBack: () -> Unit) {
    FinanceManagementScreen(userId, MoneeTab.SAVINGS, onBack)
}

@Composable
fun FinancialReportScreen(
    userId: String?,
    onBack: () -> Unit,
    onHome: () -> Unit = onBack,
    onAdd: () -> Unit = {},
    onSplitBill: () -> Unit = {},
    onProfile: () -> Unit = {},
) {
    FinanceManagementScreen(
        userId,
        MoneeTab.ANALYTICS,
        onBack,
        onHome,
        onAdd,
        onSplitBill,
        onProfile,
    )
}

@Composable
private fun FinanceManagementScreen(
    userId: String?,
    initialTab: MoneeTab,
    onBack: () -> Unit,
    onHome: () -> Unit = onBack,
    onAdd: () -> Unit = {},
    onSplitBill: () -> Unit = {},
    onProfile: () -> Unit = {},
) {
    val budget: BudgetViewModel = viewModel(key = "management-budget-$userId")
    val savings: SavingsViewModel = viewModel(key = "management-savings-$userId")
    val reports: FinancialReportViewModel = viewModel(key = "management-reports-$userId")
    val categoriesViewModel: ExpenseViewModel = viewModel(key = "shared-categories-$userId")
    val serverCategories by categoriesViewModel.categories.collectAsState()
    val categories = serverCategories.ifEmpty { DefaultCategories.list }
    val isLoadingCategories by categoriesViewModel.isLoadingCategories.collectAsState()
    val online by OfflineSync.isOnline.collectAsState()
    var showAddBudget by rememberSaveable { mutableStateOf(false) }
    var showAddGoal by rememberSaveable { mutableStateOf(false) }
    var showCreateChallenge by rememberSaveable { mutableStateOf(false) }
    var showCategoryInsights by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    remember { OfflineSync.init(context); true }
    val message: (String) -> Unit = { text ->
        scope.launch { snackbar.showSnackbar(text) }
        Unit
    }
    LaunchedEffect(userId, refresh) {
        error = null
        runCatching {
                requireNotNull(userId) { "Please sign in to manage your finances." }
                // Fetch independent Supabase data in parallel while the page stays visible.
                coroutineScope {
                    awaitAll(
                        async { budget.load() },
                        async { savings.load() },
                        async { reports.load() },
                    )
                }
                reports.currentUserName = savings.currentUserName
            }
            .onFailure { error = it.message ?: "Unable to load your account." }
        error?.let { message ->
            if (
                snackbar.showSnackbar(message, actionLabel = "Retry") ==
                    SnackbarResult.ActionPerformed
            ) {
                refresh++
            }
        }
    }
    LaunchedEffect(userId) { categoriesViewModel.loadCategories(userId) }
    Box(Modifier.fillMaxSize().moneeBackground()) {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            snackbarHost = {
                SnackbarHost(snackbar) { snackbarData ->
                    Snackbar(
                        snackbarData = snackbarData,
                        containerColor = androidx.compose.ui.graphics.Color(0xFFE9E8F2),
                        contentColor = Color(0xFF202020),
                        actionColor = Color(0xFF6E5A00),
                        shape = RoundedCornerShape(24.dp),
                    )
                }
            },
            bottomBar = {
                if (initialTab == MoneeTab.ANALYTICS && !showCategoryInsights) {
                    DashboardBottomBar(
                        selectedTab = 1,
                        onTabSelected = { tab ->
                            when (tab) {
                                0 -> onHome()
                                2 -> onSplitBill()
                                3 -> onProfile()
                            }
                        },
                        onAdd = onAdd,
                    )
                }
            },
            topBar = {
                if (!(initialTab == MoneeTab.SAVINGS && showCreateChallenge)) {
                    Row(
                    modifier =
                        Modifier.statusBarsPadding().fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    ) {
                    IconButton(
                        onClick = {
                            when {
                                showAddBudget -> showAddBudget = false
                                showAddGoal -> showAddGoal = false
                                showCategoryInsights -> showCategoryInsights = false
                                else -> onBack()
                            }
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MoneeColors.InkDark,
                        )
                    }
                    Text(
                        text =
                            when {
                                showAddBudget -> "Add Budget"
                                showAddGoal -> "Add Goal"
                                showCategoryInsights -> "Category Insights"
                                else ->
                                    when (initialTab) {
                                        MoneeTab.BUDGET -> "Budget Management"
                                        MoneeTab.SAVINGS -> "Savings Management"
                                        MoneeTab.ANALYTICS -> "Analytics & Reports"
                                    }
                            },
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneeColors.InkDark,
                    )
                    Spacer(Modifier.width(48.dp))
                    }
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                OfflineStatus(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
                Box(Modifier.fillMaxSize().weight(1f)) {
                    when (initialTab) {
                    MoneeTab.BUDGET ->
                        if (showAddBudget) {
                            AddBudgetScreen(
                                vm = budget,
                                userId = userId,
                                categories = categories,
                                isLoadingCategories = isLoadingCategories,
                                categoryViewModel = categoriesViewModel,
                                onBack = { showAddBudget = false },
                                showMessage = message,
                            )
                        } else {
                            BudgetManagementScreen(
                                vm = budget,
                                categories = categories,
                                isOffline = !online,
                                showMessage = message,
                                onAddBudget = { showAddBudget = true },
                            )
                        }
                    MoneeTab.SAVINGS ->
                        if (showAddGoal) {
                            AddSavingsGoalScreen(
                                vm = savings,
                                onBack = { showAddGoal = false },
                                showMessage = message,
                            )
                        } else {
                            SavingsManagementScreen(
                                vm = savings,
                                isOffline = !online,
                                showMessage = message,
                                onAddGoal = { showAddGoal = true },
                                onCreateChallengeScreenChange = { showCreateChallenge = it },
                            )
                        }
                    MoneeTab.ANALYTICS ->
                        if (showCategoryInsights) {
                            CategoryInsightsScreen(
                                vm = reports,
                                budgets = budget.budgets,
                            )
                        } else {
                            AnalyticsReportsScreen(
                                reports,
                                budget.budgets,
                                savings.savingsGoals,
                                message,
                                onViewAllCategories = { showCategoryInsights = true },
                            )
                        }
                    }
                }
            }
        }
    }
}
