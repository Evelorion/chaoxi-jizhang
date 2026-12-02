package com.aline.jier.jier

import android.content.Context
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 直连 HTTPS 分块断点续传模型下载器：
 * 彻底绕开部分国产 ROM 系统 DownloadManager 对 308 跨站重定向与后台限流的限制，
 * 支持 ModelScope 魔搭国内高速直链与 HuggingFace 自动切换、断点续传和实时进度反馈。
 */
class LocalModelDownloadBridge(private val context: Context) {
    private val preferences =
        context.getSharedPreferences("local_model_downloads", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class MutableProgress(
        @Volatile var state: String = "idle",
        @Volatile var received: Long = 0L,
        @Volatile var total: Long = 0L,
        @Volatile var reason: Int = 0,
        @Volatile var attempts: Int = 0,
        @Volatile var retryInSeconds: Int = 0,
        @Volatile var errorMessage: String = "",
    )

    companion object {
        private const val TAG = "ChaoxiModelDownload"
        const val MAX_ATTEMPTS = 3
        private val RETRY_DELAYS_MS = longArrayOf(2_000L, 5_000L, 10_000L)
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 10

        private val activeJobs = ConcurrentHashMap<String, Job>()
        private val progressMap = ConcurrentHashMap<String, MutableProgress>()

        val ALLOWED_HOSTS = setOf(
            "modelscope.cn",
            "www.modelscope.cn",
            "huggingface.co",
            "hf-mirror.com",
        )

        fun isAllowedInitialUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            val path = uri.path?.lowercase() ?: return false
            val hostOk = host in ALLOWED_HOSTS ||
                host.endsWith(".modelscope.cn") ||
                host.endsWith(".hf.co")
            return scheme == "https" && hostOk && path.endsWith(".gguf")
        }

        fun resolveRedirectUrl(currentUrl: String, locationHeader: String?): String? {
            val loc = locationHeader?.trim().orEmpty()
            if (loc.isEmpty()) return null
            val resolved = runCatching { URI(currentUrl).resolve(loc) }.getOrNull() ?: return null
            val scheme = resolved.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            return resolved.toString()
        }

        fun parseContentRangeTotal(contentRange: String?): Long? {
            val raw = contentRange?.trim() ?: return null
            val slash = raw.lastIndexOf('/')
            if (slash < 0 || slash == raw.lastIndex) return null
            val totalPart = raw.substring(slash + 1).trim()
            if (totalPart == "*") return null
            return totalPart.toLongOrNull()?.takeIf { it > 0L }
        }
    }

    private fun validateModelId(modelId: String) {
        require(modelId.matches(Regex("[a-z0-9-]{1,48}"))) { "模型编号无效" }
    }

    private fun validateUrl(url: String) {
        require(isAllowedInitialUrl(url)) { "模型下载地址不受支持：$url" }
    }

    private fun pendingFile(modelId: String): File {
        validateModelId(modelId)
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        if (!directory.exists()) directory.mkdirs()
        return File(directory, "$modelId.gguf.partial")
    }

    private fun progressFor(modelId: String): MutableProgress =
        progressMap.getOrPut(modelId) {
            val partial = pendingFile(modelId)
            val savedTotal = preferences.getLong("total_$modelId", 0L)
            MutableProgress(
                state = if (preferences.getBoolean("done_$modelId", false)) "successful" else "idle",
                received = if (partial.exists()) partial.length() else 0L,
                total = savedTotal,
                attempts = preferences.getInt("attempts_$modelId", 0),
                errorMessage = preferences.getString("error_$modelId", "").orEmpty(),
            )
        }

