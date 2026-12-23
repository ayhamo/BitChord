package com.music.bitchord.data.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Spotify fixes of audit 2026-11-28 (items 2-8, 10-12), one test or more each. */
class ForkSpotifyAuditFixesTest {
    private var clock = 1_000_000L
    private fun api(http: ForkSpotifyHttp, tokens: ForkSpotifyTokenStore = ForkFakeTokens()) = ForkSpotifyApi(http, tokens, { clock }, { clock += it })

    // ---- #2: a copy is gone only on evidence

    @Test
    fun aJustMadeCopyIsNeverGoneAndAnEmptyPlaylistListIsNoEvidence(): Unit = runBlocking {
        val check = ForkSpotifyCopyCheck { clock }
        check.made("ytNew")
        // Read empty and not listed yet by the lagging library feed: still there.
        assertEquals(emptyList(), check.entries("ytNew", Result.success(emptyList())) { listOf("other") })
        assertFailsWith<IOException> { check.entries("VLytNew", Result.failure(IOException("browse"))) { listOf("other") } }
        // Past the window, not listed by a feed that did load: gone.
        clock += ForkSpotifyCopyCheck.YOUNG_MS
        assertNull(check.entries("ytNew", Result.success(emptyList())) { listOf("other") })
        // Listed (with or without "VL"): an empty read is an empty copy, a failed one a throw.
        assertEquals(emptyList(), check.entries("ytOld", Result.success(emptyList())) { listOf("VLytOld") })
        assertFailsWith<IOException> { check.entries("ytOld", Result.failure(IOException("browse"))) { listOf("ytOld") } }
        // No playlists listed at all: a feed that didn't load, not every copy deleted.
        assertFailsWith<IllegalStateException> { check.entries("ytOld", Result.success(emptyList())) { emptyList() } }
        // A read with songs needs no list.
        assertEquals(listOf("v"), check.entries("ytOld", Result.success(listOf(song("v", "v", "x")))) { error("not asked") }!!.map { it.videoId })
    }

    // ---- #3, #12: the mirror's state on disk while it runs

    private class Playlists {
        var snapshots = mutableMapOf("p1" to "s1", "p3" to "s1")
        var items = mutableMapOf(
            "p1" to listOf(trackJson("a", "Alpha", "Artist One", 200_000), trackJson("g", "Gamma", "Artist One", 180_000)),
            "p3" to listOf(trackJson("a", "Alpha", "Artist One", 200_000)),
        )
        val itemReads = ArrayList<String>()
        var tooMany: String? = null

        fun http() = ForkFakeHttp(handler = { _, url ->
            when {
                url.contains("/me/playlists") -> ok(
                    """{"next":null,"items":[${snapshots.entries.joinToString(",") { (id, s) -> """{"id":"$id","name":"N$id","owner":{"id":"me"},"snapshot_id":"$s"}""" }}]}""",
                )
                url.contains("/items") -> {
                    val id = url.substringAfter("/playlists/").substringBefore("/items")
                    if (id == tooMany) { tooMany = null; ForkSpotifyHttpResponse(429, "{}") }
                    else {
                        itemReads += id
                        ok("""{"next":null,"items":[${items.getValue(id).joinToString(",") { """{"item":$it}""" }}]}""")
                    }
                }
                else -> ForkSpotifyHttpResponse(404, "{}")
            }
        })
    }

    private fun mirrorHands() = ForkFakeHands(search = { q ->
        val l = q.lowercase()
        when {
            l.contains("alpha") -> listOf(song("va", "Alpha", "Artist One", "3:20"))
            l.contains("gamma") -> listOf(song("vg", "Gamma", "Artist One", "3:00"))
            else -> emptyList()
        }
    })

    private fun mirror(account: Playlists, hands: ForkFakeHands, files: ForkFakeFiles = ForkFakeFiles()): ForkSpotifyPlaylistMirror {
        val cache = ForkSpotifyMatchCache(files, { hands.searchSongs(it) }, { clock }, { })
        return ForkSpotifyPlaylistMirror(api(account.http()), hands, cache, files)
    }

