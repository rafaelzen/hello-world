package com.rafaelzen.explorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import android.text.format.Formatter
import com.rafaelzen.explorer.R
import com.rafaelzen.explorer.data.ConflictChoice
import com.rafaelzen.explorer.data.FileEntry
import com.rafaelzen.explorer.ops.OperationRunner

/** Pede um nome (nova pasta ou renomear). [validate] devolve o id da mensagem de erro, ou null. */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    validate: (String) -> Int?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Ao renomear, seleciona só o nome, sem a extensão.
    var value by remember {
        val dot = initial.lastIndexOf('.')
        mutableStateOf(TextFieldValue(initial, TextRange(0, if (dot > 0) dot else initial.length)))
    }
    var edited by remember { mutableStateOf(false) }
    val name = value.text.trim()
    val error = validate(name)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun submit() {
        if (error == null) onConfirm(name) else edited = true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it; edited = true },
                singleLine = true,
                isError = edited && error != null,
                supportingText = { if (edited && error != null) Text(stringResource(error)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = error == null) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun DeleteDialog(entries: List<FileEntry>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val single = entries.singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (single != null) stringResource(R.string.delete_title_one, single.name)
                else pluralStringResource(R.plurals.delete_title_many, entries.size, entries.size)
            )
        },
        text = {
            Text(
                stringResource(
                    if (entries.any { it.isDirectory }) R.string.delete_body_folder
                    else R.string.delete_body
                )
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Já existem [count] itens com o mesmo nome no destino: a escolha vale para todos. */
@Composable
fun ConflictDialog(count: Int, onChoice: (ConflictChoice) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.conflict_title, count, count)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.conflict_body))
                FilledTonalButton(
                    onClick = { onChoice(ConflictChoice.KEEP_BOTH) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.conflict_keep_both)) }
                OutlinedButton(
                    onClick = { onChoice(ConflictChoice.REPLACE) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.conflict_replace)) }
                OutlinedButton(
                    onClick = { onChoice(ConflictChoice.SKIP) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.conflict_skip)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Fica na tela enquanto houver operação; não fecha ao tocar fora. */
@Composable
fun ProgressDialog(progress: OperationRunner.Progress, onCancel: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = {},
        title = {
            Text(
                stringResource(
                    when (progress.kind) {
                        OperationRunner.Kind.COPY -> R.string.op_copying
                        OperationRunner.Kind.MOVE -> R.string.op_moving
                        OperationRunner.Kind.DELETE -> R.string.op_deleting
                    }
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (progress.total > 0) {
                    LinearProgressIndicator(
                        progress = { progress.done.toFloat() / progress.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(
                            R.string.op_progress,
                            Formatter.formatShortFileSize(context, progress.done),
                            Formatter.formatShortFileSize(context, progress.total),
                        )
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    stringResource(R.string.op_background_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}
