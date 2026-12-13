package com.example.ui.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AIService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AIChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
)

data class AIChatUiState(
    val messages: List<AIChatMessage> = listOf(
        AIChatMessage(1L, false, "Merhaba! Finansal durumunu hesapların, gelir-giderlerin ve borçların üzerinden değerlendirebilirim. Ne öğrenmek istersin?")
    ),
    val input: String = "",
    val isSending: Boolean = false,
    val remainingRequests: Int = 10,
    val error: String? = null,
)

class AIChatViewModel(
    private val aiService: AIService,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AIChatUiState())
    val uiState: StateFlow<AIChatUiState> = _uiState.asStateFlow()
    private var nextId = 2L

    init {
        refreshQuota()
    }

    fun updateInput(value: String) {
        _uiState.value = _uiState.value.copy(input = value, error = null)
    }

    fun refreshQuota() {
        viewModelScope.launch {
            runCatching { aiService.remainingRequestsToday() }
                .onSuccess { _uiState.value = _uiState.value.copy(remainingRequests = it) }
        }
    }

    fun sendMessage() {
        val current = _uiState.value
        val question = current.input.trim()
        if (question.isBlank() || current.isSending) return
        if (current.remainingRequests <= 0) {
            _uiState.value = current.copy(error = "Günlük AI istek hakkın doldu. Yarın tekrar deneyebilirsin.")
            return
        }

        val previousMessages = current.messages.takeLast(8)
        val userMessage = AIChatMessage(nextId++, true, question)
        _uiState.value = current.copy(
            messages = current.messages + userMessage,
            input = "",
            isSending = true,
            error = null,
        )

        viewModelScope.launch {
            val conversationContext = buildString {
                appendLine("Önceki sohbet bağlamı:")
                previousMessages.forEach { message ->
                    appendLine(if (message.isUser) "Kullanıcı: ${message.text}" else "Asistan: ${message.text}")
                }
                appendLine("Yeni soru: $question")
            }
            when (val result = aiService.analyzeFinancialOverview(conversationContext)) {
                is AIService.AIResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        messages = _uiState.value.messages + AIChatMessage(nextId++, false, result.content),
                        isSending = false,
                    )
                }
                is AIService.AIResult.QuotaExceeded -> {
                    _uiState.value = _uiState.value.copy(isSending = false, error = result.message)
                }
                is AIService.AIResult.Error -> {
                    _uiState.value = _uiState.value.copy(isSending = false, error = result.message)
                }
            }
            refreshQuota()
        }
    }
}
