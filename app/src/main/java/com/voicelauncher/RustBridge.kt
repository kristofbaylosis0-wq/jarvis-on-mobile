package com.voicelauncher

object RustBridge {
    init {
        System.loadLibrary("jarvis_core")
    }

    external fun nativeNormalize(input: String): String
    external fun nativeMatchApp(query: String, appsJson: String): String
    external fun nativeGetToolsJson(): String
    external fun nativeExtractCommand(transcript: String, wakeWord: String, isArmed: Boolean): String
    external fun nativeConfirmWakeWord(transcript: String, wakeWord: String): String
    external fun nativeExtractEarlyOpenApp(transcript: String): String
    external fun nativeAnalyzePcmChunk(pcm: ByteArray, length: Int, outMetrics: FloatArray): Float
    external fun nativeNormalizePcmToFloats(pcm: ByteArray): FloatArray
    external fun nativeBuildSystemPrompt(wakeWord: String): String
}
