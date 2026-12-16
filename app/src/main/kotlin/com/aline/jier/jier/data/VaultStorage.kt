package com.aline.jier.jier.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.FragmentActivity
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aline.jier.jier.VaultCipher
import com.aline.jier.jier.engine.ClassificationEngine
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.VaultSettings
import com.aline.jier.jier.model.parseIsoLocal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume

@Serializable
data class EncryptedBackupEnvelope(
    val format: String = BACKUP_FORMAT_V2,
    val exportedAt: String = Instant.now().toString(),
    val app: String = "chaoxi",
    val cipherText: String = "",
)

@Serializable
data class BackupPayloadBook(
    val book: LedgerBook,
    val exportedAt: String = Instant.now().toString(),
)

@Serializable
data class SnapshotExportEnvelope(
    val exportedAt: String,
    val reportMonth: String,
    val book: LedgerBook,
)

const val BACKUP_FORMAT_V2 = "chaoxi.encrypted_backup.v2"
const val BACKUP_FORMAT_LEGACY_V1 = "jier.encrypted_backup.v1"

class VaultStorage(private val context: Context) {
    private val cipher = VaultCipher()
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val primaryVaultFile: File
        get() = File(context.filesDir, "chaoxi_vault.enc")

    private val legacyVaultFile: File
        get() = File(context.filesDir, "jier_vault.esa")

    private val flutterSupportVaultFile: File
        get() = File(context.filesDir.parentFile, "app_flutter/chaoxi_vault.enc")