    @Test
    fun aCopyMadeBeforeTheRunStopsIsKeptAndNotMadeAgain(): Unit = runBlocking {
        val account = Playlists()
        val hands = mirrorHands()
        hands.throwOnCreate = "yt2" to CancellationException("worker stopped")
        val files = ForkFakeFiles()
        val m = mirror(account, hands, files)
        assertFailsWith<CancellationException> { m.refreshAll("me", clock) }
        assertEquals("yt1", m.state().entries.getValue("p1").ytPlaylistId)

        m.refreshAll("me", clock)
        // p1's copy is not made a second time; only p3 gets its copy now.
        assertEquals(listOf("yt1", "yt3"), hands.created)
        assertEquals(listOf("p1", "p3"), account.itemReads)
    }

    @Test
    fun aRateLimitHalfwayKeepsThePlaylistsAlreadyRead(): Unit = runBlocking {
        val account = Playlists()
        account.tooMany = "p3"
        val m = mirror(account, mirrorHands())
        assertFailsWith<ForkSpotifyError.RateLimited> { m.refreshAll("me", clock) }
        val p1 = m.state().entries.getValue("p1")
        assertTrue(p1.readAt > 0)
        assertEquals(2, p1.trackKeys.size)
        // The list's time stays old, so the next run is a full one; p1 isn't read again.
        assertEquals(0L, m.state().listedAt)
        clock += 61_000
        m.refreshAll("me", clock)
        assertEquals(listOf("p1", "p3"), account.itemReads)
    }

    @Test
    fun aFailedAddAfterTheCopyWasEmptiedIsRefilledByTheNextReapply(): Unit = runBlocking {
        val account = Playlists()
        account.snapshots.remove("p3")
        val hands = mirrorHands()
        val m = mirror(account, hands)
        m.refreshAll("me", clock)
        assertEquals<List<String>?>(listOf("va", "vg"), hands.playlists["yt1"])

        // Reordered on Spotify: replaced (remove all, add all), and the add fails.
        account.snapshots["p1"] = "s2"
        account.items["p1"] = account.items.getValue("p1").reversed()
        hands.addFails = IOException("add refused")
        m.refreshAll("me", clock)
        assertEquals<List<String>?>(emptyList(), hands.playlists["yt1"])
        val e = m.state().entries.getValue("p1")
        assertEquals(emptyList(), e.written)
        assertNotNull(e.lastError)

        hands.addFails = null
        m.reapply()
        assertEquals<List<String>?>(listOf("vg", "va"), hands.playlists["yt1"])
    }

    // ---- #5, #10, #11: likes

    private class Liked {
        val liked = LinkedHashMap<String, String>() // uri id -> track json
        val saved = ArrayList<String>()
        val catalogue = HashMap<String, String>()
        var searchFails = 0
        var putFails = false

        fun http() = ForkFakeHttp(handler = { method, url ->
            when {
                url.contains("/me/tracks") -> ok("""{"next":null,"items":[${liked.values.joinToString(",") { """{"added_at":"2026-11-01T00:00:00Z","track":$it}""" }}]}""")
                url.contains("/search") -> if (searchFails > 0) { searchFails--; ForkSpotifyHttpResponse(502, "{}") } else {
                    val q = url.substringAfter("q=").substringBefore("&").lowercase()
                    ok("""{"tracks":{"items":[${catalogue.filterKeys { q.startsWith(it) }.values.joinToString(",")}]}}""")
                }
                method == "PUT" && url.contains("/me/library") ->
                    if (putFails) ForkSpotifyHttpResponse(500, "{}") else { saved += url.substringAfter("uris=").split(","); ok("") }
                else -> ForkSpotifyHttpResponse(404, "{}")
            }
        })
    }

    private fun likes(account: Liked, hands: ForkFakeHands, files: ForkFakeFiles = ForkFakeFiles()): Pair<ForkSpotifyLikes, ForkSpotifyMatchCache> {
        val cache = ForkSpotifyMatchCache(files, { hands.searchSongs(it) }, { clock }, { })
        return ForkSpotifyLikes(api(account.http()), hands, cache, files) to cache
    }

