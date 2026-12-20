package io.github.aedev.flow.ui.screens.settings.account

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.YouTubeAccountBrowseTarget
import io.github.aedev.flow.ui.components.settings.SettingsPage
import io.github.aedev.flow.ui.components.shared.ArtworkThumbnail
import io.github.aedev.flow.ui.components.shared.FlowAlertDialog
import io.github.aedev.flow.ui.components.shared.FlowNavRow
import io.github.aedev.flow.ui.components.shared.MediaRow
import io.github.aedev.flow.ui.components.shared.MediaThumbnail

private val AccountAvatarSize = 56.dp

@Composable
internal fun YouTubeAccountScreen(
    onBack: (() -> Unit)?,
    viewModel: YouTubeAccountViewModel = hiltViewModel(),
) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val page by viewModel.page.collectAsStateWithLifecycle()
    val importing by viewModel.importing.collectAsStateWithLifecycle()
    val importFailed by viewModel.importFailed.collectAsStateWithLifecycle()
    val signOutFailed by viewModel.signOutFailed.collectAsStateWithLifecycle()
    val accountInfo = account.account
    var showDisclaimer by rememberSaveable { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(viewModel::import)
        }

    LaunchedEffect(account.signedIn) {
        if (account.signedIn) viewModel.load(page.target)
    }

    SettingsPage(
        title = stringResource(R.string.youtube_account_title),
        onBack = onBack,
    ) {
        if (account.signedIn && accountInfo != null) {
            item("youtube-account.profile") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ArtworkThumbnail(
                        thumbnailUrl = accountInfo.thumbnailUrl,
                        size = AccountAvatarSize,
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    Text(accountInfo.name, style = MaterialTheme.typography.titleMedium)
                    accountInfo.channelHandle?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            group("youtube-account.session") {
                if (account.invalid) {
                    row("youtube-account.invalid") { _ ->
                        Text(
                            text = stringResource(R.string.youtube_account_reimport),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                row("youtube-account.sign-out") { shape ->
                    FlowNavRow(
                        title = stringResource(R.string.youtube_account_sign_out),
                        onClick = viewModel::signOut,
                        destructive = true,
                        showChevron = false,
                        shape = shape,
                    )
                }
                if (signOutFailed) {
                    row("youtube-account.sign-out-error") { _ ->
                        Text(
                            text = stringResource(R.string.youtube_account_sign_out_failed),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
            item("youtube-account.data-header") {
                Text(
                    text = stringResource(R.string.youtube_account_data),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            group("youtube-account.data") {
                YouTubeAccountBrowseTarget.entries.forEach { target ->
                    row("youtube-account.${target.name}") { shape ->
                        FlowNavRow(
                            title = stringResource(target.titleResource),
                            onClick = { viewModel.load(target) },
                            selected = target == page.target,
                            shape = shape,
                        )
                    }
                }
            }
            page.page?.items?.forEach { contentItem ->
                item("youtube-account.item.${contentItem.id}") {
                    MediaRow(
                        title = contentItem.video?.title ?: contentItem.title,
                        subtitle = contentItem.video?.channelName?.takeIf(String::isNotBlank) ?: contentItem.subtitle,
                        thumbnail = {
                            MediaThumbnail(
                                videoId = contentItem.video?.id ?: contentItem.id,
                                thumbnailUrl = contentItem.video?.thumbnailUrl?.takeIf(String::isNotBlank) ?: contentItem.thumbnailUrl,
                                modifier = Modifier,
                            )
                        },
                    )
                }
            }
            if (page.loading) {
                item("youtube-account.loading") {
                    Text(
                        text = stringResource(R.string.youtube_account_loading),
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            if (page.failed) {
                item("youtube-account.page-error") {
                    Text(
                        text = stringResource(R.string.youtube_account_data_failed),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            if (page.page?.continuation != null && !page.loading) {
                item("youtube-account.load-more") {
                    FlowNavRow(
                        title = stringResource(R.string.youtube_account_load_more),
                        onClick = viewModel::loadMore,
                        modifier = Modifier.fillMaxWidth(),
                        showChevron = false,
                    )
                }
            }
        } else {
            item("youtube-account.signed-out") {
                Text(
                    text =
                        stringResource(
                            if (account.invalid) R.string.youtube_account_reimport else R.string.youtube_account_signed_out,
                        ),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (account.invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            item("youtube-account.import") {
                FlowNavRow(
                    title = stringResource(R.string.youtube_account_import),
                    supportingText = stringResource(R.string.youtube_account_instructions),
                    onClick = {
                        if (viewModel.hasSeenDisclaimer()) picker.launch(arrayOf("*/*")) else showDisclaimer = true
                    },
                    enabled = !importing,
                    showChevron = false,
                )
            }
            if (importing) {
                item("youtube-account.importing") {
                    Text(
                        text = stringResource(R.string.youtube_account_loading),
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            if (importFailed) {
                item("youtube-account.import-error") {
                    Text(
                        text = stringResource(R.string.youtube_account_import_failed),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            if (account.invalid) {
                group("youtube-account.invalid-session") {
                    row("youtube-account.clear-invalid-session") { shape ->
                        FlowNavRow(
                            title = stringResource(R.string.youtube_account_sign_out),
                            onClick = viewModel::signOut,
                            destructive = true,
                            showChevron = false,
                            shape = shape,
                        )
                    }
                    if (signOutFailed) {
                        row("youtube-account.invalid-sign-out-error") { _ ->
                            Text(
                                text = stringResource(R.string.youtube_account_sign_out_failed),
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDisclaimer) {
        FlowAlertDialog(
            onDismissRequest = { showDisclaimer = false },
            title = { Text(stringResource(R.string.youtube_account_disclaimer_title)) },
            text = { Text(stringResource(R.string.youtube_account_disclaimer_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDisclaimer = false
                        viewModel.acceptDisclaimer()
                        picker.launch(arrayOf("*/*"))
                    },
                ) {
                    Text(stringResource(R.string.youtube_account_disclaimer_accept))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisclaimer = false }) {
                    Text(stringResource(R.string.youtube_account_cancel))
                }
            },
        )
    }
}
