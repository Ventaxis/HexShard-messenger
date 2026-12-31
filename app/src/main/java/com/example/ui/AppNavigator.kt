package com.example.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.theme.HexMotion

@Composable
fun AppNavigator(viewModel: ChatViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val initialDestination = remember {
        val uid = com.example.data.SecurePrefsManager.getUserId(context)
        val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
        val hasSession = uid.isNotBlank() && token.isNotBlank()
        if (hasSession) "chatList" else "auth"
    }

    val navController = rememberNavController()
    val authState by com.example.network.supabase.SessionManager.authState.collectAsState()

    LaunchedEffect(Unit) {
        val currentUid = com.example.data.SecurePrefsManager.getUserId(context)
        val currentToken = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
        if (currentUid.isNotBlank() && currentToken.isNotBlank()) {
            com.example.network.supabase.SessionManager.checkSession(context)
        }
    }

    LaunchedEffect(authState) {
        if (authState == com.example.network.supabase.AuthState.UNAUTHENTICATED) {
            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
            val uid = com.example.data.SecurePrefsManager.getUserId(context)
            if (token.isBlank() || uid.isBlank()) {
                val currentRoute = navController.currentBackStackEntry?.destination?.route
                if (currentRoute != null && currentRoute != "auth") {
                    navController.navigate("auth") {
                        popUpTo(0) { inclusive = true }
                    }
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = initialDestination,
        // Shared calm easing (HexMotion): enter decelerates from the edge, exit
        // fades and slides slightly further to give depth without overshoot.
        enterTransition = {
            slideInHorizontally(
                initialOffsetX = { it / 4 },
                animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing)
            ) + fadeIn(animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing))
        },
        exitTransition = {
            slideOutHorizontally(
                targetOffsetX = { -it / 8 },
                animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing)
            ) + fadeOut(animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing))
        },
        popEnterTransition = {
            slideInHorizontally(
                initialOffsetX = { -it / 8 },
                animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing)
            ) + fadeIn(animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing))
        },
        popExitTransition = {
            slideOutHorizontally(
                targetOffsetX = { it / 4 },
                animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing)
            ) + fadeOut(animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing))
        }
    ) {
        composable(
            "auth",
            enterTransition = { fadeIn(animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing)) },
            exitTransition = { fadeOut(animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing)) }
        ) {
            AuthScreen(
                onAuthComplete = {
                    viewModel.onAccountChanged()
                    navController.navigate("chatList") {
                        popUpTo("auth") { inclusive = true }
                    }
                }
            )
        }
        composable(
            "chatList",
            enterTransition = { slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(400)) + fadeIn(animationSpec = tween(400)) },
            exitTransition = { fadeOut(animationSpec = tween(300)) },
            popEnterTransition = { fadeIn(animationSpec = tween(300)) },
            popExitTransition = { slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(400)) + fadeOut(animationSpec = tween(400)) }
        ) {
            HexShardApp(
                viewModel = viewModel,
                onNavigateToSettings = {
                    navController.navigate("settings")
                }
            )
        }
        composable(
            "settings",
            enterTransition = {
                slideInHorizontally(
                    initialOffsetX = { it / 4 },
                    animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing)
                ) + fadeIn(animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing))
            },
            exitTransition = {
                slideOutHorizontally(
                    targetOffsetX = { -it / 8 },
                    animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing)
                ) + fadeOut(animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing))
            },
            popEnterTransition = {
                slideInHorizontally(
                    initialOffsetX = { -it / 8 },
                    animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing)
                ) + fadeIn(animationSpec = tween(HexMotion.ENTER_MS, easing = HexMotion.Easing))
            },
            popExitTransition = {
                slideOutHorizontally(
                    targetOffsetX = { it / 4 },
                    animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing)
                ) + fadeOut(animationSpec = tween(HexMotion.SCREEN_MS, easing = HexMotion.Easing))
            }
        ) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onNavigateToFaq = { navController.navigate("faq") },
                onNavigateToPrivacy = { navController.navigate("privacy") },
                onNavigateToTerms = { navController.navigate("terms") },
                onLogout = {
                    viewModel.logout(context) {
                        navController.navigate("auth") {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                },
                onDeleteAccount = {
                    viewModel.deleteAccount(
                        context = context,
                        onSuccess = {
                            navController.navigate("auth") {
                                popUpTo(0) { inclusive = true }
                            }
                        },
                        onError = { errMsg ->
                            android.widget.Toast.makeText(context, errMsg, android.widget.Toast.LENGTH_LONG).show()
                        }
                    )
                },
                onTriggerCatchUpSync = { viewModel.triggerCatchUpSync() },
                onCreateDirectConversation = { uid, title -> viewModel.createDirectConversation(uid, title) }
            )
        }
        composable(
            "faq",
            enterTransition = { slideInVertically(initialOffsetY = { it }, animationSpec = tween(400)) + fadeIn() },
            popExitTransition = { slideOutVertically(targetOffsetY = { it }, animationSpec = tween(400)) + fadeOut() }
        ) {
            FaqScreen(onBack = { navController.popBackStack() })
        }
        composable(
            "privacy",
            enterTransition = { slideInVertically(initialOffsetY = { it }, animationSpec = tween(400)) + fadeIn() },
            popExitTransition = { slideOutVertically(targetOffsetY = { it }, animationSpec = tween(400)) + fadeOut() }
        ) {
            PrivacyPolicyScreen(onBack = { navController.popBackStack() })
        }
        composable(
            "terms",
            enterTransition = { slideInVertically(initialOffsetY = { it }, animationSpec = tween(400)) + fadeIn() },
            popExitTransition = { slideOutVertically(targetOffsetY = { it }, animationSpec = tween(400)) + fadeOut() }
        ) {
            TermsOfServiceScreen(onBack = { navController.popBackStack() })
        }
    }
}

