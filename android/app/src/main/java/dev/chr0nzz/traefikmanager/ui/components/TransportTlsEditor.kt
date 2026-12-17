package dev.chr0nzz.traefikmanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.PqClass
import dev.chr0nzz.traefikmanager.data.model.TransportTls
import dev.chr0nzz.traefikmanager.data.model.TransportTlsForm
import dev.chr0nzz.traefikmanager.ui.theme.CodeFamily
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing

@Composable
fun TransportTlsEditor(
    value: TransportTlsForm,
    withCurves: Boolean,
    onChange: (TransportTlsForm) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTmPalette.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(TmSpacing.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(TmSpacing.sm)) {
            TlsVersionPicker(
                label = stringResource(R.string.tls_min_version),
                value = value.minVersion,
                onSelect = { picked -> onChange(value.copy(minVersion = picked)) },
                modifier = Modifier.weight(1f),
            )
            TlsVersionPicker(
                label = stringResource(R.string.tls_max_version),
                value = value.maxVersion,
                onSelect = { picked -> onChange(value.copy(maxVersion = picked)) },
                modifier = Modifier.weight(1f),
            )
        }
        TlsLinesField(
            label = stringResource(R.string.tls_cipher_suites),
            help = stringResource(R.string.tls_cipher_suites_help),
            text = value.cipherSuites,
            choices = TransportTls.CIPHER_SUITES,
            placeholder = "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
            onText = { text -> onChange(value.copy(cipherSuites = text)) },
        )
        if (withCurves) {
            TlsLinesField(
                label = stringResource(R.string.tls_curves),
                help = stringResource(R.string.tls_curves_help),
                text = value.curves,
                choices = TransportTls.CURVE_CHOICES,
                placeholder = "X25519MLKEM768",
                onText = { text -> onChange(value.copy(curves = text)) },
            )
            PqPresets(value = value, onChange = onChange)
        }
        if (value.strict(withCurves)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TmSpacing.xs),
            ) {
                Icon(Icons.Outlined.Warning, contentDescription = null, tint = palette.yellow)
                Text(
                    text = stringResource(R.string.tls_strict_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.yellow,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PqPresets(value: TransportTlsForm, onChange: (TransportTlsForm) -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(TmSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(TmSpacing.xs),
        modifier = Modifier.fillMaxWidth(),
    ) {
        PqBadge(value.pqClass)
        OutlinedButton(onClick = { onChange(value.pqCompatible()) }) {
            Text(stringResource(R.string.pq_preset_compatible))
        }
        OutlinedButton(onClick = { confirm = true }) {
            Text(stringResource(R.string.pq_class_strict))
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.pq_class_strict)) },
            text = { Text(stringResource(R.string.pq_strict_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    onChange(value.pqStrict())
                }) { Text(stringResource(R.string.pq_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@Composable
fun PqBadge(pqClass: PqClass, modifier: Modifier = Modifier) {
    val palette = LocalTmPalette.current
    val (label, color) = when (pqClass) {
        PqClass.Strict -> R.string.pq_class_strict to palette.green
        PqClass.Preferred -> R.string.pq_class_preferred to palette.blue
        PqClass.Classic -> R.string.pq_class_classic to palette.yellow
        PqClass.Default -> R.string.pq_class_default to palette.muted
    }
    Surface(
        shape = ButtonDefaults.outlinedShape,
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.30f)),
        modifier = modifier,
    ) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelLarge,
            color = color,
            modifier = Modifier.padding(ButtonDefaults.ContentPadding),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TlsVersionPicker(
    label: String,
    value: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val fallback = stringResource(R.string.tls_version_default)
    ExposedDropdownMenuBox(
        expanded = open,
        onExpandedChange = { open = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = if (value.isEmpty()) fallback else TransportTls.label(value),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(fallback) },
                onClick = {
                    onSelect("")
                    open = false
                },
            )
            TransportTls.VERSIONS.forEach { version ->
                DropdownMenuItem(
                    text = { Text(TransportTls.label(version)) },
                    onClick = {
                        onSelect(version)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
private fun TlsLinesField(
    label: String,
    help: String,
    text: String,
    choices: List<String>,
    placeholder: String,
    onText: (String) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val present = TransportTls.lines(text)
    val remaining = choices.filter { it !in present }
    OutlinedTextField(
        value = text,
        onValueChange = onText,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        supportingText = { Text(help) },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFamily),
        minLines = 2,
        maxLines = 6,
        trailingIcon = {
            Box {
                IconButton(onClick = { open = true }, enabled = remaining.isNotEmpty()) {
                    Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.tls_add_value))
                }
                DropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    modifier = Modifier.heightIn(max = 320.dp),
                ) {
                    remaining.forEach { choice ->
                        DropdownMenuItem(
                            text = {
                                Text(choice, style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFamily))
                            },
                            onClick = {
                                onText((present + choice).joinToString("\n"))
                                open = false
                            },
                        )
                    }
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
