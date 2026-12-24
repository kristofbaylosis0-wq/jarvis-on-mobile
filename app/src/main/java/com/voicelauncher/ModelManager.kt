package com.voicelauncher

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

object ModelManager {
    private const val MODEL_URL =
        "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"

    fun getModelDir(context: Context): File = File(context.filesDir, "vosk-model")

    private const val WHISPER_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small.en/resolve/main/"
    private val WHISPER_FILES = listOf(
        "small.en-encoder.int8.onnx",
        "small.en-decoder.int8.onnx",
        "small.en-tokens.txt"
    )

    fun getWhisperDir(context: Context): File = File(context.filesDir, "whisper-small-en")

    private fun deleteOldWhisperDir(context: Context) {
        val oldDir = File(context.filesDir, "whisper-base-en")
        if (oldDir.exists()) oldDir.deleteRecursively()
    }

    private fun isVoskReady(context: Context): Boolean {
        val dir = getModelDir(context)
        return dir.exists() && File(dir, "am").exists() && File(dir, "conf").exists()
    }

    fun isModelReady(context: Context): Boolean =
        isVoskReady(context) && WHISPER_FILES.all { File(getWhisperDir(context), it).exists() }

    private fun downloadWhisper(context: Context, onProgress: (String) -> Unit) {
        deleteOldWhisperDir(context)
        val dir = getWhisperDir(context).apply { mkdirs() }
        WHISPER_FILES.forEachIndexed { index, name ->
            val target = File(dir, name)
            if (target.exists()) return@forEachIndexed
            val part = File(dir, "$name.part")
            val conn = (URL(WHISPER_URL + name).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
            }
            try {
                if (conn.responseCode != 200) error("Download failed: HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                var done = 0L
                var lastPct = -1
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r == -1) break
                            output.write(buf, 0, r)
                            done += r
                            if (total > 0) {
                                val pct = ((done * 100) / total).toInt()
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onProgress("Whisper file ${index + 1}/3: $pct%")
                                }
                            }
                        }
                    }
                }
                if (total > 0 && done != total) error("Download was cut off, try again")
                if (!part.renameTo(target)) error("Could not save $name")
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadAndExtract(context: Context, onProgress: (String) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val modelDir = getModelDir(context)
                if (isVoskReady(context)) {
                    downloadWhisper(context, onProgress)
                    onProgress("Ready (offline, zero chime)")
                    return@runCatching modelDir
                }
                val zipFile = File(context.cacheDir, "vosk-model.zip")
                val extractDir = File(context.cacheDir, "vosk-extract")
                if (extractDir.exists()) extractDir.deleteRecursively()
                if (zipFile.exists()) zipFile.delete()
                extractDir.mkdirs()

                onProgress("Downloading offline model (~40 MB)…")
                val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                }
                conn.connect()
                val total = conn.contentLengthLong
                var done = 0L
                var lastPct = -1

                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(zipFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r == -1) break
                            output.write(buf, 0, r)
                            done += r
                            if (total > 0) {
                                val pct = ((done * 100) / total).toInt()
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onProgress("Downloading… $pct%")
                                }
                            }
                        }
                    }
                }
                conn.disconnect()

                onProgress("Extracting…")
                ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zip ->
                    var entry = zip.nextEntry
                    val buf = ByteArray(16 * 1024)
                    while (entry != null) {
                        val outFile = File(extractDir, entry.name)
                        if (!outFile.canonicalPath.startsWith(extractDir.canonicalPath + File.separator)) {
                            throw SecurityException("Bad zip entry")
                        }
                        if (entry.isDirectory) outFile.mkdirs()
                        else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val len = zip.read(buf)
                                    if (len == -1) break
                                    fos.write(buf, 0, len)
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }

                val root = extractDir.listFiles()?.firstOrNull { it.isDirectory }
                    ?: throw IllegalStateException("Empty archive")
                if (modelDir.exists()) modelDir.deleteRecursively()
                if (!root.renameTo(modelDir)) root.copyRecursively(modelDir, overwrite = true)

                zipFile.delete()
                extractDir.deleteRecursively()
                downloadWhisper(context, onProgress)
                onProgress("Ready (offline, zero chime)")
                modelDir
            }
        }
}
