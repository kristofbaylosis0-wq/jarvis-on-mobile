package com.voicelauncher

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File

/** Offline Whisper medium.en. Only used for the command spoken after the wake word. */
class WhisperTranscriber(context: Context) {
    private val recognizer: OfflineRecognizer

    init {
        val dir = ModelManager.getWhisperDir(context)
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(dir, "medium.en-encoder.int8.onnx").absolutePath,
                    decoder = File(dir, "medium.en-decoder.int8.onnx").absolutePath,
                    language = "en",
                    task = "transcribe"
                ),
                tokens = File(dir, "medium.en-tokens.txt").absolutePath,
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
