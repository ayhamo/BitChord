package com.music.bitchord.data.spotify

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForkSpotifySyncTest {
    private var clock = 1_000_000L
    private fun api(http: ForkFakeHttp) = ForkSpotifyApi(http, ForkFakeTokens(), { clock }, { clock += it })

    // ---- Match judge

    private val alpha = ForkSpotifyTrackToMatch("Alpha", "Artist One", durationMs = 200_000)

    @Test
    fun theSameRecordingWithinThreeSecondsIsSure() {
        val r = ForkSpotifyJudge.judge(alpha, listOf(song("k", "Alpha (Karaoke Version)", "Sing King", "3:20"), song("va", "Alpha", "Artist One", "3:21")))
        assertEquals(ForkSpotifyMatchStatus.SURE, r.status)
        assertEquals("va", r.song!!.videoId)
    }

    @Test
    fun aLengthFurtherOffOrAnotherRemasterYearNeedsALook() {
        assertEquals(ForkSpotifyMatchStatus.REVIEW, ForkSpotifyJudge.judge(alpha, listOf(song("va", "Alpha", "Artist One", "3:28"))).status)
        val jude = ForkSpotifyTrackToMatch("Hey Jude - Remastered 2015", "The Beatles", durationMs = 425_000)
        val r = ForkSpotifyJudge.judge(jude, listOf(song("hj", "Hey Jude (Remastered 2009)", "The Beatles", "7:05")))
        assertEquals(ForkSpotifyMatchStatus.REVIEW, r.status)
    }

    @Test
    fun anotherArtistOrAKnockoffIsNone() {
        val r = ForkSpotifyJudge.judge(alpha, listOf(song("o", "Something Else", "Other"), song("k", "Alpha (Karaoke Version)", "Sing King")))
        assertEquals(ForkSpotifyMatchStatus.NONE, r.status)
        assertNull(r.song)
    }

    @Test
    fun isrcFirstThenTheBracketlessTitle(): Unit = runBlocking {
        val queries = ArrayList<String>()
        val withIsrc = alpha.copy(isrc = "USABC1234567")
        val r = ForkSpotifyJudge.match(withIsrc) { q -> queries += q; if (q == "USABC1234567") listOf(song("va", "Alpha", "Artist One", "3:20")) else emptyList() }
        assertEquals(ForkSpotifyMatchStatus.SURE, r.status)
        assertEquals(listOf("USABC1234567"), queries)

        queries.clear()
        val paniyon = ForkSpotifyTrackToMatch("Paniyon Sa (From \"Satyamev Jayate\")", "Atif Aslam")
        val plain = ForkSpotifyJudge.plainQuery(paniyon)
        val r2 = ForkSpotifyJudge.match(paniyon) { q -> queries += q; if (q == plain) listOf(song("p", "Paniyon Sa", "Atif Aslam", "4:00")) else emptyList() }
        assertEquals(ForkSpotifyMatchStatus.SURE, r2.status)
        assertEquals("p", r2.song!!.videoId)
        assertEquals(2, queries.size)
    }

    // ---- Likes

    /** A Spotify account whose Liked Songs and saves the test controls. */
    private class SpotifyAccount {
        val liked = LinkedHashMap<String, Pair<String, String>>() // uri id -> (track json, added_at)
        val saved = ArrayList<String>()
        val catalogue = HashMap<String, String>() // lower-case title word -> track json
        var savedAt = "2026-11-02T00:00:00Z"

        fun http() = ForkFakeHttp(handler = { method, url ->
            when {
                url.contains("/me/tracks") -> ok("""{"next":null,"items":[${liked.values.joinToString(",") { (t, at) -> """{"added_at":"$at","track":$t}""" }}]}""")
                url.contains("/search") -> {
                    val q = url.substringAfter("q=").substringBefore("&").lowercase()
                    val hits = catalogue.filterKeys { q.startsWith(it) }.values
                    ok("""{"tracks":{"items":[${hits.joinToString(",")}]}}""")
                }
                method == "PUT" && url.contains("/me/library") -> {
                    url.substringAfter("uris=").split(",").forEach { uri ->
                        saved += uri
                        val id = uri.removePrefix("spotify:track:")
                        liked[id] = catalogue.values.first { it.contains("\"$uri\"") } to savedAt
                    }
                    ok("")
                }
                else -> ForkSpotifyHttpResponse(404, "{}")
            }
        })
    }

    private fun likesSetup(): Triple<SpotifyAccount, ForkFakeHands, ForkSpotifyLikes> {
        val account = SpotifyAccount()
        account.liked["a"] = trackJson("a", "Alpha", "Artist One", 200_000) to "2026-11-01T00:00:00Z"
        account.catalogue["beta"] = trackJson("b", "Beta", "Artist Two", 180_000)
        val hands = ForkFakeHands(search = { q -> if (q.lowercase().contains("alpha")) listOf(song("va", "Alpha", "Artist One", "3:20")) else emptyList() })
        hands.liked += song("vb", "Beta", "Artist Two", "3:00")
        val a = api(account.http())
        val files = ForkFakeFiles()
        val cache = ForkSpotifyMatchCache(files, { hands.searchSongs(it) }, { clock }, { })
        return Triple(account, hands, ForkSpotifyLikes(a, hands, cache, files))
    }

    @Test
    fun eachLikeIsCarriedOnceAndNeverEchoed(): Unit = runBlocking {
        val (account, hands, likes) = likesSetup()
        assertEquals(ForkSpotifyLikesPlan.Counts(1, 1), likes.dryRun())

        val s1 = likes.sync(clock)
        assertEquals(listOf("va"), hands.likeCalls)
        assertEquals(listOf("spotify:track:b"), account.saved)
        assertEquals(1, s1.likedHere)
        assertEquals(1, s1.likedOnSpotify)
        assertEquals(ForkSpotifyLikesPlan.OURS, s1.seenHere["va"])

        // Both sides now hold both songs: nothing goes anywhere.
        val s2 = likes.sync(clock)
        assertEquals(listOf("va"), hands.likeCalls)
        assertEquals(listOf("spotify:track:b"), account.saved)
        assertEquals(1, s2.likedOnSpotify)

        // Unliked on Spotify: not carried (no unlike here), and not saved back to Spotify either.
        account.liked.remove("a")
        likes.sync(clock)
        assertEquals(listOf("spotify:track:b"), account.saved)
        assertTrue(hands.liked.any { it.videoId == "va" })
    }

    @Test
    fun aReLikeIsNewAndAnUnlikeIsNot() {
        val t = ForkSpotifyWebApiParse.track(kotlinx.serialization.json.Json.parseToJsonElement(trackJson("a", "Alpha", "One", 1000)))!!
        val seen = ForkSpotifyLikesState(seenSpotify = mapOf(t.uri to 100L))
        assertTrue(ForkSpotifyLikesPlan.plan(listOf(ForkSpotifySavedTrack(t, 100)), emptyList(), seen).toLikeHere.isEmpty())
        assertEquals(listOf(t), ForkSpotifyLikesPlan.plan(listOf(ForkSpotifySavedTrack(t, 200)), emptyList(), seen).toLikeHere)

        // Here: liked, seen, unliked (gone from the list at a run), liked again: new once more.
        val like = ForkSpotifyHereLike("v1", "Song", "Someone", 0)
        var state = ForkSpotifyLikesPlan.after(ForkSpotifyLikesState(), emptyList(), listOf(like), emptyList(), emptyList(), emptySet(), 1)
        assertTrue(ForkSpotifyLikesPlan.plan(emptyList(), listOf(like), state).toLikeOnSpotify.isEmpty())
        state = ForkSpotifyLikesPlan.after(state, emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), 2)
        assertEquals(listOf(like), ForkSpotifyLikesPlan.plan(emptyList(), listOf(like), state).toLikeOnSpotify)
        // A like this sync made itself is never taken for the listener's.
        val ours = state.copy(seenHere = mapOf("v1" to ForkSpotifyLikesPlan.OURS))
        assertTrue(ForkSpotifyLikesPlan.plan(emptyList(), listOf(like), ours).toLikeOnSpotify.isEmpty())
    }

    // ---- Playlist mirror

    private class PlaylistAccount {
        var snapshot = "s1"
        var name = "Road"
        var items = listOf("""{"item":${trackJson("a", "Alpha", "Artist One", 200_000)}}""", """{"track":${trackJson("g", "Gamma", "Artist One", 180_000)}}""")
        val itemReads = ArrayList<String>()

        fun http() = ForkFakeHttp(handler = { _, url ->
            when {
                url.contains("/me/playlists") -> ok(
                    """{"next":null,"items":[
                        {"id":"p1","name":"$name","owner":{"id":"me"},"snapshot_id":"$snapshot"},
                        {"id":"p2","name":"Lofi","owner":{"id":"lofi","display_name":"Lofi Girl"},"snapshot_id":"x"}]}""",
                )
                url.contains("/playlists/") && url.contains("/items") -> {
                    itemReads += url.substringAfter("/playlists/").substringBefore("/items")
                    ok("""{"next":null,"items":[${items.joinToString(",")}]}""")
                }
                else -> ForkSpotifyHttpResponse(404, "{}")
            }
        })
    }

    @Test
    fun mirrorCreatesReplacesAndADeletedCopyStaysDeleted(): Unit = runBlocking {
        val account = PlaylistAccount()
        val hands = ForkFakeHands(search = { q ->
            val l = q.lowercase()
            when {
                l.contains("alpha") -> listOf(song("va", "Alpha", "Artist One", "3:20"))
                l.contains("gamma") -> listOf(song("vg", "Gamma", "Artist One", "3:00"))
                else -> emptyList()
            }
        })
        val files = ForkFakeFiles()
        val cache = ForkSpotifyMatchCache(files, { hands.searchSongs(it) }, { clock }, { })
        val mirror = ForkSpotifyPlaylistMirror(api(account.http()), hands, cache, files)

        mirror.refreshAll("me", clock)
        assertEquals(listOf("yt1"), hands.created)
        assertEquals<List<String>?>(listOf("va", "vg"), hands.playlists["yt1"])
        assertEquals("Road", hands.names["yt1"])
        // The followed playlist is listed, never read or mirrored.
        assertEquals(listOf("p1"), account.itemReads)
        assertEquals(listOf("p2"), mirror.state().followed.map { it.id })

        // Unchanged snapshot: not read again, nothing rewritten.
        mirror.refreshAll("me", clock)
        assertEquals(listOf("p1"), account.itemReads)
        assertTrue(hands.removes.isEmpty())

        // Changed on Spotify: contents replaced and renamed.
        account.snapshot = "s2"
        account.name = "Road trip"
        account.items = listOf("""{"item":${trackJson("g", "Gamma", "Artist One", 180_000)}}""")
        mirror.refreshAll("me", clock)
        assertEquals<List<String>?>(listOf("vg"), hands.playlists["yt1"])
        assertEquals("Road trip", hands.names["yt1"])
        assertEquals(listOf("yt1" to "Road trip"), hands.renames)

        // Deleted on YouTube Music: stays deleted however Spotify changes.
        hands.playlists.remove("yt1")
        account.snapshot = "s3"
        mirror.refreshAll("me", clock)
        account.snapshot = "s4"
        mirror.refreshAll("me", clock)
        mirror.reapply()
        assertEquals(listOf("yt1"), hands.created)
        assertEquals(listOf("p1", "p1", "p1"), account.itemReads)
        assertTrue(mirror.state().entries.getValue("p1").deleted)
        assertTrue(mirror.mirroredIds().isEmpty())
    }

    // ---- Orchestrator

    @Test
    fun featuresStartOffAndRunOnlyWhenOn(): Unit = runBlocking {
        // Past a week since the epoch, so the top list counts as due on the first run.
        clock = 1_800_000_000_000L
        val http = ForkFakeHttp(handler = { _, url ->
            if (url.contains("recently-played")) ok("""{"items":[{"played_at":"2026-11-01T10:00:00Z","track":${trackJson("a", "Alpha", "One", 1000)}}]}""")
            else ok("""{"items":[]}""")
        })
        val kv = ForkFakeKv()
        val folded = ArrayList<ForkSpotifyPlay>()
        val sync = ForkSpotifySync(ForkFakeTokens(), kv, ForkFakeFiles(), ForkFakeHands(), { folded += it }, http, { clock }, { clock += it })
        ForkSpotifyFeature.entries.forEach { assertFalse(sync.isOn(it)) }
        sync.run(unmetered = true)
        assertTrue(http.requests.isEmpty())

        sync.setOn(ForkSpotifyFeature.RECENT, true)
        sync.setOn(ForkSpotifyFeature.TOP, true)
        val status = sync.run(unmetered = false)
        assertEquals(1, folded.size)
        assertEquals(6, http.requests.count { it.contains("/me/top/") })
        // Weekly: not again in the next run.
        sync.run(unmetered = false)
        assertEquals(6, http.requests.count { it.contains("/me/top/") })
        assertTrue(status.connected)
        assertNull(status.features.getValue(ForkSpotifyFeature.RECENT).lastError)
    }

    @Test
    fun connectChecksStateAndStoresTheAccount(): Unit = runBlocking {
        val tokens = ForkFakeTokens(null)
        val http = ForkFakeHttp(handler = { _, _ -> ok("""{"id":"u1","display_name":"Ayham"}""") })
        val kv = ForkFakeKv()
        val sync = ForkSpotifySync(tokens, kv, ForkFakeFiles(), ForkFakeHands(), { }, http, { clock }, { })
        val req = sync.beginConnect("0123456789abcdef0123456789abcdef")
        assertNull(sync.finishConnectFromRedirect("code=c&state=wrong"))
        assertFalse(sync.connected)
        val p = sync.finishConnectFromRedirect("code=c&state=${req.state}")!!
        assertEquals("Ayham", p.name)
        assertTrue(sync.connected)
        assertEquals("authorization_code", http.forms.single()["grant_type"])
        assertEquals(64, http.forms.single().getValue("code_verifier").length)
        assertEquals("Ayham", sync.status().userName)
    }
}
