package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SpotifyGreen
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.calls.CallManager
import com.example.data.SecurePrefsManager
import com.example.security.AppLockManager
import com.example.security.AppLockScreen
import com.example.security.AppLockSession
import com.example.ui.AppNavigator
import com.example.ui.CallOverlay
import com.example.ui.ChatViewModel
import com.example.ui.LocalAppLanguage
import com.example.ui.LocalStrings
import com.example.ui.LocalizationManager
import com.example.ui.theme.HexThemeHost
import com.example.ui.theme.AppIconManager
import com.example.ui.theme.FontManager
import com.example.ui.theme.ThemeManager

class MainActivity : ComponentActivity() {

    // Privacy shield (S-1 / P2-4): true while the lock overlay must cover the
    // whole app. Backed by Compose snapshot state so lifecycle callbacks can
    // flip it from the main thread.
    private var appLocked by mutableStateOf(false)

    // Android 13+ requires POST_NOTIFICATIONS at runtime; without this request
    // the manifest permission is never granted and no notification can appear.
    private val notificationPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { /* result is reflected by areNotificationsEnabled(); toggle lives in Settings */ }

    override fun onDestroy() {
        // Review LEAK-3: the singleton must not retain a destroyed Activity/VM graph.
        com.example.calls.CallManager.onCallEvent = null
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        // Privacy shield: re-evaluate the lock whenever we come back to foreground,
        // honouring the user's auto-lock delay (0 = lock immediately, -1 = never
        // while the process is alive). Previously every switch to the app locked
        // again, which was infuriating on short app switches.
        try {
            if (AppLockManager.isLockEnabled(this)) {
                if (AppLockSession.isUnlocked()) {
                    val timeout = SecurePrefsManager.getAppLockTimeoutMs(this).let { if (it < 0L && it != -1L) 0L else it }
                    val backgroundAt = SecurePrefsManager.getAppLockBackgroundAt(this)
                    val elapsed = if (backgroundAt > 0L) System.currentTimeMillis() - backgroundAt else Long.MAX_VALUE
                    val shouldLock = when {
                        timeout == -1L -> false
                        timeout <= 0L -> true
                        else -> elapsed >= timeout
                    }
                    if (shouldLock) {
                        AppLockSession.markLocked()
                        appLocked = true
                    } else {
                        appLocked = false
                    }
                } else {
                    appLocked = true
                }
            } else {
                appLocked = false
            }
        } catch (_: Exception) {}
        // Returning from background/Doze: re-arm realtime and run a catch-up pass
        // so messages received while the WebSocket was down appear immediately.
        try { viewModel.onAppForeground() } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        // Screenshot protection can be toggled in Settings while the Activity stays
        // resumed (same Activity hosts Settings), so apply it on every resume too.
        try {
            AppLockManager.applyScreenshotProtection(this, SecurePrefsManager.isBlockScreenshotsEnabled(this))
        } catch (_: Exception) {}
    }

    override fun onStop() {
        super.onStop()
        // Lock the UI when the app actually leaves the foreground; a configuration
        // change (rotation/theme) must not re-lock an already unlocked session.
        // The background timestamp is recorded here and compared against the
        // auto-lock delay on the next onStart.
        if (!isChangingConfigurations) {
            try {
                if (AppLockManager.isLockEnabled(this)) {
                    SecurePrefsManager.setAppLockBackgroundAt(this, System.currentTimeMillis())
                    if (AppLockSession.isUnlocked()) {
                        // Cover the content in the recents snapshot immediately; the
                        // delay decides whether an unlocked window is still valid
                        // when the user comes back.
                        appLocked = true
                    } else {
                        appLocked = true
                    }
                }
            } catch (_: Exception) {}
        }
        try { viewModel.onAppBackground() } catch (_: Exception) {}
    }

