package com.music.bitchord.data.spotify

import kotlinx.coroutines.runBlocking
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForkSpotifyWebApiTest {

    // ---- PKCE and OAuth

    @Test
    fun pkceHasTheRfcShape() {
        val v = ForkSpotifyPkce.verifier()
        assertEquals(64, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it in "-._~" })
        // RFC 7636 appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", ForkSpotifyPkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val state = ForkSpotifyPkce.state()
        assertEquals(16, Base64.getUrlDecoder().decode(state).size)
        assertTrue(ForkSpotifyPkce.state() != state)
    }

    @Test
    fun clientIdAndAuthorizeUrl() {
        assertTrue(ForkSpotifyOAuth.validClientId(" 0123456789abcdefABCDEF0123456789 "))
        assertFalse(ForkSpotifyOAuth.validClientId("0123456789abcdef"))
        assertFalse(ForkSpotifyOAuth.validClientId("0123456789abcdef0123456789abcdeg"))
        val url = ForkSpotifyOAuth.authorizeUrl("0123456789abcdef0123456789abcdef", "st", "ch")
        val q = ForkSpotifyOAuth.parseQuery(url.substringAfter('?'))
        assertEquals("http://127.0.0.1:43827/callback", q["redirect_uri"])
        assertEquals("S256", q["code_challenge_method"])
        assertEquals(6, q.getValue("scope").split(" ").size)
    }

    @Test
    fun callbackIsHeldToItsState() {
        assertEquals(ForkSpotifyOAuth.Callback.Code("c1"), ForkSpotifyOAuth.parseCallback("code=c1&state=abc", "abc"))
        assertEquals(ForkSpotifyOAuth.Callback.WrongState, ForkSpotifyOAuth.parseCallback("code=c1&state=abd", "abc"))
        assertEquals(ForkSpotifyOAuth.Callback.WrongState, ForkSpotifyOAuth.parseCallback("error=access_denied", "abc"))
        assertEquals(ForkSpotifyOAuth.Callback.Refused("access_denied"), ForkSpotifyOAuth.parseCallback("error=access_denied&state=abc", "abc"))
    }

    @Test
    fun tokensExpireEarlyAndKeepTheRefreshToken() {
        val t = ForkSpotifyOAuth.parseTokens("""{"access_token":"a","expires_in":3600}""", now = 1_000, keepRefresh = "r-old")
        assertEquals("r-old", t.refresh)
        assertEquals(1_000 + 3_540_000L, t.expiresAt)
        val t2 = ForkSpotifyOAuth.parseTokens("""{"access_token":"a","refresh_token":"r-new","expires_in":3600}""", 0, "r-old")
        assertEquals("r-new", t2.refresh)
    }

    // ---- API

    private var clock = 1_000_000L
    private fun api(http: ForkFakeHttp, tokens: ForkFakeTokens) = ForkSpotifyApi(http, tokens, { clock }, { clock += it })

    @Test
    fun anExpiredTokenIsRefreshedWithoutASecret(): Unit = runBlocking {
        val tokens = ForkFakeTokens(ForkSpotifyTokens("old", "r1", expiresAt = 0))
        val http = ForkFakeHttp(handler = { _, _ -> ok("""{"id":"u1","display_name":"Ayham"}""") })
        val p = api(http, tokens).me()
        assertEquals("Ayham", p.name)
        assertEquals("refresh_token", http.forms.single()["grant_type"])
        assertFalse("client_secret" in http.forms.single())
        assertEquals("access-2", http.bearers.single())
        assertEquals("r1", tokens.tokens!!.refresh)
    }

    @Test
    fun a401RefreshesOnceAndRetries(): Unit = runBlocking {
        val tokens = ForkFakeTokens()
        var calls = 0
        val http = ForkFakeHttp(handler = { _, _ -> if (calls++ == 0) ForkSpotifyHttpResponse(401, "{}") else ok("""{"id":"u1"}""") })
        assertEquals("u1", api(http, tokens).me().id)
        assertEquals(1, http.forms.size)
        assertEquals(listOf("access-1", "access-2"), http.bearers)
    }

    @Test
    fun aRefusedRefreshRevokes(): Unit = runBlocking {
        val tokens = ForkFakeTokens(ForkSpotifyTokens("old", "r1", 0))
        val http = ForkFakeHttp(token = { ForkSpotifyHttpResponse(400, """{"error":"invalid_grant"}""") })
        assertFailsWith<ForkSpotifyError.Revoked> { api(http, tokens).me() }
        assertTrue(tokens.revoked)
        // And stays so without asking again.
        assertFailsWith<ForkSpotifyError.Revoked> { api(http, tokens).me() }
        assertEquals(1, http.forms.size)
    }

    @Test
    fun a429QuietsEveryoneForRetryAfter(): Unit = runBlocking {
        val http = ForkFakeHttp(handler = { _, _ ->
            ForkSpotifyHttpResponse(429, """{"error":{"status":429,"reason":"QUOTA_EXCEEDED"}}""", "5")
        })
        val a = api(http, ForkFakeTokens())
        val e = assertFailsWith<ForkSpotifyError.RateLimited> { a.get("/me") }
        assertTrue(e.quota)
        assertEquals(5_000, e.retryAfterMs)
        assertEquals(clock + 5_000, a.quietUntil)
        assertFailsWith<ForkSpotifyError.RateLimited> { a.get("/me") }
        assertEquals(1, http.requests.size)
        assertEquals(60_000, ForkSpotifyApi.retryAfterMs(null))
        assertEquals(1_000, ForkSpotifyApi.retryAfterMs("0"))
        assertEquals(86_400_000, ForkSpotifyApi.retryAfterMs("9999999"))
    }

    @Test
    fun a403IsForbiddenAndRequestsAreSpaced(): Unit = runBlocking {
        val http = ForkFakeHttp(handler = { _, url ->
            if ("/items" in url) ForkSpotifyHttpResponse(403, """{"error":{"status":403,"message":"Forbidden"}}""") else ok("{}")
        })
        val a = api(http, ForkFakeTokens())
        val start = clock
        a.get("/me")
        a.get("/me")
        assertTrue(clock - start >= ForkSpotifyApi.GAP_MS)
        assertFailsWith<ForkSpotifyError.Forbidden> { a.get("/playlists/x/items") }
        assertFailsWith<IllegalArgumentException> { a.next("https://evil.example/v1/me") }
    }

    // ---- Parse

    @Test
    fun playlistItemsReadItemOrTrack() {
        val body = """{"total":4,"next":null,"items":[
            {"item":${trackJson("a", "Alpha", "One", 200000, "usabc1234567")}},
            {"track":${trackJson("g", "Gamma", "Two", 180000)}},
            {"is_local":true,"track":${trackJson("l", "Local", "Me", 1000)}},
            {"item":{"type":"episode","uri":"spotify:episode:e","name":"Ep"}}
        ]}"""
        val page = ForkSpotifyWebApiParse.playlistItems(body)
        assertEquals(4, page.items.size)
        assertEquals("Alpha", page.items[0]!!.title)
        assertEquals("USABC1234567", page.items[0]!!.isrc)
        assertEquals("Gamma", page.items[1]!!.title)
        assertNull(page.items[2])
        assertNull(page.items[3])
    }

    @Test
    fun playlistsCountFromItemsAndProfileFallsBackToId() {
        val p = ForkSpotifyWebApiParse.playlists(
            """{"items":[{"id":"p1","name":"Road","owner":{"id":"me"},"snapshot_id":"s1","items":{"total":7},"collaborative":false}],"next":null}""",
        ).items.single()
        assertEquals(7, p.total)
        assertEquals("me", p.ownerName)
        assertEquals("u1", ForkSpotifyWebApiParse.profile("""{"id":"u1","display_name":""}""").name)
        val recent = ForkSpotifyWebApiParse.recentlyPlayed(
            """{"items":[{"played_at":"2026-11-01T10:00:00Z","track":${trackJson("a", "Alpha", "One", 1)}}]}""",
        )
        assertEquals(java.time.Instant.parse("2026-11-01T10:00:00Z").toEpochMilli(), recent.single().playedAt)
    }

    // ---- Guard

    @Test
    fun fiveFailuresPauseADayAndSuccessClears() {
        var now = 0L
        val kv = ForkFakeKv()
        val g = ForkSpotifyGuard(kv, ForkSpotifyFeature.LIKES, { now })
        repeat(4) { assertFalse(g.failed(ForkSpotifyError.Unavailable(500, "x"))) }
        assertEquals(ForkSpotifyGuard.State.NOT_ANSWERING, g.state())
        g.succeeded()
        assertEquals(0, g.failures)
        repeat(4) { g.failed(ForkSpotifyError.Unavailable(500, "x")) }
        assertTrue(g.failed(ForkSpotifyError.Unavailable(500, "x")))
        assertFalse(g.mayRun())
        assertEquals(ForkSpotifyGuard.DAY_MS, g.pausedUntil)
        now = ForkSpotifyGuard.DAY_MS
        assertTrue(g.mayRun())
        // Other features keep running.
        assertTrue(ForkSpotifyGuard(kv, ForkSpotifyFeature.RECENT, { 0 }).mayRun())
    }

    @Test
    fun a429PausesUntilRetryAfter() {
        val g = ForkSpotifyGuard(ForkFakeKv(), ForkSpotifyFeature.TOP, { 100 })
        assertTrue(g.failed(ForkSpotifyError.RateLimited(30_000, false)))
        assertEquals(30_100, g.pausedUntil)
        assertEquals(0, g.failures)
        g.succeeded()
        assertTrue(g.mayRun())
    }

    // ---- Recent

    @Test
    fun recentPlaysAreHandedOverOnce(): Unit = runBlocking {
        var body = """{"items":[
            {"played_at":"2026-11-01T10:05:00Z","track":${trackJson("b", "Beta", "Two", 1000)}},
            {"played_at":"2026-11-01T10:00:00Z","track":${trackJson("a", "Alpha", "One", 1000)}}
        ]}"""
        val http = ForkFakeHttp(handler = { _, _ -> ok(body) })
        val kv = ForkFakeKv()
        val recent = ForkSpotifyRecent(api(http, ForkFakeTokens()), kv)
        val folded = ArrayList<ForkSpotifyPlay>()
        assertEquals(listOf("Alpha", "Beta"), recent.sync { folded += it }.map { it.title })
        assertTrue(recent.sync { folded += it }.isEmpty())
        body = """{"items":[
            {"played_at":"2026-11-01T11:00:00Z","track":${trackJson("c", "Gamma", "Three", 1000)}},
            {"played_at":"2026-11-01T10:05:00Z","track":${trackJson("b", "Beta", "Two", 1000)}}
        ]}"""
        assertEquals(listOf("Gamma"), recent.sync { folded += it }.map { it.title })
        assertEquals(3, folded.size)
        // A fold that fails leaves the cursor, so the plays come again.
        val cursor = recent.cursor
        body = """{"items":[{"played_at":"2026-11-01T12:00:00Z","track":${trackJson("d", "Delta", "Four", 1000)}}]}"""
        runCatching { recent.sync { error("stats unavailable") } }
        assertEquals(cursor, recent.cursor)
        assertEquals(listOf("Delta"), recent.sync { }.map { it.title })
    }
}
