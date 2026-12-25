package com.voicelauncher

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File

/** Offline Whisper transcriber via sherpa-onnx (Stage 1 tiny.en or Stage 2 medium). */
class WhisperTranscriber(
    dir: File,
    prefix: String,
    language: String,
    numThreads: Int = 2
) {
    private val recognizer: OfflineRecognizer

    /** Loads the user's selected Stage 2 Whisper medium variant (English-only or multilingual). */
    constructor(context: Context) : this(
        dir = ModelManager.getWhisperDir(context, ModelManager.getSelectedVariant(context)),
        prefix = ModelManager.getSelectedVariant(context).prefix,
        language = ModelManager.getSelectedVariant(context).language,
        numThreads = 2
    )

    companion object {
        /** Loads the lightweight Stage 1 Whisper tiny.en wake-word listener (~104 MB). */
        fun forWakeWord(context: Context): WhisperTranscriber = WhisperTranscriber(
            dir = ModelManager.getWakeWhisperDir(context),
            prefix = ModelManager.STAGE1_PREFIX,
            language = "en",
            numThreads = 2
        )
    }

    init {
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(dir, "$prefix-encoder.int8.onnx").absolutePath,
                    decoder = File(dir, "$prefix-decoder.int8.onnx").absolutePath,
                    language = language,
                    task = "transcribe"
                ),
                tokens = File(dir, "$prefix-tokens.txt").absolutePath,
                numThreads = numThreads,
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
