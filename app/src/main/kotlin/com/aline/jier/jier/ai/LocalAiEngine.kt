package com.aline.jier.jier.ai

import android.content.Context
import android.os.Environment
import com.aline.jier.jier.LocalModelDownloadBridge
import com.aline.jier.jier.model.VaultSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

data class LocalAiModel(
    val id: String,
    val name: String,
    val sizeLabel: String,
    val description: String,
    val url: String,
    val mirrorUrl: String,
    val sha256: String,
    val mirrorSha256: String,
    val byteSize: Long,
    val mirrorByteSize: Long,
) {
    val acceptedSha256s: Set<String>
        get() = setOf(sha256, mirrorSha256).filter { it.isNotBlank() }.toSet()

    val acceptedByteSizes: Set<Long>
        get() = setOf(byteSize, mirrorByteSize).filter { it > 0L }.toSet()

    val isQwen35: Boolean
        get() = id.startsWith("qwen35")

    val title: String
        get() = "$name · $sizeLabel"

    companion object {
        val available: List<LocalAiModel> = listOf(
            LocalAiModel(
                id = "qwen35-2b-q4",
                name = "千问 3.5 均衡版（推荐）",
                sizeLabel = "1.28 GB",
                description = "新一代 Qwen3.5 2B，常识联想、淘宝与微信跨通知合单推理显著更强",
                url = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_K_M.gguf",
                mirrorUrl = "https://modelscope.cn/models/unsloth/Qwen3.5-2B-GGUF/resolve/master/Qwen3.5-2B-Q4_K_M.gguf",
                sha256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
                mirrorSha256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
                byteSize = 1_280_835_840L,
                mirrorByteSize = 1_280_835_840L,
            ),
            LocalAiModel(
                id = "qwen35-08b-q4",
                name = "千问 3.5 轻量版",
                sizeLabel = "533 MB",
                description = "新一代 Qwen3.5 小体积高速版，适合内存紧张或追求秒回体验",
                url = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf",
                mirrorUrl = "https://modelscope.cn/models/unsloth/Qwen3.5-0.8B-GGUF/resolve/master/Qwen3.5-0.8B-Q4_K_M.gguf",
                sha256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
                mirrorSha256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
                byteSize = 532_517_120L,
                mirrorByteSize = 532_517_120L,
            ),
            LocalAiModel(
                id = "qwen35-4b-q4",
                name = "千问 3.5 旗舰版",
                sizeLabel = "2.74 GB",
                description = "Qwen3.5 4B 高智商推理版，适合 12GB+ 大内存旗舰手机",
                url = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/main/Qwen3.5-4B-Q4_K_M.gguf",
                mirrorUrl = "https://modelscope.cn/models/unsloth/Qwen3.5-4B-GGUF/resolve/master/Qwen3.5-4B-Q4_K_M.gguf",
                sha256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
                mirrorSha256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
                byteSize = 2_740_937_888L,
                mirrorByteSize = 2_740_937_888L,
            ),
            LocalAiModel(
                id = "qwen3-06b-q4",
                name = "千问 3.0 轻量版",
                sizeLabel = "382 MB",
                description = "旧代极小体积版本，占用小、响应快",
                url = "https://huggingface.co/ggml-org/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_0.gguf",
                mirrorUrl = "https://modelscope.cn/models/unsloth/Qwen3-0.6B-GGUF/resolve/master/Qwen3-0.6B-Q4_0.gguf",
                sha256 = "da2572f16c06133561ce56accaa822216f2391ef4d37fba427801cd6736417d4",
                mirrorSha256 = "33bcc57074ec7b6eada5a90651ee546ec0c2b271002c22baf9f1b2dd1e8f75cb",
                byteSize = 428_970_080L,
                mirrorByteSize = 382_156_480L,
            ),
            LocalAiModel(
                id = "qwen3-06b-q8",
                name = "千问 3.0 清晰版",
                sizeLabel = "639 MB",
                description = "旧代 0.6B 高精度版，兼容已安装文件",
                url = "https://huggingface.co/ggml-org/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q8_0.gguf",
                mirrorUrl = "https://modelscope.cn/models/Qwen/Qwen3-0.6B-GGUF/resolve/master/Qwen3-0.6B-Q8_0.gguf",
                sha256 = "361cc68159042c36ebff7715dc5a2e4612153e88f3e9c9c234820849d6dc9e1d",
                mirrorSha256 = "9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031",
                byteSize = 804_753_632L,
                mirrorByteSize = 639_446_688L,
            ),
            LocalAiModel(
                id = "qwen3-17b-q4",
                name = "千问 3.0 标准版",
                sizeLabel = "1.11 GB",
                description = "旧代 1.7B 版本，兼容已安装文件",
                url = "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
                mirrorUrl = "https://modelscope.cn/models/unsloth/Qwen3-1.7B-GGUF/resolve/master/Qwen3-1.7B-Q4_K_M.gguf",
                sha256 = "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5",
                mirrorSha256 = "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
                byteSize = 1_282_439_264L,
                mirrorByteSize = 1_107_409_472L,
            ),
        )

        fun byId(id: String?): LocalAiModel =
            available.firstOrNull { it.id == id } ?: available.first()
    }
}

