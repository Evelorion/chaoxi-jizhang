package com.aline.jier.jier.data

import android.os.Build
import com.aline.jier.jier.VaultCipher
import com.aline.jier.jier.engine.ClassificationEngine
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

data class CloudBootstrapStatus(
    val initialized: Boolean,
    val allowSelfRegistration: Boolean,
    val autoDiscoverNewVaults: Boolean,
)

data class CloudAccountAuthOutcome(
    val sessionToken: String = "",
    val username: String = "",
    val displayName: String = "",
    val role: String = "user",
    val defaultVaultId: String = "",
    val hasKeyBundle: Boolean = false,
    val vaultIds: List<String> = emptyList(),
    val masterKey: String = "",
    val recoveryKeyJustCreated: String? = null,
    val requires2fa: Boolean = false,
    val pending2faTicket: String? = null,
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

    suspend fun fetchBootstrap(serverUrl: String): Result<CloudBootstrapStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            val obj = httpJson("GET", "$base/api/v1/auth/bootstrap")
            CloudBootstrapStatus(
                initialized = obj.optBoolean("initialized", false),
                allowSelfRegistration = obj.optBoolean("allowSelfRegistration", true),
                autoDiscoverNewVaults = obj.optBoolean("autoDiscoverNewVaults", true),
            )
        }
    }

    suspend fun registerOrSetupAdmin(
        serverUrl: String,
        username: String,
        displayName: String,
        password: String,
        isSetupAdmin: Boolean,
    ): Result<CloudAccountAuthOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            val u = username.trim()
            require(u.length >= 3) { "用户名至少 3 个字符" }
            require(password.length >= 6) { "登录密码至少 6 位" }

            val generated = cipher.createAccountKeyBundle(password)
            val payload = JSONObject().apply {
                put("username", u)
                if (displayName.isNotBlank()) put("displayName", displayName.trim())
                put("password", password)
                put(
                    "keyBundle",
                    JSONObject().apply {
                        put("wrappedByPassword", generated.wrappedByPassword)
                        put("wrappedByRecovery", generated.wrappedByRecovery)
                        put("recoveryAuthToken", generated.recoveryAuthToken)
                    }
                )
            }
            val endpoint = if (isSetupAdmin) "/api/v1/auth/setup-admin" else "/api/v1/auth/register"
            val obj = httpJson("POST", "$base$endpoint", payload.toString())
            parseSessionAuthResponse(obj, unwrapPassword = password, recoveryKey = generated.recoveryKey)
        }
    }

    suspend fun loginAccount(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<CloudAccountAuthOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            val u = username.trim()
            require(u.isNotBlank() && password.isNotEmpty()) { "请输入用户名与登录密码" }
            val payload = JSONObject().put("username", u).put("password", password)
            val obj = httpJson("POST", "$base/api/v1/auth/login", payload.toString())
            if (obj.optBoolean("requires2fa", false)) {
                return@runCatching CloudAccountAuthOutcome(
                    username = u,
                    requires2fa = true,
                    pending2faTicket = obj.optString("pendingTicket"),
                )
            }
            parseSessionAuthResponse(obj, unwrapPassword = password)
        }
    }

    suspend fun verify2faLogin(
        serverUrl: String,
        pendingTicket: String,
        code: String,
        passwordForUnwrap: String,
    ): Result<CloudAccountAuthOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            require(code.isNotBlank()) { "请输入 6 位动态验证码或恢复码" }
            val payload = JSONObject().put("pendingTicket", pendingTicket).put("code", code.trim())
            val obj = httpJson("POST", "$base/api/v1/auth/login/2fa", payload.toString())
            parseSessionAuthResponse(obj, unwrapPassword = passwordForUnwrap)
        }
    }

    suspend fun recoverPasswordWithPrivateKey(
        serverUrl: String,
        username: String,
        recoveryKey: String,
        newPassword: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(serverUrl)
            val u = username.trim()
            require(u.isNotBlank()) { "请输入用户名" }
            require(newPassword.length >= 6) { "新登录密码至少 6 位" }
            val (_, authToken) = cipher.deriveRecoverySecrets(recoveryKey)
            val fetchObj = httpJson(
                "POST",
                "$base/api/v1/auth/recovery/fetch",
                JSONObject().put("username", u).put("recoveryAuthToken", authToken).toString(),
            )
            val ticket = fetchObj.getString("recoveryTicket")
            val wrappedByRecovery = fetchObj.getString("wrappedByRecovery")
            val masterKey = cipher.unwrapMasterKeyWithRecoveryKey(wrappedByRecovery, recoveryKey)
            val newWrappedByPass = cipher.wrapMasterKeyWithPassword(masterKey, newPassword)
            httpJson(
                "POST",
                "$base/api/v1/auth/recovery/complete",
                JSONObject()
                    .put("recoveryTicket", ticket)
                    .put("newPassword", newPassword)
                    .put("wrappedByPassword", newWrappedByPass)
                    .toString(),
            )
            Unit
        }
    }

    suspend fun logoutSession(serverUrl: String, sessionToken: String) = withContext(Dispatchers.IO) {
        runCatching {
            if (sessionToken.isBlank()) return@runCatching
            val base = normalizeBaseUrl(sessionUrlBase(serverUrl))
            httpJson("POST", "$base/api/v1/auth/logout", "{}", bearer = sessionToken)
        }
    }

    private fun sessionUrlBase(raw: String): String = raw.ifBlank { "http://localhost:8787" }

    private fun parseSessionAuthResponse(
        obj: JSONObject,
        unwrapPassword: String,
        recoveryKey: String? = null,
    ): CloudAccountAuthOutcome {
        val sessionToken = obj.getString("sessionToken")
        val userObj = obj.getJSONObject("user")
        val vaultsArr = obj.optJSONArray("vaults")
        val vaultIds = buildList {
            if (vaultsArr != null) {
                for (i in 0 until vaultsArr.length()) {
                    vaultsArr.optJSONObject(i)?.optString("vaultId")?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val keyBundleObj = obj.optJSONObject("keyBundle")
        val wrappedByPass = keyBundleObj?.optString("wrappedByPassword").orEmpty()
        val masterKey = if (wrappedByPass.startsWith("cx2:") && unwrapPassword.isNotEmpty()) {
            cipher.unwrapMasterKeyWithPassword(wrappedByPass, unwrapPassword)
        } else {
            ""
        }
        return CloudAccountAuthOutcome(
            sessionToken = sessionToken,
            username = userObj.optString("username"),
            displayName = userObj.optString("displayName"),
            role = userObj.optString("role", "user"),
            defaultVaultId = userObj.optString("defaultVaultId"),
            hasKeyBundle = userObj.optBoolean("hasKeyBundle", wrappedByPass.startsWith("cx2:")),
            vaultIds = vaultIds,
            masterKey = masterKey,
            recoveryKeyJustCreated = recoveryKey,
        )
    }

    private fun httpJson(
        method: String,
        urlString: String,
        bodyText: String? = null,
        bearer: String? = null,
    ): JSONObject {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            if (!bearer.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $bearer")
            if (bodyText != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            connectTimeout = 10_000
            readTimeout = 20_000
        }
        if (bodyText != null) {
            conn.outputStream.use { it.write(bodyText.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            val detail = runCatching { JSONObject(resp).optString("error") }.getOrDefault(resp)
            error("HTTP $code: $detail")
        }
        return if (resp.isBlank()) JSONObject() else JSONObject(resp)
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
            require(token.length >= 4) { "请先登录账号或填写 4 位以上访问令牌" }
            require(passphrase.length >= 4) { "端到端加密口令至少 4 个字符" }

            val expectedVersion = localBook.settings.cloudLastSyncedVersion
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
            val mergedEntries = ClassificationEngine.linkRefundBindings(
                entryMap.values.sortedByDescending { entryEpochMillis(it) }
            )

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
                captureDelayProfile = (remote.captureDelayProfile.keys + local.captureDelayProfile.keys)
                    .associateWith { k -> maxOf(remote.captureDelayProfile[k] ?: 0, local.captureDelayProfile[k] ?: 0) },
                captureSequence = (remote.captureSequence.keys + local.captureSequence.keys)
                    .associateWith { k -> maxOf(remote.captureSequence[k] ?: 0, local.captureSequence[k] ?: 0) },
                captureTemplates = remote.captureTemplates + local.captureTemplates,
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
