package com.music.bitchord.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Audit 2026-11-28 #13: the Spotify refresh token is never written in plain text on Windows. */
class ForkSpotifyWebStoreTest {
    @Test
    fun theRefreshTokenIsWrittenSealedOrNotAtAllOnWindows() {
        assertEquals("dpapi:x", ForkSpotifyWebStore.Tokens.storeAs(windows = true, sealed = "dpapi:x", plain = "{}"))
        assertNull(ForkSpotifyWebStore.Tokens.storeAs(windows = true, sealed = null, plain = "{}"))
        // Off Windows there is no DPAPI: kept as the sp_dc cookie is.
        assertEquals("{}", ForkSpotifyWebStore.Tokens.storeAs(windows = false, sealed = null, plain = "{}"))
    }
}
