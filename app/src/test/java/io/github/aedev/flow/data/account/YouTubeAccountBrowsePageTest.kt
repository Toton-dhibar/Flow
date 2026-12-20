package io.github.aedev.flow.data.account

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class YouTubeAccountBrowsePageTest {
    @Test
    fun `maps video renderers and carries the continuation token`() {
        val page =
            parseYouTubeAccountBrowsePage(
                """
                {
                  "contents": [{
                    "videoRenderer": {
                      "videoId": "abcdefghijk",
                      "title": {"runs": [{"text": "Account video"}]},
                      "ownerText": {"runs": [{"text": "Channel name"}]},
                      "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"}]}
                    }
                  }],
                  "continuations": [{"nextContinuationData": {"continuation": "next-page"}}]
                }
                """.trimIndent(),
                music = false,
            )

        assertThat(page.items).hasSize(1)
        assertThat(
            page.items
                .single()
                .video
                ?.title,
        ).isEqualTo("Account video")
        assertThat(
            page.items
                .single()
                .video
                ?.channelName,
        ).isEqualTo("Channel name")
        assertThat(page.continuation).isEqualTo("next-page")
    }

    @Test
    fun `marks music video models as music`() {
        val page =
            parseYouTubeAccountBrowsePage(
                """{"musicResponsiveListItemRenderer":{"videoId":"abcdefghijk","title":{"simpleText":"Song"}}}""",
                music = true,
            )

        assertThat(
            page.items
                .single()
                .video
                ?.isMusic,
        ).isTrue()
    }
}