    @Test
    fun aSearchSpotifyDidNotAnswerIsAskedAgainNextRun(): Unit = runBlocking {
        val account = Liked()
        account.catalogue["beta"] = trackJson("b", "Beta", "Artist Two", 180_000)
        account.searchFails = 1
        val hands = ForkFakeHands()
        hands.liked += song("vb", "Beta", "Artist Two", "3:00")
        val (l, _) = likes(account, hands)

        val s1 = l.sync(clock)
        assertTrue(account.saved.isEmpty())
        assertFalse("vb" in s1.notOnSpotify)
        assertNull(s1.seenHere["vb"])

        l.sync(clock)
        assertEquals(listOf("spotify:track:b"), account.saved)
    }

    @Test
    fun aLikeTakenBackOnSpotifyBeforeItsMatchIsNeverLikedHere(): Unit = runBlocking {
        val account = Liked()
        val alpha = trackJson("a", "Alpha", "Artist One", 200_000)
        account.liked["a"] = alpha
        val hands = ForkFakeHands() // nothing found yet: it waits
        val (l, cache) = likes(account, hands)
        assertEquals(1, l.sync(clock).waitingHere.size)

        account.liked.remove("a")
        cache.pick(ForkSpotifyKeys.songKey("Alpha", "Artist One"), "va")
        val s = l.sync(clock)
        assertTrue(hands.likeCalls.isEmpty())
        assertTrue(s.waitingHere.isEmpty())
    }

    @Test
    fun songsLikedHereAreStampedOursEvenWhenTheSaveToSpotifyFails(): Unit = runBlocking {
        val account = Liked()
        account.liked["a"] = trackJson("a", "Alpha", "Artist One", 200_000)
        account.catalogue["beta"] = trackJson("b", "Beta", "Artist Two", 180_000)
        account.putFails = true
        val hands = ForkFakeHands(search = { q -> if (q.lowercase().contains("alpha")) listOf(song("va", "Alpha", "Artist One", "3:20")) else emptyList() })
        hands.liked += song("vb", "Beta", "Artist Two", "3:00")
        val (l, _) = likes(account, hands)

        assertFailsWith<ForkSpotifyError.Unavailable> { l.sync(clock) }
        assertEquals(listOf("va"), hands.likeCalls)
        val s = l.state()
        assertEquals(ForkSpotifyLikesPlan.OURS, s.seenHere["va"])
        assertTrue(s.waitingHere.isEmpty())
        assertEquals(1, s.likedHere)

        // Next run: "va" is not taken for the listener's own new like.
        account.putFails = false
        l.sync(clock)
        assertEquals(listOf("spotify:track:b"), account.saved)
    }

    // ---- #4, #6, #7: the connection

    private fun connect(sync: ForkSpotifySync): ForkSpotifyProfile = runBlocking {
        val req = sync.beginConnect("0123456789abcdef0123456789abcdef")
        sync.finishConnectFromRedirect("code=c&state=${req.state}")!!
    }

    @Test
    fun aDisconnectKeepsTheDataForTheSameAccountAndAnotherAccountForgetsIt() {
        var me = "u1"
        val http = ForkFakeHttp(handler = { _, _ -> ok("""{"id":"$me","display_name":"Listener"}""") })
        val files = ForkFakeFiles()
        val sync = ForkSpotifySync(ForkFakeTokens(null), ForkFakeKv(), files, ForkFakeHands(), { }, http, { clock }, { })
        connect(sync)
        files.write(ForkSpotifyPlaylistMirror.FILE, """{"entries":{}}""")

        sync.disconnect()
        assertFalse(sync.connected)
        connect(sync)
        assertNotNull(files.read(ForkSpotifyPlaylistMirror.FILE))

        sync.disconnect()
        me = "u2"
        connect(sync)
        assertNull(files.read(ForkSpotifyPlaylistMirror.FILE))
    }

