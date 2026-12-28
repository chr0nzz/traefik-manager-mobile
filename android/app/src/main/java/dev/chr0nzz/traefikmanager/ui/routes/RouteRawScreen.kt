package dev.chr0nzz.traefikmanager.ui.routes

import dev.chr0nzz.traefikmanager.data.model.RouteKey
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chr0nzz.traefikmanager.data.model.RawSaveQuestion
import dev.chr0nzz.traefikmanager.ui.components.ErrorState
import dev.chr0nzz.traefikmanager.ui.components.LoadingState
import dev.chr0nzz.traefikmanager.ui.components.TopBarTitle
import dev.chr0nzz.traefikmanager.ui.components.YamlEditor
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.MonoFamily
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import androidx.compose.ui.res.stringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.ui.components.asString

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteRawScreen(
    route: RouteKey,
    onClose: () -> Unit,
    onSaved: () -> Unit,
    viewModel: RouteRawViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val palette = LocalTmPalette.current

    LaunchedEffect(route) { viewModel.load(route) }
    LaunchedEffect(state.saved, state.closed) {
        if (state.saved) onSaved() else if (state.closed) onClose()
    }

    state.question?.let { question ->
        RawSaveQuestionDialog(
            question = question,
            onConfirm = viewModel::confirm,
            onCancel = viewModel::cancelQuestion,
        )
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
                title = { TopBarTitle(stringResource(R.string.routes_raw_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_close))
                    }
                },
                actions = {
                    TextButton(
                        onClick = viewModel::save,
                        enabled = !state.saving && !state.loading,
                    ) {
                        Text(stringResource(R.string.common_save))
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets),
        ) {
            when {
                state.loading -> LoadingState()
                state.loadError != null -> ErrorState(
                    headline = stringResource(R.string.routes_raw_error_load),
                    body = state.loadError?.asString(),
                    onRetry = { viewModel.load(route) },
                )
                else -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TmSpacing.lg, vertical = TmSpacing.xs),
                    ) {
                        Text(
                            text = state.configFile,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
                            color = palette.muted,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = state.proto.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
                            color = palette.muted,
                        )
                    }
                    if (state.error != null) {
                        Text(
                            text = state.error?.asString().orEmpty(),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily),
                            color = palette.red,
                            modifier = Modifier.padding(horizontal = TmSpacing.lg, vertical = TmSpacing.xs),
                        )
                    }
                    YamlEditor(
                        state = viewModel.content,
                        readOnly = state.saving,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun RawSaveQuestionDialog(
    question: RawSaveQuestion,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val (title, body, confirm) = when (question) {
        is RawSaveQuestion.Shared ->
            Triple(R.string.routes_raw_shared_title, R.string.routes_raw_shared_body, R.string.routes_raw_shared_confirm)
        is RawSaveQuestion.Copy ->
            Triple(R.string.routes_raw_copy_title, R.string.routes_raw_copy_body, R.string.routes_raw_copy_confirm)
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TmSpacing.sm),
            ) {
                Text(stringResource(body))
                question.notes().forEach { note -> Text(note.asString()) }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}
