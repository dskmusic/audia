package com.dskmusic.audia

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dskmusic.audia.audio.Saver
import com.dskmusic.audia.ui.AudiaTheme
import com.dskmusic.audia.ui.HelpScreen
import com.dskmusic.audia.ui.HomeScreen
import com.dskmusic.audia.ui.ModelsScreen
import com.dskmusic.audia.ui.NoticeHost
import com.dskmusic.audia.ui.SettingsScreen
import com.dskmusic.audia.ui.ToolKind
import com.dskmusic.audia.ui.ToolScreen
import com.dskmusic.audia.ui.ToolsViewModel
import com.dskmusic.audia.ui.TutorialScreen

sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data object Tutorial : Screen
    data object Help : Screen
    data object Models : Screen
    data class Tool(val kind: ToolKind) : Screen
}

class Nav(initial: Screen) {
    val stack = mutableStateListOf(initial)
    val current get() = stack.last()
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
}

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<Uri?>(null)

    /** Aplica el idioma elegido en Ajustes (automático = el del sistema). */
    override fun attachBaseContext(base: android.content.Context) {
        val lang = base.getSharedPreferences("audia", MODE_PRIVATE).getInt("lang", 0)
        if (lang == 0) {
            java.util.Locale.setDefault(android.content.res.Resources.getSystem().configuration.locales[0])
            super.attachBaseContext(base)
            return
        }
        val loc = java.util.Locale(if (lang == 1) "es" else "en")
        java.util.Locale.setDefault(loc)
        val cfg = android.content.res.Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming.value = audioFrom(intent)
        setContent { AudiaTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(incoming) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        audioFrom(intent)?.let { incoming.value = it }
    }

    /** Audio recibido por "Compartir → Audia" (SEND) o "Abrir con" (VIEW). */
    @Suppress("DEPRECATION")
    private fun audioFrom(intent: Intent?): Uri? {
        val i = intent ?: return null
        return when (i.action) {
            Intent.ACTION_SEND ->
                if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> i.data
            else -> null
        }
    }
}

@Composable
private fun Root(incoming: MutableState<Uri?>) {
    val vm: ToolsViewModel = viewModel()
    val nav = remember { Nav(if (AudiaApp.prefs.tutorialDone) Screen.Home else Screen.Tutorial) }
    var leaveDlg by remember { mutableStateOf(false) }
    var exitDlg by remember { mutableStateOf(false) }
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity

    // Audio que llega de otra app: se carga y se abre en "Mi audio".
    val uri = incoming.value
    if (uri != null) {
        LaunchedEffect(uri) {
            incoming.value = null
            vm.load(uri)
            nav.home()
            nav.push(Screen.Tool(ToolKind.PLAYER))
        }
    }

    val leaveTool: () -> Unit = { vm.stopAllPlayback(); nav.pop() }
    val requestLeaveTool: () -> Unit = { if (vm.midiDirty) { leaveDlg = true } else { leaveTool() } }

    if (leaveDlg) {
        AlertDialog(
            onDismissRequest = { leaveDlg = false },
            title = { Text(stringResource(R.string.leave_title)) },
            text = { Text(stringResource(R.string.leave_body)) },
            confirmButton = { Button({ leaveDlg = false; vm.saveMidi(Saver.defaultName("Audia")); leaveTool() }) { Text(stringResource(R.string.save), maxLines = 1) } },
            dismissButton = {
                Row {
                    TextButton({ leaveDlg = false; vm.markMidiClean(); leaveTool() }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text(stringResource(R.string.dont_save), maxLines = 1) }
                    TextButton({ leaveDlg = false }) { Text(stringResource(R.string.cancel), maxLines = 1) }
                }
            },
        )
    }
    if (exitDlg) {
        AlertDialog(
            onDismissRequest = { exitDlg = false },
            title = { Text(stringResource(R.string.exit_title)) },
            text = { Text(stringResource(R.string.exit_body)) },
            confirmButton = { Button({ exitDlg = false; activity?.finish() }) { Text(stringResource(R.string.exit_btn), maxLines = 1) } },
            dismissButton = { TextButton({ exitDlg = false }) { Text(stringResource(R.string.cancel), maxLines = 1) } },
        )
    }
    // Atrás deshace la navegación paso a paso; en inicio pide confirmación; con notas sin guardar pregunta.
    BackHandler(true) {
        when {
            nav.current is Screen.Tool -> requestLeaveTool()
            nav.current == Screen.Tutorial -> { AudiaApp.prefs.tutorialDone = true; if (nav.stack.size > 1) nav.pop() else nav.replace(Screen.Home) }
            nav.stack.size > 1 -> nav.pop()
            else -> exitDlg = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        when (val s = nav.current) {
            Screen.Home -> HomeScreen(vm, nav)
            Screen.Settings -> SettingsScreen(nav)
            Screen.Help -> HelpScreen(nav)
            Screen.Models -> ModelsScreen(nav)
            Screen.Tutorial -> TutorialScreen(onDone = {
                AudiaApp.prefs.tutorialDone = true
                if (nav.stack.size > 1) nav.pop() else nav.replace(Screen.Home)
            })
            is Screen.Tool -> ToolScreen(s.kind, vm, nav, onBack = requestLeaveTool)
        }
        // Avisos a nivel de pantalla, encima de todo y sin interceptar toques.
        NoticeHost(vm)
    }
}
