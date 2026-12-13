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

            val financialSummary = buildFinancialSummaryString(accounts, loans, cards)
            val cacheKey = quotaManager.generateCacheKey(modelName, prompt, financialSummary)

            // 1. Check cache BEFORE quota acquisition
            val cachedResponse = quotaManager.getCachedResponse(cacheKey)
            if (cachedResponse != null) {
                return AIResult.Success(content = cachedResponse, isCached = true)
            }

            // 2. Acquire daily request quota token
            val acquired = quotaManager.tryAcquireRequest()
            if (!acquired) {
                return AIResult.QuotaExceeded("Günlük AI analiz kotasına ulaşıldı (Maksimum 10 istek/gün). Lütfen yarın tekrar deneyin.")
            }

            // 3. Construct prompt combining read-only data & user query
            val fullPrompt = """
                Sen bir kişisel finans danışmanısın. Yalnızca okuma yetkisine sahipsin.
                Kullanıcı verilerini veya hesaplarını değiştiremezsin.

                Mevcut Finansal Durum Özeti:
                $financialSummary

                Kullanıcı Sorusu:
                $prompt

                Lütfen kısa, net ve yapıcı finansal tavsiyeler sun.
            """.trimIndent()

            // 4. Remote API call via Firebase AI Logic SDK
            val response = generativeModel.generateContent(fullPrompt)
            val responseText = response.text

            if (responseText.isNullOrBlank()) {
                AIResult.Error("AI servisinden yanıt alınamadı.")
            } else {
                // 5. Cache response upon success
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
    ): String {
        val totalBalanceKurus = accounts.sumOf { it.currentBalanceKurus }
        val totalLoanPrincipalKurus = loans.sumOf { it.verifiedRemainingPrincipalKurus ?: 0L }
        val totalCardDebtKurus = cards.sumOf { it.totalDebtKurus }

        return String.format(
            Locale.US,
            "Aktif Hesap Sayısı: %d, Toplam Bakiye (Kuruş): %d | Aktif Kredi Sayısı: %d, Kalan Anapara (Kuruş): %d | Kredi Kartı Sayısı: %d, Toplam Borç (Kuruş): %d",
            accounts.size,
            totalBalanceKurus,
            loans.size,
            totalLoanPrincipalKurus,
            cards.size,
            totalCardDebtKurus,
        )
    }

    companion object {
        const val DEFAULT_MODEL_NAME = "gemini-2.5-flash"
    }
}
