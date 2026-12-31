package com.example.security

import android.os.CancellationSignal
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.HexButton
import com.example.ui.theme.HexDanger
import com.example.ui.theme.HexShardTeal
import com.example.ui.theme.HexShardTealContainer
import com.example.ui.theme.HexTextPrimary
import com.example.ui.theme.HexTextSecondary
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_FAILED_ATTEMPTS = 5
private const val LOCKOUT_MS = 30_000L

/**
 * Full-screen app lock overlay (S-1). Shown over the whole app whenever the
 * lock is enabled and the session is locked; the app content is not composed
 * underneath, so no chat data is ever visible while locked.
 */
@Composable
fun AppLockScreen(
    isRussian: Boolean,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var verifying by remember { mutableStateOf(false) }
    // Survive Activity recreation (rotation, theme switch): otherwise a rotation
    // resets the failed-attempt counter and the 30s lockout allows instant PIN brute force.
    var failedAttempts by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    var lockoutUntil by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0L) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var biometricRunning by remember { mutableStateOf(false) }

    val lockedOut = lockoutUntil > nowMs

    val activity = remember(context) { context.findActivity() }
    val biometricUsable = remember {
        AppLockManager.isBiometricEnabled(context) && AppLockBiometrics.isAvailable(context)
    }
    val cancellationSignal = remember { CancellationSignal() }

    fun finishUnlock() {
        error = null
        biometricRunning = false
        onUnlocked()
    }

    fun startBiometric() {
        val host = activity ?: return
        if (verifying || lockedOut || biometricRunning) return
        biometricRunning = true
        AppLockBiometrics.authenticate(
            activity = host,
            isRussian = isRussian,
            cancellationSignal = cancellationSignal,
            onSuccess = { finishUnlock() },
            onError = { biometricRunning = false }
        )
    }

    fun submitPin() {
        if (verifying || lockedOut) return
        if (!AppLockManager.isValidPin(pin)) {
            error = if (isRussian) "PIN должен содержать от 4 до 6 цифр" else "PIN must be 4 to 6 digits"
            return
        }
        val candidate = pin
        verifying = true
        error = null
        scope.launch {
            val ok = withContext(Dispatchers.Default) {
                AppLockManager.verifyPin(context, candidate)
            }
            verifying = false
            if (ok) {
                failedAttempts = 0
                pin = ""
                finishUnlock()
            } else {
                pin = ""
                failedAttempts += 1
                if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
                    failedAttempts = 0
                    lockoutUntil = System.currentTimeMillis() + LOCKOUT_MS
                    error = if (isRussian) {
                        "Слишком много попыток. Повторите через 30 секунд."
                    } else {
                        "Too many attempts. Try again in 30 seconds."
                    }
                } else {
                    error = if (isRussian) "Неверный PIN-код" else "Incorrect PIN"
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                cancellationSignal.cancel()
            } catch (_: Throwable) {
            }
        }
    }

    LaunchedEffect(lockoutUntil) {
        if (lockoutUntil > 0L) {
            while (true) {
                nowMs = System.currentTimeMillis()
                if (nowMs >= lockoutUntil) break
                delay(250L)
            }
            lockoutUntil = 0L
            failedAttempts = 0
            error = null
        }
    }

    // Biometrics are offered through the button only. Auto-launching the system
    // prompt every time the lock screen appeared was intrusive; tapping the
    // fingerprint button still works exactly as before.

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .imePadding()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .background(HexShardTealContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = HexShardTeal,
                    modifier = Modifier.size(30.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = if (isRussian) "Приложение заблокировано" else "App locked",
                fontSize = 22.sp,
                fontWeight = FontWeight.Medium,
                color = HexTextPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (isRussian) "Введите PIN-код, чтобы продолжить" else "Enter your PIN to continue",
                fontSize = 14.sp,
                color = HexTextSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = pin,
                onValueChange = { input ->
                    if (!lockedOut && !verifying) {
                        pin = input.filter { it.isDigit() }.take(AppLockManager.PIN_MAX_LENGTH)
                        if (error != null) error = null
                    }
                },
                label = { Text(if (isRussian) "PIN-код" else "PIN") },
                singleLine = true,
                enabled = !lockedOut && !verifying,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                textStyle = androidx.compose.ui.text.TextStyle(
                    textAlign = TextAlign.Center,
                    letterSpacing = 4.sp
                ),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { submitPin() }),
                modifier = Modifier.fillMaxWidth()
            )

            if (error != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = error ?: "",
                    color = HexDanger,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            HexButton(
                text = if (isRussian) "Разблокировать" else "Unlock",
                onClick = { submitPin() },
                enabled = !verifying && !lockedOut && pin.length >= AppLockManager.PIN_MIN_LENGTH,
                isLoading = verifying,
                modifier = Modifier.fillMaxWidth()
            )

            if (biometricUsable) {
                Spacer(modifier = Modifier.height(10.dp))
                TextButton(
                    onClick = { startBiometric() },
                    enabled = !lockedOut && !verifying && !biometricRunning
                ) {
                    Icon(
                        imageVector = Icons.Default.Fingerprint,
                        contentDescription = null,
                        tint = HexShardTeal,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isRussian) "Войти по биометрии" else "Use biometrics",
                        color = HexShardTeal,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
