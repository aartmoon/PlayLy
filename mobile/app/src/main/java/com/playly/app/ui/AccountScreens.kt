package com.playly.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.playly.app.R
import com.playly.app.data.PlayerProfile
import java.text.NumberFormat
import kotlinx.coroutines.delay

@Composable
internal fun AuthScreen(state: AppState, send: (Message) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    val challenge = state.emailChallenge
    var code by remember(challenge?.id) { mutableStateOf("") }
    var resendSeconds by remember(challenge?.id) {
        val remaining = ((challenge?.resendAt ?: 0L) - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        mutableIntStateOf(((remaining + 999) / 1_000).toInt())
    }
    val codeFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(challenge) {
        if (challenge != null) {
            codeFocus.requestFocus()
            do {
                val remaining = (challenge.resendAt - SystemClock.elapsedRealtime()).coerceAtLeast(0)
                resendSeconds = ((remaining + 999) / 1_000).toInt()
                if (remaining > 0) delay(remaining % 1_000L + 1)
            } while (resendSeconds > 0)
        }
    }

    val busy = state.authBusy || state.profileBusy
    val canSend = !busy && email.isNotBlank()
    val canVerify = !busy && code.length == 6
    fun requestCode() {
        if (canSend) {
            focusManager.clearFocus()
            send(Message.RequestEmailCode(email.trim()))
        }
    }
    fun verifyCode() {
        if (canVerify) {
            focusManager.clearFocus()
            send(Message.VerifyEmailCode(code))
        }
    }

    ScreenColumn {
        if (challenge == null) {
            StudioHeader(R.string.auth_title, R.string.auth_email_hint)
        } else {
            Heading(R.string.auth_confirm_title)
        }
        Panel {
            if (challenge == null) {
                OutlinedTextField(
                    email, { email = it.take(254) }, label = { Text(stringResource(R.string.email)) },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { requestCode() }),
                )
            } else {
                Text(stringResource(R.string.auth_code_hint, challenge.email), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    code, { code = it.filter { char -> char in '0'..'9' }.take(6) },
                    label = { Text(stringResource(R.string.auth_code)) },
                    modifier = Modifier.fillMaxWidth().focusRequester(codeFocus), enabled = !busy, singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    isError = state.authError == R.string.auth_invalid_code,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { verifyCode() }),
                )
            }
            state.authError?.let { ErrorText(it) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (challenge == null) {
                PrimaryButton(R.string.auth_send_code, enabled = canSend) { requestCode() }
            } else {
                PrimaryButton(R.string.auth_confirm_code, enabled = canVerify) { verifyCode() }
            }
        }
        if (challenge != null) {
            TextButton(
                onClick = { send(Message.RequestEmailCode(challenge.email)) },
                enabled = !busy && resendSeconds == 0,
                modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = Space.touch),
            ) {
                Text(
                    if (resendSeconds > 0) stringResource(R.string.auth_resend_countdown, resendSeconds)
                    else stringResource(R.string.auth_resend_code),
                )
            }
            TextButton(
                onClick = { send(Message.ChangeAuthEmail) }, enabled = !busy,
                modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = Space.touch),
            ) { Text(stringResource(R.string.auth_change_email)) }
        }
    }
}