    private val viewModel: ChatViewModel by lazy {
        val appComponent = (application as HexShardApplication).appComponent
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return appComponent.chatViewModel() as T
            }
        })[ChatViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Privacy shield: compute the initial lock state before the first frame
        // (cold start with lock enabled -> locked; config recreation -> keep the
        // process-local unlocked flag) and apply screenshot protection early.
        try {
            appLocked = AppLockManager.isLockEnabled(this) && !AppLockSession.isUnlocked()
            AppLockManager.applyScreenshotProtection(this, SecurePrefsManager.isBlockScreenshotsEnabled(this))
        } catch (_: Exception) {}
        try {
            // Initialize Localization (defaults to English, persists user language choice)
            LocalizationManager.init(this)
            // Restore the saved app theme (4 colour themes x dark/light) before first frame
            ThemeManager.init(this)
            // Restore the selected app font (Telegram/Roboto by default, Onest, Serif, Mono or a custom file)
            FontManager.init(this)
            // Make sure the saved launcher icon alias is the enabled one
            try { AppIconManager.apply(this, AppIconManager.saved(this)) } catch (_: Exception) {}

            // Initialize the WebRTC call engine (factory + signaling bootstrap)
            CallManager.init(applicationContext)

            // Resolve a profile deep link only after DI/localization/theme init —
            // and inside the try so a malformed link can never crash onCreate.
            handleIncomingIntent(intent)

            // Enable edge to edge drawing (safe statusBars and navigationBars)
            enableEdgeToEdge()
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

            setContent {
                val currentLang by LocalizationManager.currentLanguage.collectAsState()
                val strings = LocalizationManager.getStrings(currentLang)
                val themeState by ThemeManager.state.collectAsState()

                // Status/navigation bar icons must follow the theme's dark/light mode.
                androidx.compose.runtime.SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !themeState.dark
                        isAppearanceLightNavigationBars = !themeState.dark
                    }
                }

                // Keep one signaling topic per direct contact joined so incoming
                // calls ring no matter which screen the user is on
                val chats by viewModel.chats.collectAsState()
                androidx.compose.runtime.LaunchedEffect(chats) {
                    CallManager.updateWatchlist(chats)
                }

                // Ask once for the Android 13+ notification permission after the
                // UI is resumed (launching an ActivityResultLauncher from onCreate
                // can race the lifecycle). Deferred while the lock screen is up.
                androidx.compose.runtime.LaunchedEffect(appLocked) {
                    if (appLocked) return@LaunchedEffect
                    val prefs = com.example.data.SecurePrefsManager.getPrefs(this@MainActivity)
                    if (android.os.Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED &&
                        com.example.data.SecurePrefsManager.isNotificationsEnabled(this@MainActivity) &&
                        !prefs.getBoolean("notification_permission_requested", false)
                    ) {
                        prefs.edit().putBoolean("notification_permission_requested", true).apply()
                        try {
                            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } catch (_: Exception) { /* Settings toggle can request later */ }
                    }
                }

                // Unanswered calls land as local chat entries
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    CallManager.onCallEvent = { peerUid, incoming, answered ->
                        viewModel.onCallEnded(peerUid, incoming, answered)
                    }
                }
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    viewModel.uploadPushToken(applicationContext)
                }

                CompositionLocalProvider(
                    LocalAppLanguage provides currentLang,
                    LocalStrings provides strings
                ) {
                    HexThemeHost(state = themeState) {
                        Surface(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (appLocked) {
                                // Privacy shield: while locked the app content is
                                // not composed at all, so chats/calls can never leak.
                                AppLockScreen(
                                    isRussian = currentLang == com.example.ui.AppLanguage.RUSSIAN,
                                    onUnlocked = {
                                        AppLockSession.markUnlocked()
                                        appLocked = false
                                    }
                                )
                            } else {
                                AppNavigator(viewModel = viewModel)

                                // Fullscreen call overlay rendered above all app content
                                // (also while the user is inside a chat)
                                CallOverlay()

                                val currentPendingProfile by viewModel.pendingProfileConfirmation.collectAsState()
                                currentPendingProfile?.let { p ->
                                    AlertDialog(
                                        onDismissRequest = { viewModel.dismissPendingProfileConfirmation() },
                                        title = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = SpotifyGreen)
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(strings.scanQrTitle, fontWeight = FontWeight.Bold)
                                            }
                                        },
                                        text = {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(
                                                    text = strings.serverVerifiedProfile.uppercase(),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = SpotifyGreen
                                                )
                                                Text(text = p.displayName.ifBlank { "User" }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                Text(text = "ID: ${p.userId}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                                if (p.hexNumber.isNotBlank()) {
                                                    Text(text = "Number: ${p.hexNumber}", fontSize = 12.sp, color = SpotifyGreen)
                                                }
                                                Text(
                                                    text = "E2E Key: ${p.publicKey.take(16)}...",
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                        },
                                        confirmButton = {
                                            Button(
                                                onClick = {
                                                    viewModel.confirmAddContact(p) { success ->
                                                        if (success) {
                                                            Toast.makeText(this@MainActivity, "Contact added!", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                }
                                            ) {
                                                Text(strings.addContact)
                                            }
                                        },
                                        dismissButton = {
                                            TextButton(onClick = { viewModel.dismissPendingProfileConfirmation() }) {
                                                Text(strings.cancel)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            timber.log.Timber.e(e, "Fatal exception in MainActivity initialization")
            setContent {
                HexThemeHost(state = ThemeManager.state.value) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.background
                    ) {
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = androidx.compose.ui.Alignment.Center
                        ) {
                            androidx.compose.foundation.layout.Column(
                                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)
                            ) {
                                androidx.compose.material3.Text(
                                    text = "Something went wrong",
                                    style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                )
                                androidx.compose.material3.Text(
                                    text = "An unexpected error occurred. Please restart the application.",
                                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                androidx.compose.material3.Button(
                                    onClick = {
                                        val intent = packageManager.getLaunchIntentForPackage(packageName)
                                        finishAffinity()
                                        if (intent != null) startActivity(intent)
                                    }
                                ) {
                                    androidx.compose.material3.Text("Restart App")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: android.content.Intent?) {
        val dataUri = intent?.data ?: return
        val rawUri = dataUri.toString()
        val token = com.example.util.QrCodeManager.parseProfileToken(rawUri)
        if (token != null) {
            viewModel.handleIncomingDeepLink(token)
        }
    }
}
