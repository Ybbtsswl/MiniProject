package com.example.miniproject

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.miniproject.repository.AuthRepository
import com.example.miniproject.notification.BudgetNotificationScheduler
import com.example.miniproject.notification.SavingsInvitationNotifier
import com.example.miniproject.screen.*
import com.example.miniproject.screen.auth.AuthScreen
import com.example.miniproject.screen.auth.RegistrationOtpScreen
import com.example.miniproject.screen.auth.ForgotPasswordScreen
import com.example.miniproject.screen.onboarding.OnboardingRoute
import com.example.miniproject.viewmodel.SplitBillViewModel
import com.example.miniproject.offline.OfflineSync
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.launch
import android.net.Uri


sealed class Screen(val route: String) {
    object Startup : Screen("startup")
    object Onboarding : Screen("onboarding")
    object Auth : Screen("auth/{isRegister}") {
        fun createRoute(isRegister: Boolean) = "auth/$isRegister"
    }
    object RegistrationOtp : Screen("registration_otp/{email}/{name}") {
        fun createRoute(email: String, name: String) =
            "registration_otp/${Uri.encode(email)}/${Uri.encode(name)}"
    }
    object ForgotPassword : Screen("forgot_password")
    object Dashboard : Screen("dashboard")
    object Income : Screen("income")
    object AllIncome : Screen("all_income/{month}") {
        fun createRoute(month: String) = "all_income/$month"
    }
    object Expense : Screen("expense")
    object AllExpenses : Screen("all_expenses")
    object AllTransactions : Screen("all_transactions")
    object Budget : Screen("budget")
    object Savings : Screen("savings")
    object Reports : Screen("reports")
    object AddTransaction : Screen("add_transaction/{userId}?income={income}") {
        fun createRoute(userId: String, income: Boolean = false) =
            "add_transaction/$userId?income=$income"
    }
    object SplitBill : Screen("split_bill/{userId}") {
        fun createRoute(userId: String) = "split_bill/$userId"
    }
    object AllSplitBills : Screen("all_split_bills/{userId}") {
        fun createRoute(userId: String) = "all_split_bills/$userId"
    }
    object AddSplitBill : Screen("add_split_bill/{userId}") {
        fun createRoute(userId: String) = "add_split_bill/$userId"
    }
    object EditSplitBill : Screen("edit_split_bill/{userId}/{billId}") {
        fun createRoute(userId: String, billId: String) = "edit_split_bill/$userId/$billId"
    }
    object SplitBillDetail : Screen("split_bill_detail/{billId}") {
        fun createRoute(billId: String) = "split_bill_detail/$billId"
    }
}

// Shared management tabs live with the app routes so navigation has one source of truth.
enum class MoneeTab(val label: String) {
    BUDGET("Budget"),
    SAVINGS("Savings"),
    ANALYTICS("Analytics"),
}

// Safe "back": pressing back (or the on-screen arrow) many times quickly used to call
// popBackStack() again while the previous screen was still animating out, which could pop
// the root screen and leave the app on a blank screen or crash it.
// Only go back when the current screen is fully shown AND there is a screen to go back to.
private fun NavHostController.safeBack() {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED &&
        previousBackStackEntry != null
    ) {
        popBackStack()
    }
}

