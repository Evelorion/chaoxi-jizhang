package com.aline.jier.jier.data

import android.os.Build
import com.aline.jier.jier.VaultCipher
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.parseIsoLocal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset

data class CloudSyncOutcome(
    val mergedBook: LedgerBook,
    val remoteVersion: Long,
    val mergedWithRemote: Boolean,
)

class CloudSyncEngine(
    private val cipher: VaultCipher = VaultCipher(),
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    },
) {
    suspend fun testHealth(serverUrl: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            val conn = (URL("$base/api/v1/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (code !in 200..299) error("HTTP $code: $body")
            val obj = JSONObject(body)
            if (!obj.optBoolean("ok", false)) error("Server returned ok=false")
            obj.optString("protocol", "cx2-e2ee")
        }
    }

    suspend fun pullAndMerge(
        serverUrl: String,
        vaultId: String,
        syncToken: String,
        passphrase: String,
        localBook: LedgerBook,
    ): Result<CloudSyncOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            val remote = fetchRemote(base, vaultId.trim(), syncToken.trim(), passphrase)
            val merged = mergeBooks(localBook, remote.first).let { b ->
                b.copy(
                    settings = b.settings.copy(
                        cloudSyncEnabled = true,
                        cloudServerUrl = base,
                        cloudVaultId = vaultId.trim(),
                        cloudLastSyncedVersion = remote.second,
                        cloudLastSyncedAtMillis = System.currentTimeMillis(),
                    )
                )
            }
            CloudSyncOutcome(mergedBook = merged, remoteVersion = remote.second, mergedWithRemote = true)
        }
    }

    suspend fun pushOrMerge(
        serverUrl: String,
        vaultId: String,
        syncToken: String,
        passphrase: String,
        localBook: LedgerBook,
    ): Result<CloudSyncOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            val id = vaultId.trim()
            val token = syncToken.trim()
            require(id.length >= 3) { "账本 ID 至少 3 个字符" }
            require(token.length >= 4) { "访问令牌至少 4 个字符" }
            require(passphrase.length >= 4) { "端到端加密口令至少 4 个字符" }

            val expectedVersion = localBook.settings.cloudLastSyncedVersion.takeIf { it > 0L }
            val firstAttempt = putEncrypted(base, id, token, passphrase, localBook, expectedVersion)
            if (firstAttempt.isSuccess) {
                val version = firstAttempt.getOrThrow()
                val updated = localBook.copy(
                    settings = localBook.settings.copy(
                        cloudSyncEnabled = true,
                        cloudServerUrl = base,
                        cloudVaultId = id,
                        cloudLastSyncedVersion = version,
                        cloudLastSyncedAtMillis = System.currentTimeMillis(),
                    )
                )
                return@runCatching CloudSyncOutcome(updated, version, mergedWithRemote = false)
            }

            val err = firstAttempt.exceptionOrNull()
            if (err is ConflictVersionException) {
                val (remoteBook, remoteVersion) = fetchRemote(base, id, token, passphrase)
                val merged = mergeBooks(localBook, remoteBook)
                val newVersion = putEncrypted(base, id, token, passphrase, merged, remoteVersion).getOrThrow()
                val finalized = merged.copy(
                    settings = merged.settings.copy(
                        cloudSyncEnabled = true,
                        cloudServerUrl = base,
                        cloudVaultId = id,
                        cloudLastSyncedVersion = newVersion,
                        cloudLastSyncedAtMillis = System.currentTimeMillis(),
                    )
                )
                return@runCatching CloudSyncOutcome(finalized, newVersion, mergedWithRemote = true)
            }
            throw err ?: IllegalStateException("Cloud sync failed")
        }
    }

    private fun fetchRemote(
        baseUrl: String,
        vaultId: String,
        syncToken: String,
        passphrase: String,
    ): Pair<LedgerBook, Long> {
        val conn = (URL("$baseUrl/api/v1/vaults/${java.net.URLEncoder.encode(vaultId, "UTF-8")}").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $syncToken")
            connectTimeout = 12_000
            readTimeout = 20_000
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            val detail = runCatching { JSONObject(body).optString("error") }.getOrDefault(body)
            error("HTTP $code: $detail")
        }
        val obj = JSONObject(body)
        val version = obj.optLong("version", 1L)
        val cipherText = obj.optString("cipherText")
        val plain = cipher.decrypt(cipherText, passphrase)
        val book = runCatching {
            json.decodeFromString(BackupPayloadBook.serializer(), plain).book
        }.getOrElse {
            json.decodeFromString(LedgerBook.serializer(), plain)
        }
        return book to version
    }

    private fun putEncrypted(
        baseUrl: String,
        vaultId: String,
        syncToken: String,
        passphrase: String,
        book: LedgerBook,
        expectedVersion: Long?,
    ): Result<Long> {
        val nowIso = Instant.now().toString()
        val payload = json.encodeToString(
            BackupPayloadBook.serializer(),
            BackupPayloadBook(book = book.copy(updatedAt = nowIso), exportedAt = nowIso),
        )
        val cipherText = cipher.encrypt(payload, passphrase)
        val reqJson = JSONObject().apply {
            put("format", BACKUP_FORMAT_V2)
            put("updatedAt", nowIso)
            put("clientDevice", "Android · ${Build.MODEL}")
            put("entryCount", book.entries.size)
            if (expectedVersion != null) put("expectedVersion", expectedVersion)
            put("cipherText", cipherText)
        }.toString()

        val conn = (URL("$baseUrl/api/v1/vaults/${java.net.URLEncoder.encode(vaultId, "UTF-8")}").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $syncToken")
            connectTimeout = 12_000
            readTimeout = 25_000
        }
        conn.outputStream.use { it.write(reqJson.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code == 409) {
            return Result.failure(ConflictVersionException())
        }
        if (code !in 200..299) {
            val detail = runCatching { JSONObject(body).optString("error") }.getOrDefault(body)
            return Result.failure(IllegalStateException("HTTP $code: $detail"))
        }
        val version = JSONObject(body).optLong("version", 1L)
        return Result.success(version)
    }

    private class ConflictVersionException : RuntimeException("409 Conflict")

    companion object {
        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                "服务器地址需以 https:// 或 http:// 开头"
            }
            return trimmed
        }

        private fun entryEpochMillis(e: LedgerEntry): Long {
            if (e.autoPostedAtMillis > 0L) return e.autoPostedAtMillis
            return runCatching { Instant.parse(e.occurredAt).toEpochMilli() }
                .getOrElse { parseIsoLocal(e.occurredAt).toInstant(ZoneOffset.UTC).toEpochMilli() }
        }

        private fun <T> mergeByKey(local: List<T>, remote: List<T>, keyFn: (T) -> String): List<T> {
            val map = LinkedHashMap<String, T>()
            remote.forEach { map[keyFn(it)] = it }
            local.forEach { map[keyFn(it)] = it }
            return map.values.toList()
        }

        fun mergeBooks(local: LedgerBook, remote: LedgerBook): LedgerBook {
            val entryMap = LinkedHashMap<String, LedgerEntry>()
            remote.entries.forEach { entryMap[it.id] = it }
            local.entries.forEach { l ->
                val r = entryMap[l.id]
                if (r == null) {
                    entryMap[l.id] = l
                } else {
                    val lManual = l.manualOverrideFields.size
                    val rManual = r.manualOverrideFields.size
                    val lTime = entryEpochMillis(l)
                    val rTime = entryEpochMillis(r)
                    if (lManual > rManual || (lManual == rManual && lTime >= rTime)) {
                        entryMap[l.id] = l
                    }
                }
            }
            val mergedEntries = entryMap.values.sortedByDescending { entryEpochMillis(it) }

            return local.copy(
                updatedAt = Instant.now().toString(),
                entries = mergedEntries,
                budgets = mergeByKey(local.budgets, remote.budgets) { it.id },
                goals = mergeByKey(local.goals, remote.goals) { it.id },
                subscriptions = mergeByKey(local.subscriptions, remote.subscriptions) { it.id },
                assetAccounts = mergeByKey(local.assetAccounts, remote.assetAccounts) { it.id },
                customRules = mergeByKey(local.customRules, remote.customRules) { it.id },
                favoriteLocations = mergeByKey(local.favoriteLocations, remote.favoriteLocations) { it.id },
                merchantCategories = remote.merchantCategories + local.merchantCategories,
                settings = local.settings.copy(
                    customCategories = mergeByKey(
                        local.settings.customCategories,
                        remote.settings.customCategories,
                    ) { it.id },
                    currencyRates = remote.settings.currencyRates + local.settings.currencyRates,
                    autoCurrencyRates = remote.settings.autoCurrencyRates + local.settings.autoCurrencyRates,
                ),
            )
        }
    }
}
