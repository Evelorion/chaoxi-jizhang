package com.aline.jier.jier.ai

import android.os.Build
import android.util.Log

/**
 * JNI bridge matching `app/src/main/cpp/jni_wrapper.cpp` (`libllama_jni.so`).
 * Method names and signatures must match the C++ `Java_com_aline_jier_jier_ai_LlamaJniBridge_*` symbols.
 */
object LlamaJniBridge {
    private const val TAG = "ChaoxiLlamaJNI"

    private fun safeAbis(): Array<String> = Build.SUPPORTED_ABIS ?: emptyArray()

    val nativeLibAvailable: Boolean = try {
        System.loadLibrary("llama_jni")
        true
    } catch (t: Throwable) {
        Log.w(TAG, "llama_jni unavailable on this device (${safeAbis().joinToString()}): ${t.message}")
        false
    }

    fun cpuAbiLabel(): String {
        val abis = safeAbis().joinToString()
        val primary = safeAbis().firstOrNull().orEmpty()
        val backendSuffix = if (nativeLibAvailable) {
            runCatching { nativeBackendInfo().trim() }.getOrDefault("")
                .takeIf { it.isNotBlank() }
                ?.let { " · $it" }
                .orEmpty()
        } else {
            ""
        }
        return when {
            primary.contains("arm64") -> "64 位 ARM ($abis$backendSuffix)"
            primary.contains("x86_64") -> "64 位 x86 ($abis，模拟器环境)"
            primary.contains("armeabi") -> "32 位 ARM ($abis，不支持本地推理)"
            else -> abis
        }
    }

    fun deviceNotice(): String {
        val primary = safeAbis().firstOrNull().orEmpty()
        return when {
            primary.contains("arm64") && nativeLibAvailable -> ""
            primary.contains("arm64") && !nativeLibAvailable ->
                "设备为 64 位 ARM，但推理库未能加载（可进入设置 → 本地Gemma → AI 自检查看详情）。"
            primary.contains("x86_64") ->
                "当前为 x86_64 模拟器环境：可正常使用规则智能记账与问账本快路径；本地Gemma大模型需在 arm64 真机运行。"
            else ->
                "当前处理器架构 ($primary) 暂不支持本地大模型推理，规则记账与账本问答仍可正常使用。"
        }
    }

    fun lastPerfSummary(): String {
        if (!nativeLibAvailable) return ""
        return runCatching { nativeLastPerfSummary().trim() }.getOrDefault("")
    }

    external fun nativeDetectGpu(outStats: LongArray): String?

    external fun nativeBackendInfo(): String

    external fun nativeLastPerfSummary(): String

    external fun nativeLoadModel(
        path: String,
        nThreads: Long,
        nThreadsBatch: Long,
        ctxSize: Long,
        nGpuLayers: Long,
        progressCallback: Function1<Double, Unit>,
    )

    external fun nativeGenerate(
        prompt: String,
        maxTokens: Long,
        temperature: Double,
        topP: Double,
        topK: Long,
        minP: Double,
        typicalP: Double,
        repeatPenalty: Double,
        frequencyPenalty: Double,
        presencePenalty: Double,
        repeatLastN: Long,
        mirostat: Long,
        mirostatTau: Double,
        mirostatEta: Double,
        seed: Long,
        penalizeNewline: Boolean,
        tokenCallback: Function1<String, Unit>,
    )

    external fun nativeStop()

    external fun nativeFreeModel()

    external fun nativeGetTokensUsed(): Int

    external fun nativeGetContextSize(): Int

    external fun nativeClearContext()

    external fun nativeSetSystemPromptLength(length: Int)
}