    @Synchronized
    fun start(
        modelId: String,
        url: String,
        alternateUrl: String?,
        title: String,
    ): Map<String, Any?> {
        validateModelId(modelId)
        validateUrl(url)
        val cleanAlt = alternateUrl?.takeIf { it.isNotBlank() && it != url && isAllowedInitialUrl(it) }
        val existingJob = activeJobs[modelId]
        val prog = progressFor(modelId)
        if (existingJob?.isActive == true && prog.state in setOf("pending", "running")) {
            return query(modelId)
        }

        existingJob?.cancel()
        preferences.edit()
            .putString("url_$modelId", url)
            .putString("alt_$modelId", cleanAlt ?: "")
            .putString("title_$modelId", title.take(64))
            .putInt("attempts_$modelId", 0)
            .putBoolean("done_$modelId", false)
            .putString("error_$modelId", "")
            .apply()

        val partial = pendingFile(modelId)
        prog.state = "pending"
        prog.reason = 0
        prog.attempts = 0
        prog.retryInSeconds = 0
        prog.errorMessage = ""
        prog.received = if (partial.exists()) partial.length() else 0L

        val job = scope.launch {
            runDownloadLoop(modelId, url, cleanAlt, partial, prog)
        }
        activeJobs[modelId] = job
        return query(modelId)
    }

    private suspend fun runDownloadLoop(
        modelId: String,
        primaryUrl: String,
        alternateUrl: String?,
        partial: File,
        prog: MutableProgress,
    ) {
        val candidateUrls = listOfNotNull(primaryUrl, alternateUrl).distinct()
        var lastCode = -1
        var lastError = "网络连接异常"

        try {
            for (attempt in 1..MAX_ATTEMPTS) {
                prog.attempts = attempt
                preferences.edit().putInt("attempts_$modelId", attempt).apply()

                for (targetUrl in candidateUrls) {
                    if (!scope.isActive) return
                    val result = runCatching {
                        downloadSingleAttempt(targetUrl, partial, prog, modelId)
                    }
                    if (result.isSuccess) {
                        val size = result.getOrThrow()
                        prog.received = size
                        if (prog.total <= 0L) prog.total = size
                        prog.state = "successful"
                        prog.reason = 0
                        prog.errorMessage = ""
                        preferences.edit()
                            .putBoolean("done_$modelId", true)
                            .putLong("total_$modelId", prog.total)
                            .putString("error_$modelId", "")
                            .apply()
                        return
                    }
                    val err = result.exceptionOrNull()
                    if (err is CancellationException) throw err
                    lastError = err?.message ?: "请求失败"
                    lastCode = extractHttpCode(lastError) ?: -1
                    Log.w(TAG, "Attempt $attempt failed for $targetUrl: $lastError")
                }

                if (attempt < MAX_ATTEMPTS) {
                    val delayMs = RETRY_DELAYS_MS.getOrElse(attempt - 1) { 10_000L }
                    prog.state = "pending"
                    prog.retryInSeconds = (delayMs / 1000L).toInt()
                    prog.errorMessage = lastError
                    delay(delayMs)
                    prog.retryInSeconds = 0
                }
            }

            prog.state = "failed"
            prog.reason = if (lastCode > 0) lastCode else 499
            prog.errorMessage = lastError
            preferences.edit()
                .putBoolean("done_$modelId", false)
                .putString("error_$modelId", lastError)
                .apply()
        } catch (_: CancellationException) {
            if (prog.state != "successful") {
                prog.state = "idle"
            }
        } finally {
            activeJobs.remove(modelId)
        }
    }