    @Test
    fun anotherYouTubeAccountStopsThePlaylistsUntilTurnedOffAndOn(): Unit = runBlocking {
        val http = ForkFakeHttp(handler = { _, url -> if (url.contains("/me/playlists")) ok("""{"next":null,"items":[]}""") else ok("{}") })
        val hands = ForkFakeHands()
        hands.account = "channel-A"
        val sync = ForkSpotifySync(ForkFakeTokens(), ForkFakeKv(), ForkFakeFiles(), hands, { }, http, { clock }, { })
        sync.setOn(ForkSpotifyFeature.PLAYLISTS, true)
        sync.runFeature(ForkSpotifyFeature.PLAYLISTS)
        assertNull(sync.status().features.getValue(ForkSpotifyFeature.PLAYLISTS).lastError)
        val reads = http.requests.size

        hands.account = "channel-B"
        sync.runFeature(ForkSpotifyFeature.PLAYLISTS)
        val f = sync.status().features.getValue(ForkSpotifyFeature.PLAYLISTS)
        assertEquals(ForkSpotifyError.OTHER_YT_ACCOUNT, f.lastError)
        assertEquals(ForkSpotifyGuard.State.OK, f.state)
        assertEquals(reads, http.requests.size)

        // Back on the first account: runs again.
        hands.account = "channel-A"
        sync.runFeature(ForkSpotifyFeature.PLAYLISTS)
        assertNull(sync.status().features.getValue(ForkSpotifyFeature.PLAYLISTS).lastError)

        // Turned off and on while on the other one: starts over there.
        hands.account = "channel-B"
        sync.runFeature(ForkSpotifyFeature.PLAYLISTS)
        sync.setOn(ForkSpotifyFeature.PLAYLISTS, false)
        sync.setOn(ForkSpotifyFeature.PLAYLISTS, true)
        sync.runFeature(ForkSpotifyFeature.PLAYLISTS)
        assertNull(sync.status().features.getValue(ForkSpotifyFeature.PLAYLISTS).lastError)
    }

    @Test
    fun aSignInWhoseAccountCanNotBeReadLeavesNothingConnected(): Unit = runBlocking {
        val tokens = ForkFakeTokens(null)
        val before = tokens.clientId
        val http = ForkFakeHttp(handler = { _, _ -> ForkSpotifyHttpResponse(403, """{"error":{"message":"not a user of this app"}}""") })
        val sync = ForkSpotifySync(tokens, ForkFakeKv(), ForkFakeFiles(), ForkFakeHands(), { }, http, { clock }, { })
        val req = sync.beginConnect("fedcba9876543210fedcba9876543210")
        assertFailsWith<ForkSpotifyError.Forbidden> { sync.finishConnectFromRedirect("code=c&state=${req.state}") }
        assertNull(tokens.tokens)
        assertEquals(before, tokens.clientId)
        assertFalse(sync.connected)
        assertNull(sync.userId)
    }

    // ---- #8: a refresh is never dropped halfway

    @Test
    fun aRefreshCancelledWhileSentStillKeepsTheRotatedToken(): Unit = runBlocking {
        val tokens = ForkFakeTokens(ForkSpotifyTokens("old", "refresh-1", 0))
        val answer = CompletableDeferred<ForkSpotifyHttpResponse>()
        val sent = CompletableDeferred<Unit>()
        val http = object : ForkSpotifyHttp {
            override suspend fun postForm(url: String, form: Map<String, String>): ForkSpotifyHttpResponse {
                sent.complete(Unit)
                return answer.await()
            }
            override suspend fun request(method: String, url: String, bearer: String) = ok("""{"id":"u1"}""")
        }
        val a = api(http, tokens)
        val job = launch { runCatching { a.get("/me") } }
        sent.await()
        job.cancel()
        yield()
        answer.complete(ok("""{"access_token":"new","refresh_token":"refresh-2","expires_in":3600}"""))
        job.join()
        assertEquals("refresh-2", tokens.tokens?.refresh)
        assertEquals("new", tokens.tokens?.access)
    }
}
