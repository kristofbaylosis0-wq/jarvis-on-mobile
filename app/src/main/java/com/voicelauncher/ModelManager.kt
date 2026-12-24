package com.voicelauncher

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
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

    private const val PIPER_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_GB-alan-medium.tar.bz2"
    const val PIPER_MODEL_FILE = "en_GB-alan-medium.onnx"

    fun getWhisperDir(context: Context): File = File(context.filesDir, "whisper-small-en")

    fun getPiperDir(context: Context): File = File(context.filesDir, "piper-en-gb-alan-medium")

    private fun deleteOldWhisperDir(context: Context) {
        val oldDir = File(context.filesDir, "whisper-base-en")
        if (oldDir.exists()) oldDir.deleteRecursively()
    }

    private fun isVoskReady(context: Context): Boolean {
        val dir = getModelDir(context)
        return dir.exists() && File(dir, "am").exists() && File(dir, "conf").exists()
    }

    fun isPiperReady(context: Context): Boolean {
        val dir = getPiperDir(context)
        return File(dir, PIPER_MODEL_FILE).exists() &&
            File(dir, "tokens.txt").exists() &&
            File(dir, "espeak-ng-data").isDirectory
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

    private fun downloadPiper(context: Context, onProgress: (String) -> Unit) {
        if (isPiperReady(context)) return
        val piperDir = getPiperDir(context)
        val archiveFile = File(context.cacheDir, "vits-piper-en_GB-alan-medium.tar.bz2")
        val extractDir = File(context.cacheDir, "piper-extract")
        if (extractDir.exists()) extractDir.deleteRecursively()
        if (archiveFile.exists()) archiveFile.delete()
        extractDir.mkdirs()

        try {
            onProgress("Downloading Piper voice (~82 MB)…")
            val conn = (URL(PIPER_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode != 200) error("Piper download failed: HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                var done = 0L
                var lastPct = -1
                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(archiveFile).use { output ->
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
                                    onProgress("Piper voice: $pct%")
                                }
                            }
                        }
                    }
                }
                if (total > 0 && done != total) error("Piper download was cut off, try again")
            } finally {
                conn.disconnect()
            }

            onProgress("Extracting Piper voice…")
            val canonicalBase = extractDir.canonicalPath + File.separator
            BufferedInputStream(archiveFile.inputStream()).use { fis ->
                BZip2CompressorInputStream(fis).use { bz2 ->
                    TarArchiveInputStream(bz2).use { tar ->
                        val buf = ByteArray(16 * 1024)
                        var entry = tar.nextEntry
                        while (entry != null) {
                            val outFile = File(extractDir, entry.name)
                            if (!outFile.canonicalPath.startsWith(canonicalBase)) {
                                throw SecurityException("Bad tar entry: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val len = tar.read(buf)
                                        if (len == -1) break
                                        fos.write(buf, 0, len)
                                    }
                                }
                            }
                            entry = tar.nextEntry
                        }
                    }
                }
            }

            val root = extractDir.listFiles()?.firstOrNull {
                it.isDirectory && File(it, PIPER_MODEL_FILE).exists()
            } ?: error("Piper archive missing $PIPER_MODEL_FILE")
            if (piperDir.exists()) piperDir.deleteRecursively()
            if (!root.renameTo(piperDir)) root.copyRecursively(piperDir, overwrite = true)
        } finally {
            archiveFile.delete()
            extractDir.deleteRecursively()
        }
    }

    suspend fun downloadAndExtract(context: Context, onProgress: (String) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val modelDir = getModelDir(context)
                if (isVoskReady(context)) {
                    downloadWhisper(context, onProgress)
                    downloadPiper(context, onProgress)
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
                downloadPiper(context, onProgress)
                onProgress("Ready (offline, zero chime)")
                modelDir
            }
        }
}
