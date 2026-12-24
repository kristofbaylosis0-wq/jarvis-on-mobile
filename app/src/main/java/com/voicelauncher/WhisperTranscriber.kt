package com.voicelauncher

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File

/** Offline Whisper medium (English-only or multilingual). Used only after the wake word. */
class WhisperTranscriber(context: Context) {
    private val recognizer: OfflineRecognizer

    init {
        val variant = ModelManager.getSelectedVariant(context)
        val dir = ModelManager.getWhisperDir(context, variant)
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(dir, "${variant.prefix}-encoder.int8.onnx").absolutePath,
                    decoder = File(dir, "${variant.prefix}-decoder.int8.onnx").absolutePath,
                    language = variant.language,
                    task = "transcribe"
                ),
                tokens = File(dir, "${variant.prefix}-tokens.txt").absolutePath,
                numThreads = 2,
                modelType = "whisper"
            )
        )
        recognizer = OfflineRecognizer(assetManager = null, config = config)
    }

    fun transcribe(samples: FloatArray, sampleRate: Int): String {
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate)
            recognizer.decode(stream)
            recognizer.getResult(stream).text
                // Drop noise labels such as [BLANK_AUDIO] or (music)
                .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), "")
                .trim()
        } finally {
            stream.release()
        }
    }

    fun release() = recognizer.release()
}
