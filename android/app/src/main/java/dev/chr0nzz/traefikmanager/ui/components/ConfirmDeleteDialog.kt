package dev.chr0nzz.traefikmanager.ui.components

import dev.chr0nzz.traefikmanager.ui.theme.MonoFamily
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import androidx.compose.ui.res.stringResource
import dev.chr0nzz.traefikmanager.R

@Composable
fun TypedConfirmDialog(
    item: Any,
    title: String,
    consequence: String,
    actionLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    word: String = actionLabel.uppercase(),
    place: String = "",
) {
    var typed by remember(item) { mutableStateOf("") }
    val palette = LocalTmPalette.current
    val armed = typed.trim() == word

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (place.isNotEmpty()) {
                    Text(
                        text = place,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFamily),
                        modifier = Modifier.padding(bottom = TmSpacing.sm),
                    )
                }
                Text(
                    text = stringResource(R.string.common_confirm_type, consequence, word),
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    singleLine = true,
                    placeholder = { Text(word) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = TmSpacing.md),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = armed) {
                Text(actionLabel, color = if (armed) palette.red else palette.muted)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
fun ConfirmDeleteDialog(
    item: Any,
    routeName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    consequence: String = stringResource(R.string.routes_delete_consequence),
    place: String = "",
) {
    TypedConfirmDialog(
        item = item,
        title = stringResource(R.string.common_delete_named_question, routeName),
        consequence = consequence,
        actionLabel = stringResource(R.string.common_delete),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        place = place,
    )
}
