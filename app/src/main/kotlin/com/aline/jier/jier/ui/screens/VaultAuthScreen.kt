package com.aline.jier.jier.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.components.ChaoxiCard

@Composable
fun VaultAuthScreen(
    isSetup: Boolean,
    biometricAvailable: Boolean,
    biometricSaved: Boolean,
    activity: FragmentActivity?,
    onCreateVault: (passphrase: String, confidential: Boolean, enableBiometric: Boolean) -> Unit,
    onUnlockPassphrase: (String) -> Unit,
    onUnlockBiometric: (FragmentActivity) -> Unit,
    onResetVault: () -> Unit,
) {
    var passphrase by rememberSaveable { mutableStateOf("") }
    var confirmPassphrase by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var confidentialMode by rememberSaveable { mutableStateOf(true) }
    var enableBiometric by rememberSaveable { mutableStateOf(biometricAvailable) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(isSetup, biometricSaved) {
        if (!isSetup && biometricSaved && activity != null) {
            onUnlockBiometric(activity)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Surface(
                modifier = Modifier.size(72.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isSetup) Icons.Default.Shield else Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (isSetup) tr("创建知账加密账本", "Create ZhiZhang Vault", "知帳暗号化ボールト作成")
                    else tr("知账已锁定", "ZhiZhang Locked", "知帳はロックされています"),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = if (isSetup) {
                        tr(
                            "AES-256-GCM 本地加密存储，不上传云端。请设置至少 6 位口令。",
                            "Encrypted locally with AES-256-GCM. Never uploaded. Set at least 6 characters.",
                            "AES-256-GCM で端末内に暗号化保存。6文字以上のパスコードを設定してください。",
                        )
                    } else {
                        tr(
                            "验证本地口令或生物识别以解密你的账本数据。",
                            "Enter passphrase or biometrics to decrypt your local ledger.",
                            "パスコードまたは生体認証でローカル家計簿を復号します。",
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            ChaoxiCard(shape = MaterialTheme.shapes.extraLarge) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = {
                            Text(
                                if (isSetup) tr("设置加密口令（至少 6 位）", "Passphrase (min 6 chars)", "パスコード設定（6文字以上）")
                                else tr("输入解锁口令", "Enter Passphrase", "パスコードを入力")
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = if (isSetup) ImeAction.Next else ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (!isSetup) onUnlockPassphrase(passphrase) }
                        ),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                    )

                    if (isSetup) {
                        OutlinedTextField(
                            value = confirmPassphrase,
                            onValueChange = { confirmPassphrase = it },
                            label = { Text(tr("确认加密口令", "Confirm Passphrase", "パスコード確認")) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("机密隐私模式", "Confidential Privacy Mode", "シークレットモード"), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    tr(
                                        "默认隐藏金额、切后台自动上锁并禁止截屏",
                                        "Mask amounts, auto-lock on background & block screenshots",
                                        "金額を隠す・バックグラウンド時ロック・スクショ防止",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = confidentialMode, onCheckedChange = { confidentialMode = it })
                        }

                        if (biometricAvailable) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tr("开启指纹 / 面容解锁", "Enable Biometric Unlock", "生体認証を有効化"), style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        tr(
                                            "使用系统 Keystore 加密保存解锁凭据",
                                            "Store encrypted unlock key via Android Keystore",
                                            "Android Keystore で認証キーを安全に保護",
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(checked = enableBiometric, onCheckedChange = { enableBiometric = it })
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    val canSubmit = if (isSetup) {
                        passphrase.length >= 6 && passphrase == confirmPassphrase
                    } else {
                        passphrase.isNotBlank()
                    }

                    Button(
                        onClick = {
                            if (isSetup) {
                                onCreateVault(passphrase, confidentialMode, enableBiometric)
                            } else {
                                onUnlockPassphrase(passphrase)
                            }
                        },
                        enabled = canSubmit,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            if (isSetup) tr("创建并进入账本", "Create & Open Vault", "ボールトを作成して開始")
                            else tr("解锁账本", "Unlock Vault", "ロック解除")
                        )
                    }

                    if (!isSetup && biometricSaved && activity != null) {
                        OutlinedButton(
                            onClick = { onUnlockBiometric(activity) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(tr("使用指纹 / 面容解锁", "Unlock with Biometrics", "生体認証で解除"))
                        }
                    }
                }
            }

            if (!isSetup) {
                TextButton(onClick = { confirmReset = true }) {
                    Text(tr("忘记口令？重置本地账本", "Forgot Passphrase? Reset Vault", "パスコードを忘れた場合（初期化）"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(tr("确认重置本地账本？", "Reset Local Vault?", "ローカル家計簿を初期化しますか？")) },
            text = {
                Text(
                    tr(
                        "此操作会删除本地加密账本文件且无法找回。如有外部加密备份，可在重置后重新导入恢复。",
                        "This permanently deletes the local encrypted vault. You can re-import an encrypted backup afterwards.",
                        "端末内の暗号化家計簿データを削除します。外部バックアップがあれば後で復元できます。",
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    onResetVault()
                }) { Text(tr("确认重置", "Reset", "初期化"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(tr("取消", "Cancel", "キャンセル")) }
            },
        )
    }
}
