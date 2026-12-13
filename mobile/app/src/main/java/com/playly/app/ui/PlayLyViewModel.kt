package com.playly.app.ui

import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playly.app.R
import com.playly.app.data.CoreError
import com.playly.app.data.CoreNotConfigured
import com.playly.app.data.CoreRepository
import com.playly.app.data.GameCardData
import com.playly.app.data.GamePackages
import com.playly.app.data.InvalidGamePackage
import com.playly.app.data.UnsupportedGamePackage
import com.playly.app.data.GenerationStatus
import com.playly.app.data.GenerationTicket
import com.playly.app.data.LocalSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

class PlayLyViewModel @Inject constructor(
    private val repository: CoreRepository,
    private val settings: LocalSettings,
    private val packages: GamePackages,
) : ViewModel() {
    private val mutableState = MutableStateFlow(AppState(appearance = settings.readAppearance()))
    val state = mutableState.asStateFlow()

    private enum class Work { CATALOG, MY_GAMES, PROFILE, AUTH, SUBMIT, POLL, DETAILS, PLAYER, FAVORITES, WALLET, BONUS, PROMO }
    private val walletLock = Mutex()
    private val jobs = mutableMapOf<Work, Job>()

    init {
        dispatch(Message.Start)
    }

    @MainThread
    fun dispatch(message: Message) {
        val transition = update(mutableState.value, message)
        mutableState.value = transition.state
        transition.commands.forEach(::execute)
    }

    private fun execute(command: Command) {
        when (command) {
            is Command.LoadGame -> runWork(Work.PLAYER, { Message.GameLoadFailed(command.request, it) }) {
                val (game, version) = command.request
                val files = network { packages.load(repository.gamePackage(game, version, command.signedIn), game, version) }
                dispatch(Message.GameReady(command.request, files))
            }
            Command.CancelGameLoad -> jobs[Work.PLAYER]?.cancel()
            is Command.RecordPlay -> viewModelScope.launch {
                val (game, version) = command.request
                try {
                    dispatch(Message.PlayRecorded(game, network { repository.recordPlay(game, version) }))
                } catch (_: IOException) {
                    // Recording a play must not interrupt the game.
                }
            }
            is Command.FetchFavorites -> runWork(Work.FAVORITES, Message::FavoritesFailed) {
                val page = network { repository.favorites(command.cursor) }
                dispatch(Message.FavoritesLoaded(command.cursor != null, page))
            }
            is Command.SetFavorite -> runWork(Work.DETAILS, { Message.DetailsFailed(command.game, it) }) {
                dispatch(Message.FavoriteChanged(network { repository.favorite(command.game, command.saved) }))
            }
            is Command.FetchWallet -> runWork(
                if (command.claim) Work.BONUS else Work.WALLET,
                { Message.WalletFailed(command.owner, it) },
            ) {
                walletLock.withLock {
                    val wallet = network { repository.wallet(command.claim) }
                    dispatch(Message.WalletLoaded(command.owner, wallet))
                }
            }
            is Command.RedeemPromo -> runWork(Work.PROMO, { Message.PromoFailed(command.owner, it) }) {
                walletLock.withLock {
                    val redemption = network { repository.redeemPromo(command.code) }
                    dispatch(Message.PromoRedeemed(command.owner, redemption))
                }
            }
            is Command.StoreAppearance -> settings.writeAppearance(command.value)
            is Command.FetchFeed -> runWork(
                if (command.mine) Work.MY_GAMES else Work.CATALOG,
                { Message.FeedFailed(command.mine, it) },
            ) {
                if (command.debounce) delay(350)
                val page = network {
                    if (command.mine) repository.myGames(command.cursor)
                    else repository.catalog(command.query, command.cursor)
                }
                dispatch(Message.FeedLoaded(command.mine, command.cursor != null, page))
            }
            Command.FetchProfile -> runWork(Work.PROFILE, Message::ProfileFailed) {
                val profile = network { repository.profile() }
                dispatch(Message.ProfileLoaded(profile, profile?.let { settings.readTicket(it.id) }))
            }
            is Command.SendEmailCode -> runWork(Work.AUTH, Message::AuthFailed) {
                val challenge = network { repository.requestEmailCode(command.email) }
                val resendAt = SystemClock.elapsedRealtime() + challenge.resendAfterSeconds * 1_000L
                dispatch(Message.EmailCodeSent(EmailChallenge(challenge.challengeId, command.email, resendAt)))
            }
            is Command.VerifyEmailCode -> runWork(Work.AUTH, Message::AuthFailed) {
                val profile = network { repository.verifyEmailCode(command.challengeId, command.code) }
                dispatch(Message.ProfileLoaded(profile, settings.readTicket(profile.id)))
            }
            is Command.SaveProfile -> runWork(Work.PROFILE, Message::ProfileFailed) {
                dispatch(Message.ProfileLoaded(network { repository.updateProfile(command.name) }))
            }
            Command.LogOut -> {
                listOf(Work.MY_GAMES, Work.POLL, Work.SUBMIT, Work.DETAILS, Work.FAVORITES, Work.WALLET, Work.BONUS, Work.PROMO).forEach { jobs[it]?.cancel() }
                runWork(Work.PROFILE, Message::ProfileFailed) {
                    network { repository.signOut() }
                    dispatch(Message.ProfileLoaded(null))
                }
            }
            is Command.SendPrompt -> runWork(Work.SUBMIT, Message::SubmitFailed) {
                val editor = command.editor
                val gameId = editor.gameId ?: network { repository.createDraft(editor.title.trim(), "") }.id
                    .also { dispatch(Message.DraftCreated(it)) }
                val generation = network {
                    repository.submit(gameId, requireNotNull(editor.key), editor.prompt, editor.baseVersion, editor.mode)
                }
                val ticket = GenerationTicket(generation.id, gameId, editor.title, command.ownerId, editor.prompt, editor.baseVersion, editor.mode)
                settings.writeTicket(ticket)
                dispatch(Message.Accepted(ticket, generation))
            }
            is Command.Poll -> runWork(Work.POLL, { Message.PollFailed(command.ticket.id, it) }) {
                while (true) {
                    val status = network { repository.status(command.ticket.id) }
                    val terminal = status.status == GenerationStatus.Status.SUCCEEDED || status.status == GenerationStatus.Status.FAILED
                    val version = status.resultVersionId?.let { id ->
                        try {
                            network { repository.version(status.gameId, id).number }
                        } catch (_: IOException) {
                            null
                        }
                    }
                    dispatch(Message.Progress(status, version))
                    if (terminal) break
                    delay(3_000)
                }
            }
            is Command.FetchDetails -> runDetails(command.game) {
                fetchDetails(command.game, command.viewerId, command.previous)
            }
            is Command.Publish -> runDetails(command.game) {
                network { repository.publish(command.game.id, command.version) }
                fetchDetails(command.game, command.viewerId)
                dispatch(Message.LoadFeed(false))
            }
            is Command.Rate -> runDetails(command.game) {
                network { repository.rate(command.game.id, command.score) }
                fetchDetails(command.game, command.viewerId)
                dispatch(Message.LoadFeed(false))
            }
        }
    }

    private suspend fun fetchDetails(game: GameCardData, viewerId: UUID?, previous: Details? = null) {
        val refreshed = network { repository.game(game.id, viewerId != null) }
        val versions = if (viewerId == refreshed.ownerId) network { repository.versions(game.id, previous?.cursor) } else null
        dispatch(Message.DetailsLoaded(Details(refreshed,
            (previous?.versions.orEmpty() + versions?.items.orEmpty()).distinctBy { it.id },
            versions?.nextCursor, busy = false,
        )))
    }

    private fun runDetails(game: GameCardData, block: suspend () -> Unit) {
        runWork(Work.DETAILS, { Message.DetailsFailed(game.id, it) }, block)
    }

    private fun runWork(work: Work, onFailure: (Int) -> Message, block: suspend () -> Unit) {
        jobs[work]?.cancel()
        jobs[work] = viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                dispatch(onFailure(error.toMessage()))
            }
        }
    }

    private suspend fun <T> network(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun Exception.toMessage(): Int = when (this) {
        is UnsupportedGamePackage -> R.string.player_unsupported
        is InvalidGamePackage -> R.string.player_invalid
        is CoreNotConfigured -> R.string.core_not_configured
        is CoreError -> when (status) {
            400 -> R.string.invalid_input
            401 -> if (code == "INVALID_EMAIL_CODE") R.string.auth_invalid_code else R.string.auth_required_or_invalid
            402 -> R.string.insufficient_coins
            404 -> if (code == "PROMO_INVALID") R.string.promo_invalid else R.string.not_found
            409 -> when (code) {
                "GENERATION_MODE_UNAVAILABLE" -> R.string.generation_mode_unavailable
                "GENERATION_IN_PROGRESS" -> R.string.generation_already_running
                "PROMO_ALREADY_REDEEMED" -> R.string.promo_already_redeemed
                else -> R.string.conflict
            }
            429 -> if (code == "EMAIL_CODE_RATE_LIMITED") R.string.auth_code_rate_limit else R.string.rate_limit
            503 -> if (code == "EMAIL_DELIVERY_UNAVAILABLE") R.string.auth_email_unavailable else R.string.server_error
            else -> R.string.server_error
        }
        is IOException -> R.string.connection_error
        else -> R.string.unexpected_error
    }
}
