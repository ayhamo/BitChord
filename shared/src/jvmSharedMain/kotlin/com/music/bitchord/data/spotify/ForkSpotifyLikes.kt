package com.music.bitchord.data.spotify

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A song liked on the YouTube Music account, as the likes' sync sees it. YouTube gives no like time: [likedAt] is 0. */
data class ForkSpotifyHereLike(val videoId: String, val title: String, val artist: String, val durationMs: Long, val likedAt: Long = 0) {
    val key: String get() = ForkSpotifyKeys.songKey(title, artist)

    companion object {
        fun of(s: Song) = ForkSpotifyHereLike(
            s.videoId, s.title, s.artists.firstOrNull()?.name ?: s.artist,
            (com.music.bitchord.data.sources.TrackMatcher.secondsOf(s.durationText) ?: 0) * 1000L,
        )
    }
}

/**
 * What the likes' sync has seen of both sides, so each like is carried over once and never back (Prism's
 * `SpotifyLikes.kt:26-44`). A like is new on its side when it wasn't seen before, or was liked again since. Likes this
 * sync made itself are stamped [ForkSpotifyLikesPlan.OURS] until seen, so they never count as the listener's own.
 *
 * YouTube Music has no like time, so a re-like there is noticed the Prism way regardless: a song unliked drops out of
 * [seenHere] at the next run, and when it is liked again it is unseen, so new.
 */
@Serializable
data class ForkSpotifyLikesState(
    /** Spotify's Liked Songs by URI -> when they were liked, as last seen. */
    val seenSpotify: Map<String, Long> = emptyMap(),
    /** The account's liked songs by video id -> like time (0), as last seen. */
    val seenHere: Map<String, Long> = emptyMap(),
    /** Spotify likes waiting for their YouTube Music match (URI -> song key) before they're liked here. */
    val waitingHere: Map<String, String> = emptyMap(),
    /** Video id -> the Spotify track it is. */
    val links: Map<String, String> = emptyMap(),
    /** Likes here Spotify's search found nothing sure for. */
    val notOnSpotify: Set<String> = emptySet(),
    val lastRun: Long = 0,
    val likedHere: Int = 0,
    val likedOnSpotify: Int = 0,
)

/**
 * The likes' plan, worked out without Spotify or YouTube (Prism's `LikesPlan`, `SpotifyLikes.kt:51-115`). It never
 * takes a like away on either side: unlikes aren't carried over, and a like the listener took away isn't put back,
 * because it was already seen.
 */
object ForkSpotifyLikesPlan {
    const val OURS = -1L

    data class Counts(val toLikeHere: Int, val toLikeOnSpotify: Int)

    fun isNew(seen: Long?, at: Long): Boolean = seen == null || (seen != OURS && at > seen)

    /** Before the switch is on: how many songs each side would get (the same song liked on both counts nowhere). */
    fun dryRun(spotify: List<ForkSpotifySavedTrack>, here: List<ForkSpotifyHereLike>): Counts {
        val hereKeys = here.map { it.key }.toSet()
        val spotifyKeys = spotify.map { ForkSpotifyKeys.key(it.track) }.toSet()
        return Counts(spotifyKeys.count { it !in hereKeys }, here.map { it.key }.distinct().count { it !in spotifyKeys })
    }

    data class Plan(val toLikeHere: List<ForkSpotifyWebTrack>, val toLikeOnSpotify: List<ForkSpotifyHereLike>)

    fun plan(spotify: List<ForkSpotifySavedTrack>, here: List<ForkSpotifyHereLike>, state: ForkSpotifyLikesState): Plan {
        val hereKeys = here.map { it.key }.toSet()
        val spotifyKeys = spotify.map { ForkSpotifyKeys.key(it.track) }.toSet()
        val spotifyUris = spotify.map { it.track.uri }.toSet()
        val toHere = spotify.filter { s ->
            isNew(state.seenSpotify[s.track.uri], s.addedAt) && ForkSpotifyKeys.key(s.track) !in hereKeys && s.track.uri !in state.waitingHere
        }.map { it.track }.distinctBy { ForkSpotifyKeys.key(it) }
        val toSpotify = here.filter { p ->
            isNew(state.seenHere[p.videoId], p.likedAt) && p.key !in spotifyKeys && state.links[p.videoId] !in spotifyUris
        }.distinctBy { it.key }
        return Plan(toHere, toSpotify)
    }

