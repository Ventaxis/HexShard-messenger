package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.updates.AppUpdate
import com.example.updates.AppUpdateManager
import com.example.ui.theme.HexDarkSurfaceElevated
import com.example.ui.theme.HexShardTeal
import com.example.ui.theme.HexTextPrimary
import com.example.ui.theme.HexTextSecondary
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun UpdateCenterDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isRu = LocalStrings.current == RussianStrings
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    fun install(apk: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(AppUpdateManager.unknownSourcesIntent(context))
            status = if (isRu) {
                "Разрешите установку из HexShard, затем вернитесь и нажмите «Установить»."
            } else {
                "Allow installs from HexShard, then come back and tap Install."
            }
            return
        }
        context.startActivity(AppUpdateManager.installIntent(context, apk))
    }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        modifier = Modifier.testTag("update_center_dialog"),
        containerColor = HexDarkSurfaceElevated,
        icon = { Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = HexShardTeal) },
        title = { Text(if (isRu) "Обновления и исправления" else "Updates & fixes", color = HexTextPrimary) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text(
                    if (isRu) "Текущая версия: ${BuildConfig.VERSION_NAME}" else "Current version: ${BuildConfig.VERSION_NAME}",
                    color = HexTextSecondary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (isRu) {
                        "Обновления загружаются только из официального GitHub-релиза. Контрольная сумма и подпись APK проверяются до установки."
                    } else {
                        "Updates come only from the official GitHub release. The APK checksum and signature are verified before install."
                    },
                    color = HexTextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
                update?.let {
                    Spacer(Modifier.height(18.dp))
                    Text("HexShard ${it.versionName}", color = HexTextPrimary, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        it.notes.ifBlank { if (isRu) "Исправления ошибок и улучшение стабильности." else "Bug fixes and stability improvements." },
                        color = HexTextSecondary
                    )
                }
                status?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = HexTextSecondary)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !checking && !downloading,
                colors = ButtonDefaults.buttonColors(containerColor = HexShardTeal),
                modifier = Modifier.testTag("update_center_action"),
                onClick = {
                    downloadedApk?.let { install(it); return@Button }
                    val available = update
                    if (available != null) {
                        scope.launch {
                            downloading = true
                            status = if (isRu) "Загрузка и проверка APK…" else "Downloading and verifying the APK…"
                            AppUpdateManager.downloadAndVerify(context, available)
                                .onSuccess {
                                    downloadedApk = it
                                    status = if (isRu) {
                                        "APK проверен. Android покажет подтверждение установки."
                                    } else {
                                        "APK verified. Android will ask you to confirm the install."
                                    }
                                    install(it)
                                }
                                .onFailure {
                                    val reason = it.message ?: if (isRu) "не удалось загрузить обновление" else "download failed"
                                    status = (if (isRu) "Ошибка: " else "Error: ") + reason
                                }
                            downloading = false
                        }
                    } else {
                        scope.launch {
                            checking = true
                            status = if (isRu) "Проверка официального релиза…" else "Checking the official release…"
                            AppUpdateManager.checkForUpdate()
                                .onSuccess {
                                    update = it
                                    status = if (it == null) {
                                        if (isRu) "Установлена последняя версия." else "You are on the latest version."
                                    } else null
                                }
                                .onFailure {
                                    val reason = it.message ?: if (isRu) "не удалось проверить обновление" else "check failed"
                                    status = (if (isRu) "Ошибка: " else "Error: ") + reason
                                }
                            checking = false
                        }
                    }
                }
            ) {
                Text(when {
                    downloading -> if (isRu) "Загрузка…" else "Downloading…"
                    checking -> if (isRu) "Проверка…" else "Checking…"
                    downloadedApk != null -> if (isRu) "Установить" else "Install"
                    update != null -> if (isRu) "Скачать и установить" else "Download & install"
                    else -> if (isRu) "Проверить" else "Check"
                })
            }
        },
        dismissButton = { TextButton(enabled = !downloading, onClick = onDismiss) { Text(if (isRu) "Закрыть" else "Close") } }
    )
}