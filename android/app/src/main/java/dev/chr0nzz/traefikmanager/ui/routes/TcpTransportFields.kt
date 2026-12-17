package dev.chr0nzz.traefikmanager.ui.routes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.RouteForm
import dev.chr0nzz.traefikmanager.data.model.TcpTlsMode
import dev.chr0nzz.traefikmanager.data.model.TcpTransportForm
import dev.chr0nzz.traefikmanager.ui.components.SectionLabel
import dev.chr0nzz.traefikmanager.ui.components.TransportTlsEditor
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TcpTransportFields(form: RouteForm, viewModel: RouteFormViewModel) {
    val tp = form.tcpTransport
    val gate = form.transportTlsGate
    val edit: ((TcpTransportForm) -> TcpTransportForm) -> Unit = { change ->
        viewModel.update { it.copy(tcpTransport = change(it.tcpTransport)) }
    }
    val help: @Composable (Int) -> Unit = { id ->
        Text(
            text = stringResource(id),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Column(modifier = Modifier.padding(top = TmSpacing.md), verticalArrangement = Arrangement.spacedBy(TmSpacing.xs)) {
        if (form.tcpTlsMode != TcpTlsMode.Passthrough) {
            SectionLabel(stringResource(R.string.tcp_transport_tab_tls))
            CheckboxRow(
                label = stringResource(R.string.tcp_transport_tls_on),
                checked = tp.tls,
                onCheckedChange = { checked -> edit { it.copy(tls = checked) } },
            )
            help(R.string.tcp_transport_tls_hint)
            if (tp.tls) {
                OutlinedTextField(
                    value = tp.serverName,
                    onValueChange = { value -> edit { it.copy(serverName = value) } },
                    label = { Text(stringResource(R.string.tcp_transport_sni)) },
                    placeholder = { Text("backend.example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                CheckboxRow(
                    label = stringResource(R.string.tcp_transport_skip_verify),
                    checked = tp.insecureSkipVerify,
                    onCheckedChange = { checked -> edit { it.copy(insecureSkipVerify = checked) } },
                )
                if (gate.sans || tp.certNames.isNotBlank()) {
                    OutlinedTextField(
                        value = tp.certNames,
                        onValueChange = { value -> edit { it.copy(certNames = value) } },
                        label = { Text(stringResource(R.string.tcp_transport_cert_names)) },
                        placeholder = { Text("backend.example.com") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (gate.versions) {
                    TransportTlsEditor(
                        value = tp.tlsFields,
                        withCurves = gate.curves,
                        onChange = { next -> edit { it.copy(tlsFields = next) } },
                    )
                }
                if (tp.hasFiles) help(R.string.tcp_transport_files)
            }
        }

        SectionLabel(stringResource(R.string.tcp_transport_tab_timeouts))
        Row(horizontalArrangement = Arrangement.spacedBy(TmSpacing.sm), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = tp.dialTimeout,
                onValueChange = { value -> edit { it.copy(dialTimeout = value) } },
                label = { Text(stringResource(R.string.tcp_transport_dial)) },
                placeholder = { Text("30s") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = tp.dialKeepAlive,
                onValueChange = { value -> edit { it.copy(dialKeepAlive = value) } },
                label = { Text(stringResource(R.string.tcp_transport_keep_alive)) },
                placeholder = { Text("15s") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = tp.terminationDelay,
            onValueChange = { value -> edit { it.copy(terminationDelay = value) } },
            label = { Text(stringResource(R.string.tcp_transport_termination)) },
            placeholder = { Text("100ms") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        help(R.string.tcp_transport_timeouts_hint)

        SectionLabel(stringResource(R.string.tcp_transport_tab_proxy))
        val choices = listOf(
            "" to R.string.tcp_transport_proxy_off,
            "1" to R.string.tcp_transport_proxy_v1,
            "2" to R.string.tcp_transport_proxy_v2,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            choices.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = tp.proxyProtocol == value,
                    onClick = { edit { it.copy(proxyProtocol = value) } },
                    shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                ) { Text(stringResource(label)) }
            }
        }
        help(R.string.tcp_transport_proxy_hint)
    }
}
