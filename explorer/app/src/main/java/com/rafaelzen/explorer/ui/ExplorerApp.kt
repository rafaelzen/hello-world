package com.rafaelzen.explorer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.rafaelzen.explorer.R

@Composable
fun ExplorerApp() {
    var hasAccess by remember { mutableStateOf(Environment.isExternalStorageManager()) }

    // O usuário concede a permissão nas configurações do sistema; ao voltar, conferimos de novo.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasAccess = Environment.isExternalStorageManager()
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (hasAccess) AccessGranted() else PermissionRequest()
        }
    }
}

@Composable
private fun PermissionRequest() {
    val context = LocalContext.current
    Text(
        text = stringResource(R.string.permission_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = stringResource(R.string.permission_body),
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
    Button(onClick = { openAllFilesAccessSettings(context) }) {
        Text(stringResource(R.string.permission_button))
    }
}

/** Provisório: confirma que a leitura funciona. A etapa 2 troca isto pela navegação por pastas. */
@Composable
private fun AccessGranted() {
    val root = remember { Environment.getExternalStorageDirectory() }
    val count = remember { root.list()?.size }
    Text(
        text = stringResource(R.string.granted_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(stringResource(R.string.granted_root, root.absolutePath))
    Text(
        if (count != null) stringResource(R.string.granted_count, count)
        else stringResource(R.string.granted_unreadable)
    )
}

private fun openAllFilesAccessSettings(context: Context) {
    val appScreen = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.fromParts("package", context.packageName, null),
    )
    try {
        context.startActivity(appScreen)
    } catch (e: ActivityNotFoundException) {
        // Alguns aparelhos não têm a tela por app; a lista geral sempre existe.
        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}