data class ModelDownloadStatus(
    val modelId: String = "qwen3-06b-q4",
    val state: String = "idle",
    val received: Long = 0L,
    val total: Long = 0L,
    val reason: Int = 0,
    val attempts: Int = 0,
    val maxAttempts: Int = 0,
    val retryInSeconds: Int = 0,
    val verifiedInstalled: Boolean = false,
    val errorDetail: String = "",
) {
    val isActive: Boolean get() = state in setOf("pending", "running", "paused")
    val progressFraction: Float
        get() = if (total > 0) (received.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

    fun statusSummary(): String = when {
        verifiedInstalled -> "已下载并校验通过"
        state == "pending" && retryInSeconds > 0 -> "连接波动，${retryInSeconds} 秒后自动重试（第 $attempts/$maxAttempts 次）"
        state == "pending" -> "正在连接 ModelScope 国内节点…"
        state == "running" -> "正在下载 (${received / 1_000_000}/${(total / 1_000_000).coerceAtLeast(1)} MB)"
        state == "paused" -> "下载已暂停，支持断点续传"
        state == "successful" -> "下载完成，正在校验完整性…"
        state == "failed" -> buildString {
            append("下载失败")
            if (reason > 0) append("（$reason）")
            if (errorDetail.isNotBlank()) append("：${errorDetail.take(40)}")
            append("，可点重试或切换源")
        }
        else -> "尚未下载"
    }
}

data class SelfCheckReport(
    val cpuLabel: String,
    val nativeLibLoaded: Boolean,
    val modelInstalled: Boolean,
    val modelName: String,
    val inferenceOk: Boolean,
    val sampleReply: String,
    val notice: String,
)

/**
 * 进程级全局原生推理锁与状态：
 * jni_wrapper.cpp 持有全局单一模型/上下文指针，所有 LocalAiEngine 实例（包括 UI 与后台大脑服务）
 * 必须共享同一个互斥锁与生命周期状态，彻底杜绝并发调用导致的 Native 崩溃。
 */
private object NativeInferenceRuntime {
    val mutex = Mutex()
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val generating = AtomicBoolean(false)
    val busy = MutableStateFlow(false)

    @Volatile
    var loadedModelPath: String? = null
    var idleJob: Job? = null

    fun releaseLocked() {
        idleJob?.cancel()
        idleJob = null
        if (loadedModelPath != null && LlamaJniBridge.nativeLibAvailable) {
            runCatching {
                LlamaJniBridge.nativeStop()
                LlamaJniBridge.nativeFreeModel()
            }
            loadedModelPath = null
        }
    }

    fun scheduleIdleRelease() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(10 * 60_000L)
            if (!generating.get()) {
                mutex.withLock {
                    if (!generating.get()) releaseLocked()
                }
            }
        }
    }
}

