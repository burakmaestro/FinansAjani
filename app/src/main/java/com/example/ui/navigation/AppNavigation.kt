package com.example.ui.navigation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.core.di.AppContainer
import com.example.ui.ai.AIChatScreen
import com.example.ui.ai.AIChatViewModel
import com.example.ui.accounts.AccountsScreen
import com.example.ui.accounts.AccountsViewModel
import com.example.ui.advisor.DebtAdvisorScreen
import com.example.ui.advisor.DebtAdvisorViewModel
import com.example.ui.analysis.AnalysisScreen
import com.example.ui.analysis.AnalysisViewModel
import com.example.ui.common.rememberAppWindowSizeClass
import com.example.ui.common.isExpanded
import com.example.ui.common.simpleFactory
import com.example.ui.dashboard.DashboardScreen
import com.example.ui.dashboard.DashboardViewModel
import com.example.ui.debts.CardDetailScreen
import com.example.ui.debts.CardDetailViewModel
import com.example.ui.debts.DebtsScreen
import com.example.ui.debts.DebtsViewModel
import com.example.ui.debts.LoanDetailScreen
import com.example.ui.debts.LoanDetailViewModel
import com.example.ui.tools.ImportAndAuditScreen
import com.example.ui.tools.ImportAndAuditViewModel
import com.example.ui.transactions.AddTransactionScreen
import com.example.ui.transactions.AddTransactionViewModel
import com.example.ui.transactions.TransactionsScreen
import com.example.ui.transactions.TransactionsViewModel

private object Routes {
    const val DASHBOARD = "dashboard"
    const val ACCOUNTS = "accounts"
    const val TRANSACTIONS = "transactions"
    const val ADD_TRANSACTION = "transactions/add"
    const val DEBTS = "debts"
    const val CARD_DETAIL = "debts/card/{cardId}"
    const val LOAN_DETAIL = "debts/loan/{loanId}"
    const val ANALYSIS = "analysis"
    const val IMPORT_AND_AUDIT = "tools/import_audit"
    const val DEBT_ADVISOR = "advisor"
    const val AI_ASSISTANT = "ai_assistant"

    fun cardDetail(cardId: Long) = "debts/card/$cardId"
    fun loanDetail(loanId: Long) = "debts/loan/$loanId"
}

private data class BottomItem(val route: String, val label: String, val icon: ImageVector)

private val bottomItems = listOf(
    BottomItem(Routes.DASHBOARD, "Özet", Icons.Filled.Dashboard),
    BottomItem(Routes.ACCOUNTS, "Hesaplar", Icons.Filled.AccountBalance),
    BottomItem(Routes.TRANSACTIONS, "İşlemler", Icons.Filled.SwapHoriz),
    BottomItem(Routes.DEBTS, "Borçlar", Icons.Filled.CreditCard),
    BottomItem(Routes.ANALYSIS, "Analiz", Icons.Filled.Analytics),
    BottomItem(Routes.AI_ASSISTANT, "AI", Icons.Filled.AutoAwesome),
)