@Composable
fun AppNavHost(
    navController: NavHostController,
    supabaseClient: SupabaseClient,
    modifier: Modifier = Modifier,
    startDestination: String = Screen.Startup.route
) {
    val splitBillViewModel: SplitBillViewModel = viewModel()

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier
    ) {
        composable(Screen.Startup.route) {
            // Supabase Auth persists the session on the device. Check it before
            // showing onboarding so returning users go straight to the dashboard.
            LaunchedEffect(Unit) {
                val destination = if (supabaseClient.auth.currentSessionOrNull() != null) {
                    Screen.Dashboard.route
                } else {
                    // A logged-out user should always see the login/register
                    // screen, including after an app restart.
                    Screen.Auth.createRoute(isRegister = false)
                }

                navController.navigate(destination) {
                    popUpTo(Screen.Startup.route) { inclusive = true }
                }
            }

            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        composable(Screen.Onboarding.route) {
            OnboardingRoute(
                onFinished = {
                    navController.navigate(Screen.Auth.createRoute(isRegister = true)) {
                        popUpTo(Screen.Onboarding.route) { inclusive = true }
                    }
                }
            )
        }

        composable(
            route = Screen.Auth.route,
            arguments = listOf(
                navArgument("isRegister") { type = NavType.BoolType; defaultValue = false }
            )
        ) { backStackEntry ->
            val isRegister = backStackEntry.arguments?.getBoolean("isRegister") ?: false
            val authRepository = remember { AuthRepository() }
            AuthScreen(
                isRegister = isRegister,
                onModeChange = { },
                onSuccess = {
                    navController.navigate(Screen.Dashboard.route) {
                        popUpTo(Screen.Auth.route) { inclusive = true }
                    }
                },
                onForgotPassword = {
                    navController.navigate(Screen.ForgotPassword.route)
                },
                onRegistrationOtpRequired = { email, name ->
                    navController.navigate(Screen.RegistrationOtp.createRoute(email, name))
                },
                onAuthenticate = { request ->
                    authRepository.authenticate(request)
                }
            )
        }

        composable(Screen.ForgotPassword.route) {
            val authRepository = remember { AuthRepository() }
            ForgotPasswordScreen(
                onRequestOtp = { email -> authRepository.requestPasswordRecovery(email) },
                onVerifyOtp = { email, token -> authRepository.verifyRecoveryOtp(email, token) },
                onUpdatePassword = { password -> authRepository.updateRecoveredPassword(password) },
                onCompleted = {
                    navController.navigate(Screen.Auth.createRoute(false)) {
                        popUpTo(Screen.ForgotPassword.route) { inclusive = true }
                    }
                },
                onBack = { navController.safeBack() }
            )
        }

        composable(
            route = Screen.RegistrationOtp.route,
            arguments = listOf(
                navArgument("email") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val email = Uri.decode(backStackEntry.arguments?.getString("email").orEmpty())
            val name = Uri.decode(backStackEntry.arguments?.getString("name").orEmpty())
            val authRepository = remember { AuthRepository() }

            RegistrationOtpScreen(
                email = email,
                onVerify = { token -> authRepository.verifyRegistrationOtp(email, token, name) },
                onResend = { authRepository.resendRegistrationOtp(email) },
                onVerified = {
                    navController.navigate(Screen.Auth.createRoute(false)) {
                        popUpTo(Screen.Auth.route) { inclusive = true }
                    }
                },
                // Return to the existing registration screen so its entered fields remain.
                onBack = { navController.safeBack() }
            )
        }

        composable(Screen.Dashboard.route) { dashboardEntry ->
            val userId = supabaseClient.auth.currentUserOrNull()?.id ?: OfflineSync.offlineUserId()
            val context = LocalContext.current
            LaunchedEffect(userId) {
                userId?.let { BudgetNotificationScheduler.checkNow(context, it) }
            }
            val requestedTab by
            dashboardEntry.savedStateHandle
                .getStateFlow("dashboard_tab", 0)
                .collectAsState()
            val scope = rememberCoroutineScope()
            val signOut: () -> Unit = {
                scope.launch {
                    try {
                        // Supabase may throw while offline, but logout must
                        // still finish locally and return to the login screen.
                        supabaseClient.auth.signOut()
                    } catch (_: Exception) {
                        // The remote session can be cleared when connectivity
                        // returns; the local app session is cleared below.
                    } finally {
                        OfflineSync.clearOfflineLogin()
                        SavingsInvitationNotifier.cancel(context)
                        navController.navigate(Screen.Auth.createRoute(false)) {
                            popUpTo(Screen.Dashboard.route) { inclusive = true }
                        }
                    }
                }
            }

            DashboardScreen(
                userId = userId,
                initialTab = requestedTab,
                onAdd = {
                    userId?.let { navController.navigate(Screen.AddTransaction.createRoute(it)) }
                },
                onAddIncome = {
                    navController.navigate(Screen.Income.route)
                },
                onExpense = {
                    navController.navigate(Screen.Expense.route)
                },
                onSplitBill = {
                    userId?.let { navController.navigate(Screen.SplitBill.createRoute(it)) }
                },
                onBudget = {
                    navController.navigate(Screen.Budget.route)
                },
                onSavings = { navController.navigate(Screen.Savings.route) },
                onReports = { navController.navigate(Screen.Reports.route) },
                onDashboardTabChanged = { tab ->
                    dashboardEntry.savedStateHandle["dashboard_tab"] = tab
                },
                onAddSplitBill = {
                    userId?.let { navController.navigate(Screen.AddSplitBill.createRoute(it)) }
                },
                onSeeAllTransactions = {
                    navController.navigate(Screen.AllTransactions.route)
                },
                onBillClick = { billId ->
                    navController.navigate(Screen.SplitBillDetail.createRoute(billId))
                },
                onSignOut = signOut
            )
        }

        composable(Screen.Expense.route) {
            val userId = supabaseClient.auth.currentUserOrNull()?.id
            ExpenseScreen(
                userId = userId,
                onBack = { navController.safeBack() },
                onAddClick = {
                    userId?.let { navController.navigate(Screen.AddTransaction.createRoute(it)) }
                },
                onSeeAllClick = {
                    navController.navigate(Screen.AllExpenses.route)
                }
            )
        }

        composable(Screen.Income.route) {
            val userId = supabaseClient.auth.currentUserOrNull()?.id
            if (userId != null) {
                IncomeScreen(
                    userId = userId,
                    onBack = { navController.safeBack() },
                    onSeeAll = { month -> navController.navigate(Screen.AllIncome.createRoute(month)) },
                    onAddIncome = {
                        navController.navigate(Screen.AddTransaction.createRoute(userId, income = true))
                    }
                )
            }
        }

        composable(
            route = Screen.AllIncome.route,
            arguments = listOf(navArgument("month") { type = NavType.StringType })
        ) { backStackEntry ->
            val userId = supabaseClient.auth.currentUserOrNull()?.id
            val month = backStackEntry.arguments?.getString("month") ?: java.time.YearMonth.now().toString()
            if (userId != null) {
                AllIncomeScreen(
                    userId = userId,
                    initialMonth = month,
                    onBack = { navController.safeBack() },
                    onAddIncome = {
                        navController.navigate(Screen.AddTransaction.createRoute(userId, income = true))
                    }
                )
            }
        }

        composable(Screen.AllExpenses.route) {
            AllExpensesScreen(
                userId = supabaseClient.auth.currentUserOrNull()?.id,
                onBack = { navController.safeBack() }
            )
        }

        composable(Screen.AllTransactions.route) {
            val userId = supabaseClient.auth.currentUserOrNull()?.id
            AllTransactionsScreen(
                userId = userId,
                onBack = { navController.safeBack() },
                onAddTransaction = {
                    userId?.let { navController.navigate(Screen.AddTransaction.createRoute(it)) }
                }
            )
        }

        composable(Screen.Budget.route) {
            BudgetScreen(
                userId = supabaseClient.auth.currentUserOrNull()?.id,
                onBack = { navController.safeBack() },
                onManageExpenses = { navController.navigate(Screen.Expense.route) }
            )
        }

        composable(Screen.Savings.route) {
            SavingsScreen(
                userId = supabaseClient.auth.currentUserOrNull()?.id,
                onBack = { navController.safeBack() }
            )
        }

        composable(Screen.Reports.route) {
            fun returnToDashboard(tab: Int) {
                runCatching {
                    navController
                        .getBackStackEntry(Screen.Dashboard.route)
                        .savedStateHandle["dashboard_tab"] = tab
                }
                if (!navController.popBackStack(Screen.Dashboard.route, inclusive = false)) {
                    navController.navigate(Screen.Dashboard.route)
                }
            }

            val userId = supabaseClient.auth.currentUserOrNull()?.id
            FinancialReportScreen(
                userId = userId,
                onBack = { navController.safeBack() },
                onHome = { returnToDashboard(0) },
                onAdd = {
                    userId?.let { navController.navigate(Screen.AddTransaction.createRoute(it)) }
                },
                onSplitBill = { returnToDashboard(2) },
                onProfile = { returnToDashboard(3) },
            )
        }

        composable(
            route = Screen.AddTransaction.route,
            arguments = listOf(
                navArgument("userId") { type = NavType.StringType },
                navArgument("income") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val userId = backStackEntry.arguments?.getString("userId")!!
            AddTransactionScreen(
                userId = userId,
                onBack = { navController.safeBack() },
                onSaveSuccess = { navController.safeBack() },
                initialIsExpense = backStackEntry.arguments?.getBoolean("income") != true
            )
        }

        composable(
            route = Screen.AddSplitBill.route,
            arguments = listOf(navArgument("userId") { type = NavType.StringType })
        ) { backStackEntry ->
            val userId = backStackEntry.arguments?.getString("userId")!!

            AddSplitBillScreen(
                userId = userId,
                viewModel = splitBillViewModel,
                onBack = { navController.safeBack() },
                onSuccess = {
                    splitBillViewModel.loadBills(userId)   // so the new bill shows in the list
                    navController.safeBack()
                }
            )
        }

        composable(
            route = Screen.SplitBill.route,
            arguments = listOf(
                navArgument("userId") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val userId = backStackEntry.arguments?.getString("userId")!!

            LaunchedEffect(userId) {
                splitBillViewModel.loadGroups(userId)
            }

            SplitBillScreen(
                userId = userId,
                viewModel = splitBillViewModel,
                onBillClick = { billId ->
                    navController.navigate(Screen.SplitBillDetail.createRoute(billId))
                },
                onCreateClick = {
                    navController.navigate(Screen.AddSplitBill.createRoute(userId))
                },
                onBack = { navController.safeBack() },
                onSeeAllClick = {
                    navController.navigate(Screen.AllSplitBills.createRoute(userId))
                }
            )
        }

        composable(
            route = Screen.AllSplitBills.route,
            arguments = listOf(
                navArgument("userId") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val userId = backStackEntry.arguments?.getString("userId")!!

            AllSplitBillsScreen(
                userId = userId,
                viewModel = splitBillViewModel,
                onBillClick = { billId ->
                    navController.navigate(Screen.SplitBillDetail.createRoute(billId))
                },
                onBack = { navController.safeBack() }
            )
        }

        composable(
            route = Screen.EditSplitBill.route,
            arguments = listOf(
                navArgument("userId") { type = NavType.StringType },
                navArgument("billId") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val userId = backStackEntry.arguments?.getString("userId")!!
            val billId = backStackEntry.arguments?.getString("billId")!!

            AddSplitBillScreen(
                userId = userId,
                viewModel = splitBillViewModel,
                editBillId = billId,
                onBack = { navController.safeBack() },
                onSuccess = {
                    splitBillViewModel.loadBills(userId)
                    navController.previousBackStackEntry?.savedStateHandle?.set("refresh_bill", true)
                    navController.safeBack()   // back to the detail screen
                }
            )
        }

        composable(
            route = Screen.SplitBillDetail.route,
            arguments = listOf(
                navArgument("billId") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val billId = backStackEntry.arguments?.getString("billId")!!
            val userId = supabaseClient.auth.currentUserOrNull()?.id
            val scope = rememberCoroutineScope()
            val uiState by splitBillViewModel.uiState.collectAsState()

            var detailData by remember { mutableStateOf<SplitBillViewModel.BillDetailData?>(null) }
            var isLoading by remember { mutableStateOf(true) }
            var loadError by remember { mutableStateOf<String?>(null) }

            fun reload(refreshList: Boolean) {
                scope.launch {
                    splitBillViewModel.loadBillDetail(billId)
                        .onSuccess { detailData = it; loadError = null }
                        .onFailure { loadError = it.message ?: "Failed to load bill" }
                    isLoading = false
                    if (refreshList && userId != null) splitBillViewModel.loadBills(userId)
                }
            }

            LaunchedEffect(billId) { reload(refreshList = false) }

            // coming back from the edit screen: reload so the saved changes show
            val refreshFlag by backStackEntry.savedStateHandle
                .getStateFlow("refresh_bill", false).collectAsState()
            LaunchedEffect(refreshFlag) {
                if (refreshFlag) {
                    reload(refreshList = false)
                    backStackEntry.savedStateHandle["refresh_bill"] = false
                }
            }

            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                detailData != null -> {
                    val data = detailData!!
                    SplitBillDetailScreen(
                        splitBill = data.bill,
                        members = data.members,
                        items = data.items,
                        allocations = data.allocations,
                        currentUserId = userId ?: "",
                        errorMessage = uiState.error,
                        onBack = { navController.safeBack() },
                        onEdit = {
                            userId?.let { navController.navigate(Screen.EditSplitBill.createRoute(it, billId)) }
                        },
                        onDelete = {
                            if (userId != null) {
                                splitBillViewModel.deleteBill(billId, userId, java.time.LocalDate.now()) {
                                    navController.safeBack()
                                }
                            }
                        },
                        onSettleMember = { memberId ->
                            splitBillViewModel.settleMember(billId, memberId, userId) {
                                reload(refreshList = true)
                            }
                        },
                        onSettleBill = {
                            splitBillViewModel.settleWholeBill(billId) {
                                reload(refreshList = true)
                            }
                        }
                    )
                }
                else -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.Text(loadError ?: "Bill not found")
                    }
                }
            }
        }
    }
}
