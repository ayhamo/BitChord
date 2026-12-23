package com.music.bitchord.desktop

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ForkAutomixModels: Revived's SHA-256 manifest is exactly the models this build bundles. */
class ForkAutomixModelsTest {
    private fun assets(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "app/src/main/assets").isDirectory) dir = dir.parentFile
        return File(dir!!, "app/src/main/assets")
    }

    @Test fun `the bundled models match Revived's manifest`() {
        ForkAutomixModels.manifest.forEach { model ->
            assertTrue(ForkAutomixModels.matches(File(assets(), model.name).toPath(), model), model.name)
        }
    }

    @Test fun `size and hash are both checked`() {
        val bytes = "model".toByteArray()
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        assertTrue(ForkAutomixModels.matches(ByteArrayInputStream(bytes), ForkAutomixModels.Model("m", 5, hash)))
        assertFalse(ForkAutomixModels.matches(ByteArrayInputStream(bytes), ForkAutomixModels.Model("m", 6, hash)))
        assertFalse(ForkAutomixModels.matches(ByteArrayInputStream("mode!".toByteArray()), ForkAutomixModels.Model("m", 5, hash)))
    }

    @Test fun `the check outlives the screen that asked for it and runs once`() = kotlinx.coroutines.runBlocking {
        ForkAutomixModels.resetForTest()
        val own = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        val gate = java.util.concurrent.CountDownLatch(1)
        val runs = java.util.concurrent.atomic.AtomicInteger()
        try {
            // The row's effect is cancelled (Settings closed) while the hashing runs.
            val screen = launch { ForkAutomixModels.launchCheck(own) { runs.incrementAndGet(); gate.await(); ForkAutomixModels.Status.Verified } }
            screen.join()
            screen.cancel()
            assertEquals(ForkAutomixModels.Status.Checking, ForkAutomixModels.status.value)
            val again = ForkAutomixModels.launchCheck(own) { runs.incrementAndGet(); ForkAutomixModels.Status.Missing(listOf("x")) }
            gate.countDown()
            again.join()
            assertEquals(ForkAutomixModels.Status.Verified, ForkAutomixModels.status.value)
            assertEquals(1, runs.get())
        } finally {
            own.cancel()
            ForkAutomixModels.resetForTest()
        }
    }

    @Test fun `a check that fails is tried again`() = kotlinx.coroutines.runBlocking {
        ForkAutomixModels.resetForTest()
        val own = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        try {
            ForkAutomixModels.launchCheck(own) { error("unreadable") }.join()
            assertEquals(ForkAutomixModels.Status.Checking, ForkAutomixModels.status.value)
            ForkAutomixModels.launchCheck(own) { ForkAutomixModels.Status.Verified }.join()
            assertEquals(ForkAutomixModels.Status.Verified, ForkAutomixModels.status.value)
        } finally {
            own.cancel()
            ForkAutomixModels.resetForTest()
        }
    }

    @Test fun `status names what is missing or wrong`() {
        val a = ForkAutomixModels.Model("a", 1, "x")
        val b = ForkAutomixModels.Model("b", 1, "y")
        assertEquals(ForkAutomixModels.Status.Verified, ForkAutomixModels.judge(listOf(a, b)) { true })
        assertEquals(ForkAutomixModels.Status.Missing(listOf("b")), ForkAutomixModels.judge(listOf(a, b)) { if (it == b) null else true })
        assertEquals(ForkAutomixModels.Status.Mismatch(listOf("a")), ForkAutomixModels.judge(listOf(a, b)) { if (it == a) false else null })
        assertEquals(ForkAutomixModels.Status.Mismatch(listOf("a")), ForkAutomixModels.judge(listOf(a)) { error("unreadable") })
    }
}