@Composable
fun AppNavigation(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val topLevelRoutes = bottomItems.map { it.route }.toSet()
    val windowSize = rememberAppWindowSizeClass()
    val isTablet = windowSize.isExpanded()
    val showTopLevelNav = currentRoute == null || currentRoute in topLevelRoutes

    val navHostContent = @Composable { paddingPadding: PaddingValues ->
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.padding(paddingPadding),
        ) {
            composable(Routes.DASHBOARD) {
                val vm: DashboardViewModel = viewModel(
                    factory = simpleFactory {
                        DashboardViewModel(
                            container.accountRepository,
                            container.debtRepository,
                            container.transactionRepository,
                        )
                    }
                )
                DashboardScreen(vm)
            }
            composable(Routes.ACCOUNTS) {
                val vm: AccountsViewModel = viewModel(
                    factory = simpleFactory { AccountsViewModel(container.accountRepository) }
                )
                AccountsScreen(vm)
            }
            composable(Routes.TRANSACTIONS) {
                val vm: TransactionsViewModel = viewModel(
                    factory = simpleFactory { TransactionsViewModel(container.transactionRepository) }
                )
                TransactionsScreen(vm, onAddClick = { navController.navigate(Routes.ADD_TRANSACTION) })
            }
            composable(Routes.ADD_TRANSACTION) {
                val vm: AddTransactionViewModel = viewModel(
                    factory = simpleFactory {
                        AddTransactionViewModel(
                            container.transactionRepository,
                            container.accountRepository,
                            container.debtRepository,
                        )
                    }
                )
                AddTransactionScreen(vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.DEBTS) {
                val vm: DebtsViewModel = viewModel(
                    factory = simpleFactory { DebtsViewModel(container.debtRepository) }
                )
                DebtsScreen(
                    viewModel = vm,
                    onLoanClick = { loanId -> navController.navigate(Routes.loanDetail(loanId)) },
                    onCardClick = { cardId -> navController.navigate(Routes.cardDetail(cardId)) },
                )
            }
            composable(
                route = Routes.CARD_DETAIL,
                arguments = listOf(navArgument("cardId") { type = NavType.LongType }),
            ) { entry ->
                val cardId = entry.arguments?.getLong("cardId") ?: return@composable
                val vm: CardDetailViewModel = viewModel(
                    factory = simpleFactory {
                        CardDetailViewModel(
                            cardId = cardId,
                            debtRepository = container.debtRepository,
                            transactionRepository = container.transactionRepository,
                        )
                    }
                )
                CardDetailScreen(viewModel = vm, onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.LOAN_DETAIL,
                arguments = listOf(navArgument("loanId") { type = NavType.LongType }),
            ) { entry ->
                val loanId = entry.arguments?.getLong("loanId") ?: return@composable
                val vm: LoanDetailViewModel = viewModel(
                    factory = simpleFactory {
                        LoanDetailViewModel(
                            loanId = loanId,
                            debtRepository = container.debtRepository,
                        )
                    }
                )
                LoanDetailScreen(viewModel = vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.ANALYSIS) {
                val vm: AnalysisViewModel = viewModel(
                    factory = simpleFactory {
                        AnalysisViewModel(
                            accountRepository = container.accountRepository,
                            debtRepository = container.debtRepository,
                            transactionRepository = container.transactionRepository,
                        )
                    }
                )
                AnalysisScreen(
                    viewModel = vm,
                    onOpenTools = { navController.navigate(Routes.IMPORT_AND_AUDIT) },
                    onOpenAdvisor = { navController.navigate(Routes.DEBT_ADVISOR) },
                )
            }
            composable(Routes.IMPORT_AND_AUDIT) {
                val vm: ImportAndAuditViewModel = viewModel(
                    factory = simpleFactory {
                        ImportAndAuditViewModel(
                            spreadsheetImportRepository = container.spreadsheetImportRepository,
                            auditLogRepository = container.auditLogRepository,
                            databaseBackupManager = container.databaseBackupManager,
                            database = container.database,
                            accountRepository = container.accountRepository,
                            debtRepository = container.debtRepository,
                            transactionRepository = container.transactionRepository,
                        )
                    }
                )
                ImportAndAuditScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.AI_ASSISTANT) {
                val vm: AIChatViewModel = viewModel(
                    factory = simpleFactory { AIChatViewModel(container.aiService) }
                )
                AIChatScreen(viewModel = vm)
            }
            composable(Routes.DEBT_ADVISOR) {
                val vm: DebtAdvisorViewModel = viewModel(
                    factory = simpleFactory {
                        DebtAdvisorViewModel(
                            accountRepository = container.accountRepository,
                            debtRepository = container.debtRepository,
                        )
                    }
                )
                DebtAdvisorScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                    onLoanClick = { loanId -> navController.navigate(Routes.loanDetail(loanId)) },
                    onCardClick = { cardId -> navController.navigate(Routes.cardDetail(cardId)) },
                )
            }
        }
    }

    Scaffold(
        bottomBar = {
            if (!isTablet && showTopLevelNav) {
                NavigationBar {
                    bottomItems.forEach { item ->
                        NavigationBarItem(
                            selected = currentRoute == item.route,
                            onClick = {
                                navController.navigate(item.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        if (isTablet && showTopLevelNav) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail {
                    bottomItems.forEach { item ->
                        NavigationRailItem(
                            selected = currentRoute == item.route,
                            onClick = {
                                navController.navigate(item.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label) },
                        )
                    }
                }
                navHostContent(PaddingValues(0.dp))
            }
        } else {
            navHostContent(innerPadding)
        }
    }
}
