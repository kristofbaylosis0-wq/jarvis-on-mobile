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
                "Hey! Configure your voice word, overlay, and AI key in Setup—or type a command here."
            )
        )
    )
    val messages: StateFlow<List<ChatEntry>> = _messages

    private val _listenerStatus = MutableStateFlow("Stopped")
    val listenerStatus: StateFlow<String> = _listenerStatus

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening

    // Live audio-reactive HUD signals
    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel

    private val _audioBands = MutableStateFlow(FloatArray(8))
    val audioBands: StateFlow<FloatArray> = _audioBands

    // "idle", "listening", "thinking", "speaking"
    private val _orbState = MutableStateFlow("idle")
    val orbState: StateFlow<String> = _orbState

    private val _overlayCaption = MutableStateFlow("Listening…")
    val overlayCaption: StateFlow<String> = _overlayCaption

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

    fun setAudioMetrics(level: Float, bands: FloatArray) {
        _audioLevel.value = level.coerceIn(0f, 1f)
        _audioBands.value = bands
    }

    fun setOrbState(state: String) {
        _orbState.value = state
    }

    fun setOverlayCaption(text: String) {
        _overlayCaption.value = text
    }
}
