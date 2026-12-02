package com.aline.jier.jier

import org.json.JSONObject

data class NotificationEvent(
    val packageName: String,
    val source: String,
    val title: String,
    val merchant: String,
    val counterpartyName: String = "",
    /** 买的是什么（电商通知里的"商品：手机壳"），可能为空。 */
    val itemName: String = "",
    val rawBody: String,
    val scenario: String,
    val detailSummary: String,
    val amount: Double?,
    /** 币种代码（CNY/USD/HKD…），只来自通知原文，认不出才默认 CNY。 */
    val currency: String,
    val entryType: String,
    val channel: String,
    val capturedAt: String,
    val postedAtMillis: Long,
    val confidence: Double,
    val defaultCategoryId: String,
    val profileId: Int,
    val mergeKey: String,
    val eventKind: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("packageName", packageName)
        put("source", source)
        put("title", title)
        put("merchant", merchant)
        put("counterpartyName", counterpartyName)
        put("itemName", itemName)
        put("rawBody", rawBody)
        put("scenario", scenario)
        put("detailSummary", detailSummary)
        if (amount == null) {
            put("amount", JSONObject.NULL)
        } else {
            put("amount", amount)
        }
        put("currency", currency)
        put("entryType", entryType)
        put("channel", channel)
        put("capturedAt", capturedAt)
        put("postedAtMillis", postedAtMillis)
        put("confidence", confidence)
        put("defaultCategoryId", defaultCategoryId)
        put("profileId", profileId)
        put("mergeKey", mergeKey)
        put("eventKind", eventKind)
    }

    companion object {
        fun fromJson(json: JSONObject): NotificationEvent = NotificationEvent(
            packageName = json.optString("packageName"),
            source = json.optString("source"),
            title = json.optString("title"),
            merchant = json.optString("merchant"),
            counterpartyName = json.optString("counterpartyName"),
            itemName = json.optString("itemName"),
            rawBody = json.optString("rawBody"),
            scenario = json.optString("scenario"),
            detailSummary = json.optString("detailSummary"),
            amount = if (json.isNull("amount")) null else json.optDouble("amount"),
            currency = json.optString("currency", "CNY").ifBlank { "CNY" },
            entryType = json.optString("entryType"),
            channel = json.optString("channel"),
            capturedAt = json.optString("capturedAt"),
            postedAtMillis = json.optLong("postedAtMillis"),
            confidence = json.optDouble("confidence"),
            defaultCategoryId = json.optString("defaultCategoryId"),
            profileId = json.optInt("profileId"),
            mergeKey = json.optString("mergeKey"),
            eventKind = json.optString("eventKind"),
        )
    }
}
