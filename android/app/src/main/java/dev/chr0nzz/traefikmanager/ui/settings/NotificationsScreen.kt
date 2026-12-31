package dev.chr0nzz.traefikmanager.ui.settings

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.chr0nzz.traefikmanager.data.model.PushFailure
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chr0nzz.traefikmanager.ui.components.LoadingState
import dev.chr0nzz.traefikmanager.ui.components.RowSwitch
import dev.chr0nzz.traefikmanager.ui.components.SectionLabel
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Switch
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chr0nzz.traefikmanager.data.model.ChannelKinds
import dev.chr0nzz.traefikmanager.data.model.NotificationChannel
import dev.chr0nzz.traefikmanager.data.model.missingFields
import dev.chr0nzz.traefikmanager.data.model.summary
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import dev.chr0nzz.traefikmanager.push.PushNotifier
import dev.chr0nzz.traefikmanager.ui.components.CardDivider
import dev.chr0nzz.traefikmanager.ui.components.EmptyState
import dev.chr0nzz.traefikmanager.ui.components.TmCard
import dev.chr0nzz.traefikmanager.ui.components.switchRow
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import androidx.compose.ui.res.stringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.ui.components.TopBarTitle
import dev.chr0nzz.traefikmanager.ui.components.asString
import dev.chr0nzz.traefikmanager.ui.components.distinctItems
import androidx.compose.ui.platform.LocalResources

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NotificationsScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NotificationsViewModel = hiltViewModel(),
    channelsViewModel: ChannelsViewModel = hiltViewModel(),
    pushViewModel: PushViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val channels by channelsViewModel.state.collectAsStateWithLifecycle()
    val push by pushViewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) pushViewModel.enable() else pushViewModel.onPermissionDenied() }
    val palette = LocalTmPalette.current
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    var typeMenuOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.resolve(resources))
        viewModel.consumeMessage()
    }

    LaunchedEffect(channels.message) {
        val message = channels.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.resolve(resources))
        channelsViewModel.consumeMessage()
    }

    channels.editing?.let { draft ->
        ChannelEditorSheet(
            draft = draft,
            saving = channels.saving,
            test = channels.test,
            error = channels.editError?.asString(),
            onChange = channelsViewModel::onDraftChange,
            onSave = channelsViewModel::save,
            onTest = channelsViewModel::test,
            onDismiss = channelsViewModel::closeEditor,
        )
    }

    if (push.picking) {
        AlertDialog(
            onDismissRequest = pushViewModel::cancelPicking,
            title = { Text(stringResource(R.string.push_pick_title)) },
            text = {
                Column {
                    push.distributors.forEach { distributor ->
                        Text(
                            text = distributor.label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { pushViewModel.choose(distributor.packageName) }
                                .padding(vertical = TmSpacing.sm),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = pushViewModel::cancelPicking) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    channels.pendingDelete?.let { channel ->
        AlertDialog(
            onDismissRequest = { channelsViewModel.askDelete(null) },
            title = { Text(stringResource(R.string.channels_remove_title)) },
            text = {
                Text(
                    if (channel.kind == "unifiedpush") {
                        stringResource(R.string.channels_remove_body_push, channel.name)
                    } else {
                        stringResource(R.string.channels_remove_body, channel.name)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { channelsViewModel.delete(channel) }) { Text(stringResource(R.string.common_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { channelsViewModel.askDelete(null) }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (channels.supported == true) {
                FloatingActionButton(onClick = channelsViewModel::add) {
                    Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.channels_add))
                }
            }
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
                title = { TopBarTitle(stringResource(R.string.settings_notifications_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                    }
                },
                actions = {
                    if (channels.supported == false) {
                        TextButton(onClick = viewModel::save, enabled = !state.saving) { Text(stringResource(R.string.common_save)) }
                    }
                },
            )
        },
    ) { insets ->
        if (state.loading) {
            LoadingState(modifier = Modifier.padding(insets))
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets),
            contentPadding = PaddingValues(
                start = TmSpacing.lg,
                end = TmSpacing.lg,
                top = TmSpacing.xs,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(TmSpacing.sm),
        ) {
            if (channels.supported == true) {
                item { SectionLabel(stringResource(R.string.push_section)) }
                item {
                    TmCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .switchRow(push.enabled, enabled = !push.noDistributor) { on ->
                                    if (!on) {
                                        pushViewModel.disable()
                                    } else if (PushNotifier.allowed(context)) {
                                        pushViewModel.enable()
                                    } else {
                                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.push_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = when {
                                        push.noDistributor ->
                                            stringResource(R.string.push_no_distributor)
                                        push.registered ->
                                            push.currentLabel
                                                ?.let { stringResource(R.string.push_registered_named, it) }
                                                ?: stringResource(R.string.push_registered)
                                        push.enabled -> stringResource(R.string.push_waiting)
                                        else -> stringResource(R.string.push_off)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted,
                                )
                            }
                            RowSwitch(push.enabled, enabled = !push.noDistributor)
                        }
                        if (push.error.isNotBlank()) {
                            Text(
                                text = PushFailure.text(push.error).asString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.yellow,
                                modifier = Modifier.padding(top = TmSpacing.xs),
                            )
                        }
                    }
                }
            }

            if (state.routeCheckSupported == true) {
                item { SectionLabel(stringResource(R.string.route_checks_section)) }
                item {
                    TmCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .switchRow(state.routeCheckEnabled, enabled = !state.savingRouteCheck) { viewModel.setRouteChecks(enabled = it) },
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.route_checks_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.route_checks_body),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted,
                                )
                            }
                            RowSwitch(state.routeCheckEnabled, enabled = !state.savingRouteCheck)
                        }
                        if (state.routeCheckEnabled) {
                            CardDivider(modifier = Modifier.padding(vertical = TmSpacing.xs))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.route_checks_every),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                RouteCheckIntervalPicker(
                                    value = state.routeCheckInterval,
                                    enabled = !state.savingRouteCheck,
                                    onSelect = { viewModel.setRouteChecks(interval = it) },
                                )
                            }
                        }
                    }
                }
            }

            if (channels.supported != false) {
                item { SectionLabel(stringResource(R.string.channels_title, channels.channels.size), modifier = Modifier.padding(top = TmSpacing.sm)) }
                item {
                    Text(
                        text = stringResource(R.string.channels_help),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }
                if (channels.channels.isEmpty() && !channels.loading) {
                    item {
                        EmptyState(
                            headline = stringResource(R.string.channels_empty),
                            body = stringResource(R.string.channels_empty_body),
                        )
                    }
                }
                distinctItems(channels.channels, key = { it.id }) { channel ->
                    ChannelRow(
                        channel = channel,
                        thisDevice = channel.id == channels.pushChannelId,
                        onToggle = { channelsViewModel.toggleEnabled(channel) },
                        onTest = { channelsViewModel.testRow(channel) },
                        onEdit = { channelsViewModel.edit(channel) },
                        onDelete = { channelsViewModel.askDelete(channel) },
                    )
                }
                channels.error?.let { message ->
                    item {
                        Text(
                            text = message.asString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.red,
                        )
                    }
                }
            } else {
            item { SectionLabel(stringResource(R.string.webhook_section)) }
            item {
                Text(
                    text = stringResource(R.string.webhook_legacy_help),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                )
            }
            item {
                TmCard {
                    OutlinedTextField(
                        value = state.webhookUrl,
                        onValueChange = viewModel::onUrlChange,
                        label = { Text(stringResource(R.string.webhook_url)) },
                        placeholder = { Text("https://discord.com/api/webhooks/…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ExposedDropdownMenuBox(
                        expanded = typeMenuOpen,
                        onExpandedChange = { typeMenuOpen = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = TmSpacing.sm),
                    ) {
                        OutlinedTextField(
                            value = state.webhookType,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.webhook_provider)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = typeMenuOpen) },
                            modifier = Modifier
                                .menuAnchor(androidx.compose.material3.MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth(),
                        )
                        ExposedDropdownMenu(expanded = typeMenuOpen, onDismissRequest = { typeMenuOpen = false }) {
                            WEBHOOK_TYPES.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text(type) },
                                    onClick = {
                                        viewModel.onTypeChange(type)
                                        typeMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = state.webhookUsername,
                        onValueChange = viewModel::onUsernameChange,
                        label = { Text(stringResource(R.string.connection_user)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = TmSpacing.sm),
                    )
                    OutlinedTextField(
                        value = state.webhookPassword,
                        onValueChange = viewModel::onPasswordChange,
                        label = { Text(stringResource(R.string.webhook_password)) },
                        supportingText = { Text(stringResource(R.string.webhook_password_help)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = TmSpacing.sm),
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TmSpacing.sm),
                        modifier = Modifier.padding(top = TmSpacing.sm),
                    ) {
                        OutlinedButton(
                            onClick = viewModel::test,
                            enabled = state.test != TestState.Running && state.webhookUrl.isNotBlank(),
                        ) {
                            Text(stringResource(R.string.webhook_test))
                        }
                        when (val test = state.test) {
                            TestState.Idle -> Unit
                            TestState.Running -> LoadingIndicator(modifier = Modifier.size(24.dp))
                            is TestState.Ok -> Text(
                                text = stringResource(R.string.webhook_test_ok),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.green,
                            )
                            is TestState.Failed -> Text(
                                text = test.message.asString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.red,
                            )
                        }
                    }
                    if (state.test is TestState.Ok) {
                        Text(
                            text = stringResource(R.string.webhook_test_ok_body),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                            modifier = Modifier.padding(top = TmSpacing.xs),
                        )
                    }
                }
            }

            }

            item {
                Text(
                    text = stringResource(R.string.notifications_bell_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                    modifier = Modifier.padding(top = TmSpacing.sm),
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(
    channel: NotificationChannel,
    thisDevice: Boolean,
    onToggle: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalTmPalette.current
    val missing = channel.missingFields()
    TmCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TmSpacing.xs),
                ) {
                    Text(
                        text = channel.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = ChannelKinds.label(channel.kind).asString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (thisDevice) {
                        Text(
                            text = stringResource(R.string.channels_this_device),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Text(
                    text = if (missing.isEmpty()) {
                        channel.summary().asString()
                    } else {
                        stringResource(R.string.channels_needs, missing.map { it.asString() }.joinToString(", "))
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (missing.isEmpty()) palette.muted else palette.yellow,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = channel.enabled,
                onCheckedChange = { onToggle() },
                modifier = Modifier.semantics { contentDescription = channel.name },
            )
        }
        CardDivider(modifier = Modifier.padding(vertical = TmSpacing.xs))
        Row(horizontalArrangement = Arrangement.spacedBy(TmSpacing.xs)) {
            IconButton(onClick = onTest) {
                Icon(
                    Icons.AutoMirrored.Outlined.Send,
                    contentDescription = stringResource(R.string.channels_test_named, channel.name),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.common_edit_named, channel.name), modifier = Modifier.size(18.dp))
            }
            Box(modifier = Modifier.weight(1f))
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.common_remove_named, channel.name),
                    tint = palette.red,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteCheckIntervalPicker(value: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled) {
            Text(RouteCheckIntervals.label(value).asString())
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            RouteCheckIntervals.options.forEach { (seconds, label) ->
                DropdownMenuItem(
                    text = { Text(label.asString()) },
                    onClick = {
                        open = false
                        onSelect(seconds)
                    },
                )
            }
        }
    }
}
