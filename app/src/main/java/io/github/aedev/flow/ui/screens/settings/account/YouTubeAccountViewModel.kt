package io.github.aedev.flow.ui.screens.settings.account

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.YouTubeAccountBrowsePage
import io.github.aedev.flow.data.account.YouTubeAccountBrowseTarget
import io.github.aedev.flow.data.account.YouTubeAccountSession
import io.github.aedev.flow.data.account.parseYouTubeAccountBrowsePage
import io.github.aedev.flow.ui.screens.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class YouTubeAccountPageState(
    val target: YouTubeAccountBrowseTarget = YouTubeAccountBrowseTarget.HOME,
    val page: YouTubeAccountBrowsePage? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

@HiltViewModel
internal class YouTubeAccountViewModel
    @Inject
    constructor(
        private val session: YouTubeAccountSession,
        @ApplicationContext private val context: Context,
    ) : SettingsViewModel() {
        val account = session.state
        private val _page = MutableStateFlow(YouTubeAccountPageState())
        val page = _page.asStateFlow()
        private var pageLoad: Job? = null
        private var pageLoadGeneration = 0
        private val _importing = MutableStateFlow(false)
        val importing = _importing.asStateFlow()
        private val _importError = MutableStateFlow<String?>(null)
        val importError = _importError.asStateFlow()
        private val _signOutFailed = MutableStateFlow(false)
        val signOutFailed = _signOutFailed.asStateFlow()

        fun hasSeenDisclaimer(): Boolean = session.hasSeenDisclaimer()

        fun acceptDisclaimer() = session.markDisclaimerSeen()

        fun import(uri: Uri) {
            cancelPageLoad()
            write {
                _importing.value = true
                _importError.value = null
                _signOutFailed.value = false
                _page.value = YouTubeAccountPageState()
                try {
                    session.importCookieFile(uri)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    _importError.value = failure.message ?: context.getString(R.string.youtube_account_import_failed)
                    Log.w(
                        TAG,
                        "Cookie import failed (${failure.javaClass.simpleName}): ${failure.message.redactSensitiveValues()}",
                    )
                } finally {
                    _importing.value = false
                }
            }
        }

        private fun String?.redactSensitiveValues(): String =
            this
                ?.replace(SENSITIVE_HEADER_PATTERN) { match ->
                    "${match.groupValues[1]}[REDACTED]"
                }?.replace(SENSITIVE_VALUE_PATTERN) { match ->
                    "${match.groupValues[1]}${match.groupValues[2]}[REDACTED]"
                } ?: context.getString(R.string.youtube_account_import_failed)

        private companion object {
            const val TAG = "YouTubeAccount"
            val SENSITIVE_HEADER_PATTERN =
                Regex("""(?i)\b(cookie|authorization)\s*[:=]\s*[^\r\n]*""")
            val SENSITIVE_VALUE_PATTERN =
                Regex(
                    """(?i)\b(sapisid|sid|hsid|ssid|login_info|token)\b(\s*[:=]\s*)("[^"]*"|'[^']*'|[^\s,;]+)""",
                )
        }

        fun signOut() {
            cancelPageLoad()
            write {
                _signOutFailed.value = false
                try {
                    session.signOut()
                    _page.value = YouTubeAccountPageState()
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    _signOutFailed.value = true
                }
            }
        }

        fun load(target: YouTubeAccountBrowseTarget) {
            val generation = cancelPageLoad()
            _page.value = YouTubeAccountPageState(target = target, loading = true)
            pageLoad =
                viewModelScope.launch {
                    loadPage(target, continuation = null, append = false, generation = generation)
                }
        }

        fun loadMore() {
            val state = _page.value
            val continuation = state.page?.continuation ?: return
            if (state.loading) return
            val generation = cancelPageLoad()
            _page.update { it.copy(loading = true, failed = false) }
            pageLoad =
                viewModelScope.launch {
                    loadPage(state.target, continuation, append = true, generation = generation)
                }
        }

        private fun cancelPageLoad(): Int {
            pageLoadGeneration += 1
            pageLoad?.cancel()
            return pageLoadGeneration
        }

        private suspend fun loadPage(
            target: YouTubeAccountBrowseTarget,
            continuation: String?,
            append: Boolean,
            generation: Int,
        ) {
            try {
                val response = session.browse(target.browseId, target.music, continuation)
                val parsed = parseYouTubeAccountBrowsePage(response, music = target.music)
                if (generation != pageLoadGeneration) return
                _page.update { current ->
                    val items = if (append) (current.page?.items.orEmpty() + parsed.items).distinctBy { it.id } else parsed.items
                    current.copy(page = parsed.copy(items = items), loading = false, failed = false)
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (generation != pageLoadGeneration) return
                _page.update { it.copy(loading = false, failed = true) }
            }
        }
    }