    private val biometricPrefs by lazy {
        runCatching {
            val key = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "chaoxi_biometric_vault",
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse {
            context.getSharedPreferences("chaoxi_biometric_vault_fallback", Context.MODE_PRIVATE)
        }
    }

    fun hasVault(): Boolean =
        primaryVaultFile.exists() || legacyVaultFile.exists() || flutterSupportVaultFile.exists()

    suspend fun createVault(passphrase: String, confidentialMode: Boolean): LedgerBook = withContext(Dispatchers.IO) {
        val book = LedgerBook(
            settings = VaultSettings(
                confidentialModeEnabled = confidentialMode,
                maskAmounts = confidentialMode,
                quickLockOnBackground = confidentialMode,
            )
        )
        saveBook(book, passphrase)
        book
    }

    suspend fun unlockVault(passphrase: String): LedgerBook = withContext(Dispatchers.IO) {
        val activeFile = when {
            primaryVaultFile.exists() -> primaryVaultFile
            legacyVaultFile.exists() -> legacyVaultFile
            flutterSupportVaultFile.exists() -> flutterSupportVaultFile
            else -> error("尚未创建加密账本")
        }
        val rawCipher = activeFile.readText(Charsets.UTF_8).trim()
        val plaintext = cipher.decrypt(rawCipher, passphrase)
        val decoded = json.decodeFromString(LedgerBook.serializer(), plaintext)
        val migrated = migrateBook(decoded)
        if (!rawCipher.startsWith("cx2:") || activeFile != primaryVaultFile) {
            saveBook(migrated, passphrase)
            if (legacyVaultFile.exists() && activeFile == legacyVaultFile) {
                runCatching { legacyVaultFile.delete() }
            }
        }
        migrated
    }

    suspend fun saveBook(book: LedgerBook, passphrase: String) = withContext(Dispatchers.IO) {
        val updated = book.copy(updatedAt = Instant.now().toString())
        val encoded = json.encodeToString(LedgerBook.serializer(), updated)
        val encrypted = cipher.encrypt(encoded, passphrase)
        val vault = android.util.AtomicFile(primaryVaultFile)
        val output = vault.startWrite()
        try {
            output.write(encrypted.toByteArray(Charsets.UTF_8))
            output.fd.sync()
            vault.finishWrite(output)
            check(primaryVaultFile.readText(Charsets.UTF_8) == encrypted) { "账本写入校验失败" }
        } catch (failure: Throwable) {
            vault.failWrite(output)
            throw failure
        }
    }

    suspend fun resetVault() = withContext(Dispatchers.IO) {
        listOf(primaryVaultFile, legacyVaultFile, flutterSupportVaultFile).forEach { file ->
            if (file.exists()) file.delete()
        }
        clearBiometricPassphrase()
    }

    fun isBiometricAvailable(): Boolean {
        val mgr = BiometricManager.from(context)
        return mgr.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun hasSavedBiometricPassphrase(): Boolean =
        !biometricPrefs.getString(KEY_BIOMETRIC_PASSPHRASE, null).isNullOrBlank()

    fun saveBiometricPassphrase(passphrase: String) {
        biometricPrefs.edit().putString(KEY_BIOMETRIC_PASSPHRASE, passphrase).apply()
    }

    fun clearBiometricPassphrase() {
        biometricPrefs.edit().remove(KEY_BIOMETRIC_PASSPHRASE).apply()
    }

    fun getSavedBiometricPassphrase(): String? =
        biometricPrefs.getString(KEY_BIOMETRIC_PASSPHRASE, null)

    fun saveCloudCredentials(syncToken: String, e2eePassphrase: String) {
        biometricPrefs.edit()
            .putString(KEY_CLOUD_SYNC_TOKEN, syncToken)
            .putString(KEY_CLOUD_E2EE_PASSPHRASE, e2eePassphrase)
            .apply()
    }

    fun getCloudSyncToken(): String =
        biometricPrefs.getString(KEY_CLOUD_SYNC_TOKEN, "") ?: ""

    fun getCloudPassphrase(): String =
        biometricPrefs.getString(KEY_CLOUD_E2EE_PASSPHRASE, "") ?: ""

    fun clearCloudCredentials() {
        biometricPrefs.edit()
            .remove(KEY_CLOUD_SYNC_TOKEN)
            .remove(KEY_CLOUD_E2EE_PASSPHRASE)
            .apply()
    }

    fun saveCloudAccountSession(
        sessionToken: String,
        username: String,
        displayName: String,
        role: String,
        hasKeyBundle: Boolean,
        masterKey: String?,
    ) {
        biometricPrefs.edit().apply {
            putString(KEY_CLOUD_SESSION_TOKEN, sessionToken)
            putString(KEY_CLOUD_USERNAME, username)
            putString(KEY_CLOUD_DISPLAY_NAME, displayName)
            putString(KEY_CLOUD_ROLE, role)
            putBoolean(KEY_CLOUD_HAS_KEY_BUNDLE, hasKeyBundle)
            if (!masterKey.isNullOrBlank()) {
                putString(KEY_CLOUD_E2EE_PASSPHRASE, masterKey)
            }
        }.apply()
    }

    fun getCloudSessionToken(): String = biometricPrefs.getString(KEY_CLOUD_SESSION_TOKEN, "") ?: ""
    fun getCloudUsername(): String = biometricPrefs.getString(KEY_CLOUD_USERNAME, "") ?: ""
    fun getCloudDisplayName(): String = biometricPrefs.getString(KEY_CLOUD_DISPLAY_NAME, "") ?: ""
    fun getCloudRole(): String = biometricPrefs.getString(KEY_CLOUD_ROLE, "") ?: ""
    fun getCloudHasKeyBundle(): Boolean = biometricPrefs.getBoolean(KEY_CLOUD_HAS_KEY_BUNDLE, false)

    fun clearCloudAccountSession() {
        biometricPrefs.edit()
            .remove(KEY_CLOUD_SESSION_TOKEN)
            .remove(KEY_CLOUD_USERNAME)
            .remove(KEY_CLOUD_DISPLAY_NAME)
            .remove(KEY_CLOUD_ROLE)
            .remove(KEY_CLOUD_HAS_KEY_BUNDLE)
            .remove(KEY_CLOUD_E2EE_PASSPHRASE)
            .apply()
    }

    suspend fun authenticateBiometric(activity: FragmentActivity, title: String = "生物识别解锁知账"): Boolean =
        suspendCancellableCoroutine { cont ->
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (cont.isActive) cont.resume(false)
                    }

                    override fun onAuthenticationFailed() {
                        // Let user retry inside system prompt
                    }
                }
            )
            cont.invokeOnCancellation {
                runCatching { prompt.cancelAuthentication() }
            }
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("验证指纹或面容以解密本地账本")
                .setNegativeButtonText("改用口令")
                .build()
            runCatching {
                prompt.authenticate(info)
            }.onFailure {
                if (cont.isActive) cont.resume(false)
            }
        }

    internal data class ExportReportArtifact(
        val mime: String,
        val fileName: String,
        val content: String,
    )

    internal fun buildReportArtifacts(book: LedgerBook): List<ExportReportArtifact> {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm").format(LocalDateTime.now())
        val monthKey = DateTimeFormatter.ofPattern("yyyy-MM").format(LocalDate.now())

        val catRows = buildString {
            appendLine("month,category,pillar,expense,budget,usage_rate,transaction_count")
            val monthEntries = book.entries.filter {
                it.type == EntryType.expense &&
                    it.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM")) == monthKey
            }
            AppCategories.expenseCategories(book.settings).forEach { cat ->
                val catEntries = monthEntries.filter { it.categoryId == cat.id }
                val spent = catEntries.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val budget = book.budgets.firstOrNull { !it.isOverall && it.categoryId == cat.id }?.limitAmount ?: 0.0
                val rate = if (budget > 0) String.format(Locale.US, "%.2f%%", spent / budget * 100) else "0.00%"
                appendLine(
                    "$monthKey,${csvEsc(cat.name)},${csvEsc(cat.pillar.label)}," +
                        "${String.format(Locale.US, "%.2f", spent)},${String.format(Locale.US, "%.2f", budget)},$rate,${catEntries.size}"
                )
            }
        }

        val periodByRange = book.periods
        val entriesCsv = buildString {
            appendLine("date,time,type,category,period_name,title,merchant,counterparty_name,amount,currency,channel,source,tags,auto_captured,note,refunded_amount,net_amount")
            book.entries.sortedByDescending { it.occurredAt }.forEach { e ->
                val dt = e.occurredLocalDateTime()
                val date = dt.toLocalDate().toString()
                val time = dt.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))
                val catName = AppCategories.byId(e.categoryId, book.settings).name
                val periodName = periodByRange.firstOrNull { p ->
                    val s = parseIsoLocal(p.startAt)
                    val end = parseIsoLocal(p.endAt)
                    !dt.isBefore(s) && !dt.isAfter(end)
                }?.name.orEmpty()
                appendLine(
                    listOf(
                        date,
                        time,
                        e.type.name,
                        csvEsc(catName),
                        csvEsc(periodName),
                        csvEsc(e.title),
                        csvEsc(e.merchant),
                        csvEsc(e.counterpartyName),
                        String.format(Locale.US, "%.2f", e.amount),
                        e.currency,
                        e.channel.name,
                        csvEsc(e.sourceLabel),
                        csvEsc(e.tags.joinToString("|")),
                        e.autoCaptured.toString(),
                        csvEsc(e.note),
                        String.format(Locale.US, "%.2f", e.refundedAmount),
                        String.format(Locale.US, "%.2f", e.netAmount),
                    ).joinToString(",")
                )
            }
        }

        val snapshot = json.encodeToString(
            SnapshotExportEnvelope.serializer(),
            SnapshotExportEnvelope(
                exportedAt = Instant.now().toString(),
                reportMonth = monthKey,
                book = book,
            )
        )

        return listOf(
            ExportReportArtifact("text/csv", "chaoxi_category_report_$stamp.csv", catRows),
            ExportReportArtifact("text/csv", "chaoxi_entries_$stamp.csv", entriesCsv),
            ExportReportArtifact("application/json", "chaoxi_snapshot_$stamp.json", snapshot),
        )
    }

    suspend fun exportReportsToFolder(treeUri: Uri, book: LedgerBook): List<String> = withContext(Dispatchers.IO) {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: error("无法写入所选目录")
        val written = mutableListOf<String>()
        buildReportArtifacts(book).forEach { item ->
            createDoc(dir, item.mime, item.fileName, item.content)?.let { written += it }
        }
        written
    }

    suspend fun exportReportsToDownloads(book: LedgerBook): List<String> = withContext(Dispatchers.IO) {
        val written = mutableListOf<String>()
        buildReportArtifacts(book).forEach { item ->
            val location = saveTextToDownloadsOrAppFiles(item.fileName, item.mime, item.content)
            written += location
        }
        written
    }

    private fun buildEncryptedBackupJson(book: LedgerBook, backupPassword: String): String {
        val payload = json.encodeToString(
            BackupPayloadBook.serializer(),
            BackupPayloadBook(book = book, exportedAt = Instant.now().toString())
        )
        val encrypted = cipher.encrypt(payload, backupPassword)
        return json.encodeToString(
            EncryptedBackupEnvelope.serializer(),
            EncryptedBackupEnvelope(
                format = BACKUP_FORMAT_V2,
                exportedAt = Instant.now().toString(),
                app = "chaoxi",
                cipherText = encrypted,
            )
        )
    }

    suspend fun exportEncryptedBackup(uri: Uri, book: LedgerBook, backupPassword: String) =
        withContext(Dispatchers.IO) {
            val envelope = buildEncryptedBackupJson(book, backupPassword)
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(envelope.toByteArray(Charsets.UTF_8))
            } ?: error("无法写入备份文件")
        }

    suspend fun exportEncryptedBackupToDownloads(book: LedgerBook, backupPassword: String): String =
        withContext(Dispatchers.IO) {
            val envelope = buildEncryptedBackupJson(book, backupPassword)
            val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(LocalDateTime.now())
            saveTextToDownloadsOrAppFiles("zhizhang_backup_$stamp.json", "application/json", envelope)
        }

    suspend fun exportEncryptedBackupForShare(book: LedgerBook, backupPassword: String): File =
        withContext(Dispatchers.IO) {
            val envelope = buildEncryptedBackupJson(book, backupPassword)
            val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(LocalDateTime.now())
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val file = File(dir, "zhizhang_backup_$stamp.json")
            file.writeText(envelope, Charsets.UTF_8)
            file
        }

    private fun saveTextToDownloadsOrAppFiles(fileName: String, mime: String, content: String): String {
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Chaoxi")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入系统下载目录")
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return "Download/Chaoxi/$fileName"
                } catch (e: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
            }
        }
        val fallbackDir = (context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "exports")).apply {
            mkdirs()
        }
        val outFile = File(fallbackDir, fileName)
        outFile.writeBytes(bytes)
        return outFile.absolutePath
    }

    suspend fun importBackupFromUri(uri: Uri, backupPassword: String?): LedgerBook =
        withContext(Dispatchers.IO) {
            val raw = context.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: error("无法读取备份文件")

            // Check encrypted envelope first
            val envelope = runCatching {
                json.decodeFromString(EncryptedBackupEnvelope.serializer(), raw)
            }.getOrNull()

            if (envelope != null &&
                (envelope.format == BACKUP_FORMAT_V2 || envelope.format == BACKUP_FORMAT_LEGACY_V1) &&
                envelope.cipherText.isNotBlank()
            ) {
                val pass = backupPassword?.takeIf { it.isNotBlank() }
                    ?: error("需要输入备份口令才能解密")
                val decrypted = cipher.decrypt(envelope.cipherText, pass)
                val payload = runCatching {
                    json.decodeFromString(BackupPayloadBook.serializer(), decrypted).book
                }.getOrElse {
                    json.decodeFromString(LedgerBook.serializer(), decrypted)
                }
                return@withContext migrateBook(payload)
            }

            // Try snapshot JSON
            val snapshot = runCatching {
                json.decodeFromString(SnapshotExportEnvelope.serializer(), raw).book
            }.getOrNull() ?: json.decodeFromString(LedgerBook.serializer(), raw)

            migrateBook(snapshot)
        }

    fun isEncryptedBackupFile(uri: Uri): Boolean {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull() ?: return false
        val envelope = runCatching {
            json.decodeFromString(EncryptedBackupEnvelope.serializer(), raw)
        }.getOrNull() ?: return false
        return envelope.format == BACKUP_FORMAT_V2 || envelope.format == BACKUP_FORMAT_LEGACY_V1
    }

    private fun createDoc(dir: DocumentFile, mime: String, name: String, content: String): String? {
        val doc = dir.createFile(mime, name) ?: return null
        context.contentResolver.openOutputStream(doc.uri)?.use {
            it.write(content.toByteArray(Charsets.UTF_8))
        }
        return name
    }

    private fun csvEsc(v: String): String {
        val cleaned = v.replace("\r", " ").replace("\n", " ")
        return if (cleaned.contains(",") || cleaned.contains("\"")) {
            "\"${cleaned.replace("\"", "\"\"")}\""
        } else cleaned
    }

    internal fun migrateBook(book: LedgerBook): LedgerBook {
        val cleanedEntries = book.entries.map { entry ->
            var next = entry
            if (next.autoCaptured && next.occurredAt.endsWith("Z")) {
                val local = runCatching {
                    Instant.parse(next.occurredAt).atZone(ZoneId.systemDefault()).toInstant().toString()
                }.getOrNull()
                if (local != null) next = next.copy(occurredAt = local)
            }
            if (next.currency.isBlank()) next = next.copy(currency = "CNY")
            next
        }
        return book.copy(entries = ClassificationEngine.linkRefundBindings(cleanedEntries))
    }

    private companion object {
        const val KEY_BIOMETRIC_PASSPHRASE = "vault_biometric_passphrase"
        const val KEY_CLOUD_SYNC_TOKEN = "cloud_sync_token"
        const val KEY_CLOUD_E2EE_PASSPHRASE = "cloud_e2ee_passphrase"
        const val KEY_CLOUD_SESSION_TOKEN = "cloud_session_token"
        const val KEY_CLOUD_USERNAME = "cloud_username"
        const val KEY_CLOUD_DISPLAY_NAME = "cloud_display_name"
        const val KEY_CLOUD_ROLE = "cloud_role"
        const val KEY_CLOUD_HAS_KEY_BUNDLE = "cloud_has_key_bundle"
    }
}