    /**
     * The state after a run: both sides seen as they are now, this run's own likes stamped [OURS], and the likes here
     * not looked up yet ([unprocessed]) left unseen so the next run takes them.
     */
    fun after(
        state: ForkSpotifyLikesState, spotify: List<ForkSpotifySavedTrack>, here: List<ForkSpotifyHereLike>,
        likedHere: Collection<String>, likedOnSpotify: Collection<String>, unprocessed: Set<String>, now: Long,
    ): ForkSpotifyLikesState {
        val seenS = spotify.associate { it.track.uri to it.addedAt }.toMutableMap()
        likedOnSpotify.forEach { if (it !in seenS) seenS[it] = OURS }
        val seenH = here.filter { it.videoId !in unprocessed }.associate { it.videoId to it.likedAt }.toMutableMap()
        likedHere.forEach { seenH[it] = OURS }
        return state.copy(seenSpotify = seenS, seenHere = seenH, lastRun = now)
    }
}

/**
 * "Liked songs both ways" (Prism 1.8.1, `SpotifyLikes.kt:122-241`), with "here" being the YouTube Music account's
 * liked songs. Off unless the listener turns it on after seeing [dryRun]'s counts.
 *
 * - Spotify -> here: Liked Songs (GET /me/tracks, paged up to [MAX_LIKES]) not liked here are matched through
 *   [ForkSpotifyMatchCache] ([AT_ONCE] a run, [GAP_MS] apart) and rated LIKE once surely matched.
 * - Here -> Spotify: [SEARCHES_PER_RUN] likes a run searched on Spotify (`"<core title> artist:<main artist>"`, 5
 *   results), only a SURE judge saved, through PUT /me/library?uris= in batches of [SAVE_BATCH] (the February 2026
 *   library endpoint; Development Mode apps still may write the owner's own library).
 *
 * [ForkSpotifyLikesPlan] keeps it from going round in circles. State lives in [FILE] through [ForkSpotifyFiles].
 */
