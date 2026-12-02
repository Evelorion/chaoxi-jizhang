package com.aline.jier.jier.engine

import com.aline.jier.jier.model.Currencies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToLong

data class LiveFxResult(
    val ratesToCny: Map<String, Double>,
    val providerLabel: String,
    val fetchedAtMillis: Long = System.currentTimeMillis(),
)

/**
 * 实时联网汇率服务（全自动，零 API Key）。
 * 拉取 1 CNY 对外币报价并自动反算为 app 使用的 `1 <外币> = ? CNY` 比率。
 */
object ExchangeRateService {

    private data class Endpoint(val label: String, val url: String)

    private val endpoints = listOf(
        Endpoint("ExchangeRate-API", "https://open.er-api.com/v6/latest/CNY"),
        Endpoint("jsDelivr 公共汇率镜像", "https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/cny.min.json"),
        Endpoint("Cloudflare 公共汇率节点", "https://latest.currency-api.pages.dev/v1/currencies/cny.min.json"),
    )

    private val supportedCodes: Set<String> = Currencies.catalog
        .filterNot { it.isPrimary }
        .map { it.code.uppercase() }
        .toSet()

    suspend fun fetchLiveRates(): Result<LiveFxResult> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (ep in endpoints) {
            val attempt = runCatching {
                val body = httpGet(ep.url)
                val parsed = parseCnyBaseRatesJson(body)
                require(parsed.isNotEmpty()) { "${ep.label} 未返回有效汇率" }
                LiveFxResult(
                    ratesToCny = parsed,
                    providerLabel = ep.label,
                    fetchedAtMillis = System.currentTimeMillis(),
                )
            }
            if (attempt.isSuccess) return@withContext attempt
            lastError = attempt.exceptionOrNull()
        }
        Result.failure(lastError ?: IllegalStateException("联网获取实时汇率失败"))
    }

    /**
     * 解析 `open.er-api.com` (`{"rates":{"HKD":1.08,...}}`) 或 `currency-api` (`{"cny":{"hkd":1.08,...}}`)，
     * 返回 `code -> (1 foreign = ? CNY)` 映射。
     */
    fun parseCnyBaseRatesJson(rawJson: String): Map<String, Double> {
        val root = JSONObject(rawJson)
        val ratesObj = root.optJSONObject("rates")
            ?: root.optJSONObject("cny")
            ?: root.optJSONObject("CNY")
            ?: return emptyMap()

        val result = linkedMapOf<String, Double>()
        val keys = ratesObj.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next()
            val code = rawKey.trim().uppercase()
            if (code !in supportedCodes) continue
            val foreignPerCny = ratesObj.optDouble(rawKey, Double.NaN)
            if (!foreignPerCny.isFinite() || foreignPerCny <= 0.0) continue
            val cnyPerForeign = ((1.0 / foreignPerCny) * 1_000_000.0).roundToLong() / 1_000_000.0
            if (cnyPerForeign > 0.0) {
                result[code] = cnyPerForeign
            }
        }
        return result
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6_500
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ChaoxiLedger/3.5")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("HTTP $code")
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
