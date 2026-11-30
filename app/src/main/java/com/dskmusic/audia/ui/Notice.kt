package com.dskmusic.audia.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Aviso: tarjeta centrada con icono que se desvanece sola a los ~2,4 s y no intercepta toques.
 * Se dibuja a nivel de pantalla (en la raíz), nunca dentro de un bloque condicional de una pantalla concreta.
 */
@Composable
fun NoticeHost(vm: ToolsViewModel) {
    val ctx = LocalContext.current
    val current = vm.notice
    var shown by remember { mutableStateOf<Notice?>(null) }
    var lastShown by remember { mutableStateOf<Notice?>(null) }   // se conserva mientras se desvanece
    LaunchedEffect(current?.id) {
        val n = current ?: return@LaunchedEffect
        shown = n; lastShown = n
        if (n.toast) Toast.makeText(ctx, ctx.getString(n.res, *n.args.toTypedArray()), Toast.LENGTH_LONG).show()
        delay(2400)
        if (shown?.id == n.id) shown = null
    }
    val s = shown
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(visible = s != null, enter = fadeIn(), exit = fadeOut()) {
            val last = lastShown
            if (last != null) {
                Surface(
                    shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (last.ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline, null,
                            tint = if (last.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                        Text(stringResource(last.res, *last.args.toTypedArray()), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