class LocalAiEngine(private val context: Context) {
    private val downloadBridge by lazy { LocalModelDownloadBridge(context.applicationContext) }

    val busy: StateFlow<Boolean> = NativeInferenceRuntime.busy.asStateFlow()

    fun primaryModelFile(model: LocalAiModel): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(dir, "${model.id}.gguf")
    }

    fun legacyModelFile(model: LocalAiModel): File {
        val dir = File(context.filesDir, "local_ai_models")
        return File(dir, "${model.id}.gguf")
    }

    fun isInstalled(model: LocalAiModel): Boolean {
        return isVerifiedFile(primaryModelFile(model), model) ||
            isVerifiedFile(legacyModelFile(model), model)
    }

    fun resolvedModelPath(model: LocalAiModel): String? {
        val primary = primaryModelFile(model)
        if (isVerifiedFile(primary, model)) return primary.absolutePath
        val legacy = legacyModelFile(model)
        if (isVerifiedFile(legacy, model)) return legacy.absolutePath
        return null
    }

    private fun isVerifiedFile(file: File, model: LocalAiModel): Boolean {
        val marker = File("${file.absolutePath}.verified")
        return file.exists() && file.length() > 1_000_000L && marker.exists() && runCatching {
            val saved = marker.readText().trim()
            saved in model.acceptedSha256s || saved.startsWith("gguf:")
        }.getOrDefault(false)
    }

    fun installedModels(): List<LocalAiModel> = LocalAiModel.available.filter { isInstalled(it) }

    fun smallestInstalledModel(settings: VaultSettings): LocalAiModel {
        val selected = LocalAiModel.byId(settings.localAiModelId)
        return installedModels()
            .minWithOrNull(compareBy<LocalAiModel> { it.byteSize }.thenByDescending { it.isQwen35 })
            ?: selected
    }

    fun selectedModel(settings: VaultSettings): LocalAiModel = LocalAiModel.byId(settings.localAiModelId)

    fun isReady(settings: VaultSettings): Boolean =
        LlamaJniBridge.nativeLibAvailable && isInstalled(selectedModel(settings))

    fun startDownload(model: LocalAiModel, useMirror: Boolean): ModelDownloadStatus {
        val primary = if (useMirror) model.mirrorUrl else model.url
        val alt = if (useMirror) model.url else model.mirrorUrl
        val map = downloadBridge.start(model.id, primary, alt, model.title)
        return mapToStatus(model, map)
    }

    suspend fun queryAndVerifyDownload(model: LocalAiModel): ModelDownloadStatus {
        if (isInstalled(model)) {
            return ModelDownloadStatus(modelId = model.id, state = "successful", verifiedInstalled = true)
        }
        val map = downloadBridge.query(model.id)
        val status = mapToStatus(model, map)
        val partial = File("${primaryModelFile(model).absolutePath}.partial")
        val sizeLooksDone = partial.exists() && (
            partial.length() in model.acceptedByteSizes ||
                (status.total > 0L && status.received >= status.total && partial.length() == status.total)
            )
        val readyToVerify = (status.state == "successful" || sizeLooksDone) && partial.exists()
        if (readyToVerify) {
            val verified = verifyPartial(model, partial)
            if (verified) {
                return status.copy(state = "successful", verifiedInstalled = true)
            }
        }
        return status
    }

    fun cancelDownload(model: LocalAiModel) {
        downloadBridge.cancel(model.id)
    }

    fun deleteModel(model: LocalAiModel) {
        if (NativeInferenceRuntime.loadedModelPath == primaryModelFile(model).absolutePath ||
            NativeInferenceRuntime.loadedModelPath == legacyModelFile(model).absolutePath
        ) {
            release()
        }
        listOf(primaryModelFile(model), legacyModelFile(model)).forEach { base ->
            listOf("", ".verified", ".partial").forEach { suffix ->
                val f = File("${base.absolutePath}$suffix")
                if (f.exists()) f.delete()
            }
        }
    }

    private suspend fun verifyPartial(model: LocalAiModel, partial: File): Boolean = withContext(Dispatchers.IO) {
        if (!partial.exists() || partial.length() < 10_000_000L) return@withContext false
        val digest = sha256Of(partial)
        val accepted = digest in model.acceptedSha256s
        if (!accepted) {
            partial.delete()
            return@withContext false
        }
        val target = primaryModelFile(model)
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()
        if (!partial.renameTo(target)) {
            partial.copyTo(target, overwrite = true)
            partial.delete()
        }
        File("${target.absolutePath}.verified").writeText(digest)
        true
    }

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun mapToStatus(model: LocalAiModel, map: Map<String, Any?>): ModelDownloadStatus {
        return ModelDownloadStatus(
            modelId = model.id,
            state = map["state"] as? String ?: "idle",
            received = (map["received"] as? Number)?.toLong() ?: 0L,
            total = (map["total"] as? Number)?.toLong() ?: 0L,
            reason = (map["reason"] as? Number)?.toInt() ?: 0,
            attempts = (map["attempts"] as? Number)?.toInt() ?: 0,
            maxAttempts = (map["maxAttempts"] as? Number)?.toInt() ?: 0,
            retryInSeconds = (map["retryInSeconds"] as? Number)?.toInt() ?: 0,
            verifiedInstalled = isInstalled(model),
            errorDetail = map["error"] as? String ?: "",
        )
    }

    private val cpuThreadProfile: Pair<Long, Long> by lazy { detectCpuThreadProfile() }

    private fun detectCpuThreadProfile(): Pair<Long, Long> {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val freqs = runCatching {
            (0 until cores).mapNotNull { idx ->
                val f = File("/sys/devices/system/cpu/cpu$idx/cpufreq/cpuinfo_max_freq")
                if (f.canRead()) f.readText().trim().toLongOrNull() else null
            }
        }.getOrDefault(emptyList())

        if (freqs.size >= 4) {
            val topFreq = freqs.maxOrNull() ?: 0L
            // Performance + Prime cores (ignore efficiency cores <70% of peak clock so decode barriers never stall)
            val perfCores = freqs.count { it >= (topFreq * 70L) / 100L }
            val decodeThreads = perfCores.coerceIn(2, 4).toLong()
            val batchThreads = max(perfCores, cores - 2).coerceIn(4, 6).toLong()
            return decodeThreads to batchThreads
        }

        // Fallback 1: sysfs cpu_capacity (often readable even when cpufreq max_freq is SELinux-restricted)
        val capacities = runCatching {
            (0 until cores).mapNotNull { idx ->
                val f = File("/sys/devices/system/cpu/cpu$idx/cpu_capacity")
                if (f.canRead()) f.readText().trim().toLongOrNull() else null
            }
        }.getOrDefault(emptyList())

        if (capacities.size >= 4) {
            val topCap = capacities.maxOrNull() ?: 0L
            val perfCores = capacities.count { it >= (topCap * 65L) / 100L }
            val decodeThreads = perfCores.coerceIn(2, 4).toLong()
            val batchThreads = max(perfCores, cores - 2).coerceIn(4, 6).toLong()
            return decodeThreads to batchThreads
        }

        // Fallback 2: /proc/cpuinfo CPU part (exclude ARM efficiency cores A55/A510/A520)
        val perfByPart = runCatching {
            val file = File("/proc/cpuinfo")
            if (!file.canRead()) {
                0
            } else {
                val littleParts = setOf("0xd05", "0xd46", "0xd80")
                file.readLines()
                    .asSequence()
                    .filter { it.startsWith("CPU part", ignoreCase = true) }
                    .mapNotNull { it.substringAfter(':', "").trim().lowercase().takeIf(String::isNotBlank) }
                    .count { it !in littleParts }
            }
        }.getOrDefault(0)

        if (perfByPart in 2..cores) {
            val decodeThreads = perfByPart.coerceIn(2, 4).toLong()
            val batchThreads = max(perfByPart, cores - 2).coerceIn(4, 6).toLong()
            return decodeThreads to batchThreads
        }

        val decodeThreads = if (cores <= 4) max(2, cores - 1).toLong() else min(4, cores - 2).toLong()
        val batchThreads = if (cores <= 4) max(2, cores).toLong() else min(6, max(4, cores - 2)).toLong()
        return decodeThreads to batchThreads
    }

    suspend fun generateOnce(
        model: LocalAiModel,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 160,
        temperature: Double = 0.2,
        noThink: Boolean = true,
    ): String? = withContext(Dispatchers.IO) {
        val path = resolvedModelPath(model) ?: return@withContext null
        if (!LlamaJniBridge.nativeLibAvailable) return@withContext null
        val sb = StringBuilder()
        runCatching {
            streamGenerate(model, path, systemPrompt, userPrompt, maxTokens, temperature, noThink)
                .collect { sb.append(it) }
        }
        cleanVisibleOutput(sb.toString()).takeIf { it.isNotBlank() }
    }

    fun streamChat(
        model: LocalAiModel,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 150,
        temperature: Double = 0.2,
        noThink: Boolean = true,
    ): Flow<String> {
        val path = resolvedModelPath(model) ?: return kotlinx.coroutines.flow.emptyFlow()
        if (!LlamaJniBridge.nativeLibAvailable) return kotlinx.coroutines.flow.emptyFlow()
        return streamGenerate(model, path, systemPrompt, userPrompt, maxTokens, temperature, noThink)
    }

    private fun streamGenerate(
        model: LocalAiModel,
        path: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Double,
        noThink: Boolean,
    ): Flow<String> = channelFlow {
        NativeInferenceRuntime.mutex.withLock {
            NativeInferenceRuntime.idleJob?.cancel()
            NativeInferenceRuntime.generating.set(true)
            NativeInferenceRuntime.busy.value = true
            try {
                if (NativeInferenceRuntime.loadedModelPath != path) {
                    if (NativeInferenceRuntime.loadedModelPath != null) {
                        runCatching { LlamaJniBridge.nativeFreeModel() }
                        NativeInferenceRuntime.loadedModelPath = null
                    }
                    val (decodeThreads, batchThreads) = cpuThreadProfile
                    val ctxSize = if (model.byteSize >= 1_800_000_000L) 1024L else 1536L
                    LlamaJniBridge.nativeLoadModel(
                        path = path,
                        nThreads = decodeThreads,
                        nThreadsBatch = batchThreads,
                        ctxSize = ctxSize,
                        nGpuLayers = 0L,
                        progressCallback = {},
                    )
                    NativeInferenceRuntime.loadedModelPath = path
                }
                LlamaJniBridge.nativeClearContext()
                val prompt = buildChatMlPrompt(
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    isQwen35 = model.isQwen35,
                    noThink = noThink,
                )
                LlamaJniBridge.nativeGenerate(
                    prompt = prompt,
                    maxTokens = maxTokens.toLong(),
                    temperature = temperature,
                    topP = 0.9,
                    topK = 40L,
                    minP = 0.05,
                    typicalP = 1.0,
                    repeatPenalty = 1.08,
                    frequencyPenalty = 0.0,
                    presencePenalty = 0.0,
                    repeatLastN = 64L,
                    mirostat = 0L,
                    mirostatTau = 5.0,
                    mirostatEta = 0.1,
                    seed = -1L,
                    penalizeNewline = false,
                    tokenCallback = { token ->
                        trySend(token)
                    },
                )
            } catch (t: Throwable) {
                NativeInferenceRuntime.releaseLocked()
                throw t
            } finally {
                NativeInferenceRuntime.generating.set(false)
                NativeInferenceRuntime.busy.value = false
                NativeInferenceRuntime.scheduleIdleRelease()
            }
        }
    }
        .catch { /* Caller receives fallback when stream ends cleanly */ }
        .flowOn(Dispatchers.IO)

    fun stopGeneration() {
        if (LlamaJniBridge.nativeLibAvailable && NativeInferenceRuntime.generating.get()) {
            runCatching { LlamaJniBridge.nativeStop() }
        }
    }

    fun release() {
        if (LlamaJniBridge.nativeLibAvailable) {
            runCatching { LlamaJniBridge.nativeStop() }
        }
        NativeInferenceRuntime.scope.launch {
            NativeInferenceRuntime.mutex.withLock {
                NativeInferenceRuntime.releaseLocked()
            }
        }
    }

    fun contextStats(): Pair<Int, Int> {
        if (!LlamaJniBridge.nativeLibAvailable || NativeInferenceRuntime.loadedModelPath == null) return 0 to 2048
        return runCatching {
            LlamaJniBridge.nativeGetTokensUsed() to LlamaJniBridge.nativeGetContextSize()
        }.getOrDefault(0 to 2048)
    }

    suspend fun runSelfTest(settings: VaultSettings): SelfCheckReport = withContext(Dispatchers.IO) {
        val model = selectedModel(settings)
        val installed = isInstalled(model)
        val libOk = LlamaJniBridge.nativeLibAvailable
        var sample = ""
        var inferenceOk = false
        if (libOk && installed) {
            val res = runCatching {
                generateOnce(
                    model = model,
                    systemPrompt = "你是精简中文助手。",
                    userPrompt = "只回复两个字：你好",
                    maxTokens = 16,
                    temperature = 0.1,
                    noThink = true,
                )
            }.getOrNull()
            if (!res.isNullOrBlank()) {
                sample = res
                inferenceOk = true
            }
        }
        val perfSummary = if (inferenceOk) LlamaJniBridge.lastPerfSummary() else ""
        val notice = listOf(LlamaJniBridge.deviceNotice(), perfSummary)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        SelfCheckReport(
            cpuLabel = LlamaJniBridge.cpuAbiLabel(),
            nativeLibLoaded = libOk,
            modelInstalled = installed,
            modelName = model.title,
            inferenceOk = inferenceOk,
            sampleReply = sample,
            notice = notice,
        )
    }

    companion object {
        fun buildChatMlPrompt(
            systemPrompt: String,
            userPrompt: String,
            isQwen35: Boolean = false,
            noThink: Boolean = true,
        ): String = buildString {
            val trimmedUser = userPrompt.trim()
            val effectiveUser = if (!isQwen35 && noThink) "$trimmedUser\n/no_think" else trimmedUser
            append("<|im_start|>system\n")
            append(systemPrompt.trim())
            append("<|im_end|>\n")
            append("<|im_start|>user\n")
            append(effectiveUser)
            append("<|im_end|>\n")
            append("<|im_start|>assistant\n")
            if (isQwen35) {
                if (noThink) {
                    append("<think>\n\n</think>\n\n")
                } else {
                    append("<think>\n")
                }
            }
        }

        private val thinkBlockRegex = Regex("""<think>[\s\S]*?</think>""")
        private val strayCloseThinkRegex = Regex("""^[\s\S]*?</think>""")
        private val unclosedThinkRegex = Regex("""<think>[\s\S]*$""")

        fun cleanVisibleOutput(raw: String): String {
            return raw
                .replace(thinkBlockRegex, "")
                .replace(strayCloseThinkRegex, "")
                .replace(unclosedThinkRegex, "")
                .replace("<|im_end|>", "")
                .replace("<|im_start|>", "")
                .replace("<|endoftext|>", "")
                .replace("<|end_of_text|>", "")
                .replace("<|eot_id|>", "")
                .replace("\uFFFD", "")
                .trim()
        }
    }
}
