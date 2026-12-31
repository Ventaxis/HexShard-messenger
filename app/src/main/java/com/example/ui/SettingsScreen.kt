package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import com.example.R
import com.example.BuildConfig

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import com.example.network.supabase.ChallengeVerifyResult
import com.example.network.supabase.SupabaseAuthService
import com.example.network.supabase.TelegramChallenge
import com.example.ui.theme.*
import com.example.ui.HexCard
import com.example.ui.HexSectionHeader
import com.example.ui.hexPressEffect
import com.example.data.database.AppDatabase
import com.example.data.database.ChatRepository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onNavigateToFaq: () -> Unit,
    onNavigateToPrivacy: () -> Unit,
    onNavigateToTerms: () -> Unit,
    onLogout: () -> Unit = {},
    onDeleteAccount: () -> Unit = {},
    onTriggerCatchUpSync: () -> Unit = {},
    onCreateDirectConversation: suspend (String, String) -> Result<com.example.data.database.ChatEntity>? = { _, _ -> null }
) {
    val context = LocalContext.current
    val strings = LocalStrings.current
    val currentLang = LocalAppLanguage.current
    
    val currentUserId = remember { com.example.data.SecurePrefsManager.getUserId(context) }
    val initialUsername = remember { com.example.data.SecurePrefsManager.getUsername(context) }
    val initialPhone = remember { 
        com.example.data.SecurePrefsManager.getPhone(context)
    }
    val initialAvatar = remember { com.example.data.SecurePrefsManager.getAvatarUri(context, currentUserId) }

    var name by remember { 
        val savedName = com.example.data.SecurePrefsManager.getDisplayName(context, currentUserId)
        mutableStateOf(if (savedName.isNotBlank()) savedName else initialUsername)
    }
    var username by remember { mutableStateOf(initialUsername) }
    var phone by remember { mutableStateOf(initialPhone) }
    var avatarUri by remember { mutableStateOf(initialAvatar) }
    var bio by remember { mutableStateOf(com.example.data.SecurePrefsManager.getBio(context, currentUserId)) }
    var dateOfBirth by remember { mutableStateOf(com.example.data.SecurePrefsManager.getDateOfBirth(context, currentUserId)) }

    var showEditProfile by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var newPassword by remember { mutableStateOf("") }
    var passwordConfirmation by remember { mutableStateOf("") }
    var passwordChanging by remember { mutableStateOf(false) }
    var showNotificationsDialog by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var showLanguage by remember { mutableStateOf(false) }
    var showAiSettings by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showBlockedUsers by remember { mutableStateOf(false) }
    var showTelegramDialog by remember { mutableStateOf(false) }
    var showQrDialog by remember { mutableStateOf(false) }
    var showScanQrDialog by remember { mutableStateOf(false) }
    var showCameraScanner by remember { mutableStateOf(false) }
    var scannedProfile by remember { mutableStateOf<com.example.util.ProfileQrData?>(null) }
    var manualQrInput by remember { mutableStateOf("") }
    var qrStatusMessage by remember { mutableStateOf<String?>(null) }
    var showClaimHexShardDialog by remember { mutableStateOf(false) }
    var showChangeNumberConfirm by remember { mutableStateOf(false) }
    val devIsRu = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN
    val isRu = currentLang == AppLanguage.RUSSIAN
    var devTapStamps by remember { mutableStateOf(listOf<Long>()) }
    var showDevPhraseDialog by rememberSaveable { mutableStateOf(false) }
    var devPhraseInput by rememberSaveable { mutableStateOf("") }
    var devPhraseBusy by remember { mutableStateOf(false) }
    var devUnlockedUntil by remember { mutableStateOf(0L) }
    var devStatus by remember { mutableStateOf<String?>(null) }
    var showDevBansDialog by rememberSaveable { mutableStateOf(false) }
    var banUsername by rememberSaveable { mutableStateOf("") }
    var banBusy by remember { mutableStateOf(false) }
    var banList by rememberSaveable { mutableStateOf("") }

    fun banStatus(r: org.json.JSONObject?, okRu: String, failRu: String) {
        devStatus = if (r != null && r.optBoolean("ok")) okRu else failRu + ": " + (r?.optString("__error") ?: r?.optString("error") ?: "")
    }
    var changingNumber by remember { mutableStateOf(false) }
    var showUpdateCenter by remember { mutableStateOf(false) }
    var showDatePickerDialog by remember { mutableStateOf(false) }

    var creditVisualBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var showCreditVisualDialog by remember { mutableStateOf(false) }
    var leadDevTapCount by remember { mutableIntStateOf(0) }
    var lastLeadDevTapTime by remember { mutableLongStateOf(0L) }
    var devTapCount by remember { mutableIntStateOf(0) }
    var lastDevTapTime by remember { mutableLongStateOf(0L) }

    // Privacy & Backup dialog state
    var backupPassphrase by remember { mutableStateOf("") }
    var isBackupLoading by remember { mutableStateOf(false) }
    var backupStatusMessage by remember { mutableStateOf<String?>(null) }

    // Notifications state: true only when both the in-app preference and the
    // Android 13+ runtime permission allow notifications.
    var notificationsEnabled by remember {
        mutableStateOf(
            com.example.data.SecurePrefsManager.isNotificationsEnabled(context) &&
                (android.os.Build.VERSION.SDK_INT < 33 ||
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.POST_NOTIFICATIONS
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        )
    }
    var inAppSoundsEnabled by remember { mutableStateOf(com.example.data.SecurePrefsManager.isInAppSoundsEnabled(context)) }

    // Privacy shield (S-1 / P2-4): app lock (PIN + biometrics) and screenshot blocking
    var appLockEnabled by remember { mutableStateOf(com.example.security.AppLockManager.isLockEnabled(context)) }
    var appLockBiometricEnabled by remember { mutableStateOf(com.example.data.SecurePrefsManager.isAppLockBiometricEnabled(context)) }
    var blockScreenshotsEnabled by remember { mutableStateOf(com.example.data.SecurePrefsManager.isBlockScreenshotsEnabled(context)) }
    var presenceSharingEnabled by remember { mutableStateOf(com.example.data.SecurePrefsManager.isPresenceSharingEnabled(context)) }
    var showPinSetupDialog by remember { mutableStateOf(false) }
    val biometricAvailable = remember { com.example.security.AppLockBiometrics.isAvailable(context) }

    fun applyBlockScreenshots(enabled: Boolean) {
        blockScreenshotsEnabled = enabled
        com.example.data.SecurePrefsManager.setBlockScreenshotsEnabled(context, enabled)
        // Applies immediately: Settings lives in the same Activity as the content.
        com.example.security.AppLockManager.applyScreenshotProtection(context, enabled)
    }

    fun onAppLockToggle(enabled: Boolean) {
        if (enabled) {
            // The lock turns on only after a PIN has been set in the setup dialog.
            if (com.example.security.AppLockManager.isLockEnabled(context)) {
                appLockEnabled = true
            } else {
                showPinSetupDialog = true
            }
        } else {
            com.example.security.AppLockManager.disable(context)
            appLockEnabled = false
            appLockBiometricEnabled = false
        }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsEnabled = granted
        com.example.data.SecurePrefsManager.setNotificationsEnabled(context, granted)
        if (!granted) {
            Toast.makeText(
                context,
                if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                    "Разрешите уведомления в системных настройках"
                else "Allow notifications in system settings",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    fun applyNotificationsToggle(enabled: Boolean) {
        if (enabled && android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        notificationsEnabled = enabled
        com.example.data.SecurePrefsManager.setNotificationsEnabled(context, enabled)
    }

    // Storage state
    var cacheSizeMb by remember {
        mutableStateOf(
            try {
                val bytes = context.cacheDir.walkTopDown().sumOf { it.length() }
                String.format(java.util.Locale.US, "%.1f MB", bytes.toDouble() / (1024 * 1024))
            } catch (_: Exception) { "0.0 MB" }
        )
    }

    val accountId = remember { com.example.data.SecurePrefsManager.getAccountId(context) }
    val currentSession by com.example.network.supabase.SessionManager.currentSession.collectAsState()
    val activeVirtualNumber = currentSession?.virtualNumber?.takeIf { it.isNotBlank() }
        ?: com.example.data.SecurePrefsManager.getPrivateVirtualNumber(context, currentUserId)
    val privateVirtualNumber = activeVirtualNumber
    var isTelegramVerified by remember(currentUserId) {
        mutableStateOf(
            com.example.data.SecurePrefsManager.isTelegramVerified(context, currentUserId) ||
                currentSession?.isTelegramVerified == true
        )
    }
    var tgChallenge by remember { mutableStateOf<TelegramChallenge?>(null) }
    var tgCodeInput by remember { mutableStateOf("") }
    var tgError by remember { mutableStateOf<String?>(null) }
    var isTgLoading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Profile Background State
    var profileBgPath by remember {
        mutableStateOf(com.example.data.SecurePrefsManager.getProfileBackgroundPath(context, currentUserId))
    }
    var profileBgType by remember {
        mutableStateOf(com.example.data.SecurePrefsManager.getProfileBackgroundType(context, currentUserId))
    }
    var isUploadingBg by remember { mutableStateOf(false) }
    var showBgOptionsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(currentUserId) {
        if (currentUserId.isNotBlank()) {
            com.example.data.SecurePrefsManager.reconcileLegacyProfileDataIfNeeded(context, currentUserId)
            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
            if (token.isNotBlank()) {
                val p = com.example.data.repository.ProfileRepository(context).fetchProfileFromServer(currentUserId, token)
                if (p != null) {
                    name = p.displayName.ifBlank { p.username }
                    username = p.username
                    bio = p.bio
                    dateOfBirth = p.dateOfBirth
                    avatarUri = p.avatarUrl.takeIf { it.isNotBlank() }
                }
                // Fetch active virtual number from server if available
                com.example.network.supabase.VirtualNumberService.fetchActiveVirtualNumber(currentUserId, token, context)
            }
            val bgInfo = com.example.data.repository.ProfileBackgroundManager.syncProfileBackground(context)
            if (bgInfo != null) {
                profileBgPath = bgInfo.storagePath
                profileBgType = bgInfo.mimeType
            }
        }
    }

    val backgroundPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isUploadingBg = true
            scope.launch {
                try {
                    // CODE-102: file validation reads up to 20 MiB — never on Main.
                    val validation = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.example.data.repository.ProfileBackgroundManager.validateUri(context, uri)
                    }
                    if (validation is com.example.data.repository.BackgroundValidationResult.Error) {
                        isUploadingBg = false
                        val msg = when (validation.reason) {
                            com.example.data.repository.ValidationErrorReason.FILE_TOO_LARGE -> strings.fileTooLargeError
                            com.example.data.repository.ValidationErrorReason.UNSUPPORTED_FORMAT -> strings.unsupportedFileFormat
                            else -> validation.details.ifBlank { strings.backgroundUploadFailed }
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        return@launch
                    }

                    val res = com.example.data.repository.ProfileBackgroundManager.uploadProfileBackground(context, uri)
                    res.onSuccess { info ->
                        profileBgPath = info.storagePath
                        profileBgType = info.mimeType
                        isUploadingBg = false
                        Toast.makeText(context, strings.backgroundUpdated, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        isUploadingBg = false
                        Toast.makeText(context, err.message ?: strings.backgroundUploadFailed, Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    isUploadingBg = false
                    Toast.makeText(context, e.message ?: strings.backgroundUploadFailed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    if (showTelegramDialog) {
        AlertDialog(
            onDismissRequest = { showTelegramDialog = false },
            title = { Text(strings.telegramBindingTitle) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = strings.telegramBindingDesc,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Account ID Card with Copy button
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.accountIdLabel,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = accountId.ifBlank { "—" },
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            IconButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clip = ClipData.newPlainText("HexShard ID", accountId)
                                    clipboard.setPrimaryClip(clip)
                                    Toast.makeText(context, strings.accountIdCopied, Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = strings.copyAccountId,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            try {
                                val url = tgChallenge?.deepLink ?: "https://t.me/HexShardBot?start=$accountId"
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(context, "t.me/HexShardBot", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.telegramBotButton)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tgCodeInput,
                        onValueChange = {
                            val digits = it.filter { ch -> ch.isDigit() }
                            if (digits.length <= 6) tgCodeInput = digits
                        },
                        label = { Text(strings.telegramCodePlaceholder) },
                        placeholder = { Text(if (isRu) "6-значный код" else "6-digit code") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    tgError?.let { err ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val token = tgChallenge?.challengeId ?: accountId
                        if (token.isNotBlank() && tgCodeInput.length == 6) {
                            isTgLoading = true
                            tgError = null
                            scope.launch {
                                when (val res = SupabaseAuthService.verifyTelegramChallenge(token, tgCodeInput, context)) {
                                    is ChallengeVerifyResult.Success -> {
                                        isTelegramVerified = true
                                        showTelegramDialog = false
                                        isTgLoading = false
                                        Toast.makeText(context, strings.telegramConnected, Toast.LENGTH_SHORT).show()
                                    }
                                    is ChallengeVerifyResult.Error -> {
                                        isTgLoading = false
                                        tgError = res.message
                                    }
                                }
                            }
                        }
                    },
                    enabled = tgCodeInput.length == 6 && !isTgLoading
                ) {
                    Text(strings.verifyTelegramCode)
                }
            },
            dismissButton = {
                TextButton(onClick = { showTelegramDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                // Take persistable URI permission if supported
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                // Ignore if not applicable for this content URI
            }
            val previousAvatar = avatarUri
            avatarUri = uri.toString()

            // Upload avatar to Supabase Storage avatars bucket
            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
            if (currentUserId.isNotBlank() && token.isNotBlank()) {
                scope.launch {
                    try {
                        // CODE-102: read/upload the avatar off the Main thread.
                        val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        }
                        if (bytes != null && bytes.isNotEmpty()) {
                            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                            val publicUrl = com.example.data.repository.ProfileRepository(context).uploadAvatar(
                                userId = currentUserId,
                                token = token,
                                imageBytes = bytes,
                                mimeType = mime
                            )
                            if (publicUrl != null) {
                                avatarUri = publicUrl
                                com.example.data.SecurePrefsManager.setAvatarUri(context, publicUrl, currentUserId)
                                Toast.makeText(context, if (currentLang == AppLanguage.RUSSIAN) "Аватарка обновлена" else "Avatar updated", Toast.LENGTH_SHORT).show()
                            } else {
                                avatarUri = previousAvatar
                                Toast.makeText(context, if (currentLang == AppLanguage.RUSSIAN) "Не удалось загрузить аватарку на сервер" else "Failed to upload avatar to server", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (e: Exception) {
                        timber.log.Timber.w(e, "Avatar upload error")
                        avatarUri = previousAvatar
                        Toast.makeText(context, if (currentLang == AppLanguage.RUSSIAN) "Ошибка загрузки аватарки: ${e.message}" else "Avatar upload error: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                com.example.data.SecurePrefsManager.setAvatarUri(context, uri.toString(), currentUserId)
            }
        }
    }

    val qrImagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val bitmap = android.graphics.BitmapFactory.decodeStream(stream)
                    if (bitmap != null) {
                        val decoded = com.example.util.QrCodeManager.decodeQrFromBitmap(bitmap)
                        if (decoded != null) {
                            val token = com.example.util.QrCodeManager.parseProfileToken(decoded)
                            if (token != null) {
                                qrStatusMessage = "Resolving secure profile token..."
                                scope.launch {
                                    val userRepo = com.example.data.repository.UserRepository(context)
                                    val profile = userRepo.resolveProfileShareToken(token)
                                    if (profile != null) {
                                        scannedProfile = profile
                                        qrStatusMessage = "Profile verified successfully via secure token!"
                                    } else {
                                        qrStatusMessage = "Token expired or invalid on server"
                                    }
                                }
                            } else {
                                qrStatusMessage = "Invalid QR: not a valid HexShard v2 tokenized profile"
                            }
                        } else {
                            qrStatusMessage = "No QR code could be detected in this image"
                        }
                    } else {
                        qrStatusMessage = "Unable to read image data"
                    }
                }
            } catch (e: Exception) {
                qrStatusMessage = "Error processing image: ${e.message}"
            }
        }
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = { if (!passwordChanging) showPasswordDialog = false },
            title = { Text(if (currentLang == AppLanguage.RUSSIAN) "Изменить пароль" else "Change password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        label = { Text(if (currentLang == AppLanguage.RUSSIAN) "Новый пароль" else "New password") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("new_password_input")
                    )
                    OutlinedTextField(
                        value = passwordConfirmation,
                        onValueChange = { passwordConfirmation = it },
                        label = { Text(if (currentLang == AppLanguage.RUSSIAN) "Повторите пароль" else "Confirm password") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("confirm_password_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newPassword != passwordConfirmation) {
                            Toast.makeText(context, if (currentLang == AppLanguage.RUSSIAN) "Пароли не совпадают" else "Passwords do not match", Toast.LENGTH_SHORT).show()
                        } else {
                            passwordChanging = true
                            scope.launch {
                                when (val result = SupabaseAuthService.changePassword(context, newPassword)) {
                                    is com.example.network.supabase.PasswordChangeResult.Success -> {
                                        showPasswordDialog = false
                                        newPassword = ""
                                        passwordConfirmation = ""
                                        Toast.makeText(context, if (currentLang == AppLanguage.RUSSIAN) "Пароль изменён" else "Password changed", Toast.LENGTH_SHORT).show()
                                    }
                                    is com.example.network.supabase.PasswordChangeResult.Error ->
                                        Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                }
                                passwordChanging = false
                            }
                        }
                    },
                    enabled = !passwordChanging && newPassword.length >= 8 && passwordConfirmation.isNotEmpty()
                ) { Text(if (currentLang == AppLanguage.RUSSIAN) "Сохранить" else "Save") }
            },
            dismissButton = { TextButton(onClick = { showPasswordDialog = false }, enabled = !passwordChanging) { Text(strings.cancel) } }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { 
                showPrivacyDialog = false
                backupStatusMessage = null
                backupPassphrase = ""
            },
            title = { Text(strings.privacySecurity, fontWeight = FontWeight.Medium) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (isRu) "Криптография и хранилище" else "Cryptography & Vault",
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (isRu) "• Протокол: ECDH secp256r1\n• Шифр контента: AES-256-GCM\n• Вывод ключей: детерминированный на сессию\n• Локальная БД: SQLCipher 256-бит AES"
                        else "• Peer Protocol: ECDH secp256r1 Key Agreement\n• Content Cipher: AES-256-GCM Authenticated\n• Key Derivation: Deterministic per-session key derivation\n• Local Database: SQLCipher 256-bit AES vault",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    
                    HorizontalDivider()

                    Text(
                        text = if (isRu) "Облачное хранилище ключей (парольная фраза)" else "Cloud E2EE Key Vault (Recovery Passphrase)",
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (isRu) "Зашифрованный конверт ключей в облаке (PBKDF2 600k раундов + AES-256-GCM). Позволяет восстановить ключи шифрования и историю после сброса устройства."
                        else "Zero-Knowledge cloud envelope protected by your secret passphrase (PBKDF2 600k rounds + AES-256-GCM). Allows restoring chat encryption keys and history after device reset.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = backupPassphrase,
                        onValueChange = { backupPassphrase = it },
                        label = { Text(if (isRu) "Парольная фраза" else "Recovery Passphrase") },
                        placeholder = { Text(if (isRu) "Введите секретную парольную фразу" else "Enter secret recovery passphrase") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (backupStatusMessage != null) {
                        Text(
                            text = backupStatusMessage ?: "",
                            fontSize = 12.sp,
                            color = if (backupStatusMessage?.contains("fail", ignoreCase = true) == true || backupStatusMessage?.contains("error", ignoreCase = true) == true) MaterialTheme.colorScheme.error else HexShardTeal
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (backupPassphrase.isBlank()) {
                                    backupStatusMessage = if (isRu) "Парольная фраза не может быть пустой" else "Passphrase cannot be empty"
                                    return@Button
                                }
                                isBackupLoading = true
                                scope.launch {
                                    try {
                                        val res = com.example.crypto.CryptoBackupManager.createAndUploadBackup(
                                            context = context,
                                            accountId = accountId,
                                            passphrase = backupPassphrase.toCharArray()
                                        )
                                        backupStatusMessage = if (res.isSuccess) {
                                            if (isRu) "Конверт ключей зашифрован и сохранён в облаке!" else "Cloud key envelope encrypted and saved to Supabase!"
                                        } else {
                                            if (isRu) "Не удалось создать копию: ${res.exceptionOrNull()?.message}" else "Backup failed: ${res.exceptionOrNull()?.message}"
                                        }
                                    } catch (e: Exception) {
                                        backupStatusMessage = if (isRu) "Ошибка копирования: ${e.message}" else "Backup error: ${e.message}"
                                    } finally {
                                        isBackupLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isBackupLoading && backupPassphrase.isNotBlank()
                        ) {
                            Text(if (isRu) "Сохранить ключи" else "Save Keys", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                if (backupPassphrase.isBlank()) {
                                    backupStatusMessage = if (isRu) "Парольная фраза не может быть пустой" else "Passphrase cannot be empty"
                                    return@OutlinedButton
                                }
                                isBackupLoading = true
                                scope.launch {
                                    try {
                                        val res = com.example.crypto.CryptoBackupManager.restoreFromBackup(
                                            context = context,
                                            accountId = accountId,
                                            passphrase = backupPassphrase.toCharArray()
                                        )
                                        if (res.isSuccess) {
                                            backupStatusMessage = if (isRu) "Ключи восстановлены! Запускаю синхронизацию..." else "Keys restored successfully! Triggering sync..."
                                            // CODE-101: reuse the shared SyncManager, do not build a second one.
                                            onTriggerCatchUpSync()
                                        } else {
                                            backupStatusMessage = if (isRu) "Не удалось восстановить: ${res.exceptionOrNull()?.message}" else "Restore failed: ${res.exceptionOrNull()?.message}"
                                        }
                                    } catch (e: Exception) {
                                        backupStatusMessage = if (isRu) "Ошибка восстановления: ${e.message}" else "Restore error: ${e.message}"
                                    } finally {
                                        isBackupLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isBackupLoading && backupPassphrase.isNotBlank()
                        ) {
                            Text(if (isRu) "Восстановить ключи" else "Restore Keys", fontSize = 12.sp)
                        }
                    }

                    HorizontalDivider()

                    Text(
                        text = if (isRu) "Локальный архив (.hexbak)" else "Local File Archive (.hexbak)",
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (backupPassphrase.isBlank()) {
                                    backupStatusMessage = if (isRu) "Парольная фраза не может быть пустой" else "Passphrase cannot be empty"
                                    return@Button
                                }
                                isBackupLoading = true
                                scope.launch {
                                    try {
                                        val db = com.example.data.database.AppDatabase.getDatabase(context)
                                        val res = com.example.crypto.AiBackupManager.exportAiHistory(
                                            context = context,
                                            chatDao = db.chatDao(),
                                            accountId = accountId,
                                            passphrase = backupPassphrase.toCharArray()
                                        )
                                        backupStatusMessage = if (res.success) {
                                            if (isRu) "Экспортировано ${res.messageCount} сообщений в ${res.filePath?.substringAfterLast('/')}" else "Exported ${res.messageCount} messages to ${res.filePath?.substringAfterLast('/')}"
                                        } else {
                                            res.message
                                        }
                                    } catch (e: Exception) {
                                        backupStatusMessage = if (isRu) "Ошибка экспорта: ${e.message}" else "Export failed: ${e.message}"
                                    } finally {
                                        isBackupLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isBackupLoading && backupPassphrase.isNotBlank()
                        ) {
                            Text(if (isRu) "Экспорт в файл" else "Export File", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                if (backupPassphrase.isBlank()) {
                                    backupStatusMessage = if (isRu) "Парольная фраза не может быть пустой" else "Passphrase cannot be empty"
                                    return@OutlinedButton
                                }
                                isBackupLoading = true
                                scope.launch {
                                    try {
                                        val db = com.example.data.database.AppDatabase.getDatabase(context)
                                        val res = com.example.crypto.AiBackupManager.importAiHistory(
                                            context = context,
                                            chatDao = db.chatDao(),
                                            accountId = accountId,
                                            passphrase = backupPassphrase.toCharArray()
                                        )
                                        backupStatusMessage = if (res.success) {
                                            if (isRu) "Восстановлено ${res.messageCount} сообщений" else "Restored ${res.messageCount} messages successfully"
                                        } else {
                                            res.message
                                        }
                                    } catch (e: Exception) {
                                        backupStatusMessage = "Restore failed: ${e.message}"
                                    } finally {
                                        isBackupLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isBackupLoading && backupPassphrase.isNotBlank()
                        ) {
                            Text(if (isRu) "Импорт из файла" else "Import File", fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { 
                    showPrivacyDialog = false
                    backupStatusMessage = null
                    backupPassphrase = ""
                }) {
                    Text(strings.ok)
                }
            }
        )
    }

    if (showPinSetupDialog) {
        AppLockPinSetupDialog(
            isRussian = isRu,
            onDismiss = { showPinSetupDialog = false },
            onPinSet = {
                showPinSetupDialog = false
                appLockEnabled = true
                appLockBiometricEnabled = com.example.data.SecurePrefsManager.isAppLockBiometricEnabled(context)
            }
        )
    }

    if (showNotificationsDialog) {
        AlertDialog(
            onDismissRequest = { showNotificationsDialog = false },
            title = { Text(strings.notifications, fontWeight = FontWeight.Medium) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                if (isRu) "Уведомления о сообщениях" else "Message Notifications",
                                fontWeight = FontWeight.Medium, fontSize = 14.sp
                            )
                            Text(
                                if (isRu) "Показывать уведомления о входящих сообщениях" else "Show notifications for incoming messages",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HexSwitch(
                            checked = notificationsEnabled,
                            onCheckedChange = { applyNotificationsToggle(it) }
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                if (isRu) "Звуки в приложении" else "In-App Sounds",
                                fontWeight = FontWeight.Medium, fontSize = 14.sp
                            )
                            Text(
                                if (isRu) "Звуковые оповещения об отправленных и полученных сообщениях" else "Play audio alerts for sent and received messages",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HexSwitch(
                            checked = inAppSoundsEnabled,
                            onCheckedChange = {
                                inAppSoundsEnabled = it
                                com.example.data.SecurePrefsManager.setInAppSoundsEnabled(context, it)
                            }
                        )
                    }

                    HorizontalDivider()

                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, if (isRu) "Не удалось открыть системные настройки" else "Cannot open system settings", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isRu) "Системные настройки уведомлений" else "System Notification Settings", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNotificationsDialog = false }) {
                    Text(strings.ok)
                }
            }
        )
    }

    if (showStorageDialog) {
        AlertDialog(
            onDismissRequest = { showStorageDialog = false },
            title = { Text(strings.storageData, fontWeight = FontWeight.Medium) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (isRu) "Временный кэш" else "Temporary Cache", fontSize = 14.sp)
                        Text(cacheSizeMb, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }

                    Button(
                        onClick = {
                            try {
                                context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                                cacheSizeMb = "0.0 MB"
                                Toast.makeText(context, if (isRu) "Кэш очищен" else "Cache cleared successfully", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(context, (if (isRu) "Не удалось очистить кэш: " else "Failed to clear cache: ") + e.message, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isRu) "Очистить временный кэш" else "Clear Temporary Cache")
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (isRu) "Локальное хранилище" else "Local Vault Storage", fontSize = 14.sp)
                        Text("SQLCipher AES-256", fontWeight = FontWeight.Medium, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(
                        text = if (isRu) "Зашифрованная локальная база SQLite, ключ хранится в Android KeyStore." else "Encrypted local SQLite database managed by Android KeyStore master key.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showStorageDialog = false }) {
                    Text(strings.ok)
                }
            }
        )
    }

    if (showAiSettings) {
        AiSettingsDialog(
            isRussian = currentLang == AppLanguage.RUSSIAN,
            onDismiss = { showAiSettings = false }
        )
    }

    if (showLanguage) {
        AlertDialog(
            onDismissRequest = { showLanguage = false },
            title = { Text(strings.selectLanguage) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                LocalizationManager.setSystemLanguage(context)
                                showLanguage = false
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = LocalizationManager.isSystemSelected,
                            onClick = {
                                LocalizationManager.setSystemLanguage(context)
                                showLanguage = false
                            }
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(strings.systemDefault, fontSize = 16.sp, fontWeight = if (LocalizationManager.isSystemSelected) FontWeight.Medium else FontWeight.Normal)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                LocalizationManager.setLanguage(context, AppLanguage.ENGLISH)
                                showLanguage = false
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = !LocalizationManager.isSystemSelected && currentLang == AppLanguage.ENGLISH,
                            onClick = {
                                LocalizationManager.setLanguage(context, AppLanguage.ENGLISH)
                                showLanguage = false
                            }
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(strings.english, fontSize = 16.sp, fontWeight = if (!LocalizationManager.isSystemSelected && currentLang == AppLanguage.ENGLISH) FontWeight.Medium else FontWeight.Normal)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                LocalizationManager.setLanguage(context, AppLanguage.RUSSIAN)
                                showLanguage = false
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = !LocalizationManager.isSystemSelected && currentLang == AppLanguage.RUSSIAN,
                            onClick = {
                                LocalizationManager.setLanguage(context, AppLanguage.RUSSIAN)
                                showLanguage = false
                            }
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(strings.russian, fontSize = 16.sp, fontWeight = if (!LocalizationManager.isSystemSelected && currentLang == AppLanguage.RUSSIAN) FontWeight.Medium else FontWeight.Normal)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguage = false }) { Text(strings.cancel) }
            }
        )
    }

    if (showEditProfile) {
        val isRussian = currentLang == AppLanguage.RUSSIAN
        var editName by remember { mutableStateOf(name) }
        var editUsername by remember { mutableStateOf(username) }
        var editBio by remember { mutableStateOf(bio) }
        var editDob by remember { mutableStateOf(com.example.util.DateOfBirthFormatter.formatForDisplay(dateOfBirth, isRussian)) }
        var isSavingProfile by remember { mutableStateOf(false) }
        var profileSaveError by remember { mutableStateOf<String?>(null) }

        if (showDatePickerDialog) {
            BirthDateWheelPickerDialog(
                initialDateStr = editDob,
                isRussian = isRussian,
                onDismissRequest = { showDatePickerDialog = false },
                onDateSelected = { selectedDate ->
                    editDob = selectedDate
                    showDatePickerDialog = false
                }
            )
        }

        AlertDialog(
            onDismissRequest = { if (!isSavingProfile) showEditProfile = false },
            title = { Text(strings.editProfile) },
            text = {
                Column {
                    if (profileSaveError != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        ) {
                            Text(
                                text = profileSaveError!!,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(90.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable {
                                photoPickerLauncher.launch(
                                    androidx.activity.result.PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageOnly
                                    )
                                )
                            }
                            .align(Alignment.CenterHorizontally),
                        contentAlignment = Alignment.Center
                    ) {
                        if (avatarUri != null) {
                            Image(
                                painter = rememberAsyncImagePainter(model = avatarUri),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Icon(Icons.Default.AddAPhoto, contentDescription = "Select Photo", modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Text(
                        text = strings.tapAvatarToChoose,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        label = { Text(strings.name) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editUsername,
                        onValueChange = { editUsername = it },
                        label = { Text(strings.username) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editBio,
                        onValueChange = { if (it.length <= 160) editBio = it },
                        label = { Text(strings.bio) },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editDob,
                        onValueChange = { input ->
                            editDob = com.example.util.DateOfBirthFormatter.autoFormatTyping(input, isRussian)
                        },
                        label = { Text(strings.dateOfBirth) },
                        singleLine = true,
                        placeholder = { Text(strings.birthDateHint) },
                        trailingIcon = {
                            IconButton(onClick = { showDatePickerDialog = true }) {
                                Icon(
                                    imageVector = Icons.Default.DateRange,
                                    contentDescription = strings.selectBirthDate,
                                    tint = HexShardTealLight,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        supportingText = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val formattedPreview = com.example.util.DateOfBirthFormatter.formatForDisplay(editDob, isRussian)
                                Text(
                                    text = if (formattedPreview.isNotBlank()) formattedPreview else strings.birthDateHint,
                                    color = if (formattedPreview.isNotBlank()) HexShardTealLight else HexTextSecondary.copy(alpha = 0.7f),
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Text(
                                    text = strings.selectBirthDate,
                                    color = HexShardTeal,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable { showDatePickerDialog = true }
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showEditProfile = false
                                showClaimHexShardDialog = true
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = HexDarkSurfaceInput,
                        border = androidx.compose.foundation.BorderStroke(1.dp, HexDarkBorderSubtle)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = strings.virtualNumberLabel,
                                    fontSize = 11.sp,
                                    color = HexTextSecondary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (privateVirtualNumber.isNotBlank()) privateVirtualNumber else strings.claimHexShardId,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (privateVirtualNumber.isNotBlank()) HexTextPrimary else HexShardTealLight
                                )
                            }
                            Text(
                                text = if (privateVirtualNumber.isNotBlank()) strings.reserveNewNumber else "+999",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = HexShardTealLight
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            showEditProfile = false
                            showBgOptionsDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Wallpaper, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.profileBackground)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isSavingProfile,
                    onClick = {
                        val trimmedName = editName.trim()
                        val trimmedUsername = editUsername.trim().removePrefix("@")
                        if (trimmedUsername.length < 3) {
                            profileSaveError = if (isRussian) "Имя пользователя должно быть не менее 3 символов" else "Username must be at least 3 characters"
                            return@TextButton
                        }
                        val trimmedDob = editDob.trim()
                        val canonicalDob = if (trimmedDob.isNotBlank()) {
                            val iso = com.example.util.DateOfBirthFormatter.toCanonicalIso(trimmedDob)
                            if (iso == null) {
                                profileSaveError = if (isRussian) "Некорректная дата рождения (например: 13.04.1998)" else "Invalid date of birth (e.g. 13.04.1998)"
                                return@TextButton
                            }
                            iso
                        } else {
                            ""
                        }

                        isSavingProfile = true
                        profileSaveError = null

                        scope.launch {
                            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
                            if (currentUserId.isNotBlank() && token.isNotBlank()) {
                                val result = com.example.data.repository.ProfileRepository(context).syncProfileToServer(
                                    userId = currentUserId,
                                    token = token,
                                    displayName = trimmedName,
                                    bio = editBio.trim(),
                                    dob = canonicalDob,
                                    username = trimmedUsername
                                )
                                when {
                                    result.isSuccess -> {
                                        val updated = result.getOrNull()
                                        name = updated?.displayName ?: trimmedName
                                        username = updated?.username ?: trimmedUsername
                                        bio = updated?.bio ?: editBio.trim()
                                        dateOfBirth = updated?.dateOfBirth ?: canonicalDob
                                        isSavingProfile = false
                                        showEditProfile = false
                                        Toast.makeText(context, if (isRussian) "Профиль сохранён" else "Profile saved", Toast.LENGTH_SHORT).show()
                                    }
                                    result.isFailure -> {
                                        isSavingProfile = false
                                        profileSaveError = result.exceptionOrNull()?.message ?: "Failed to save profile on server"
                                    }
                                }
                            } else {
                                // Offline local save when no session token exists
                                name = trimmedName
                                username = trimmedUsername
                                bio = editBio.trim()
                                dateOfBirth = canonicalDob
                                com.example.data.SecurePrefsManager.setDisplayName(context, trimmedName, currentUserId)
                                com.example.data.SecurePrefsManager.setBio(context, editBio.trim(), currentUserId)
                                com.example.data.SecurePrefsManager.setDateOfBirth(context, canonicalDob, currentUserId)
                                com.example.data.SecurePrefsManager.getPrefs(context).edit().putString("username", trimmedUsername).apply()
                                isSavingProfile = false
                                showEditProfile = false
                                Toast.makeText(context, if (isRussian) "Профиль сохранён локально" else "Profile saved locally", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    if (isSavingProfile) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(strings.save)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isSavingProfile,
                    onClick = { showEditProfile = false }
                ) { Text(strings.cancel) }
            }
        )
    }

    if (showBgOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showBgOptionsDialog = false },
            title = { Text(strings.profileBackground) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (profileBgPath.isNullOrBlank()) strings.setProfileBackground else strings.changeProfileBackground,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBgOptionsDialog = false
                        backgroundPickerLauncher.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageAndVideo
                            )
                        )
                    }
                ) {
                    Text(if (profileBgPath.isNullOrBlank()) strings.setProfileBackground else strings.changeProfileBackground)
                }
            },
            dismissButton = {
                Row {
                    if (!profileBgPath.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                showBgOptionsDialog = false
                                scope.launch {
                                    val res = com.example.data.repository.ProfileBackgroundManager.removeProfileBackground(context)
                                    if (res.isSuccess) {
                                        profileBgPath = null
                                        profileBgType = null
                                        Toast.makeText(context, strings.backgroundRemoved, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        ) {
                            Text(strings.removeProfileBackground, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = { showBgOptionsDialog = false }) {
                        Text(strings.cancel)
                    }
                }
            }
        )
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text(strings.logout) },
            text = { Text(strings.logoutConfirm) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        // App lock is a device-level protection: the PIN survives
                        // sign-out and keeps guarding the app on this phone.
                        onLogout()
                    }
                ) {
                    Text(strings.logout, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(strings.deleteAccount) },
            text = { Text(strings.deleteAccountConfirm) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        // The PIN is cleared only after the server confirms deletion
                        // (ChatRepository.deleteAccount) — a failed attempt keeps it.
                        onDeleteAccount()
                    }
                ) {
                    Text(strings.deleteAccount, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showBlockedUsers) {
        BlockedUsersDialogHost(
            isRussian = isRu,
            onDismiss = { showBlockedUsers = false }
        )
    }

    if (showQrDialog) {
        var qrToken by remember { mutableStateOf<String?>(null) }
        var isGeneratingToken by remember { mutableStateOf(false) }
        var qrError by remember { mutableStateOf<String?>(null) }
        var isRevoking by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            isGeneratingToken = true
            qrError = null
            try {
                val userRepo = com.example.data.repository.UserRepository(context)
                val token = userRepo.createProfileShareToken(7)
                qrToken = token
                if (token == null) {
                    qrError = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Не удалось создать QR-код. Проверьте соединение и попробуйте снова."
                    else "Could not create the QR code. Check your connection and try again."
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Exception creating profile share token")
                qrToken = null
                qrError = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                    "Не удалось создать QR-код. Проверьте соединение и попробуйте снова."
                else "Could not create the QR code. Check your connection and try again."
            } finally {
                isGeneratingToken = false
            }
        }

        val profileUri = remember(qrToken) {
            qrToken?.let { com.example.util.QrCodeManager.buildProfileUri(it) } ?: ""
        }
        val qrBitmap = remember(profileUri) {
            if (profileUri.isNotBlank()) com.example.util.QrCodeManager.generateQrBitmap(profileUri, 512) else null
        }

        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.QrCode, contentDescription = null, tint = SpotifyGreen)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.profileQrCode, fontWeight = FontWeight.Medium)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isGeneratingToken) {
                        CircularProgressIndicator(color = SpotifyGreen, modifier = Modifier.padding(24.dp))
                        Text(strings.generatingShareToken, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (qrBitmap != null) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White,
                            modifier = Modifier.padding(8.dp)
                        ) {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = strings.myProfileQrCode,
                                modifier = Modifier.size(220.dp).padding(10.dp)
                            )
                        }
                    } else {
                        Text(qrError ?: strings.unableToGenerateQr, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = name.ifBlank { username },
                        fontWeight = FontWeight.Medium,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "@$username",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                    if (privateVirtualNumber.isNotBlank()) {
                        Text(
                            text = privateVirtualNumber,
                            fontFamily = FontFamily.Monospace,
                            color = SpotifyGreen,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Encrypted v2 token expires in 7 days. Contains no plaintext credentials or identity keys.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isRevoking = true
                                val userRepo = com.example.data.repository.UserRepository(context)
                                val success = userRepo.revokeProfileShareTokens()
                                isRevoking = false
                                if (success) {
                                    qrToken = null
                                    Toast.makeText(context, strings.tokensRevoked, Toast.LENGTH_SHORT).show()
                                    showQrDialog = false
                                } else {
                                    Toast.makeText(context, if (isRu) "Не удалось отозвать токены" else "Failed to revoke tokens", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !isRevoking,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isRevoking) "Revoking..." else strings.revokeActiveTokens, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val sendIntent = Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TEXT, profileUri)
                            type = "text/plain"
                        }
                        context.startActivity(Intent.createChooser(sendIntent, if (isRu) "Поделиться профилем HexShard" else "Share HexShard Profile"))
                    },
                    enabled = profileUri.isNotBlank()
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isRu) "Поделиться ссылкой" else "Share Link")
                }
            },
            dismissButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showScanQrDialog) {
        AlertDialog(
            onDismissRequest = {
                showScanQrDialog = false
                scannedProfile = null
                qrStatusMessage = null
                manualQrInput = ""
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = SpotifyGreen)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.scanQrTitle, fontWeight = FontWeight.Medium)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showCameraScanner = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen)
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp), tint = HexOnAccent)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.scanQrCamera, color = HexOnAccent, fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                qrImagePickerLauncher.launch(
                                    androidx.activity.result.PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageOnly
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.scanQrGallery, fontSize = 12.sp)
                        }
                    }

                    Text(if (isRu) "Или вставьте ссылку / URI профиля:" else "Or paste profile link / URI:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    OutlinedTextField(
                        value = manualQrInput,
                        onValueChange = {
                            manualQrInput = it
                            val token = com.example.util.QrCodeManager.parseProfileToken(it)
                            if (token != null) {
                                qrStatusMessage = strings.resolvingProfileToken
                                scope.launch {
                                    val userRepo = com.example.data.repository.UserRepository(context)
                                    val profile = userRepo.resolveProfileShareToken(token)
                                    if (profile != null) {
                                        scannedProfile = profile
                                        qrStatusMessage = strings.profileResolvedSuccess
                                    } else {
                                        qrStatusMessage = strings.tokenExpiredOrInvalid
                                    }
                                }
                            }
                        },
                        placeholder = { Text("hexshard://profile/v2/<token>", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        maxLines = 3
                    )

                    if (qrStatusMessage != null) {
                        Text(
                            text = qrStatusMessage ?: "",
                            fontSize = 12.sp,
                            color = if (scannedProfile != null) SpotifyGreen else MaterialTheme.colorScheme.error
                        )
                    }

                    val profileData = scannedProfile
                    if (profileData != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = HexDarkSurfaceElevated,
                            border = BorderStroke(1.dp, HexDarkBorder),
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = strings.serverVerifiedProfile,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = SpotifyGreen
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(text = profileData.displayName.ifBlank { "User" }, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = HexTextPrimary)
                                Text(text = "ID: ${profileData.userId}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = HexTextSecondary)
                                if (profileData.hexNumber.isNotBlank()) {
                                    Text(text = "Number: ${profileData.hexNumber}", fontSize = 11.sp, color = SpotifyGreen)
                                }
                                Text(
                                    text = "E2E Identity Key: ${profileData.publicKey.take(16)}...",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = HexTextSecondary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val p = scannedProfile
                        if (p != null) {
                            scope.launch {
                                try {
                                    val userRepo = com.example.data.repository.UserRepository(context)
                                    userRepo.registerVerifiedPeerKey(p.userId, p.publicKey)
                                    // A registered key alone is invisible to the user: the contact
                                    // must also become a conversation, or the toast is a lie.
                                    // CODE-101: use the shared repository (no extra SyncManager).
                                    val result = onCreateDirectConversation(p.userId, p.displayName.ifBlank { p.username })
                                    if (result?.isSuccess == true) {
                                        Toast.makeText(context, if (isRu) "Контакт добавлен" else "Contact added", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, if (isRu) "Контакт добавлен, но чат создать не удалось" else "Contact added, but the chat could not be created", Toast.LENGTH_SHORT).show()
                                    }
                                    showScanQrDialog = false
                                    onBack()
                                } catch (e: Exception) {
                                    Toast.makeText(context, (if (isRu) "Не удалось добавить контакт: " else "Failed to import contact: ") + e.message, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    enabled = scannedProfile != null
                ) {
                    Text(strings.addContact)
                }
            },
            dismissButton = {
                TextButton(onClick = { showScanQrDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showCameraScanner) {
        CameraQrScannerDialog(
            onDismiss = { showCameraScanner = false },
            onQrScanned = { rawResult ->
                val token = com.example.util.QrCodeManager.parseProfileToken(rawResult)
                if (token != null) {
                    qrStatusMessage = strings.resolvingProfileToken
                    showScanQrDialog = true
                    scope.launch {
                        val userRepo = com.example.data.repository.UserRepository(context)
                        val profile = userRepo.resolveProfileShareToken(token)
                        if (profile != null) {
                            scannedProfile = profile
                            qrStatusMessage = strings.profileResolvedSuccess
                        } else {
                            qrStatusMessage = strings.tokenExpiredOrInvalid
                        }
                    }
                } else {
                    Toast.makeText(context, strings.invalidQrFormat, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    Scaffold(
        containerColor = HexDarkBg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        strings.settings,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        color = HexTextPrimary
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.hexPressEffect()
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = HexTextPrimary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showEditProfile = true },
                        modifier = Modifier.hexPressEffect()
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = strings.editProfile,
                            tint = HexShardTeal
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = HexDarkBg,
                    titleContentColor = HexTextPrimary,
                    navigationIconContentColor = HexTextPrimary
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            // 1. Profile Hero Header with Background (WebM video or Image)
            ProfileBackgroundHeader(
                name = name,
                username = username,
                phone = phone,
                privateVirtualNumber = privateVirtualNumber,
                avatarUri = avatarUri,
                isTelegramVerified = isTelegramVerified,
                backgroundPath = profileBgPath,
                backgroundType = profileBgType,
                isUploadingBackground = isUploadingBg,
                onAvatarClick = { showEditProfile = true },
                onBackgroundActionClick = { showBgOptionsDialog = true }
            )

            Spacer(modifier = Modifier.height(8.dp))

            // HexShard ID banner if not yet claimed
            if (privateVirtualNumber.isBlank()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { showClaimHexShardDialog = true }
                        .testTag("banner_claim_hexshard_id"),
                    shape = RoundedCornerShape(16.dp),
                    color = HexDarkSurfaceElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, HexShardTeal.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(HexShardTealContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhoneAndroid,
                                contentDescription = null,
                                tint = HexShardTealLight,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.claimHexShardId,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                                color = HexTextPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = strings.noHexShardIdDesc,
                                fontSize = 11.sp,
                                color = HexTextSecondary,
                                lineHeight = 15.sp,
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { showClaimHexShardDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HexShardTeal,
                                contentColor = HexOnAccent
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(strings.continueAction, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // 2. Personal Information & Identity Card (Expressive human profile details)
            HexCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                containerColor = HexDarkSurface,
                borderColor = HexDarkBorder
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.profileDetails,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = HexTextSecondary,
                            letterSpacing = 0.sp
                        )
                        IconButton(
                            onClick = { showEditProfile = true },
                            modifier = Modifier.size(28.dp).hexPressEffect()
                        ) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = strings.editProfile,
                                tint = HexTextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // HexShard Virtual Number (+999 identity) - Always prioritized
                    if (privateVirtualNumber.isNotBlank()) {
                        ProfileInfoRow(
                            label = strings.virtualNumberLabel,
                            value = privateVirtualNumber,
                            isAccent = true,
                            badge = "HexShard ID",
                            onClick = { showChangeNumberConfirm = true },
                            onCopy = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Virtual Number", privateVirtualNumber))
                                Toast.makeText(context, strings.privateNumberCopied, Toast.LENGTH_SHORT).show()
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = HexDarkBorderSubtle)
                    } else {
                        ProfileInfoRow(
                            label = strings.virtualNumberLabel,
                            value = strings.claimHexShardId,
                            isAccent = true,
                            badge = "+999",
                            onClick = { showClaimHexShardDialog = true }
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = HexDarkBorderSubtle)
                    }

                    // Cellular Phone (if specified and distinct from virtual number)
                    if (phone.isNotBlank() && !com.example.util.VirtualNumberGenerator.isVirtual(phone)) {
                        ProfileInfoRow(
                            label = strings.phone,
                            value = phone,
                            onCopy = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Phone", phone))
                                Toast.makeText(context, strings.phoneCopied, Toast.LENGTH_SHORT).show()
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = HexDarkBorderSubtle)
                    }

                    // Username
                    ProfileInfoRow(
                        label = strings.username,
                        value = "@$username",
                        onCopy = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Username", "@$username"))
                            Toast.makeText(context, strings.usernameCopied, Toast.LENGTH_SHORT).show()
                        }
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = HexDarkBorderSubtle)

                    // Bio / About
                    ProfileInfoRow(
                        label = strings.bio,
                        value = bio.ifBlank { strings.aboutDescription },
                        onClick = { showEditProfile = true }
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = HexDarkBorderSubtle)

                    // Date of Birth
                    val isRussianLang = currentLang == AppLanguage.RUSSIAN
                    ProfileInfoRow(
                        label = strings.dateOfBirth,
                        value = com.example.util.DateOfBirthFormatter.formatForDisplay(dateOfBirth, isRussianLang).ifBlank { strings.notSpecified },
                        onClick = { showEditProfile = true }
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = HexDarkBorderSubtle)

                    // Account ID (Cryptographic Identity)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.accountIdLabel,
                                fontSize = 11.sp,
                                color = HexTextSecondary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = accountId.ifBlank { "—" },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = HexTextPrimary
                            )
                        }
                        IconButton(
                            onClick = {
                                if (accountId.isNotBlank()) {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Account ID", accountId))
                                    Toast.makeText(context, strings.accountIdCopied, Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.size(32.dp).hexPressEffect()
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = strings.copyAccountId,
                                tint = HexShardTeal,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { showQrDialog = true },
                            modifier = Modifier.size(32.dp).hexPressEffect()
                        ) {
                            Icon(
                                Icons.Default.QrCode,
                                contentDescription = "Show QR Code",
                                tint = HexShardTeal,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = HexDarkBorderSubtle)

                    // Telegram 2FA Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Telegram 2FA Gateway",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = HexTextPrimary
                            )
                            Text(
                                text = if (isTelegramVerified) strings.telegramConnected else strings.telegramNotConnected,
                                fontSize = 12.sp,
                                color = if (isTelegramVerified) HexOnlineGreen else HexTextSecondary
                            )
                        }
                        if (!isTelegramVerified) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        isTgLoading = true
                                        val challenge = SupabaseAuthService.createTelegramChallenge(accountId, context)
                                        isTgLoading = false
                                        if (challenge == null) {
                                            Toast.makeText(
                                                context,
                                                if (isRu) "Не удалось начать привязку. Проверьте сеть и попробуйте ещё раз."
                                                else "Could not start linking. Check your connection and try again.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            tgChallenge = challenge
                                            tgCodeInput = ""
                                            tgError = null
                                            showTelegramDialog = true
                                        }
                                    }
                                },
                                enabled = !isTgLoading,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = HexShardTeal, contentColor = HexOnAccent),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(strings.connectTelegram, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = HexOnlineGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                TextButton(
                                    onClick = {
                                        if (!isTgLoading) {
                                            scope.launch {
                                                isTgLoading = true
                                                val ok = SupabaseAuthService.unlinkTelegram(context)
                                                isTgLoading = false
                                                if (ok) {
                                                    isTelegramVerified = false
                                                    com.example.data.SecurePrefsManager.setTelegramVerified(context, false, currentUserId)
                                                    com.example.network.supabase.SessionManager.updateTelegramVerified(context, false)
                                                    Toast.makeText(
                                                        context,
                                                        if (isRu) "Telegram отвязан" else "Telegram unlinked",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                } else {
                                                    Toast.makeText(
                                                        context,
                                                        if (isRu) "Не удалось отвязать Telegram" else "Could not unlink Telegram",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = if (isRu) "Отвязать" else "Unlink",
                                        fontSize = 12.sp,
                                        color = HexDanger
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 3. ACCOUNT & SECURITY
            HexSectionHeader(title = strings.account)
            HexCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                containerColor = HexDarkSurface,
                borderColor = HexDarkBorder
            ) {
                Column {
                    SettingsItem(icon = Icons.Default.Person, title = strings.editProfile, onClick = { showEditProfile = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.Wallpaper, title = strings.profileBackground, onClick = { showBgOptionsDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.QrCode, title = strings.myProfileQrCode, onClick = { showQrDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.QrCodeScanner, title = strings.scanQrTitle, onClick = { showScanQrDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.Lock, title = if (currentLang == AppLanguage.RUSSIAN) "Изменить пароль" else "Change password", onClick = { showPasswordDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.Lock, title = strings.privacySecurity, onClick = { showPrivacyDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.Notifications, title = strings.notifications, onClick = { showNotificationsDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(
                        icon = Icons.Default.Block,
                        title = if (isRu) "Заблокированные" else "Blocked",
                        onClick = { showBlockedUsers = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.AutoMirrored.Filled.ExitToApp, title = strings.logout, onClick = { showLogoutDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.DeleteForever, title = strings.deleteAccount, titleColor = HexDanger, onClick = { showDeleteDialog = true })
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 3.2 SECURITY & PRIVACY: app lock (PIN + biometrics) and screenshot protection
            HexSectionHeader(title = if (isRu) "Безопасность и приватность" else "Security & Privacy")
            HexCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                containerColor = HexDarkSurface,
                borderColor = HexDarkBorder
            ) {
                Column {
                    SettingsToggleItem(
                        icon = Icons.Default.Lock,
                        title = if (isRu) "Блокировка приложения" else "App lock",
                        subtitle = if (isRu) "Запрашивать PIN или биометрию при запуске и возврате в приложение"
                            else "Require PIN or biometrics on launch and when returning to the app",
                        checked = appLockEnabled,
                        onCheckedChange = { onAppLockToggle(it) }
                    )
                    if (appLockEnabled) {
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                        var lockTimeout by remember { mutableStateOf(com.example.data.SecurePrefsManager.getAppLockTimeoutMs(context).takeIf { it >= -1L } ?: 0L) }
                        var showTimeoutDialog by remember { mutableStateOf(false) }
                        val timeoutLabel = when (lockTimeout) {
                            0L -> if (isRu) "Сразу" else "Immediately"
                            60_000L -> if (isRu) "Через 1 минуту" else "After 1 minute"
                            300_000L -> if (isRu) "Через 5 минут" else "After 5 minutes"
                            900_000L -> if (isRu) "Через 15 минут" else "After 15 minutes"
                            -1L -> if (isRu) "Никогда (пока приложение в памяти)" else "Never (while app is alive)"
                            else -> if (isRu) "Сразу" else "Immediately"
                        }
                        SettingsItem(
                            icon = Icons.Default.Timer,
                            title = if (isRu) "Автоблокировка" else "Auto-lock",
                            subtitle = timeoutLabel,
                            onClick = { showTimeoutDialog = true }
                        )
                        if (showTimeoutDialog) {
                            val options = listOf(
                                0L to (if (isRu) "Сразу" else "Immediately"),
                                60_000L to (if (isRu) "Через 1 минуту" else "After 1 minute"),
                                300_000L to (if (isRu) "Через 5 минут" else "After 5 minutes"),
                                900_000L to (if (isRu) "Через 15 минут" else "After 15 minutes"),
                                -1L to (if (isRu) "Никогда" else "Never")
                            )
                            AlertDialog(
                                onDismissRequest = { showTimeoutDialog = false },
                                title = { Text(if (isRu) "Автоблокировка" else "Auto-lock", fontWeight = FontWeight.Medium) },
                                text = {
                                    Column {
                                        options.forEach { (value, label) ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        lockTimeout = value
                                                        com.example.data.SecurePrefsManager.setAppLockTimeoutMs(context, value)
                                                        showTimeoutDialog = false
                                                    }
                                                    .padding(vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                RadioButton(selected = lockTimeout == value, onClick = null)
                                                Spacer(Modifier.width(10.dp))
                                                Text(label, fontSize = 15.sp)
                                            }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = { showTimeoutDialog = false }) { Text(strings.cancel) }
                                }
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                        SettingsToggleItem(
                            icon = Icons.Default.Fingerprint,
                            title = if (isRu) "Использовать биометрию" else "Use biometrics",
                            subtitle = if (biometricAvailable) {
                                if (isRu) "Разблокировка отпечатком или лицом" else "Unlock with fingerprint or face"
                            } else {
                                if (isRu) "Биометрия недоступна на устройстве" else "Biometrics are not available on this device"
                            },
                            checked = appLockBiometricEnabled && biometricAvailable,
                            enabled = biometricAvailable,
                            onCheckedChange = { enabled ->
                                appLockBiometricEnabled = enabled
                                com.example.security.AppLockManager.setBiometricEnabled(context, enabled)
                            }
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsToggleItem(
                        icon = Icons.Default.VisibilityOff,
                        title = if (isRu) "Запрещать скриншоты" else "Block screenshots",
                        subtitle = if (isRu) "Скрывать содержимое в недавних приложениях и блокировать снимки экрана"
                            else "Hide content in recent apps and block screenshots and screen recording",
                        checked = blockScreenshotsEnabled,
                        onCheckedChange = { applyBlockScreenshots(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsToggleItem(
                        icon = Icons.Default.EmojiEmotions,
                        title = if (isRu) "Онлайн-статус и «печатает»" else "Online status & typing",
                        subtitle = if (isRu) "Сообщать собеседникам, что вы в сети и печатаете"
                            else "Let contacts see when you are online and typing",
                        checked = presenceSharingEnabled,
                        onCheckedChange = { enabled ->
                            presenceSharingEnabled = enabled
                            com.example.data.SecurePrefsManager.setPresenceSharingEnabled(context, enabled)
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 3.5 APPEARANCE: 4 crystal themes + dark/light mode
            val themeState by com.example.ui.theme.ThemeManager.state.collectAsState()
            HexSectionHeader(title = if (isRu) "Оформление" else "Appearance")
            HexCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                containerColor = HexDarkSurface,
                borderColor = HexDarkBorder
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (isRu) "Тема приложения" else "App theme",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = HexTextPrimary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        for (theme in com.example.ui.theme.AppTheme.entries) {
                            ThemeSwatch(
                                theme = theme,
                                dark = themeState.dark,
                                selected = themeState.theme == theme,
                                isRu = isRu,
                                modifier = Modifier.weight(1f)
                            ) {
                                com.example.ui.theme.ThemeManager.selectTheme(context, theme)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .background(HexDarkSurfaceHover, RoundedCornerShape(12.dp))
                            .padding(4.dp)
                    ) {
                        for (darkOption in listOf(true, false)) {
                            val active = themeState.dark == darkOption
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (active) HexShardTealContainer else Color.Transparent)
                                    .clickable {
                                        com.example.ui.theme.ThemeManager.setDarkMode(context, darkOption)
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = if (darkOption) Icons.Default.DarkMode else Icons.Default.LightMode,
                                    contentDescription = null,
                                    tint = if (active) HexShardOnTealContainer else HexTextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (darkOption) (if (isRu) "Тёмная" else "Dark")
                                    else (if (isRu) "Светлая" else "Light"),
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                    color = if (active) HexShardOnTealContainer else HexTextSecondary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = if (isRu) "Шрифт" else "Font",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = HexTextPrimary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val fontState by com.example.ui.theme.FontManager.state.collectAsState()
                    val fontFilePicker = androidx.activity.compose.rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) {
                            val res = com.example.ui.theme.FontManager.setCustom(context, uri)
                            if (res.isFailure) {
                                Toast.makeText(
                                    context,
                                    if (isRu) "Не удалось открыть шрифт. Нужен файл .ttf или .otf"
                                    else "Could not load font. Pick a .ttf or .otf file",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(HexDarkSurface, RoundedCornerShape(12.dp))
                            .border(1.dp, HexDarkBorder, RoundedCornerShape(12.dp))
                    ) {
                        for (font in com.example.ui.theme.AppFont.entries) {
                            val selected = fontState.font == font
                            val hasCustom = fontState.customPath != null
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (font == com.example.ui.theme.AppFont.CUSTOM && !hasCustom) {
                                            fontFilePicker.launch(arrayOf("*/*"))
                                        } else {
                                            com.example.ui.theme.FontManager.select(context, font)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Aa",
                                    fontSize = 18.sp,
                                    fontFamily = com.example.ui.theme.FontManager.familyFor(font, fontState.customPath),
                                    color = if (selected) HexShardTeal else HexTextPrimary
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = if (isRu) font.ruLabel else font.enLabel,
                                    fontSize = 15.sp,
                                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                    color = HexTextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (font == com.example.ui.theme.AppFont.CUSTOM) {
                                    TextButton(
                                        onClick = { fontFilePicker.launch(arrayOf("*/*")) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                    ) {
                                        Text(
                                            text = if (hasCustom) (if (isRu) "Заменить" else "Replace")
                                            else (if (isRu) "Выбрать файл" else "Pick file"),
                                            fontSize = 12.sp,
                                            color = HexShardTeal
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = HexShardTeal,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (font != com.example.ui.theme.AppFont.entries.last()) {
                                HorizontalDivider(color = HexDarkBorderSubtle)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = if (isRu) "Иконка приложения" else "App icon",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = HexTextPrimary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val selectedIcon by com.example.ui.theme.AppIconManager.current.collectAsState()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        for (iconTheme in com.example.ui.theme.AppTheme.entries) {
                            val iconRes = when (iconTheme) {
                                com.example.ui.theme.AppTheme.BLUE -> R.drawable.ic_app_blue
                                com.example.ui.theme.AppTheme.GRAPHITE -> R.drawable.ic_app_graphite
                                com.example.ui.theme.AppTheme.PURPLE -> R.drawable.ic_app_purple
                                com.example.ui.theme.AppTheme.RED -> R.drawable.ic_app_red
                            }
                            val active = selectedIcon == iconTheme
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        com.example.ui.theme.AppIconManager.apply(context, iconTheme)
                                        Toast.makeText(
                                            context,
                                            if (isRu) "Иконка изменится. Если ярлык на главном экране исчез — верните его из списка приложений."
                                            else "The icon will change. If the home-screen shortcut disappears, drag it back from the app drawer.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White)
                                        .then(
                                            if (active) Modifier.border(2.dp, HexShardTeal, RoundedCornerShape(14.dp))
                                            else Modifier.border(1.dp, HexDarkBorder, RoundedCornerShape(14.dp))
                                        )
                                ) {
                                    Image(
                                        painter = painterResource(iconRes),
                                        contentDescription = if (isRu) iconTheme.ruLabel else iconTheme.enLabel,
                                        modifier = Modifier.fillMaxSize().padding(2.dp),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = if (isRu) iconTheme.ruLabel else iconTheme.enLabel,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                    color = if (active) HexTextPrimary else HexTextSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 4. APP PREFERENCES
            HexSectionHeader(title = strings.app)
            HexCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                containerColor = HexDarkSurface,
                borderColor = HexDarkBorder
            ) {
                Column {
                    SettingsItem(
                        icon = Icons.Default.Language,
                        title = strings.language,
                        subtitle = if (currentLang == AppLanguage.RUSSIAN) strings.russian else strings.english,
                        onClick = { showLanguage = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(
                        icon = Icons.Default.Tune,
                        title = if (currentLang == AppLanguage.RUSSIAN) "Настройки ИИ" else "AI settings",
                        subtitle = if (currentLang == AppLanguage.RUSSIAN) "Температура, размышления, инструкции" else "Temperature, reasoning, instructions",
                        onClick = { showAiSettings = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.Storage, title = strings.storageData, onClick = { showStorageDialog = true })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(
                        icon = Icons.Default.SystemUpdate,
                        title = if (currentLang == AppLanguage.RUSSIAN) "Обновления и исправления" else "Updates and fixes",
                        subtitle = "${if (currentLang == AppLanguage.RUSSIAN) "Версия" else "Version"} ${BuildConfig.VERSION_NAME}",
                        onClick = { showUpdateCenter = true }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Developer panel: only after server-verified phrase (1 hour TTL).
            val devUnlockEffective = devUnlockedUntil > System.currentTimeMillis() ||
                com.example.data.SecurePrefsManager.getPrefs(context).getLong("dev_unlocked_until", 0L) > System.currentTimeMillis()
            if (devUnlockEffective) {
                Spacer(modifier = Modifier.height(12.dp))
                HexSectionHeader(title = if (devIsRu) "Разработчик" else "Developer")
                HexCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    containerColor = HexDarkSurface,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            if (devIsRu) "Записи тестов не сохраняются на сервере" else "Test artifacts are not kept on the server",
                            color = HexTextSecondary, fontSize = 11.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                                scope.launch {
                                    val r = com.example.network.DevModeClient.action(context, "test_avatar", devPhraseInput)
                                    devStatus = if (r != null && r.optBoolean("ok")) "Аватарка: ок, ${r.optInt("uploaded_bytes")} Б, удалена" else "Аватарка: ошибка ${r?.optString("__error") ?: r?.optString("error") ?: ""}"
                                }
                            }) { Text(if (devIsRu) "Аватарка" else "Avatar", fontSize = 12.sp) }
                            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                                scope.launch {
                                    val ok = com.example.calls.CallManager.signalSelfCheck(context)
                                    devStatus = if (ok) "Сигнал звонка: топик открыт" else "Сигнал звонка: не удалось"
                                }
                            }) { Text(if (devIsRu) "Сигнал звонка" else "Call signal", fontSize = 12.sp) }
                            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { showDevBansDialog = true }) { Text(if (devIsRu) "Баны" else "Bans", fontSize = 12.sp) }
                        }
                        devStatus?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, color = HexTextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 5. SUPPORT & HELP
            HexSectionHeader(title = strings.support)
            HexCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                containerColor = HexDarkSurface,
                borderColor = HexDarkBorder
            ) {
                Column {
                    SettingsItem(icon = Icons.Default.HelpOutline, title = strings.helpCenter, onClick = onNavigateToFaq)
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.BugReport, title = strings.reportProblem, onClick = {
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:supportventaxiscorp@gmail.com")
                            putExtra(Intent.EXTRA_SUBJECT, "Bug Report: HexShard")
                        }
                        context.startActivity(Intent.createChooser(intent, "Send Email"))
                    })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.Email, title = strings.contactSupport, onClick = {
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:supportventaxiscorp@gmail.com")
                        }
                        context.startActivity(Intent.createChooser(intent, "Send Email"))
                    })
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 6. LEGAL & ABOUT
            HexSectionHeader(title = strings.about)
            HexCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                containerColor = HexDarkSurface,
                borderColor = HexDarkBorder
            ) {
                Column {
                    SettingsItem(icon = Icons.Default.Security, title = strings.privacyPolicy, onClick = onNavigateToPrivacy)
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = HexDarkBorderSubtle)
                    SettingsItem(icon = Icons.Default.Gavel, title = strings.termsService, onClick = onNavigateToTerms)
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Brand Footer
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = strings.aboutDescription,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = HexTextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    strings.version,
                    fontSize = 12.sp,
                    color = HexTextTertiary,
                    modifier = Modifier.clickable {
                        // Classic easter egg: 7 taps on the bottom version line.
                        val now = System.currentTimeMillis()
                        devTapStamps = devTapStamps.filter { now - it < 15_000 } + now
                        if (devTapStamps.size >= 7) {
                            devTapStamps = emptyList()
                            showDevPhraseDialog = true
                        }
                    }
                )
                Text(
                    text = strings.developer,
                    fontSize = 12.sp,
                    color = HexTextTertiary,
                    modifier = Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) {
                        val now = System.currentTimeMillis()
                        if (now - lastDevTapTime < 1200) {
                            devTapCount++
                        } else {
                            devTapCount = 1
                        }
                        lastDevTapTime = now
                        if (devTapCount >= 3) {
                            devTapCount = 0
                            val bm = loadCreditVisual(context, "Пасхалка_Ventaxis.png")
                            if (bm != null) {
                                creditVisualBitmap = bm
                                showCreditVisualDialog = true
                            }
                        }
                    }
                )
                Text(
                    text = strings.leadDeveloper,
                    fontSize = 12.sp,
                    color = HexTextTertiary,
                    modifier = Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) {
                        val now = System.currentTimeMillis()
                        if (now - lastLeadDevTapTime < 1200) {
                            leadDevTapCount++
                        } else {
                            leadDevTapCount = 1
                        }
                        lastLeadDevTapTime = now
                        if (leadDevTapCount >= 3) {
                            leadDevTapCount = 0
                            val bm = loadCreditVisual(context, "Пасхалка_Jenk.jpg")
                            if (bm != null) {
                                creditVisualBitmap = bm
                                showCreditVisualDialog = true
                            }
                        }
                    }
                )
                Text(strings.copyright, fontSize = 11.sp, color = HexTextTertiary)
            }

            Spacer(modifier = Modifier.height(36.dp))
        }

        if (showUpdateCenter) {
            UpdateCenterDialog(onDismiss = { showUpdateCenter = false })
        }
        if (showChangeNumberConfirm) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { if (!changingNumber) showChangeNumberConfirm = false },
                title = { Text(if (devIsRu) "Сменить номер?" else "Change number?", color = HexTextPrimary) },
                text = {
                    Text(
                        if (devIsRu)
                            "Текущий номер $privateVirtualNumber будет освобождён и станет доступен другим. Новый номер выбирается сразу после этого. Чаты и сообщения останутся."
                        else "Your current number $privateVirtualNumber will be released and become available to others. You will pick the new number right after. Chats and messages stay.",
                        color = HexTextSecondary
                    )
                },
                confirmButton = {
                    Button(
                        enabled = !changingNumber,
                        onClick = {
                            changingNumber = true
                            scope.launch {
                                val uid = com.example.data.SecurePrefsManager.getUserId(context)
                                val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
                                val result = com.example.network.supabase.VirtualNumberService.releaseActiveNumber(uid, token, context)
                                changingNumber = false
                                result.onSuccess {
                                    showChangeNumberConfirm = false
                                    showClaimHexShardDialog = true
                                }.onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Не удалось освободить номер", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = HexShardTeal)
                    ) { Text(if (devIsRu) "Освободить и выбрать новый" else "Release and pick new") }
                },
                dismissButton = {
                    TextButton(enabled = !changingNumber, onClick = { showChangeNumberConfirm = false }) {
                        Text(if (devIsRu) "Отмена" else "Cancel")
                    }
                }
            )
        }
        // Developer mode: phrase verified SERVER-side on every call; the phrase
        // itself lives only in memory on this device (never persisted).
        if (showDevBansDialog) {
            AlertDialog(
                onDismissRequest = { if (!banBusy) showDevBansDialog = false },
                title = { Text(if (devIsRu) "Баны" else "Bans", color = HexTextPrimary) },
                text = {
                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        OutlinedTextField(
                            value = banUsername, onValueChange = { banUsername = it },
                            singleLine = true, enabled = !banBusy,
                            label = { Text(if (devIsRu) "@юзернейм" else "@username") }
                        )
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !banBusy && banUsername.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = com.example.ui.theme.HexDanger),
                                onClick = {
                                    banBusy = true
                                    scope.launch {
                                        try {
                                            val r = com.example.network.DevModeClient.action(context, "ban", devPhraseInput, org.json.JSONObject().put("username", banUsername).put("days", 7))
                                            banStatus(r, "Забанен на 7 дней", "Бан не удался")
                                        } finally {
                                            banBusy = false
                                        }
                                    }
                                }
                            ) { Text(if (devIsRu) "Бан 7д" else "Ban 7d", fontSize = 12.sp) }
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !banBusy && banUsername.isNotBlank(),
                                onClick = {
                                    banBusy = true
                                    scope.launch {
                                        try {
                                            val r = com.example.network.DevModeClient.action(context, "unban", devPhraseInput, org.json.JSONObject().put("username", banUsername))
                                            banStatus(r, "Разбанен", "Разбан не удался")
                                        } finally {
                                            banBusy = false
                                        }
                                    }
                                }
                            ) { Text(if (devIsRu) "Разбан" else "Unban", fontSize = 12.sp) }
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !banBusy,
                                onClick = {
                                    banBusy = true
                                    scope.launch {
                                        try {
                                            val r = com.example.network.DevModeClient.action(context, "list_banned", devPhraseInput)
                                            val arr = r?.optJSONArray("banned")
                                            banList = arr?.let { a ->
                                                (0 until a.length()).joinToString("\n") { i ->
                                                    val o = a.getJSONObject(i)
                                                    "@" + o.optString("username", o.optString("id")) + " до " + o.optString("banned_until")
                                                }
                                            } ?: "-"
                                        } finally {
                                            banBusy = false
                                        }
                                    }
                                }
                            ) { Text(if (devIsRu) "Список" else "List", fontSize = 12.sp) }
                        }
                        if (banList.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(banList, color = HexTextSecondary, fontSize = 11.sp)
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showDevBansDialog = false }) { Text(if (devIsRu) "Закрыть" else "Close") } }
            )
        }
        if (showDevPhraseDialog) {
            AlertDialog(
                onDismissRequest = { if (!devPhraseBusy) showDevPhraseDialog = false },
                title = { Text(if (devIsRu) "Режим разработчика" else "Developer mode", color = HexTextPrimary) },
                text = {
                    Column {
                        Text(
                            if (devIsRu) "Введите секретную фразу. Проверка выполняется на сервере." else "Enter the secret phrase. Verification runs on the server.",
                            color = HexTextSecondary, fontSize = 13.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = devPhraseInput,
                            onValueChange = { devPhraseInput = it },
                            label = { Text(if (devIsRu) "Секретная фраза" else "Secret phrase") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            enabled = !devPhraseBusy
                        )
                        devStatus?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, color = HexTextSecondary, fontSize = 12.sp)
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !devPhraseBusy && devPhraseInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = HexShardTeal),
                        onClick = {
                            devPhraseBusy = true
                            scope.launch {
                                try {
                                    val res = com.example.network.DevModeClient.action(context, "verify", devPhraseInput)
                                    if (res != null && res.optBoolean("ok")) {
                                        devUnlockedUntil = System.currentTimeMillis() + 3600_000
                                        devStatus = if (devIsRu) "Доступ открыт (1 час)" else "Unlocked (1 hour)"
                                        com.example.data.SecurePrefsManager.getPrefs(context).edit()
                                            .putLong("dev_unlocked_until", devUnlockedUntil).apply()
                                    } else {
                                        val code = res?.optInt("__status", 0) ?: 0
                                    devStatus = when {
                                        res != null && res.optBoolean("ok") -> if (devIsRu) "Доступ открыт (1 час)" else "Unlocked (1 hour)"
                                        code == 403 -> if (devIsRu) "Фраза не совпала. Проверь раскладку клавиатуры и лишние пробелы в секретe." else "Phrase mismatch. Check keyboard layout and extra spaces in the secret."
                                        code == 503 -> if (devIsRu) "На сервере не задан SECRET_WORD" else "SECRET_WORD is not set on the server"
                                        else -> if (devIsRu) "Сервер недоступен (код $code)" else "Server unreachable (code $code)"
                                    }
                                    }
                                } finally {
                                    devPhraseBusy = false
                                }
                            }
                        }
                    ) { Text(if (devIsRu) "Открыть" else "Unlock") }
                },
                dismissButton = { TextButton(onClick = { showDevPhraseDialog = false }) { Text(if (devIsRu) "Закрыть" else "Close") } }
            )
        }
        if (showClaimHexShardDialog) {
            HexShardIdClaimDialog(
                // After a release the old number must not be prefilled: the point of
                // the flow is picking a NEW identity.
                initialPreferred = "",
                onDismiss = { showClaimHexShardDialog = false },
                onSuccess = { formattedNumber ->
                    showClaimHexShardDialog = false
                    phone = formattedNumber
                }
            )
        }

        if (showCreditVisualDialog && creditVisualBitmap != null) {
            val bitmap = creditVisualBitmap!!

            androidx.compose.ui.window.Dialog(
                onDismissRequest = {
                    showCreditVisualDialog = false
                    creditVisualBitmap = null
                },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.85f))
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null
                        ) {
                            showCreditVisualDialog = false
                            creditVisualBitmap = null
                        }
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .wrapContentSize()
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null
                            ) {
                                showCreditVisualDialog = false
                                creditVisualBitmap = null
                            },
                        shape = RoundedCornerShape(16.dp),
                        color = HexDarkSurfaceElevated,
                        border = androidx.compose.foundation.BorderStroke(1.dp, HexDarkBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .wrapContentSize()
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            androidx.compose.foundation.Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .widthIn(min = 100.dp, max = 260.dp)
                                    .heightIn(min = 100.dp, max = 380.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ProfileInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    isAccent: Boolean = false,
    badge: String? = null,
    onCopy: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val rowModifier = if (onClick != null) {
        modifier.fillMaxWidth().hexPressEffect(onClick = onClick).padding(vertical = 8.dp)
    } else {
        modifier.fillMaxWidth().padding(vertical = 8.dp)
    }

    Row(
        modifier = rowModifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    color = HexTextSecondary
                )
                if (badge != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = HexShardTealContainer
                    ) {
                        Text(
                            text = badge,
                            color = HexShardOnTealContainer,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (isAccent) HexShardTealLight else HexTextPrimary,
                maxLines = 3
            )
        }
        if (onCopy != null) {
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(32.dp).hexPressEffect()
            ) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = null,
                    tint = HexTextSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        } else if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowForwardIos,
                contentDescription = null,
                tint = HexTextTertiary,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
fun SettingsGroupHeader(title: String) {
    HexSectionHeader(title = title)
}

@Composable
fun SettingsItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    titleColor: Color = Color.Unspecified,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hexPressEffect(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (titleColor != Color.Unspecified) titleColor else HexTextSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = if (titleColor != Color.Unspecified) titleColor else HexTextPrimary
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = HexTextSecondary
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.ArrowForwardIos,
            contentDescription = null,
            tint = HexTextTertiary,
            modifier = Modifier.size(13.dp)
        )
    }
}

private fun loadCreditVisual(context: Context, fileName: String): android.graphics.Bitmap? {
    val candidates = listOf(
        fileName,
        fileName.replace(".jpg", ".png"),
        fileName.replace(".png", ".jpg"),
        fileName.replace(".jpg", ".jpeg"),
        fileName.lowercase()
    )
    for (name in candidates) {
        try {
            context.assets.open(name).use { stream ->
                val bm = android.graphics.BitmapFactory.decodeStream(stream)
                if (bm != null) return bm
            }
        } catch (_: Exception) {}
    }
    for (name in candidates) {
        try {
            val file = java.io.File(context.filesDir, name)
            if (file.exists()) {
                val bm = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                if (bm != null) return bm
            }
        } catch (_: Exception) {}
    }
    return null
}



/**
 * Mini preview card for one app theme: a small chat surface with the theme's
 * own palette (accent bubble + incoming bubble), independent from the currently
 * active theme so all four swatches stay distinguishable.
 */
@Composable
private fun ThemeSwatch(
    theme: com.example.ui.theme.AppTheme,
    dark: Boolean,
    selected: Boolean,
    isRu: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = theme.palette(dark)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.surface)
                .then(
                    if (selected) {
                        Modifier.border(
                            2.dp,
                            palette.accent,
                            RoundedCornerShape(12.dp)
                        )
                    } else {
                        Modifier.border(
                            1.dp,
                            palette.border,
                            RoundedCornerShape(12.dp)
                        )
                    }
                )
                .clickable(onClick = onClick)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .width(26.dp)
                    .height(10.dp)
                    .background(palette.bubbleOther, RoundedCornerShape(6.dp))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 8.dp)
                    .width(26.dp)
                    .height(10.dp)
                    .background(palette.bubbleMe, RoundedCornerShape(6.dp))
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (isRu) theme.ruLabel else theme.enLabel,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) HexTextPrimary else HexTextSecondary
        )
    }
}

/**
 * Settings row with a trailing Switch, styled like [SettingsItem].
 */
@Composable
private fun SettingsToggleItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) HexTextSecondary else HexTextTertiary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) HexTextPrimary else HexTextSecondary
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = HexTextSecondary
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        HexSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

/**
 * Two-step PIN setup dialog for the app lock: enter a 4-6 digit PIN, then
 * repeat it. Only a salted PBKDF2 hash is stored (see AppLockManager).
 */
@Composable
private fun AppLockPinSetupDialog(
    isRussian: Boolean,
    onDismiss: () -> Unit,
    onPinSet: () -> Unit
) {
    val context = LocalContext.current
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) } // 0 = enter, 1 = confirm
    var firstPin by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun submit() {
        if (saving) return
        if (!com.example.security.AppLockManager.isValidPin(pinInput)) {
            error = if (isRussian) "PIN должен состоять из 4–6 цифр" else "PIN must be 4 to 6 digits"
            return
        }
        if (step == 0) {
            firstPin = pinInput
            pinInput = ""
            error = null
            step = 1
            return
        }
        if (pinInput != firstPin) {
            step = 0
            firstPin = ""
            pinInput = ""
            error = if (isRussian) "PIN-коды не совпадают. Попробуйте снова." else "PINs do not match. Try again."
            return
        }
        val candidate = pinInput
        saving = true
        error = null
        scope.launch {
            val stored = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.example.security.AppLockManager.setPin(context, candidate)
            }
            saving = false
            firstPin = ""
            pinInput = ""
            if (stored) {
                onPinSet()
            } else {
                step = 0
                error = if (isRussian) "Не удалось сохранить PIN" else "Failed to save PIN"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Text(
                text = if (isRussian) "Настройка PIN-кода" else "Set up PIN",
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = when (step) {
                        0 -> if (isRussian) "Введите PIN из 4–6 цифр" else "Enter a 4–6 digit PIN"
                        else -> if (isRussian) "Повторите PIN" else "Confirm your PIN"
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { input ->
                        if (!saving) {
                            pinInput = input.filter { it.isDigit() }.take(6)
                            if (error != null) error = null
                        }
                    },
                    label = { Text(if (isRussian) "PIN" else "PIN") },
                    singleLine = true,
                    enabled = !saving,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        text = error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp
                    )
                }
                Text(
                    text = if (isRussian) {
                        "PIN хранится в зашифрованном виде (PBKDF2 + соль) и не покидает устройство."
                    } else {
                        "The PIN is stored encrypted (PBKDF2 + salt) and never leaves the device."
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                enabled = !saving && pinInput.length >= com.example.security.AppLockManager.PIN_MIN_LENGTH
            ) {
                Text(
                    if (step == 0) (if (isRussian) "Далее" else "Next")
                    else (if (isRussian) "Сохранить" else "Save")
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { if (!saving) onDismiss() }) {
                Text(strings.cancel)
            }
        }
    )
}
