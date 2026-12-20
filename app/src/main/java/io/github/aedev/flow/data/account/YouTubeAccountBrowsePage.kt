package io.github.aedev.flow.data.account

import io.github.aedev.flow.data.model.Video
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal enum class YouTubeAccountBrowseTarget(
    val browseId: String,
    val music: Boolean,
    val titleResource: Int,
) {
    HOME("FEwhat_to_watch", false, io.github.aedev.flow.R.string.youtube_account_home),
    SUBSCRIPTIONS("FEsubscriptions", false, io.github.aedev.flow.R.string.youtube_account_subscriptions),
    HISTORY("FEhistory", false, io.github.aedev.flow.R.string.youtube_account_watch_history),
    LIBRARY("FElibrary", false, io.github.aedev.flow.R.string.youtube_account_library),
    MUSIC_HOME("FEmusic_home", true, io.github.aedev.flow.R.string.youtube_account_music_home),
    MUSIC_HISTORY("FEmusic_history", true, io.github.aedev.flow.R.string.youtube_account_music_history),
    MUSIC_LIKED_PLAYLISTS("FEmusic_liked_playlists", true, io.github.aedev.flow.R.string.youtube_account_liked_playlists),
}

internal data class YouTubeAccountBrowseItem(
    val id: String,
    val title: String,
    val subtitle: String?,
    val thumbnailUrl: String?,
    val video: Video? = null,
)

internal data class YouTubeAccountBrowsePage(
    val items: List<YouTubeAccountBrowseItem>,
    val continuation: String?,
) {
    override fun toString(): String = "YouTubeAccountBrowsePage(items=${items.size}, continuation=[REDACTED])"
}

internal fun parseYouTubeAccountBrowsePage(
    response: String,
    music: Boolean,
): YouTubeAccountBrowsePage {
    val root = Json.parseToJsonElement(response)
    val items = LinkedHashMap<String, YouTubeAccountBrowseItem>()
    var continuation: String? = null

    fun visit(element: JsonElement) {
        when (element) {
            is JsonObject -> {
                if (continuation == null) {
                    continuation =
                        (element["continuationCommand"] as? JsonObject)
                            ?.get("token")
                            ?.jsonPrimitiveOrNull()
                            ?.contentOrNull
                            ?: element["continuation"]?.jsonPrimitiveOrNull()?.contentOrNull
                }
                for (key in ITEM_RENDERERS) {
                    val renderer = element[key] as? JsonObject ?: continue
                    val id = renderer.findString("videoId", "playlistId", "browseId", "channelId", "contentId") ?: continue
                    val title = renderer.titleValue()?.takeIf(String::isNotBlank) ?: continue
                    val subtitle = renderer.findString("ownerText", "shortBylineText", "subtitle", "description")
                    val thumbnailUrl = renderer.thumbnailUrl()
                    val videoId = renderer.findString("videoId")
                    items.putIfAbsent(
                        id,
                        YouTubeAccountBrowseItem(
                            id = id,
                            title = title,
                            subtitle = subtitle,
                            thumbnailUrl = thumbnailUrl,
                            video =
                                videoId?.let {
                                    Video(
                                        id = it,
                                        title = title,
                                        channelName = subtitle.orEmpty(),
                                        channelId = "",
                                        thumbnailUrl = thumbnailUrl.orEmpty(),
                                        duration = 0,
                                        viewCount = 0,
                                        uploadDate = "",
                                        isMusic = music,
                                    )
                                },
                        ),
                    )
                }
                element.values.forEach(::visit)
            }

            is JsonArray -> {
                element.forEach(::visit)
            }

            else -> {
                Unit
            }
        }
    }

    visit(root)
    return YouTubeAccountBrowsePage(items.values.toList(), continuation)
}

private val ITEM_RENDERERS =
    listOf(
        "videoRenderer",
        "gridVideoRenderer",
        "videoWithContextRenderer",
        "playlistRenderer",
        "gridPlaylistRenderer",
        "channelRenderer",
        "musicResponsiveListItemRenderer",
        "musicTwoRowItemRenderer",
        "lockupViewModel",
    )

private fun JsonObject.findString(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { key ->
        this[key]?.let { findText(it) }?.takeIf(String::isNotBlank)
    }

private fun JsonObject.titleValue(): String? =
    this["title"]?.textValue()
        ?: (this["metadata"] as? JsonObject)
            ?.get("lockupMetadataViewModel")
            ?.let { it as? JsonObject }
            ?.get("title")
            ?.let { title -> (title as? JsonObject)?.get("content")?.jsonPrimitiveOrNull()?.contentOrNull }

private fun findText(element: JsonElement): String? =
    element.textValue()
        ?: when (element) {
            is JsonObject -> {
                element.values.firstNotNullOfOrNull(::findText)
            }

            is JsonArray -> {
                element.firstNotNullOfOrNull(::findText)
            }

            else -> {
                null
            }
        }

private fun JsonElement.textValue(): String? =
    when (this) {
        is JsonPrimitive -> {
            contentOrNull
        }

        is JsonObject -> {
            this["simpleText"]?.jsonPrimitiveOrNull()?.contentOrNull
                ?: this["content"]?.jsonPrimitiveOrNull()?.contentOrNull
                ?: (this["runs"] as? JsonArray)?.let { runs ->
                    runs.joinToString("") { run ->
                        (run as? JsonObject)
                            ?.get("text")
                            ?.jsonPrimitiveOrNull()
                            ?.contentOrNull
                            .orEmpty()
                    }
                }
        }

        else -> {
            null
        }
    }

private fun JsonObject.thumbnailUrl(): String? {
    val thumbnail = this["thumbnail"] ?: this["contentImage"] ?: return null
    val urls = mutableListOf<String>()

    fun find(element: JsonElement) {
        when (element) {
            is JsonObject -> {
                element["url"]?.jsonPrimitiveOrNull()?.contentOrNull?.let(urls::add)
                element.values.forEach(::find)
            }

            is JsonArray -> {
                element.forEach(::find)
            }

            else -> {
                Unit
            }
        }
    }
    find(thumbnail)
    return urls.lastOrNull()
}

private fun JsonElement.jsonPrimitiveOrNull(): JsonPrimitive? = this as? JsonPrimitive
