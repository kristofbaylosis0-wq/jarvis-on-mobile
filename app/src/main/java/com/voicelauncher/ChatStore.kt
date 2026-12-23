package com.voicelauncher

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class ChatEntry(
    val role: String,
    val text: String
)

object ChatStore {
    private val _messages = MutableStateFlow(
        listOf(
            ChatEntry(
                "assistant",
                "Hey! Configure your wake word & AI key in Setup, or just type a command here."
            )
        )
    )
    val messages: StateFlow<List<ChatEntry>> = _messages

    private val _listenerStatus = MutableStateFlow("Stopped")
    val listenerStatus: StateFlow<String> = _listenerStatus

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening

    fun add(role: String, text: String) {
        _messages.value = _messages.value + ChatEntry(role, text)
    }

    fun clear() {
        _messages.value = emptyList()
    }

    fun setStatus(text: String) {
        _listenerStatus.value = text
    }

    fun setListening(active: Boolean) {
        _isListening.value = active
    }
}