    private fun downloadSingleAttempt(
        startUrl: String,
        partial: File,
        prog: MutableProgress,
        modelId: String,
    ): Long {
        partial.parentFile?.mkdirs()
        var existingBytes = if (partial.exists()) partial.length() else 0L
        var currentUrl = startUrl
        var connection: HttpURLConnection? = null

        try {
            var hop = 0
            while (true) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 15; ChaoxiLedger/3.0) AppleWebKit/537.36",
                    )
                    setRequestProperty("Accept", "application/octet-stream,*/*")
                    setRequestProperty("Accept-Encoding", "identity")
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val next = resolveRedirectUrl(currentUrl, conn.getHeaderField("Location"))
                    conn.disconnect()
                    if (next == null || hop >= MAX_REDIRECTS) {
                        error("重定向失败 (HTTP $code)")
                    }
                    currentUrl = next
                    hop++
                    continue
                }
                connection = conn
                break
            }

            val conn = connection ?: error("连接建立失败")
            val code = conn.responseCode

            // Handle completed or out-of-range resume cleanly
            if (code == 416 && existingBytes > 0L && hasValidGgufMagic(partial)) {
                return existingBytes
            }
            if (code !in 200..299) {
                val msg = runCatching { conn.errorStream?.bufferedReader()?.readText()?.take(160) }.getOrNull()
                error("HTTP $code ${msg ?: conn.responseMessage.orEmpty()}".trim())
            }

            val isPartial = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
            val contentLength = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            val rangeTotal = parseContentRangeTotal(conn.getHeaderField("Content-Range"))
            val totalBytes = rangeTotal
                ?: if (isPartial && contentLength > 0L) existingBytes + contentLength
                else if (contentLength > 0L) contentLength
                else prog.total

            if (!isPartial && existingBytes > 0L) {
                partial.delete()
                existingBytes = 0L
            }

            prog.state = "running"
            prog.received = existingBytes
            if (totalBytes > 0L) {
                prog.total = totalBytes
                preferences.edit().putLong("total_$modelId", totalBytes).apply()
            }

            val buffer = ByteArray(64 * 1024)
            var downloaded = existingBytes
            conn.inputStream.use { input ->
                val stream = if (isPartial) {
                    val raf = RandomAccessFile(partial, "rw")
                    raf.seek(existingBytes)
                    raf to null
                } else {
                    null to FileOutputStream(partial, false)
                }
                try {
                    val raf = stream.first
                    val fos = stream.second
                    var lastFlushAt = System.currentTimeMillis()
                    while (true) {
                        if (!scope.isActive) throw CancellationException("Download cancelled")
                        val n = input.read(buffer)
                        if (n <= 0) break
                        if (raf != null) {
                            raf.write(buffer, 0, n)
                        } else {
                            fos?.write(buffer, 0, n)
                        }
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastFlushAt >= 120L || (totalBytes > 0L && downloaded >= totalBytes)) {
                            prog.received = downloaded
                            lastFlushAt = now
                        }
                    }
                    fos?.fd?.sync()
                } finally {
                    stream.first?.close()
                    stream.second?.close()
                }
            }

            if (!hasValidGgufMagic(partial)) {
                partial.delete()
                error("下载内容并非有效 GGUF 模型文件")
            }
            return partial.length()
        } finally {
            connection?.disconnect()
        }
    }

    private fun hasValidGgufMagic(file: File): Boolean {
        if (!file.exists() || file.length() < 4096L) return false
        return runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(4)
                input.read(header) == 4 &&
                    header[0] == 'G'.code.toByte() &&
                    header[1] == 'G'.code.toByte() &&
                    header[2] == 'U'.code.toByte() &&
                    header[3] == 'F'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun extractHttpCode(message: String): Int? =
        Regex("""HTTP\s+(\d{3})""").find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()

    fun query(modelId: String): Map<String, Any?> {
        validateModelId(modelId)
        val prog = progressFor(modelId)
        val job = activeJobs[modelId]
        if (job == null && prog.state in setOf("pending", "running")) {
            prog.state = "idle"
        }
        return mapOf(
            "state" to prog.state,
            "received" to prog.received,
            "total" to prog.total,
            "reason" to prog.reason,
            "attempts" to prog.attempts,
            "maxAttempts" to MAX_ATTEMPTS,
            "retryInSeconds" to prog.retryInSeconds,
            "error" to prog.errorMessage,
        )
    }

    @Synchronized
    fun cancel(modelId: String) {
        validateModelId(modelId)
        activeJobs.remove(modelId)?.cancel()
        val prog = progressFor(modelId)
        prog.state = "idle"
        prog.retryInSeconds = 0
        preferences.edit().putBoolean("done_$modelId", false).apply()
    }

    fun hasActiveDownload(): Boolean = activeJobs.values.any { it.isActive }

    fun resumePendingRetries() {
        // Active coroutine downloads manage retries and resume automatically via Range headers.
    }
}