@Composable
internal fun ProfileScreen(state: AppState, send: (Message) -> Unit) {
    val profile = state.profile
    ScreenColumn {
        Heading(R.string.profile)
        if (state.profileBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (profile == null) {
            StatePanel(
                R.string.guest, Icons.Outlined.Person, R.string.account_subtitle,
                actionLabel = R.string.sign_in.takeUnless { state.profileBusy },
            ) { send(Message.OpenAuth) }
        } else {
            WalletPanel(state, send)
            var name by rememberSaveable(profile.id, profile.displayName) { mutableStateOf(profile.displayName) }
            Panel {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Box(Modifier.size(Space.action), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Person, null)
                        }
                    }
                    Column {
                        Text(profile.displayName, style = MaterialTheme.typography.titleLarge)
                        Text(profile.email, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                OutlinedTextField(
                    name, { name = it.take(80) }, label = { Text(stringResource(R.string.display_name)) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !state.profileBusy,
                    shape = MaterialTheme.shapes.medium,
                )
                PrimaryButton(
                    R.string.save_name,
                    enabled = !state.profileBusy && name.isNotBlank() && name.trim() != profile.displayName,
                ) { send(Message.UpdateProfile(name.trim())) }
            }
        }
        state.profileError?.let {
            StatePanel(it, error = true, actionLabel = R.string.retry) { send(Message.ReloadProfile) }
        }
        FilledTonalButton(
            onClick = { send(Message.OpenAppearance) },
            modifier = Modifier.fillMaxWidth().heightIn(min = Space.touch),
        ) {
            Icon(Icons.Outlined.Settings, null, Modifier.size(Space.lg))
            Spacer(Modifier.width(Space.sm))
            Text(stringResource(R.string.appearance))
        }
        if (profile != null) {
            OutlinedButton(
                onClick = { send(Message.SignOut) }, enabled = !state.profileBusy,
                modifier = Modifier.fillMaxWidth().heightIn(min = Space.touch),
            ) { Text(stringResource(R.string.sign_out)) }
        }
    }
}

@Composable
private fun WalletPanel(state: AppState, send: (Message) -> Unit) {
    Panel {
        SectionTitle(R.string.wallet)
        state.wallet?.let { wallet ->
            val balance = NumberFormat.getIntegerInstance().format(wallet.balance)
            Text(stringResource(R.string.wallet_balance, balance), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.coin_value), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (wallet.dailyBonusAvailable) {
                FilledTonalButton(
                    onClick = { send(Message.ClaimBonus) }, enabled = !state.walletBusy,
                    modifier = Modifier.heightIn(min = Space.touch),
                ) { Text(stringResource(R.string.claim_daily_bonus)) }
            } else {
                Text(stringResource(R.string.daily_bonus_claimed), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (state.walletBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        PromoEntry(state, send)
        state.walletError?.let {
            StatePanel(it, error = true, actionLabel = R.string.retry) { send(Message.ReloadWallet) }
        }
    }
}

@Composable
private fun PromoEntry(state: AppState, send: (Message) -> Unit) {
    var code by rememberSaveable(state.profile?.id) { mutableStateOf("") }
    OutlinedTextField(
        value = code, onValueChange = { code = it.take(64) },
        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !state.promoBusy,
        label = { Text(stringResource(R.string.promo_code)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
        shape = MaterialTheme.shapes.medium,
    )
    OutlinedButton(
        onClick = { send(Message.RedeemPromo(code)) },
        enabled = code.isNotBlank() && !state.promoBusy,
        modifier = Modifier.heightIn(min = Space.touch),
    ) { Text(stringResource(R.string.promo_redeem)) }
    if (state.promoBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.promoError?.let { ErrorText(it) }
    state.promoAdded?.let {
        Text(stringResource(R.string.promo_credited, NumberFormat.getIntegerInstance().format(it)),
            color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
internal fun GameDetailsScreen(details: Details, profile: PlayerProfile?, send: (Message) -> Unit) {
    val game = details.game
    val owner = profile?.id == game.ownerId
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = ScreenPadding,
        verticalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        item {
            GameCover(game.coverUrl, game.id.hashCode(), Modifier.fillMaxWidth().aspectRatio(1.7f).clip(MaterialTheme.shapes.extraLarge))
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(game.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                Text(game.author.displayName, color = MaterialTheme.colorScheme.onSurfaceVariant)
                game.rating.average?.let { RatingSummary(it, game.rating.count) }
                if (game.publication != null) GameStatsLine(game.stats)
                if (game.description.isNotBlank()) Text(game.description, style = MaterialTheme.typography.bodyLarge)
            }
        }
        game.publication?.let { publication ->
            item {
                PrimaryButton(R.string.play, icon = Icons.Outlined.PlayArrow) {
                    send(Message.Play(PlayRequest(game.id, publication.versionId, published = true)))
                }
                OutlinedButton(
                    onClick = { send(Message.ToggleFavorite) }, enabled = !details.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Space.touch),
                ) {
                    val label = when {
                        profile == null -> R.string.sign_in_to_favorite
                        game.favorited -> R.string.remove_favorite
                        else -> R.string.add_favorite
                    }
                    Icon(if (game.favorited) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null)
                    Spacer(Modifier.width(Space.sm))
                    Text(stringResource(label))
                }
            }
        }
        if (game.publication != null && !owner) {
            item {
                Panel {
                    SectionTitle(R.string.rate_game)
                    if (profile == null) {
                        OutlinedButton(
                            onClick = { send(Message.OpenAuth) },
                            modifier = Modifier.heightIn(min = Space.touch),
                        ) { Text(stringResource(R.string.sign_in_to_rate)) }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            (1..5).forEach { score ->
                                val label = stringResource(R.string.rating_score, score)
                                FilledTonalButton(
                                    onClick = { send(Message.Rate(score)) }, enabled = !details.busy,
                                    modifier = Modifier.sizeIn(minWidth = Space.touch, minHeight = Space.touch)
                                        .semantics { contentDescription = label },
                                    contentPadding = PaddingValues(horizontal = Space.sm),
                                ) {
                                    Icon(Icons.Outlined.Star, null, Modifier.size(Space.lg))
                                    Text(score.toString())
                                }
                            }
                        }
                    }
                }
            }
        }
        if (owner) {
            item { SectionTitle(R.string.versions) }
            if (!details.busy && details.error == null && details.versions.isEmpty()) {
                item { StatePanel(R.string.no_versions) }
            }
            items(details.versions, key = { it.id }) { version ->
                Panel {
                    Text(stringResource(R.string.version_number, version.number), style = MaterialTheme.typography.titleLarge)
                    if (game.publication?.versionId == version.id) {
                        Text(stringResource(R.string.published), color = MaterialTheme.colorScheme.secondary,
                            style = MaterialTheme.typography.labelLarge)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        FilledTonalButton(
                            onClick = { send(Message.Play(PlayRequest(
                                game.id, version.id, published = game.publication?.versionId == version.id,
                            ))) },
                            modifier = Modifier.heightIn(min = Space.touch),
                        ) { Text(stringResource(R.string.play)) }
                        TextButton(
                            onClick = { send(Message.EditVersion(game.id, game.title, version.id)) },
                            enabled = !details.busy,
                            modifier = Modifier.heightIn(min = Space.touch),
                        ) { Text(stringResource(R.string.edit_game)) }
                        if (game.publication?.versionId != version.id) {
                            TextButton(
                                onClick = { send(Message.Publish(version.id)) }, enabled = !details.busy,
                                modifier = Modifier.heightIn(min = Space.touch),
                            ) { Text(stringResource(R.string.publish)) }
                        }
                    }
                }
            }
            if (details.cursor != null && !details.busy) {
                item { PrimaryButton(R.string.load_more) { send(Message.NextVersions) } }
            }
        }
        if (details.busy) item { BusyState() }
        details.error?.let {
            item { StatePanel(it, error = true, actionLabel = R.string.retry) { send(Message.OpenGame(game)) } }
        }
    }
}
