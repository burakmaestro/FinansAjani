package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.core.rates.TaxParameters
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomSpreadsheetImportRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.LoanCategory
import com.example.domain.model.TransactionType
import com.example.ui.advisor.DebtAdvisorScreen
import com.example.ui.advisor.DebtAdvisorViewModel
import com.example.ui.analysis.AnalysisScreen
import com.example.ui.analysis.AnalysisViewModel
import com.example.ui.common.epochDayFromCivil
import com.example.ui.debts.CardDetailScreen
import com.example.ui.debts.CardDetailViewModel
import com.example.ui.debts.DebtsScreen
import com.example.ui.debts.DebtsViewModel
import com.example.ui.debts.LoanDetailScreen
import com.example.ui.debts.LoanDetailViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.ImportAndAuditScreen
import com.example.ui.tools.ImportAndAuditViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ComposeScreensUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var txRepo: RoomTransactionRepository
    private lateinit var importRepo: RoomSpreadsheetImportRepository
    private lateinit var auditRepo: RoomAuditLogRepository
    private val fixedClock = { 500_000L }
    private val nov2026Day = epochDayFromCivil(2026, 11, 15)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db, fixedClock)
        debtRepo = RoomDebtRepository(db, fixedClock)
        txRepo = RoomTransactionRepository(db, fixedClock)
        importRepo = RoomSpreadsheetImportRepository(db, fixedClock)
        auditRepo = RoomAuditLogRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `DebtsScreen switches tabs and displays loans and credit cards`() {
        runBlocking {
            debtRepo.createLoan(
                name = "Ev Kredisi",
                loanCategory = LoanCategory.MORTGAGE,
                openingVerifiedPrincipalKurus = 1_000_000L,
                openingPrincipalDateEpochDay = nov2026Day,
                monthlyInstallmentKurus = 100_000L,
                plannedInstallmentYearMonths = listOf("2026-11", "2026-12"),
            )
            debtRepo.createCreditCard(
                bankName = "Bonus Kart",
                cardLimitKurus = 500_000L,
                openingDebtKurus = 120_000L,
                openingDebtDateEpochDay = nov2026Day,
                availableLimitKurus = 380_000L,
            )
        }

        val vm = DebtsViewModel(debtRepo)
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                DebtsScreen(viewModel = vm, onLoanClick = {}, onCardClick = {})
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithText("Ev Kredisi").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Ev Kredisi").assertIsDisplayed()

        composeTestRule.onNodeWithTag("debts_tab_cards").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Bonus Kart").assertIsDisplayed()
    }

    @Test
    fun `CardDetailScreen renders key actions and precision states`() {
        val cardId = runBlocking {
            debtRepo.createCreditCard(
                bankName = "Axess",
                cardLimitKurus = 1_000_000L,
                openingDebtKurus = 250_000L,
                openingDebtDateEpochDay = nov2026Day,
                availableLimitKurus = 750_000L,
            ).id
        }

        val cardVm = CardDetailViewModel(cardId, debtRepo, txRepo, fixedClock)
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                CardDetailScreen(viewModel = cardVm, onBack = {})
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithText("Axess").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("verify_hold_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("add_statement_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("archive_card_button").assertIsDisplayed()
    }

    @Test
    fun `LoanDetailScreen renders early closure modes and hypothetical warning`() {
        val loanId = runBlocking {
            debtRepo.createLoan(
                name = "İhtiyaç",
                loanCategory = LoanCategory.PERSONAL_NEED,
                openingVerifiedPrincipalKurus = 300_000L,
                openingPrincipalDateEpochDay = nov2026Day,
                monthlyInstallmentKurus = 50_000L,
                plannedInstallmentYearMonths = listOf("2026-11"),
            ).id
        }

        val loanVm = LoanDetailViewModel(loanId, debtRepo, fixedClock)
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                LoanDetailScreen(viewModel = loanVm, onBack = {})
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithText("İhtiyaç").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("early_closure_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("closure_mode_strict").assertIsDisplayed()
        composeTestRule.onNodeWithTag("closure_mode_hypothetical").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Sözleşme erken kapamaya izin veriyor varsay").assertIsDisplayed()
    }

    @Test
    fun `AnalysisScreen displays cashflow summary and triggers advisor and tools navigation`() {
        runBlocking {
            val acc = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 400_000L, nov2026Day - 1)
            txRepo.recordTransaction(TransactionType.INCOME, "Maaş", "Gelir", 200_000L, nov2026Day, accountId = acc.id)
        }

        var openedTools = false
        var openedAdvisor = false
        val vm = AnalysisViewModel(accountRepo, debtRepo, txRepo, todayProvider = { nov2026Day })
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                AnalysisScreen(
                    viewModel = vm,
                    onOpenTools = { openedTools = true },
                    onOpenAdvisor = { openedAdvisor = true },
                )
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithText("Nakit Akışı ve Muhasebe Özeti").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("open_import_audit_button").performClick()
        composeTestRule.onNodeWithTag("open_debt_advisor_button").performClick()
        composeTestRule.onNodeWithTag("period_all_time").performClick()
        composeTestRule.waitForIdle()
        assertTrue(openedTools)
        assertTrue(openedAdvisor)
    }

    @Test
    fun `DebtAdvisorScreen displays recommendations, strategy comparison, and recurring rule dialog`() {
        runBlocking {
            val acc = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 300_000L, nov2026Day - 1)
            debtRepo.createCreditCard(
                bankName = "World",
                cardLimitKurus = 1_000_000L,
                openingDebtKurus = 100_000L,
                openingDebtDateEpochDay = nov2026Day - 1,
                availableLimitKurus = 900_000L,
                taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
                minPaymentRateBps = 2000,
                contractualInterestRateBps = 400,
            )
            debtRepo.createRecurringRule("Kira", TransactionType.CASH_EXPENSE, "Konut", 50_000L, 5, accountId = acc.id)
        }

        val vm = DebtAdvisorViewModel(accountRepo, debtRepo, todayProvider = { nov2026Day })
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                DebtAdvisorScreen(viewModel = vm, onBack = {}, onLoanClick = {}, onCardClick = {})
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithText("Avantajlı Ödeme Önerileri").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("extra_budget_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("debt_advisor_list").performScrollToNode(hasTestTag("add_recurring_rule_button"))
        composeTestRule.onNodeWithTag("add_recurring_rule_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Yeni Düzenli Gelir/Gider").assertIsDisplayed()
        composeTestRule.onNodeWithText("Vazgeç").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `ImportAndAuditScreen requires confirmation checkbox before CSV commit and verifies audit chain`() {
        val vm = ImportAndAuditViewModel(
            spreadsheetImportRepository = importRepo,
            auditLogRepository = auditRepo,
            clockMillis = fixedClock,
            todayProvider = { nov2026Day },
            accountRepository = accountRepo,
            debtRepository = debtRepo,
            transactionRepository = txRepo,
        )
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                ImportAndAuditScreen(viewModel = vm, onBack = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("fill_sample_csv_button").performClick()
        composeTestRule.onNodeWithTag("prepare_csv_preview_button").performScrollTo().performClick()
        composeTestRule.waitUntil(5_000) {
            vm.importState.value.preview != null
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("import_audit_list").performScrollToNode(hasTestTag("import_preview_card"))
        composeTestRule.onNodeWithText("İçe Aktarım Önizlemesi").assertIsDisplayed()

        composeTestRule.onNodeWithTag("import_audit_list").performScrollToNode(hasTestTag("commit_csv_import_button"))
        composeTestRule.onNodeWithTag("commit_csv_import_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("confirm_csv_checkbox").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("commit_csv_import_button").assertIsEnabled().performClick()

        composeTestRule.waitUntil(5_000) {
            vm.importState.value.committedBatch != null
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("import_audit_list").performScrollToNode(hasTestTag("import_committed_card"))
        composeTestRule.onNodeWithText("İçe Aktarım Tamamlandı").assertIsDisplayed()

        composeTestRule.onNodeWithTag("import_audit_list").performScrollToNode(hasTestTag("verify_audit_chain_button"))
        composeTestRule.onNodeWithTag("verify_audit_chain_button").performClick()
        composeTestRule.waitUntil(5_000) {
            vm.chainVerification.value != null
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("import_audit_list").performScrollToNode(hasTestTag("integrity_backup_scope"))
        composeTestRule.onNodeWithTag("integrity_backup_scope").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Geri").assertIsDisplayed()
    }

    @Test
    fun `LoanDetailScreen deletes unused loan after confirmation dialog while keeping archive button`() {
        val loanId = runBlocking {
            debtRepo.createLoan(
                name = "Silinecek Kredi",
                loanCategory = LoanCategory.PERSONAL_NEED,
                openingVerifiedPrincipalKurus = 200_000L,
                openingPrincipalDateEpochDay = nov2026Day,
                monthlyInstallmentKurus = 40_000L,
                plannedInstallmentYearMonths = listOf("2026-11"),
            ).id
        }
        var navigatedBack = false
        val loanVm = LoanDetailViewModel(loanId, debtRepo, fixedClock)
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                LoanDetailScreen(viewModel = loanVm, onBack = { navigatedBack = true })
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithText("Silinecek Kredi").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("archive_loan_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("delete_loan_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Krediyi Sil").assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_delete_loan_button").performClick()
        composeTestRule.waitUntil(5_000) { navigatedBack }
        assertNull(runBlocking { db.loanDao().getById(loanId) })
    }

    @Test
    fun `LoanDetailScreen blocks deleting loan with transactions and offers archive`() {
        val loanId = runBlocking {
            val acc = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 500_000L, nov2026Day - 1)
            val loan = debtRepo.createLoan(
                name = "Hareketli Kredi",
                loanCategory = LoanCategory.MORTGAGE,
                openingVerifiedPrincipalKurus = 800_000L,
                openingPrincipalDateEpochDay = nov2026Day - 1,
                monthlyInstallmentKurus = 80_000L,
                plannedInstallmentYearMonths = listOf("2026-11"),
            )
            txRepo.recordTransaction(
                type = TransactionType.LOAN_PAYMENT,
                title = "Taksit",
                category = "Kredi",
                amountKurus = 80_000L,
                effectiveDateEpochDay = nov2026Day,
                accountId = acc.id,
                loanId = loan.id,
            )
            loan.id
        }
        val loanVm = LoanDetailViewModel(loanId, debtRepo, fixedClock)
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                LoanDetailScreen(viewModel = loanVm, onBack = {})
            }
        }
        composeTestRule.waitUntil(5_000) {
            composeTestRule.onAllNodesWithText("Hareketli Kredi").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("delete_loan_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Kredi Silinemez").assertIsDisplayed()
        composeTestRule.onNodeWithTag("switch_to_archive_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Krediyi Arşivle").assertIsDisplayed()
        assertFalse(runBlocking { db.loanDao().getById(loanId) } == null)
    }
}
