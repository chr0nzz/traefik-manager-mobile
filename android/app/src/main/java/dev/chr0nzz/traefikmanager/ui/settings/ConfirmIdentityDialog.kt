package dev.chr0nzz.traefikmanager.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing

@Composable
fun ConfirmIdentityDialog(
    prompt: ConfirmPrompt,
    onConfirm: (password: String, code: String) -> Unit,
    onDismiss: () -> Unit,
) {
    key(prompt) {
        var password by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        var showPassword by remember { mutableStateOf(false) }
        val palette = LocalTmPalette.current
        val resources = LocalResources.current
        val ready = password.isNotEmpty() && (!prompt.otp || code.isNotBlank())

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.confirm_title)) },
            text = {
                Column {
                    Text(
                        text = stringResource(if (prompt.otp) R.string.confirm_body_otp else R.string.confirm_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.confirm_password)) },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = stringResource(
                                        if (showPassword) R.string.common_hide_password else R.string.common_show_password,
                                    ),
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = TmSpacing.md),
                    )
                    if (prompt.otp) {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { value -> code = value.filter { it.isDigit() }.take(10) },
                            label = { Text(stringResource(R.string.confirm_otp)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = TmSpacing.sm),
                        )
                    }
                    prompt.error?.let { error ->
                        Text(
                            text = error.resolve(resources),
                            color = palette.red,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = TmSpacing.sm),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onConfirm(password, code) }, enabled = ready) {
                    Text(stringResource(R.string.confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}
