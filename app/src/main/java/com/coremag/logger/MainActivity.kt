package com.coremag.logger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.coremag.logger.ui.*

sealed interface Screen {
    data object Home : Screen
    data object Setup : Screen
    data object Live : Screen
    data object About : Screen
    data object Calibration : Screen
    data object Paywall : Screen
    data class Detail(val id: String) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CoreMagTheme { AppRoot() } }
    }
}

@Composable
fun AppRoot(vm: LoggerViewModel = viewModel()) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val lang = vm.lang
    val access by vm.billing.access.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.billing.connect() }
    CompositionLocalProvider(
        LocalLang provides lang,
        LocalLayoutDirection provides if (lang.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        BackHandler(enabled = screen != Screen.Home && !vm.recording) {
            if (screen == Screen.Live) vm.discard()
            screen = if (screen == Screen.Live) Screen.Setup else Screen.Home
        }
        AnimatedContent(targetState = screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "nav") { s ->
            when (s) {
                Screen.Home -> HomeScreen(
                    vm,
                    onNew = { if (access.allowed) { vm.clearDraft(); screen = Screen.Setup } else screen = Screen.Paywall },
                    onPaywall = { screen = Screen.Paywall },
                    onOpen = { screen = Screen.Detail(it) },
                    onAbout = { screen = Screen.About },
                    onCalibration = { screen = Screen.Calibration }
                )
                Screen.Setup -> SetupScreen(vm, onBack = { screen = Screen.Home }, onStart = { vm.prepare(it); screen = Screen.Live })
                Screen.Live -> LiveScreen(
                    vm,
                    onBack = { vm.discard(); screen = Screen.Setup },
                    onFinished = { id -> screen = if (id != null) Screen.Detail(id) else Screen.Home }
                )
                Screen.About -> AboutScreen(vm, onBack = { screen = Screen.Home })
                Screen.Paywall -> PaywallScreen(vm, onBack = { screen = Screen.Home })
                Screen.Calibration -> CalibrationScreen(vm, onBack = { screen = Screen.Home })
                is Screen.Detail -> DetailScreen(vm, s.id, onBack = { screen = Screen.Home }, onPaywall = { screen = Screen.Paywall })
            }
        }
    }
}
