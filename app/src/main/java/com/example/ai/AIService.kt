package com.example.ai

import com.example.core.ai.AiQuotaManager
import com.example.domain.model.Account
import com.example.domain.model.CreditCard
import com.example.domain.model.Loan
import com.example.domain.repository.AccountRepository
import com.example.domain.repository.DebtRepository
import com.example.domain.repository.TransactionRepository
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import kotlinx.coroutines.flow.first
import java.util.Locale

/**
 * Read-only financial analysis service backed by Firebase AI Logic (Gemini).
 *
 * Security & Data Protection Invariants:
 * 1. Read-only: No access to DAO or write methods on repositories.
 * 2. Quota-protected: Checks [AiQuotaManager.getCachedResponse] before acquiring daily quota.
 * 3. Rate-limited: Strictly acquires 1 quota token per remote request, max 10/day.
 * 4. Privacy: Financial details are never logged in plain text.
 */
class AIService(
    private val accountRepository: AccountRepository,
    private val debtRepository: DebtRepository,
    private val transactionRepository: TransactionRepository,
    private val quotaManager: AiQuotaManager,
    private val modelName: String = DEFAULT_MODEL_NAME,
    generativeModelOverride: GenerativeModel? = null,
) {
    private val generativeModel: GenerativeModel by lazy {
        generativeModelOverride ?: Firebase.ai.generativeModel(modelName)
    }

    sealed class AIResult {
        data class Success(val content: String, val isCached: Boolean) : AIResult()
        data class QuotaExceeded(val message: String) : AIResult()
        data class Error(val message: String, val cause: Throwable? = null) : AIResult()
    }

    suspend fun remainingRequestsToday(): Int = quotaManager.remainingRequestsToday()

    /**
     * Performs a read-only analysis of the current financial state.
     */
    suspend fun analyzeFinancialOverview(userPrompt: String): AIResult {
        val prompt = userPrompt.trim()
        if (prompt.isEmpty()) {
            return AIResult.Error("Analiz isteği boş olamaz.")
        }

        return try {
            // Read-only data collection from domain repositories (Flow.first())
            val accounts = accountRepository.observeActiveAccounts().first()
            val loans = debtRepository.observeActiveLoans().first()
            val cards = debtRepository.observeActiveCreditCards().first()
            val transactions = transactionRepository.observeAllTransactionsChronological().first()

            val financialSummary = buildFinancialSummaryString(accounts, loans, cards, transactions)
            val cacheKey = quotaManager.generateCacheKey(modelName, prompt, financialSummary)

            // 1. Check cache BEFORE quota acquisition
            val cachedResponse = quotaManager.getCachedResponse(cacheKey)
            if (cachedResponse != null) {
                return AIResult.Success(content = cachedResponse, isCached = true)
            }

            // 2. Acquire daily request quota token
            val reservationDate = quotaManager.acquireRequestReservation()
            if (reservationDate == null) {
                return AIResult.QuotaExceeded("Günlük AI analiz kotasına ulaşıldı (Maksimum 10 istek/gün). Lütfen yarın tekrar deneyin.")
            }

            // 3. Construct prompt combining read-only data & user query
            val fullPrompt = """
                Sen Finans Ajanı uygulamasının kişisel finans analiz asistanısın.
                Yalnızca aşağıdaki kayıtlı verilere dayan. Hesapları, borçları veya işlemleri değiştiremezsin.
                Bilinmeyen faiz, vergi, ekstre tutarı veya ödeme tarihini asla tahmin edip gerçekmiş gibi sunma.
                Veri eksikse bunu açıkça belirt ve hangi bilginin gerektiğini sor.
                Kuruş tutarlarını TL olarak yorumla; kesin hesaplama gerektiren konularda uygulamanın hesaplanmış değerlerini esas al.
                Çifte sayım yapma: kart harcaması ile kart borcunu veya kredi ödemesi ile kredi taksitini iki ayrı nakit gider gibi toplama.
                Yanıtlarını Türkçe, anlaşılır, kısa ve uygulanabilir ver. Öneri ile doğrulanmış bilgiyi birbirinden ayır.

                Kayıtlı Finansal Durum:
                $financialSummary

                Sohbet ve Kullanıcı Sorusu:
                $prompt
            """.trimIndent()

            // 4. Remote API call via Firebase AI Logic SDK.
            // A failed/cancelled request releases only its own reservation.
            val response = try {
                generativeModel.generateContent(fullPrompt)
            } catch (e: Exception) {
                try {
                    quotaManager.releaseRequest(reservationDate)
                } catch (releaseError: Exception) {
                    e.addSuppressed(releaseError)
                }
                if (e is kotlinx.coroutines.CancellationException) throw e
                return AIResult.Error("AI analizi sırasında bir ağ veya servis hatası oluştu.", e)
            }
            val responseText = response.text

            if (responseText.isNullOrBlank()) {
                quotaManager.releaseRequest()
                AIResult.Error("AI servisinden yanıt alınamadı.")
            } else {
                // A completed Gemini response consumes quota even if local caching fails.
                quotaManager.cacheResponse(cacheKey, responseText)
                AIResult.Success(content = responseText, isCached = false)
            }
        } catch (e: Exception) {
            // Controlled error handling without logging sensitive data
            AIResult.Error("AI analizi sırasında bir ağ veya servis hatası oluştu.", e)
        }
    }

    private fun buildFinancialSummaryString(
        accounts: List<Account>,
        loans: List<Loan>,
        cards: List<CreditCard>,
        transactions: List<com.example.domain.model.Transaction>,
    ): String {
        val totalBalanceKurus = accounts.sumOf { it.currentBalanceKurus }
        val verifiedLoans = loans.filter { it.verifiedRemainingPrincipalKurus != null }
        val totalLoanPrincipalKurus = verifiedLoans.sumOf { it.verifiedRemainingPrincipalKurus ?: 0L }
        val totalCardDebtKurus = cards.sumOf { it.totalDebtKurus }
        val recentTransactions = transactions.filterNot { it.isArchived }.takeLast(30)

        return buildString {
            appendLine("HESAPLAR")
            accounts.forEach { appendLine("- ${it.name}: ${formatTry(it.currentBalanceKurus)} TL") }
            appendLine("Toplam hesap bakiyesi: ${formatTry(totalBalanceKurus)} TL")
            appendLine()
            appendLine("KREDİLER")
            loans.forEach { loan ->
                val principal = loan.verifiedRemainingPrincipalKurus?.let { "${formatTry(it)} TL (doğrulanmış)" }
                    ?: loan.estimatedRemainingPrincipalKurus?.let { "${formatTry(it)} TL (tahmini)" }
                    ?: "Kalan anapara doğrulanmamış"
                appendLine("- ${loan.name}: $principal; aylık taksit ${formatTry(loan.monthlyInstallmentKurus)} TL; kalan ay: ${loan.remainingMonths}; faiz: ${loan.monthlyInterestRateBps?.let { "${it / 100.0}%" } ?: "bilinmiyor"}")
            }
            appendLine("Doğrulanmış kalan kredi anaparası toplamı: ${formatTry(totalLoanPrincipalKurus)} TL (${verifiedLoans.size}/${loans.size} kredide doğrulanmış)")
            appendLine()
            appendLine("KREDİ KARTLARI")
            cards.forEach { card ->
                appendLine("- ${card.bankName}: toplam borç ${formatTry(card.totalDebtKurus)} TL; kullanılabilir limit ${formatTry(card.availableLimitKurus)} TL; limit ${formatTry(card.cardLimitKurus)} TL; son ödeme günü: ${card.dueDay ?: "bilinmiyor"}; asgari oran: ${card.minPaymentRateBps?.let { "${it / 100.0}%" } ?: "bilinmiyor"}")
            }
            appendLine("Toplam kart borcu: ${formatTry(totalCardDebtKurus)} TL")
            appendLine()
            appendLine("SON 30 İŞLEM (kayıtlı kronolojik listeden)")
            recentTransactions.forEach { tx ->
                appendLine("- gün=${tx.effectiveDateEpochDay}; tür=${tx.type}; kategori=${tx.category}; açıklama=${tx.title}; tutar=${formatTry(tx.amountKurus)} TL; hassasiyet=${tx.breakdownPrecision}")
            }
            if (recentTransactions.isEmpty()) appendLine("Kayıtlı işlem bulunmuyor.")
        }
    }

    private fun formatTry(amountKurus: Long): String =
        "${amountKurus / 100},${(amountKurus % 100).toString().padStart(2, '0')}"

    companion object {
        const val DEFAULT_MODEL_NAME = "gemini-2.5-flash"
    }
}
