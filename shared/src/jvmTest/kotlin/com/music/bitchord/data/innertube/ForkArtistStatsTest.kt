package com.music.bitchord.data.innertube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ForkArtistStatsTest {

    // The header's shape as a WEB_REMIX artist page sent it on 2026-11-28, trimmed.
    private val page = Json.parseToJsonElement(
        """
        {"header":{"musicImmersiveHeaderRenderer":{
          "title":{"runs":[{"text":"Bad Bunny"}]},
          "subscriptionButton":{"subscribeButtonRenderer":{
            "subscriberCountText":{"runs":[{"text":"53.4M"}]},
            "subscriberCountWithSubscribeText":{"runs":[{"text":"53.4M"}]},
            "subscribed":false,"channelId":"UCmBA_wu8xGg1OfOkfW13Q0Q"}},
          "monthlyListenerCount":{"runs":[{"text":"140M monthly audience"}]}
        }}}
        """,
    ).jsonObject

    @AfterTest
    fun reset() {
        ForkArtistStats.plainSubscriberCount = false
    }

    @Test
    fun `the PC reads today's subscriber count`() {
        ForkArtistStats.plainSubscriberCount = true
        val parsed = InnertubeParser.parseArtistPage(page)
        assertEquals("53.4M", parsed.subscriberCountText)
        assertEquals("140M monthly audience", parsed.monthlyListenerCount)
    }

    @Test
    fun `the phone's reading is unchanged`() {
        val parsed = InnertubeParser.parseArtistPage(page)
        assertNull(parsed.subscriberCountText)
        assertEquals("140M monthly audience", parsed.monthlyListenerCount)
    }
}
