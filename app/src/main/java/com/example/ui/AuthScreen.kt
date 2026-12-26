package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.example.network.supabase.AuthState
import com.example.network.supabase.SessionManager
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.SecurePrefsManager
import com.example.ui.theme.*
import com.example.network.supabase.ChallengeVerifyResult
import com.example.network.supabase.PasswordResetRequestResult
import com.example.network.supabase.PasswordResetResult
import com.example.network.supabase.SignInResult
import com.example.network.supabase.SignUpResult
import com.example.network.supabase.SupabaseAuthService
import com.example.network.supabase.TelegramChallenge
import com.example.util.VirtualNumberGenerator
import kotlinx.coroutines.launch

@Composable
fun AnimatedCrystalLogo(modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 140.dp) {
    // One calm entrance: fades and settles. No looping pulse; a still logo is
    // quieter and saves the compositor from redrawing forever.
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = HexMotion.SCREEN_MS, easing = HexMotion.Easing)
        )
    }

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                alpha = entrance.value
                val s = 0.92f + 0.08f * entrance.value
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center
    ) {
        BrandLogo(size = size, contentDescription = "HexShard Logo")
    }
}

@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    leadingIcon: @Composable (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing),
        label = "auth_btn_press"
    )
    val container = animatedHexColor(
        target = if (enabled) HexShardTeal else HexDarkSurfaceHover,
        durationMs = HexMotion.ENTER_MS,
        label = "auth_btn_color"
    )

    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        enabled = enabled && !isLoading,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            disabledContainerColor = HexDarkSurfaceHover,
            contentColor = Color.White,
            disabledContentColor = HexTextTertiary
        ),
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = Color.White,
                strokeWidth = 2.dp
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (leadingIcon != null) {
                    leadingIcon()
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled) Color.White else HexTextTertiary,
                    letterSpacing = 0.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(onAuthComplete: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strings = LocalStrings.current
    val isRussian = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN

    // Auth steps:
    // 1 = Form (Sign Up or Sign In tab)
    // 2 = Private Virtual +999 Number Selection / Generation
    // 3 = Account Ready & Telegram Verification (Optional)
    var currentStep by remember { mutableIntStateOf(1) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Sign Up, 1 = Sign In

    // Form inputs
    var usernameInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var passwordConfirmInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    // Step 2: Private +999 Virtual Number inputs
    var raw8DigitsInput by remember { mutableStateOf("") }

    // Step 3: Account ID and Telegram Challenge state
    var assignedAccountId by remember { mutableStateOf("") }
    var assignedUsername by remember { mutableStateOf("") }
    var confirmedVirtualNumber by remember { mutableStateOf("") }
    var activeChallenge by remember { mutableStateOf<TelegramChallenge?>(null) }
    var telegramCodeInput by remember { mutableStateOf("") }
    var telegramVerified by remember { mutableStateOf(false) }

    // General state
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showKeyRecoveryDialog by remember { mutableStateOf(false) }
    var recoveryPassphrase by remember { mutableStateOf("") }
    var recoveryError by remember { mutableStateOf<String?>(null) }
    var isRecoveringKeys by remember { mutableStateOf(false) }
    var signedInAccountId by remember { mutableStateOf("") }

    // Forgot-password (Telegram recovery ticket) dialog state
    var showPasswordResetDialog by remember { mutableStateOf(false) }
    var passwordResetStage by remember { mutableIntStateOf(0) } // 0 = username, 1 = code + new password, 2 = done
    var resetUsernameInput by remember { mutableStateOf("") }
    var resetCodeInput by remember { mutableStateOf("") }
    var resetNewPassword by remember { mutableStateOf("") }
    var resetConfirmPassword by remember { mutableStateOf("") }
    var resetError by remember { mutableStateOf<String?>(null) }
    var isResettingPassword by remember { mutableStateOf(false) }
    var showResetPassword by remember { mutableStateOf(false) }

    // Auto-detect existing validated user session from SessionManager
    LaunchedEffect(Unit) {
        if (SessionManager.authState.value == AuthState.AUTHENTICATED) {
            onAuthComplete()
        }
    }

    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = HexShardTeal,
        unfocusedBorderColor = HexDarkBorder,
        focusedTextColor = HexTextPrimary,
        unfocusedTextColor = HexTextPrimary,
        focusedLabelColor = HexShardTeal,
        unfocusedLabelColor = HexTextSecondary,
        cursorColor = HexShardTeal,
        focusedContainerColor = HexDarkSurfaceInput,
        unfocusedContainerColor = HexDarkSurface
    )

    var reservedNumber by remember { mutableStateOf<String?>(null) }

    // Action: Step 1 Sign Up -> create account via Supabase
    fun performSignUp() {
        val cleanUsername = usernameInput.trim().removePrefix("@").filterNot { it.isWhitespace() }
        val uError = SupabaseAuthService.validateUsername(cleanUsername)
        if (uError != null) {
            errorMessage = if (isRussian) strings.usernameTooShort else uError
            return
        }
        val pError = SupabaseAuthService.validatePassword(passwordInput)
        if (pError != null) {
            errorMessage = if (isRussian) "Пароль должен быть не менее 8 символов" else "Password must be at least 8 characters"
            return
        }
        if (passwordInput != passwordConfirmInput) {
            errorMessage = strings.passwordMismatch
            return
        }

        isLoading = true
        errorMessage = null

        scope.launch {
            when (val result = SupabaseAuthService.signUp(cleanUsername, passwordInput, context)) {
                is SignUpResult.Success -> {
                    assignedAccountId = result.accountId
                    assignedUsername = result.username
                    activeChallenge = SupabaseAuthService.createTelegramChallenge(result.accountId, context)
                    isLoading = false
                    // Proceed to Step 2: Secure your account (Telegram Verification)
                    currentStep = 2
                }
                is SignUpResult.Error -> {
                    isLoading = false
                    errorMessage = result.message
                }
            }
        }
    }

    fun requestCandidateNumber(preferred: String? = null) {
        isLoading = true
        errorMessage = null
        scope.launch {
            when (val res = SupabaseAuthService.reserveVirtualNumber(assignedAccountId, context, preferred)) {
                is com.example.network.supabase.VirtualNumberReservationResult.Success -> {
                    raw8DigitsInput = res.raw8Digits
                    reservedNumber = res.raw8Digits
                    isLoading = false
                }
                is com.example.network.supabase.VirtualNumberReservationResult.Error -> {
                    isLoading = false
                    errorMessage = res.message
                }
            }
        }
    }

    // Automatically reserve or generate candidate virtual number upon entering step 3
    LaunchedEffect(currentStep) {
        if (currentStep == 3 && raw8DigitsInput.isBlank()) {
            requestCandidateNumber()
        }
    }

    // Action: Step 3 -> Confirm private virtual number & advance to Step 4 (Account Ready)
    fun confirmPrivateNumber() {
        val cleanDigits = raw8DigitsInput.filter { it.isDigit() }
        if (cleanDigits.length != 8) {
            errorMessage = if (isRussian) "Номер должен состоять ровно из 8 цифр" else "Number must be exactly 8 digits"
            return
        }

        isLoading = true
        errorMessage = null

        scope.launch {
            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
            if (reservedNumber != cleanDigits) {
                when (val reservation = SupabaseAuthService.reserveVirtualNumber(assignedAccountId, context, cleanDigits)) {
                    is com.example.network.supabase.VirtualNumberReservationResult.Success -> {
                        if (reservation.raw8Digits != cleanDigits) {
                            isLoading = false
                            errorMessage = if (isRussian) "Выбранный номер недоступен. Выберите другой." else "The requested number is unavailable. Choose another."
                            return@launch
                        }
                        reservedNumber = cleanDigits
                    }
                    is com.example.network.supabase.VirtualNumberReservationResult.Error -> {
                        isLoading = false
                        errorMessage = reservation.message
                        return@launch
                    }
                }
            }
            when (val confResult = com.example.network.supabase.VirtualNumberService.confirmVirtualNumberDetailed(assignedAccountId, token, cleanDigits, context)) {
                is com.example.network.supabase.VirtualNumberConfirmationResult.Success -> {
                    confirmedVirtualNumber = confResult.formatted
                    isLoading = false
                    currentStep = 4
                }
                is com.example.network.supabase.VirtualNumberConfirmationResult.Error -> {
                    isLoading = false
                    errorMessage = confResult.message
                }
            }
        }
    }

    // Action: Step 3 -> Skip private virtual number
    fun skipPrivateNumber() {
        confirmedVirtualNumber = ""
        errorMessage = null
        currentStep = 4
    }

    // Action: Step 2 -> Verify Telegram challenge code
    fun verifyTelegramChallengeCode() {
        val challengeToken = activeChallenge?.challengeId ?: assignedAccountId
        if (challengeToken.isBlank()) {
            errorMessage = if (isRussian) "Сессия верификации недоступна. Запросите новый код или продолжите без Telegram." else "Challenge session unavailable. Please request a new code or skip."
            return
        }
        val cleanCode = telegramCodeInput.trim().filter { it.isDigit() }
        if (cleanCode.length != 6) {
            errorMessage = if (isRussian) "Введите 6-значный код" else "Please enter a 6-digit code"
            return
        }

        isLoading = true
        errorMessage = null

        scope.launch {
            when (val result = SupabaseAuthService.verifyTelegramChallenge(challengeToken, cleanCode, context)) {
                is ChallengeVerifyResult.Success -> {
                    telegramVerified = true
                    isLoading = false
                    Toast.makeText(
                        context,
                        if (isRussian) "Telegram успешно привязан!" else "Telegram successfully linked!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is ChallengeVerifyResult.Error -> {
                    isLoading = false
                    errorMessage = if (isRussian) {
                        when {
                            result.message.contains("expired", ignoreCase = true) -> strings.codeExpired
                            result.message.contains("already linked", ignoreCase = true) -> "Этот Telegram уже привязан к другому аккаунту."
                            result.message.contains("start the bot", ignoreCase = true) || result.message.contains("open the Telegram", ignoreCase = true) -> "Сначала запустите бота @HexShardBot в Telegram для получения кода."
                            result.message.contains("404", ignoreCase = true) || result.message.contains("not deployed", ignoreCase = true) -> "Сервис Telegram временно недоступен на сервере. Вы можете нажать «Пропустить»."
                            result.message.contains("Rate limit", ignoreCase = true) || result.message.contains("Maximum", ignoreCase = true) -> "Слишком много попыток. Запросите новый код."
                            result.message.contains("Invalid verification code", ignoreCase = true) -> strings.invalidCode
                            else -> result.message
                        }
                    } else {
                        result.message
                    }
                }
            }
        }
    }

    // Action: Execute Sign In
    fun performSignIn() {
        val cleanUsername = usernameInput.trim().removePrefix("@").filterNot { it.isWhitespace() }
        if (cleanUsername.isBlank() || passwordInput.isBlank()) {
            errorMessage = strings.invalidCredentials
            return
        }

        isLoading = true
        errorMessage = null

        scope.launch {
            when (val result = SupabaseAuthService.signIn(cleanUsername, passwordInput, context)) {
                is SignInResult.Success -> {
                    val hasCached = com.example.crypto.CryptoBackupManager.loadCachedKeysIfAvailable(context, result.accountId)
                    val hasRemote = com.example.crypto.CryptoBackupManager.hasRemoteBackup(context)
                    if (hasRemote && !hasCached) {
                        signedInAccountId = result.accountId
                        isLoading = false
                        showKeyRecoveryDialog = true
                    } else {
                        isLoading = false
                        onAuthComplete()
                    }
                }
                is SignInResult.Error -> {
                    isLoading = false
                    errorMessage = result.message
                }
            }
        }
    }

    // Action: open the forgot-password (Telegram recovery ticket) dialog
    fun openPasswordResetDialog() {
        resetUsernameInput = usernameInput.trim().removePrefix("@").filterNot { it.isWhitespace() }
        resetCodeInput = ""
        resetNewPassword = ""
        resetConfirmPassword = ""
        resetError = null
        passwordResetStage = 0
        showResetPassword = false
        showPasswordResetDialog = true
    }

    // Action: ask telegram-recovery to send a single-use ticket to linked Telegram
    fun requestResetCode() {
        if (isResettingPassword) return
        val cleanUsername = resetUsernameInput.trim().removePrefix("@").filterNot { it.isWhitespace() }
        if (cleanUsername.isBlank()) {
            resetError = if (isRussian) "Введите имя пользователя" else "Enter your username"
            return
        }
        if (SupabaseAuthService.validateUsername(cleanUsername) != null) {
            resetError = if (isRussian) {
                "Имя пользователя: 3–32 символа, латиница, цифры и _"
            } else {
                "Username must be 3–32 characters: Latin letters, digits and _"
            }
            return
        }
        isResettingPassword = true
        resetError = null
        scope.launch {
            when (val result = SupabaseAuthService.requestPasswordReset(cleanUsername, context)) {
                is PasswordResetRequestResult.Success -> {
                    isResettingPassword = false
                    resetUsernameInput = cleanUsername
                    resetCodeInput = ""
                    passwordResetStage = 1
                }
                is PasswordResetRequestResult.Error -> {
                    isResettingPassword = false
                    resetError = result.message
                }
            }
        }
    }

    // Action: submit the Telegram code + new password to reset-password edge function
    fun submitPasswordReset() {
        if (isResettingPassword) return
        val cleanUsername = resetUsernameInput.trim().removePrefix("@").filterNot { it.isWhitespace() }
        val cleanCode = resetCodeInput.trim().lowercase()
        if (cleanCode.isBlank()) {
            resetError = if (isRussian) "Введите код из Telegram" else "Enter the code from Telegram"
            return
        }
        if (SupabaseAuthService.validatePassword(resetNewPassword) != null) {
            resetError = if (isRussian) "Пароль должен быть не менее 8 символов" else "Password must be at least 8 characters"
            return
        }
        if (resetNewPassword.length > 128) {
            resetError = if (isRussian) "Пароль слишком длинный (максимум 128 символов)" else "Password is too long (max 128 characters)"
            return
        }
        if (resetNewPassword != resetConfirmPassword) {
            resetError = strings.passwordMismatch
            return
        }
        isResettingPassword = true
        resetError = null
        scope.launch {
            when (val result = SupabaseAuthService.resetPassword(cleanUsername, cleanCode, resetNewPassword, context)) {
                is PasswordResetResult.Success -> {
                    isResettingPassword = false
                    resetCodeInput = ""
                    resetNewPassword = ""
                    resetConfirmPassword = ""
                    passwordResetStage = 2
                    usernameInput = cleanUsername
                    passwordInput = ""
                    selectedTab = 1
                }
                is PasswordResetResult.Error -> {
                    isResettingPassword = false
                    resetError = result.message
                }
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = HexDarkBg) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(vertical = 20.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            // Animated HexShard Logo
            AnimatedCrystalLogo(size = 130.dp)

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "HexShard",
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                color = HexTextPrimary,
                letterSpacing = 0.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = strings.authSubtitle,
                fontSize = 13.sp,
                color = HexTextSecondary,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
            )

            // Warning banner if Supabase anon key is missing or not configured
            val isSupabaseReady = remember { com.example.network.supabase.SupabaseConfig.isConfigured(context) }
            if (!isSupabaseReady) {
                Spacer(modifier = Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HexDanger.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                        .border(1.dp, HexDanger, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = HexDanger,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (isRussian) {
                                "Supabase anon key не задан в сборке! Вход и регистрация невозможны. Пересоберите APK с SUPABASE_ANON_KEY."
                            } else {
                                "Supabase anon key is missing! Authentication is unavailable. Rebuild APK with SUPABASE_ANON_KEY."
                            },
                            color = HexDanger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (currentStep > 1) {
                Row(
                    modifier = Modifier.padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (i in 1..4) {
                        val dotWidth by animateDpAsState(
                            targetValue = if (i == currentStep) 28.dp else 16.dp,
                            animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing),
                            label = "auth_step_dot_$i"
                        )
                        val dotColor = animatedHexColor(
                            target = when {
                                i == currentStep -> HexShardTeal
                                i < currentStep -> HexShardTealHover
                                else -> HexDarkBorder
                            },
                            durationMs = HexMotion.ENTER_MS,
                            label = "auth_step_dot_color_$i"
                        )
                        Box(
                            modifier = Modifier
                                .width(dotWidth)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(dotColor)
                        )
                    }
                }
            }

            // Step Content Transitions
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    val forward = targetState > initialState
                    val enter = slideInHorizontally(
                        animationSpec = tween(durationMillis = HexMotion.SCREEN_MS, easing = HexMotion.Easing)
                    ) { width -> if (forward) width / 6 else -width / 6 } + fadeIn(
                        animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing)
                    )
                    val exit = slideOutHorizontally(
                        animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing)
                    ) { width -> if (forward) -width / 6 else width / 6 } + fadeOut(
                        animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing)
                    )
                    (enter togetherWith exit).using(SizeTransform(clip = false))
                },
                label = "auth_steps"
            ) { step ->
                when (step) {
                    1 -> {
                        // STEP 1: Registration or Sign In Tab
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Segmented Tab Pill
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .background(HexDarkSurface, RoundedCornerShape(14.dp))
                                    .border(1.dp, HexDarkBorder, RoundedCornerShape(14.dp))
                                    .padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                for (tab in 0..1) {
                                    val active = selectedTab == tab
                                    val tabBg = animatedHexColor(
                                        target = if (active) HexShardTealContainer else Color.Transparent,
                                        durationMs = HexMotion.ENTER_MS,
                                        label = "auth_tab_bg_$tab"
                                    )
                                    val tabText = animatedHexColor(
                                        target = if (active) HexShardOnTealContainer else HexTextSecondary,
                                        durationMs = HexMotion.ENTER_MS,
                                        label = "auth_tab_text_$tab"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(tabBg)
                                            .clickable {
                                                selectedTab = tab
                                                errorMessage = null
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (tab == 0) strings.signUpTab else strings.signInTab,
                                            fontSize = 14.sp,
                                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                            color = tabText
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(22.dp))

                            // Username input
                            OutlinedTextField(
                                value = usernameInput,
                                onValueChange = { if (it.length <= 30) usernameInput = it },
                                label = { Text(strings.chooseUsername) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Person,
                                        contentDescription = null,
                                        tint = HexTextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                placeholder = { Text("username", color = HexTextTertiary) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Next
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors
                            )

                            Spacer(modifier = Modifier.height(14.dp))

                            // Password input
                            OutlinedTextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                label = { Text(strings.passwordLabel) },
                                placeholder = { Text(strings.passwordPlaceholder, color = HexTextTertiary) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = HexTextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                            contentDescription = null,
                                            tint = HexTextSecondary
                                        )
                                    }
                                },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = if (selectedTab == 0) ImeAction.Next else ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { if (selectedTab == 1) performSignIn() }
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors
                            )

                            // Confirm Password (Sign Up only)
                            if (selectedTab == 0) {
                                Spacer(modifier = Modifier.height(14.dp))
                                OutlinedTextField(
                                    value = passwordConfirmInput,
                                    onValueChange = { passwordConfirmInput = it },
                                    label = { Text(strings.passwordConfirmLabel) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Lock,
                                            contentDescription = null,
                                            tint = HexTextSecondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                imageVector = if (showPassword) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                                contentDescription = null,
                                                tint = HexTextSecondary
                                            )
                                        }
                                    },
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = { performSignUp() }
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = textFieldColors
                                )
                            }

                            // Error text and contextual action hints
                            errorMessage?.let { msg ->
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = msg,
                                    color = HexDanger,
                                    fontSize = 13.sp,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                if (selectedTab == 0 && (msg.contains("уже существует", ignoreCase = true) || msg.contains("already registered", ignoreCase = true) || msg.contains("already exists", ignoreCase = true))) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    TextButton(
                                        onClick = {
                                            selectedTab = 1
                                            errorMessage = null
                                        },
                                        modifier = Modifier.align(Alignment.Start)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = null,
                                            tint = HexShardTeal,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isRussian) "Перейти ко входу" else "Switch to Sign In",
                                            color = HexShardTeal,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }

                                if (msg.contains("Confirm email", ignoreCase = true) || msg.contains("подтвержд", ignoreCase = true)) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(HexWarning.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                                            .border(1.dp, HexWarning.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                            .padding(10.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.Top) {
                                            Icon(
                                                Icons.Default.Info,
                                                contentDescription = null,
                                                tint = HexWarning,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = if (isRussian) {
                                                    "Попробуйте войти ещё раз чуть позже. Если ошибка повторяется, обратитесь в поддержку."
                                                } else {
                                                    "Please try signing in again later. If the problem persists, contact support."
                                                },
                                                color = HexWarning,
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            // Action button
                            GradientButton(
                                text = if (selectedTab == 0) strings.signUpTab else strings.signInTab,
                                onClick = {
                                    if (selectedTab == 0) performSignUp() else performSignIn()
                                },
                                enabled = usernameInput.isNotBlank() && passwordInput.isNotBlank(),
                                isLoading = isLoading
                            )

                            if (selectedTab == 1) {
                                Spacer(modifier = Modifier.height(4.dp))
                                TextButton(
                                    onClick = { openPasswordResetDialog() },
                                    enabled = !isLoading
                                ) {
                                    Text(
                                        text = if (isRussian) "Забыли пароль?" else "Forgot password?",
                                        color = HexShardTeal,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(20.dp))

                            // Privacy badge footer
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(HexDarkSurface, RoundedCornerShape(12.dp))
                                    .border(1.dp, HexDarkBorder, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = HexShardTeal,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = strings.guestNotice,
                                    color = HexTextSecondary,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp
                                )
                            }
                        }
                    }

                    2 -> {
                        // STEP 2: Secure your account (Telegram Account Binding)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(HexShardTealDim)
                                    .border(1.dp, HexShardTeal, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Send,
                                    contentDescription = null,
                                    tint = HexShardTeal,
                                    modifier = Modifier.size(26.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Text(
                                text = strings.telegramBindingTitle,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                                color = HexTextPrimary
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = strings.telegramBindingDesc,
                                fontSize = 13.sp,
                                color = HexTextSecondary,
                                lineHeight = 18.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(18.dp))

                            // 1. Account ID Display & Copy Card
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = HexDarkSurface),
                                border = BorderStroke(1.dp, HexShardTeal.copy(alpha = 0.5f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = strings.accountIdLabel.uppercase(),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = HexShardTeal,
                                            letterSpacing = 1.sp
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = HexShardTealContainer
                                        ) {
                                            Text(
                                                text = if (isRussian) "УНИКАЛЬНЫЙ ID" else "UNIQUE ID",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = HexShardTealLight,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(HexDarkBg, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = assignedAccountId.ifBlank { "account-id-pending" },
                                            fontSize = 13.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Medium,
                                            color = HexTextPrimary,
                                            modifier = Modifier.weight(1f)
                                        )

                                        IconButton(
                                            onClick = {
                                                try {
                                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    val clip = ClipData.newPlainText("HexShard ID", assignedAccountId)
                                                    clipboard.setPrimaryClip(clip)
                                                    Toast.makeText(context, strings.accountIdCopied, Toast.LENGTH_SHORT).show()
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, assignedAccountId, Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.ContentCopy,
                                                contentDescription = strings.copyAccountId,
                                                tint = HexShardTeal,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // 2. Telegram Verification Card
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = HexDarkSurface),
                                border = BorderStroke(1.dp, if (telegramVerified) HexShardTeal else HexDarkSurfaceElevated)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(if (telegramVerified) HexShardTealContainer else HexDarkSurfaceElevated),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = if (telegramVerified) Icons.Default.Check else Icons.Default.Send,
                                                contentDescription = null,
                                                tint = if (telegramVerified) HexShardTeal else HexShardTeal,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }

                                        Spacer(modifier = Modifier.width(12.dp))

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = if (telegramVerified) strings.telegramConnected else "@HexShardBot",
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 15.sp,
                                                color = if (telegramVerified) HexShardTeal else HexTextPrimary
                                            )
                                            Text(
                                                text = if (telegramVerified) {
                                                    if (isRussian) "Аккаунт успешно подтвержден" else "Account successfully verified"
                                                } else {
                                                    if (isRussian) "Отправьте ID боту и введите полученный код" else "Send ID to bot and enter received code"
                                                },
                                                fontSize = 12.sp,
                                                color = HexTextSecondary
                                            )
                                        }
                                    }

                                    if (!telegramVerified) {
                                        Spacer(modifier = Modifier.height(14.dp))

                                        // Deep link to @HexShardBot with assigned account ID
                                        OutlinedButton(
                                            onClick = {
                                                try {
                                                    val url = activeChallenge?.deepLink ?: "https://t.me/HexShardBot?start=$assignedAccountId"
                                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                    context.startActivity(intent)
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, "t.me/HexShardBot", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(46.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, HexShardTeal),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = HexShardTeal)
                                        ) {
                                            Icon(
                                                Icons.Default.Send,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = strings.telegramBotButton,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        // 6-digit code input + verify button
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedTextField(
                                                value = telegramCodeInput,
                                                onValueChange = {
                                                    val digits = it.filter { ch -> ch.isDigit() }
                                                    if (digits.length <= 6) telegramCodeInput = digits
                                                },
                                                placeholder = { Text("482913", color = HexTextTertiary, fontSize = 14.sp, fontFamily = FontFamily.Monospace) },
                                                singleLine = true,
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Number,
                                                    imeAction = ImeAction.Done
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(50.dp),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = textFieldColors
                                            )

                                            Spacer(modifier = Modifier.width(8.dp))

                                            Button(
                                                onClick = { verifyTelegramChallengeCode() },
                                                enabled = telegramCodeInput.length == 6 && !isLoading,
                                                modifier = Modifier.height(50.dp),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = HexShardTeal)
                                            ) {
                                                Text(strings.verifyCode, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(4.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    if (assignedAccountId.isNotBlank()) {
                                                        isLoading = true
                                                        errorMessage = null
                                                        telegramCodeInput = ""
                                                        scope.launch {
                                                            val fresh = SupabaseAuthService.createTelegramChallenge(assignedAccountId, context)
                                                            activeChallenge = fresh
                                                            isLoading = false
                                                            if (fresh != null) {
                                                                Toast.makeText(
                                                                    context,
                                                                    if (isRussian) "Новая ссылка создана" else "New challenge created",
                                                                    Toast.LENGTH_SHORT
                                                                ).show()
                                                            } else {
                                                                errorMessage = if (isRussian)
                                                                    "Не удалось создать новую ссылку. Проверьте соединение."
                                                                else "Could not create a new link. Check your connection."
                                                            }
                                                        }
                                                    }
                                                },
                                                enabled = !isLoading
                                            ) {
                                                Icon(
                                                    Icons.Default.Refresh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(14.dp),
                                                    tint = HexShardTeal
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = if (isRussian) "Запросить новый код" else "Request new code",
                                                    fontSize = 12.sp,
                                                    color = HexShardTeal
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            errorMessage?.let { msg ->
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = msg,
                                    color = HexDanger,
                                    fontSize = 13.sp,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            GradientButton(
                                text = if (isRussian) "Продолжить" else "Continue",
                                onClick = {
                                    errorMessage = null
                                    currentStep = 3
                                }
                            )

                            if (!telegramVerified) {
                                Spacer(modifier = Modifier.height(8.dp))

                                TextButton(
                                    onClick = {
                                        errorMessage = null
                                        currentStep = 3
                                    }
                                ) {
                                    Text(
                                        text = strings.skipTelegramForNow,
                                        color = HexTextSecondary,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }

                    3 -> {
                        // STEP 3: Your Private Identity (Choose +999 Virtual Number)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = strings.privateIdentityTitle,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                                color = HexTextPrimary
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = strings.privateIdentityDesc,
                                fontSize = 13.sp,
                                color = HexTextSecondary,
                                lineHeight = 18.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            // Private Number Customization Card
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = HexDarkSurface),
                                border = BorderStroke(1.dp, HexDarkBorder)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = strings.virtualNumberLabel.uppercase(),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = HexShardTeal,
                                        letterSpacing = 1.2.sp
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    // Field with fixed +999 prefix and 8 editable digits + Generate button
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(HexDarkBg, RoundedCornerShape(12.dp))
                                            .border(1.dp, HexDarkSurfaceElevated, RoundedCornerShape(12.dp))
                                            .padding(horizontal = 14.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "+999",
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = HexShardTeal,
                                            fontFamily = FontFamily.Monospace
                                        )

                                        Spacer(modifier = Modifier.width(10.dp))

                                        OutlinedTextField(
                                            value = raw8DigitsInput,
                                            onValueChange = { newVal ->
                                                val digitsOnly = newVal.filter { it.isDigit() }
                                                if (digitsOnly.length <= 8) {
                                                    raw8DigitsInput = digitsOnly
                                                    reservedNumber = null
                                                }
                                            },
                                            singleLine = true,
                                            placeholder = { Text("XXXXXXXX", color = HexTextTertiary) },
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Number,
                                                imeAction = ImeAction.Done
                                            ),
                                            textStyle = androidx.compose.ui.text.TextStyle(
                                                fontSize = 19.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = HexTextPrimary,
                                                fontFamily = FontFamily.Monospace,
                                                letterSpacing = 1.5.sp
                                            ),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = Color.Transparent,
                                                unfocusedBorderColor = Color.Transparent,
                                                focusedContainerColor = Color.Transparent,
                                                unfocusedContainerColor = Color.Transparent
                                            ),
                                            modifier = Modifier.weight(1f)
                                        )

                                        if (raw8DigitsInput.isNotEmpty()) {
                                            IconButton(
                                                onClick = { raw8DigitsInput = ""; reservedNumber = null },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Clear",
                                                    tint = HexTextSecondary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(4.dp))
                                        }

                                        // Refresh / Generate button
                                        IconButton(
                                            onClick = {
                                                requestCandidateNumber()
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = strings.generateNumber,
                                                tint = HexShardTeal,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Formatted preview
                                    val formattedPreview = VirtualNumberGenerator.format8Digits(raw8DigitsInput)
                                    Text(
                                        text = if (raw8DigitsInput.length == 8) formattedPreview else if (strings == RussianStrings) "Введите 8 цифр или нажмите ⟳" else "Enter 8 digits or tap ⟳",
                                        fontSize = 14.sp,
                                        color = if (raw8DigitsInput.length == 8) HexShardTeal else HexTextSecondary,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            // Explanatory warning note (Rule: +999 is internal only)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(HexDarkSurfaceElevated, RoundedCornerShape(12.dp))
                                    .border(1.dp, HexDarkBorder, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    Icons.Default.Info,
                                    contentDescription = null,
                                    tint = HexWarning,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .padding(top = 1.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = strings.virtualNumberWarning,
                                    color = HexTextSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }

                            errorMessage?.let { msg ->
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = msg,
                                    color = HexDanger,
                                    fontSize = 13.sp,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            GradientButton(
                                text = strings.useThisNumber,
                                onClick = { confirmPrivateNumber() },
                                enabled = raw8DigitsInput.filter { it.isDigit() }.length == 8,
                                isLoading = isLoading
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            TextButton(
                                onClick = { skipPrivateNumber() }
                            ) {
                                Text(
                                    text = strings.skipPrivateNumber,
                                    color = HexTextSecondary,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }

                    4 -> {
                        // STEP 4: Account Ready
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(HexShardTealContainer)
                                    .border(1.5.dp, HexShardTeal, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = HexShardTeal,
                                    modifier = Modifier.size(34.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            Text(
                                text = strings.accountReadyTitle,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Medium,
                                color = HexTextPrimary
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = strings.accountReadyDesc,
                                fontSize = 13.sp,
                                color = HexTextSecondary,
                                lineHeight = 18.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            // Identity Overview Card (Rule 4 & 44: Account ID is private and NOT shown here)
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = HexDarkSurface),
                                border = BorderStroke(1.dp, HexDarkBorder)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(18.dp)
                                ) {
                                    // Username
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(strings.username, fontSize = 13.sp, color = HexTextSecondary)
                                        Text(
                                            text = "@${assignedUsername.ifBlank { usernameInput.trim().removePrefix("@") }}",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = HexTextPrimary
                                        )
                                    }

                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = HexDarkSurfaceElevated
                                    )

                                    // Private Virtual Number (Optional)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(strings.privateNumberLabel, fontSize = 13.sp, color = HexTextSecondary)
                                        Text(
                                            text = if (confirmedVirtualNumber.isNotBlank()) confirmedVirtualNumber else strings.notAssigned,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFamily = if (confirmedVirtualNumber.isNotBlank()) FontFamily.Monospace else OnestFamily,
                                            color = if (confirmedVirtualNumber.isNotBlank()) HexShardTeal else HexTextSecondary
                                        )
                                    }

                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = HexDarkSurfaceElevated
                                    )

                                    // Security Status
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (isRussian) "Безопасность" else "Security",
                                            fontSize = 13.sp,
                                            color = HexTextSecondary
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (telegramVerified) HexShardTealContainer else HexDarkSurfaceElevated
                                        ) {
                                            Text(
                                                text = if (telegramVerified) strings.telegramConnected else strings.telegramNotConnected,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (telegramVerified) HexShardTeal else HexTextSecondary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(28.dp))

                            // Enter HexShard button
                            GradientButton(
                                text = strings.enterHexShard,
                                onClick = { onAuthComplete() }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showKeyRecoveryDialog) {
        AlertDialog(
            onDismissRequest = {
                showKeyRecoveryDialog = false
                onAuthComplete()
            },
            title = {
                Text(
                    if (isRussian) "Восстановление ключей E2EE" else "E2EE Key Recovery",
                    fontWeight = FontWeight.Medium,
                    color = HexTextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (isRussian)
                            "Обнаружена резервная копия ключей в облаке. Введите ваш секретный пароль восстановления, чтобы расшифровать историю сообщений."
                        else
                            "A cloud backup of your encryption keys was found. Enter your recovery passphrase to restore your chat history.",
                        fontSize = 13.sp,
                        color = HexTextSecondary
                    )
                    OutlinedTextField(
                        value = recoveryPassphrase,
                        onValueChange = {
                            recoveryPassphrase = it
                            recoveryError = null
                        },
                        label = { Text(if (isRussian) "Парольная фраза" else "Recovery Passphrase") },
                        singleLine = true,
                        colors = textFieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (recoveryError != null) {
                        Text(recoveryError ?: "", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (recoveryPassphrase.isBlank()) {
                            recoveryError = if (isRussian) "Введите парольную фразу" else "Enter passphrase"
                            return@Button
                        }
                        isRecoveringKeys = true
                        scope.launch {
                            val res = com.example.crypto.CryptoBackupManager.restoreFromBackup(
                                context,
                                signedInAccountId,
                                recoveryPassphrase.toCharArray()
                            )
                            isRecoveringKeys = false
                            if (res.isSuccess) {
                                showKeyRecoveryDialog = false
                                onAuthComplete()
                            } else {
                                recoveryError = if (isRussian) "Неверный пароль восстановления" else "Invalid recovery passphrase"
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = HexShardTeal),
                    enabled = !isRecoveringKeys && recoveryPassphrase.isNotBlank()
                ) {
                    if (isRecoveringKeys) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Text(if (isRussian) "Восстановить" else "Restore")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showKeyRecoveryDialog = false
                        onAuthComplete()
                    }
                ) {
                    Text(if (isRussian) "Пропустить" else "Skip", color = HexTextSecondary)
                }
            },
            containerColor = HexDarkSurfaceElevated
        )
    }

    if (showPasswordResetDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isResettingPassword) {
                    showPasswordResetDialog = false
                    passwordResetStage = 0
                }
            },
            title = {
                Text(
                    when (passwordResetStage) {
                        2 -> if (isRussian) "Пароль изменён" else "Password changed"
                        1 -> if (isRussian) "Новый пароль" else "Set a new password"
                        else -> if (isRussian) "Восстановление пароля" else "Reset password"
                    },
                    fontWeight = FontWeight.Medium,
                    color = HexTextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (passwordResetStage) {
                        0 -> {
                            Text(
                                if (isRussian) {
                                    "Введите имя пользователя. Если аккаунт привязан к Telegram, @HexShardBot пришлёт одноразовый код на 10 минут."
                                } else {
                                    "Enter your username. If the account is linked to Telegram, @HexShardBot will send a single-use code valid for 10 minutes."
                                },
                                fontSize = 13.sp,
                                color = HexTextSecondary
                            )
                            OutlinedTextField(
                                value = resetUsernameInput,
                                onValueChange = {
                                    if (it.length <= 30) {
                                        resetUsernameInput = it
                                        resetError = null
                                    }
                                },
                                label = { Text(strings.chooseUsername) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Person,
                                        contentDescription = null,
                                        tint = HexTextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { requestResetCode() }),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors
                            )
                            Text(
                                if (isRussian) {
                                    "Восстановление пароля работает только для аккаунтов, к которым привязан Telegram. Если Telegram не привязан, восстановить пароль через бота нельзя: войдите с паролем или привяжите Telegram в Настройках."
                                } else {
                                    "Password recovery requires a linked Telegram account. If Telegram is not linked, recovery via the bot is unavailable: sign in with your password or link Telegram in Settings."
                                },
                                fontSize = 12.sp,
                                color = HexTextSecondary,
                                lineHeight = 16.sp
                            )
                        }

                        1 -> {
                            Text(
                                if (isRussian) {
                                    "Если аккаунт @$resetUsernameInput привязан к Telegram, код уже отправлен в @HexShardBot. Введите код из Telegram и задайте новый пароль (не менее 8 символов)."
                                } else {
                                    "If @$resetUsernameInput is linked to Telegram, a code has been sent to @HexShardBot. Enter the code from Telegram and set a new password (at least 8 characters)."
                                },
                                fontSize = 13.sp,
                                color = HexTextSecondary
                            )
                            OutlinedTextField(
                                value = resetCodeInput,
                                onValueChange = {
                                    resetCodeInput = it.filter { ch -> ch.isLetterOrDigit() || ch == ' ' }.take(64).trim()
                                    resetError = null
                                },
                                label = { Text(if (isRussian) "Код из Telegram" else "Code from Telegram") },
                                placeholder = {
                                    Text(
                                        "a1b2c3…",
                                        color = HexTextTertiary,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Next
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors
                            )
                            OutlinedTextField(
                                value = resetNewPassword,
                                onValueChange = {
                                    resetNewPassword = it
                                    resetError = null
                                },
                                label = { Text(if (isRussian) "Новый пароль" else "New password") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = HexTextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                trailingIcon = {
                                    IconButton(onClick = { showResetPassword = !showResetPassword }) {
                                        Icon(
                                            imageVector = if (showResetPassword) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                            contentDescription = null,
                                            tint = HexTextSecondary
                                        )
                                    }
                                },
                                visualTransformation = if (showResetPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Next
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors
                            )
                            OutlinedTextField(
                                value = resetConfirmPassword,
                                onValueChange = {
                                    resetConfirmPassword = it
                                    resetError = null
                                },
                                label = { Text(strings.passwordConfirmLabel) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = HexTextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                visualTransformation = if (showResetPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { submitPasswordReset() }),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = textFieldColors
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = { requestResetCode() },
                                    enabled = !isResettingPassword
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = null,
                                        tint = HexShardTeal,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (isRussian) "Отправить код ещё раз" else "Send code again",
                                        fontSize = 12.sp,
                                        color = HexShardTeal
                                    )
                                }
                            }
                        }

                        else -> {
                            Text(
                                if (isRussian) {
                                    "Пароль изменён. Войдите с новым паролем."
                                } else {
                                    "Password changed. Sign in with your new password."
                                },
                                fontSize = 13.sp,
                                color = HexTextSecondary
                            )
                        }
                    }

                    resetError?.let { err ->
                        Text(text = err, color = HexDanger, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when (passwordResetStage) {
                            0 -> requestResetCode()
                            1 -> submitPasswordReset()
                            else -> {
                                showPasswordResetDialog = false
                                passwordResetStage = 0
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = HexShardTeal),
                    enabled = !isResettingPassword && when (passwordResetStage) {
                        0 -> resetUsernameInput.isNotBlank()
                        1 -> resetCodeInput.isNotBlank() && resetNewPassword.isNotBlank() && resetConfirmPassword.isNotBlank()
                        else -> true
                    }
                ) {
                    if (isResettingPassword) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Text(
                            when (passwordResetStage) {
                                0 -> if (isRussian) "Получить код" else "Send code"
                                1 -> if (isRussian) "Сменить пароль" else "Change password"
                                else -> if (isRussian) "К входу" else "Sign in"
                            },
                            color = Color.White
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (!isResettingPassword) {
                            showPasswordResetDialog = false
                            passwordResetStage = 0
                        }
                    },
                    enabled = !isResettingPassword
                ) {
                    Text(
                        if (passwordResetStage == 2) {
                            if (isRussian) "Закрыть" else "Close"
                        } else {
                            if (isRussian) "Отмена" else "Cancel"
                        },
                        color = HexTextSecondary
                    )
                }
            },
            containerColor = HexDarkSurfaceElevated
        )
    }
}