class ForkSpotifyLikes(
    private val api: ForkSpotifyApi,
    private val hands: ForkSpotifyYtHands,
    private val cache: ForkSpotifyMatchCache,
    private val files: ForkSpotifyFiles,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    fun state(): ForkSpotifyLikesState =
        files.read(FILE)?.let { runCatching { json.decodeFromString(ForkSpotifyLikesState.serializer(), it) }.getOrNull() } ?: ForkSpotifyLikesState()

    private fun save(s: ForkSpotifyLikesState) = files.write(FILE, json.encodeToString(ForkSpotifyLikesState.serializer(), s))

    fun forget() = files.delete(FILE)

    /** Song keys still waiting for a match (so a UI can show them as "being found"). */
    fun waitingKeys(): Set<String> = state().waitingHere.values.toSet()

    /** Spotify's Liked Songs, page by page, up to [MAX_LIKES]. */
    suspend fun spotifyLikes(): List<ForkSpotifySavedTrack> {
        val out = ArrayList<ForkSpotifySavedTrack>()
        var page = ForkSpotifyWebApiParse.savedTracks(api.get("/me/tracks", mapOf("limit" to "50")))
        out += page.items
        while (page.next != null && out.size < MAX_LIKES) {
            page = ForkSpotifyWebApiParse.savedTracks(api.next(page.next!!))
            out += page.items
        }
        return out.take(MAX_LIKES)
    }

    suspend fun hereLikes(): List<ForkSpotifyHereLike> = hands.likedSongs().filter { !it.isVideo && it.localUri == null }.map(ForkSpotifyHereLike::of)

    /** The counts shown before turning it on. */
    suspend fun dryRun(): ForkSpotifyLikesPlan.Counts = ForkSpotifyLikesPlan.dryRun(spotifyLikes(), hereLikes())

    /** One full run both ways. */
    suspend fun sync(now: Long): ForkSpotifyLikesState = lock.withLock {
        val spotify = spotifyLikes()
        val here = hereLikes()
        val start = state()
        val plan = ForkSpotifyLikesPlan.plan(spotify, here, start)

        // Spotify -> here: lined up for matching, liked once matched (some matched now). A waiting like no longer in
        // Spotify's Liked Songs is dropped, so a song unliked there before its match arrived is never liked here days
        // later (audit 2026-11-28 #10). Only a full read can tell; [placeMatched] between them can't.
        cache.remember(plan.toLikeHere)
        val spotifyUris = spotify.map { it.track.uri }.toSet()
        val waiting = start.waitingHere.filterKeys { it in spotifyUris } + plan.toLikeHere.associate { it.uri to ForkSpotifyKeys.key(it) }
        cache.matchPending(waiting.values, AT_ONCE, GAP_MS)
        val placed = likeMatched(waiting, here.map { it.videoId }.toSet())
        // Saved now (audit 2026-11-28 #11): a 429 or a failed save further on would otherwise lose the stamps of the
        // songs just liked here, and the next run would take them for the listener's own new likes and save them to
        // Spotify (perhaps as another version).
        var state = start.copy(
            waitingHere = placed.stillWaiting, links = start.links + placed.links, likedHere = start.likedHere + placed.liked.size,
            seenHere = start.seenHere + placed.liked.associateWith { ForkSpotifyLikesPlan.OURS },
        )
        save(state)

        // Here -> Spotify: a few searches a run; sure ones saved.
        val links = state.links.toMutableMap()
        val found = ArrayList<String>()
        val searched = HashSet<String>()
        val notFound = state.notOnSpotify.toMutableSet()
        for (p in plan.toLikeOnSpotify.take(SEARCHES_PER_RUN)) {
            val q = "${ForkSpotifyKeys.core(p.title)} artist:${ForkSpotifyKeys.mainArtist(p.artist)}"
            val hits = try {
                ForkSpotifyWebApiParse.searchTracks(api.get("/search", mapOf("q" to q, "type" to "track", "limit" to "5")))
            } catch (e: ForkSpotifyError) {
                if (e is ForkSpotifyError.RateLimited || e is ForkSpotifyError.Revoked || e is ForkSpotifyError.NotConnected) throw e
                // Not searched (a 5xx or 403 is no answer): left unseen for the next run, never noted as "not on
                // Spotify" (audit 2026-11-28 #5).
                continue
            }
            searched += p.videoId
            val r = ForkSpotifyJudge.judge(ForkSpotifyTrackToMatch(p.title, p.artist, durationMs = p.durationMs), ForkSpotifyJudge.asSongs(hits))
            val uri = r.song?.videoId?.takeIf { r.status == ForkSpotifyMatchStatus.SURE }
            if (uri == null) notFound += p.videoId else { found += uri; links[p.videoId] = uri; notFound -= p.videoId }
        }
        // Each saved batch's links are kept at once: the song is then known to be on Spotify even if a later batch fails.
        val byUri = links.entries.groupBy({ it.value }, { it.key })
        for (batch in found.distinct().chunked(SAVE_BATCH)) {
            api.put("/me/library", mapOf("uris" to batch.joinToString(",")))
            state = state.copy(links = state.links + batch.flatMap { uri -> byUri[uri].orEmpty().map { it to uri } })
            save(state)
        }
        val unprocessed = plan.toLikeOnSpotify.map { it.videoId }.toSet() - searched
        state = ForkSpotifyLikesPlan.after(start, spotify, here, placed.liked, found, unprocessed, now).copy(
            waitingHere = placed.stillWaiting, links = links, notOnSpotify = notFound,
            likedHere = start.likedHere + placed.liked.size, likedOnSpotify = start.likedOnSpotify + found.distinct().size,
        )
        save(state)
        state
    }

    private class Placed(val liked: List<String>, val stillWaiting: Map<String, String>, val links: Map<String, String>)

    /** Likes here what [waiting] has surely matched; what stays waiting (not matched yet, or only "review"). */
    private suspend fun likeMatched(waiting: Map<String, String>, hereIds: Set<String>): Placed {
        val matched = cache.matched(waiting.values)
        val toLike = waiting.values.mapNotNull { matched[it] }.distinct().filter { it !in hereIds }
        val liked = ArrayList<String>()
        for (id in toLike) {
            try {
                hands.like(id)
                liked += id
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                // Stays waiting: tried again next run.
            }
        }
        val failed = toLike.toSet() - liked.toSet()
        // Waiting no more: liked (or already liked here). A key the cache lost is dropped too.
        val stillWaiting = waiting.filter { (_, key) -> (key !in matched || matched[key] in failed) && cache.get(key) != null }
        val links = waiting.mapNotNull { (uri, key) -> matched[key]?.takeIf { it !in failed }?.let { it to uri } }.toMap()
        return Placed(liked, stillWaiting, links)
    }

    /**
     * The Spotify likes matched since the last run are liked here now, without asking Spotify anything (Prism 1.8.7.5
     * `placeMatched`). Matches a few more first. Returns how many were liked.
     */
    suspend fun placeMatched(matchBudget: Int = AT_ONCE): Int = lock.withLock {
        val state = state()
        val waiting = state.waitingHere
        if (waiting.isEmpty()) return@withLock 0
        if (matchBudget > 0) cache.matchPending(waiting.values, matchBudget, GAP_MS)
        val placed = likeMatched(waiting, hereLikes().map { it.videoId }.toSet())
        if (placed.liked.isEmpty() && placed.stillWaiting.size == waiting.size) return@withLock 0
        // Stamped as this sync's own doing, so they are never sent back to Spotify as new likes.
        save(state.copy(
            waitingHere = placed.stillWaiting, links = state.links + placed.links, likedHere = state.likedHere + placed.liked.size,
            seenHere = state.seenHere + placed.liked.associateWith { ForkSpotifyLikesPlan.OURS },
        ))
        placed.liked.size
    }

    companion object {
        const val FILE = "spotify_likes.json"
        const val MAX_LIKES = 5_000
        const val SEARCHES_PER_RUN = 60
        const val AT_ONCE = 25
        /** Spotify's most per save (PUT /me/library). */
        const val SAVE_BATCH = 40
        const val GAP_MS = 400L
    }
}
