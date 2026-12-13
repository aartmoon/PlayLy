package com.playly.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.playly.app.R
import com.playly.app.data.GenerationStatus
import com.playly.app.data.GenerationProgress
import com.playly.app.data.ModelMode
import com.playly.app.data.CoinWallet
import java.text.NumberFormat
import java.util.UUID

@Composable
internal fun EditorScreen(editor: Editor, wallet: CoinWallet?, hasGeneration: Boolean, send: (Message) -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = Space.md),
            verticalArrangement = Arrangement.spacedBy(Space.xl),
        ) {
            StudioHeader(
                title = if (editor.baseVersion == null) R.string.create_heading else R.string.edit_game,
                subtitle = if (editor.baseVersion == null) R.string.create_subtitle else R.string.edit_subtitle,
            )
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedTextField(
                    editor.title, { send(Message.ChangeTitle(it)) },
                    modifier = Modifier.fillMaxWidth(), enabled = !editor.sending && editor.gameId == null,
                    singleLine = true, label = { Text(stringResource(R.string.project_name)) },
                    placeholder = { Text(stringResource(R.string.project_placeholder)) },
                    shape = MaterialTheme.shapes.medium,
                )
            }
            Panel {
                SectionTitle(R.string.describe_game)
                OutlinedTextField(
                    editor.prompt, { send(Message.ChangePrompt(it)) },
                    modifier = Modifier.fillMaxWidth(), enabled = !editor.sending, minLines = 4, maxLines = 9,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text(stringResource(R.string.prompt_label)) },
                    placeholder = { Text(stringResource(R.string.prompt_placeholder)) },
                    supportingText = {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Text(stringResource(R.string.prompt_count, editor.prompt.length))
                        }
                    },
                )
            }
            ModePicker(editor, wallet, send)
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                SectionTitle(R.string.prompt_examples)
                listOf(R.string.prompt_space, R.string.prompt_city).forEach { example ->
                    val text = stringResource(example)
                    OutlinedButton(
                        onClick = { send(Message.ChangePrompt(text)) },
                        enabled = !editor.sending,
                        modifier = Modifier.fillMaxWidth().heightIn(min = Space.touch),
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(Space.outline, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Icon(Icons.Outlined.Star, null, Modifier.size(Space.lg), tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(Space.sm))
                        Text(text, modifier = Modifier.weight(1f))
                    }
                }
            }
            editor.error?.let { ErrorText(it) }
            if (hasGeneration) TextButton(onClick = { send(Message.OpenGeneration) }, modifier = Modifier.heightIn(min = Space.touch)) {
                Text(stringResource(R.string.generation_result))
            }
        }
        if (editor.sending) LinearProgressIndicator(Modifier.fillMaxWidth())
        PrimaryButton(
            if (editor.baseVersion == null) R.string.create_game else R.string.edit_game,
            enabled = !editor.sending && editor.title.isNotBlank() && editor.prompt.isNotBlank() &&
                (editor.mode in (wallet?.availableModes ?: ModelMode.defaultModes) || editor.key != null || hasGeneration),
            icon = if (editor.baseVersion == null) Icons.Outlined.Add else null,
        ) { send(Message.Submit(UUID.randomUUID())) }
        Spacer(Modifier.height(Space.sm))
    }
}

