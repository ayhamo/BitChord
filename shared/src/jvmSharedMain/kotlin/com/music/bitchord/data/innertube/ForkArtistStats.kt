package com.music.bitchord.data.innertube

/**
 * Fork: the artist header's subscriber count as YouTube Music sends it now, read on the PC only.
 *
 * Why (PC check 2026-11-28, the Revived artist page's stat chips): `InnertubeParser.subscriberCount`
 * reads `subscriptionButton2.subscriberCountWithSubscribeText` or `subscriptionButton`'s
 * `longSubscriberCountText` / `shortSubscriberCountText`. A WEB_REMIX artist page fetched that day
 * (Bad Bunny's) has only `subscriptionButton.subscribeButtonRenderer.subscriberCountText` ("53.4M")
 * and `subscriberCountWithSubscribeText`, so the count was always null and the subscribers chip
 * never drew; "monthly listeners" (`monthlyListenerCount`, now worded "140M monthly audience") was
 * still read.
 *
 * Off unless the PC app turns it on at start (desktop `Main.kt`): the phone's artist header shows
 * the same field, and the phone must stay as it is.
 */
object ForkArtistStats {
    @Volatile
    var plainSubscriberCount: Boolean = false
}