@Composable
private fun ModePicker(editor: Editor, wallet: CoinWallet?, send: (Message) -> Unit) {
    Panel {
        SectionTitle(R.string.generation_mode)
        Text(stringResource(R.string.reserve_coins), color = MaterialTheme.colorScheme.onSurfaceVariant)
        wallet?.let {
            Text(stringResource(R.string.wallet_balance, NumberFormat.getIntegerInstance().format(it.balance)),
                style = MaterialTheme.typography.titleMedium)
        }
        val modes = wallet?.availableModes ?: ModelMode.defaultModes
        if (modes.isEmpty()) Text(stringResource(R.string.generation_mode_unavailable))
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            modes.forEach { mode ->
                val selected = mode == editor.mode
                val enabled = !editor.sending
                val choice = mode.presentation
                Surface(
                    modifier = Modifier.fillMaxWidth().selectable(
                        selected = selected, enabled = enabled, role = Role.RadioButton,
                        onClick = { send(Message.ChangeMode(mode)) },
                    ),
                    shape = MaterialTheme.shapes.medium,
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        Modifier.padding(Space.md).heightIn(min = Space.touch),
                        horizontalArrangement = Arrangement.spacedBy(Space.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = null, enabled = enabled)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                            Text(stringResource(choice.title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(choice.model), style = MaterialTheme.typography.bodyMedium)
                        }
                        val price = when {
                            choice.mockCost == 0 -> stringResource(R.string.mode_free)
                            wallet?.mockModels == true -> stringResource(R.string.mode_price, choice.mockCost)
                            else -> stringResource(R.string.mode_metered)
                        }
                        Text(price, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (wallet?.mockModels == true) {
            Text(stringResource(R.string.mock_generation), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private data class ModePresentation(val title: Int, val model: Int, val mockCost: Int)

private val ModelMode.presentation: ModePresentation
    get() = when (this) {
        ModelMode.ECONOM -> ModePresentation(R.string.mode_econom, R.string.model_econom, 0)
        ModelMode.BASE -> ModePresentation(R.string.mode_base, R.string.model_base, 10)
        ModelMode.PLUS -> ModePresentation(R.string.mode_plus, R.string.model_plus, 25)
        ModelMode.PREMIUM -> ModePresentation(R.string.mode_premium, R.string.model_premium, 40)
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun GenerationScreen(generation: GenerationUi, send: (Message) -> Unit) {
    val ready = generation.status == GenerationStatus.Status.SUCCEEDED
    val failed = generation.status == GenerationStatus.Status.FAILED
    ScreenColumn {
        val effects = MaterialTheme.motionScheme
        AnimatedContent(
            targetState = generation.status,
            transitionSpec = {
                fadeIn(effects.defaultEffectsSpec()) togetherWith fadeOut(effects.fastEffectsSpec())
            },
            label = "Generation status",
        ) { status ->
            val title = when (status) {
                GenerationStatus.Status.QUEUED -> R.string.generation_queued
                GenerationStatus.Status.RUNNING -> generation.progress?.steps
                    ?.firstOrNull { it.state == GenerationProgress.StepState.ACTIVE }?.phase?.label
                    ?: R.string.generation_running
                GenerationStatus.Status.SUCCEEDED -> R.string.generation_ready
                GenerationStatus.Status.FAILED -> R.string.generation_failed
            }
            val scheme = MaterialTheme.colorScheme
            val succeeded = status == GenerationStatus.Status.SUCCEEDED
            val failure = status == GenerationStatus.Status.FAILED
            Surface(
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                shape = MaterialTheme.shapes.extraLarge,
                color = when {
                    failure -> scheme.errorContainer
                    succeeded -> scheme.secondaryFixed
                    else -> scheme.primaryContainer
                },
                contentColor = when {
                    failure -> scheme.onErrorContainer
                    succeeded -> scheme.onSecondaryFixed
                    else -> scheme.onPrimaryContainer
                },
            ) {
                Column(
                    Modifier.padding(Space.xl),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    when {
                        succeeded -> Icon(Icons.Outlined.Check, null, Modifier.size(Space.xxl))
                        failure -> Icon(Icons.Outlined.Info, null, Modifier.size(Space.xxl))
                        generation.polling -> LoadingIndicator(Modifier.size(Space.xxl), color = LocalContentColor.current)
                        else -> PlayLyMark(tint = LocalContentColor.current)
                    }
                    Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        generation.versionNumber?.takeIf { succeeded }?.let {
                            stringResource(R.string.generation_version, it, generation.ticket.title)
                        } ?: generation.ticket.title,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
        if (!ready && !failed) generation.progress?.let { ProgressPanel(it, terminal = false) }
        if (generation.coinsReserved > 0) {
            val spent = generation.coinsSpent
            Text(
                if (spent == null) stringResource(R.string.generation_reserved, generation.coinsReserved)
                else stringResource(R.string.generation_settled, spent, generation.coinsReserved - spent),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (ready && generation.versionId != null) {
            val version = generation.versionId
            val play = { send(Message.Play(PlayRequest(generation.ticket.gameId, version))) }
            PrimaryButton(R.string.play, icon = Icons.Outlined.PlayArrow, action = play)
            Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
                GameCover(generation.coverUrl, generation.ticket.gameId.hashCode(), Modifier.matchParentSize())
                FilledTonalIconButton(onClick = play, modifier = Modifier.size(Space.touch)) {
                    Icon(Icons.Outlined.PlayArrow, stringResource(R.string.play))
                }
            }
            OutlinedButton(
                onClick = { send(Message.EditVersion(generation.ticket.gameId, generation.ticket.title, version)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = Space.touch),
            ) { Text(stringResource(R.string.edit_game)) }
        } else if (failed) {
            ErrorText(generation.error ?: R.string.generation_failed_detail)
            PrimaryButton(R.string.return_to_editor) { send(Message.EditFailedGeneration) }
        } else {
            Text(stringResource(R.string.generation_pending), color = MaterialTheme.colorScheme.onSurfaceVariant)
            generation.error?.let { ErrorText(it) }
            if (!generation.polling) PrimaryButton(R.string.retry_status) { send(Message.RetryPolling) }
        }
        if (ready || failed) generation.progress?.let { ProgressPanel(it, terminal = true) }
        TextButton(onClick = { send(Message.Select(Tab.GAMES)) }, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = Space.touch)) {
            Text(stringResource(R.string.go_to_games), color = MaterialTheme.colorScheme.secondary)
        }
    }
}

@Composable
private fun ProgressPanel(progress: GenerationProgress, terminal: Boolean) {
    Panel {
        SectionTitle(R.string.generation_stages)
        if (!terminal) {
            Text(stringResource(R.string.generation_remaining, progress.remainingStages),
                style = MaterialTheme.typography.titleMedium)
        }
        val completed = progress.steps.count { it.state == GenerationProgress.StepState.COMPLETED }
        LinearProgressIndicator(
            progress = { completed.toFloat() / progress.steps.size.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth(),
        )
        progress.steps.forEachIndexed { index, step ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(stringResource(step.phase.label), style = MaterialTheme.typography.titleSmall)
                val label = stringResource(step.state.label)
                val duration = step.elapsedSeconds?.let { elapsed ->
                    when {
                        elapsed == 0L -> stringResource(R.string.stage_under_second)
                        elapsed < 60 -> stringResource(R.string.stage_seconds, elapsed)
                        else -> stringResource(R.string.stage_minutes, elapsed / 60, elapsed % 60)
                    }
                }
                Text(
                    duration?.let { stringResource(R.string.stage_with_duration, label, it) } ?: label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val GenerationProgress.StepState.label: Int
    get() = when (this) {
        GenerationProgress.StepState.PENDING -> R.string.stage_pending
        GenerationProgress.StepState.ACTIVE -> R.string.stage_active
        GenerationProgress.StepState.COMPLETED -> R.string.stage_completed
        GenerationProgress.StepState.FAILED -> R.string.stage_failed
        GenerationProgress.StepState.SKIPPED -> R.string.stage_skipped
    }

private val GenerationProgress.Phase.label: Int
    get() = when (this) {
        GenerationProgress.Phase.QUEUE -> R.string.phase_queue
        GenerationProgress.Phase.PREPARATION -> R.string.phase_preparation
        GenerationProgress.Phase.REQUEST_MODERATION -> R.string.phase_request_moderation
        GenerationProgress.Phase.GENERATION -> R.string.phase_generation
        GenerationProgress.Phase.GAME_MODERATION -> R.string.phase_game_moderation
        GenerationProgress.Phase.SECURITY_REVIEW -> R.string.phase_security
        GenerationProgress.Phase.REQUIREMENTS_REVIEW -> R.string.phase_requirements
        GenerationProgress.Phase.BUILD_AND_TEST -> R.string.phase_build
        GenerationProgress.Phase.FINAL_REVIEW -> R.string.phase_final
        GenerationProgress.Phase.STORAGE -> R.string.phase_storage
        GenerationProgress.Phase.REPAIR -> R.string.phase_repair
        GenerationProgress.Phase.PACKAGE_VERIFICATION -> R.string.phase_package_verification
    }
