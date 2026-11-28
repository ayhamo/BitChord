package com.music.bitchord.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.playback.smart.BeatTracker
import com.music.bitchord.playback.smart.VocalTracker
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Fork: the Automix models' SHA-256 check from Desktop Revived v1.10.1 (`DesktopAutomixModels.kt`,
 * `DesktopAutomixModelControls.kt`), without its download.
 *
 * Revived stopped bundling the two ONNX models and fetches them on demand from upstream's v1.10
 * release, checked against a size and SHA-256 manifest. The manifest below is Revived's, and it is
 * byte for byte what we already ship: the jar's `/models/` copies (taken from `app/src/main/assets`
 * by desktopApp/build.gradle.kts) hash to the same values. Downloading would therefore not change
 * the bytes used, but it would make the portable zip need the network before its first Automix and
 * take the models out of the zip's "Automix analyser" verification, so the models stay bundled and
 * loaded as before (`DesktopAnalysisRuntime.modelPath`). What is ported is the check and its status
 * line in Settings > Playback, under "Automix performance": it only reads the files and never changes
 * which model is loaded or what it outputs.
 *
 * Revived's "Automix performance" CPU profile (Efficient / Balanced / Performance) is already here
 * from upstream: it sets the ONNX inference thread count and the analysis thread's priority only
 * (`AutomixPerformanceMode`, `DesktopTrackAnalyzer`), never the analysis result.
 */
internal object ForkAutomixModels {

    data class Model(val name: String, val size: Long, val sha256: String)

    /** Revived v1.10.1's manifest (`DesktopAutomixModels.manifest`). */
    val manifest = listOf(
        Model(BeatTracker.MODEL_ASSET, 23_138_816, "7801f9c1adfd5ff193f37ececa3320bf1fda1ddee2bf7de341cea4c25ffd0acd"),
        Model(VocalTracker.MODEL_ASSET, 9_054_206, "a2be987b55a29bc149d3a6ae99b08175d81f85ee292a8ea21f96c3a473bc94cb"),
    )

    sealed interface Status {
        data object Checking : Status
        data object Verified : Status
        data class Missing(val names: List<String>) : Status
        data class Mismatch(val names: List<String>) : Status
    }

    val status = MutableStateFlow<Status>(Status.Checking)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null

    /**
     * Hashes the bundled models, and the unpacked copies the analyser loads when they exist; once per
     * run. The hashing runs in this object's own scope, not the caller's: the row's LaunchedEffect
     * used to do it, and the "once" flag was set before hashing, so leaving Settings while ~32 MB
     * were being hashed cancelled the work and left the row on "Checking…" for the rest of the run
     * (audit 2026-11-28).
     */
    fun check() {
        launchCheck(scope, ::hashModels)
    }

    /**
     * Starts [compute] in [scope] unless a check has already started; [status] is set from its
     * result. A check that throws is forgotten, so the next visit tries again.
     */
    @Synchronized
    internal fun launchCheck(scope: CoroutineScope, compute: () -> Status): Job {
        running?.let { return it }
        // Started only once it is recorded, so a failure clearing [running] cannot come before it is set.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = runCatching(compute).getOrNull()
            if (result == null) {
                synchronized(this@ForkAutomixModels) { running = null }
                return@launch
            }
            status.value = result
            (result as? Status.Mismatch)?.let { DesktopTrackLog.log("automix models: SHA-256 mismatch: ${it.names}") }
        }
        running = job
        job.start()
        return job
    }

    /** For tests: forgets the check so it can run again. */
    @Synchronized
    internal fun resetForTest() {
        running?.cancel()
        running = null
        status.value = Status.Checking
    }

    private fun hashModels(): Status {
        val unpacked = runCatching { DesktopAnalysisRuntime.analysisHome().toPath() }.getOrNull()
        return judge(manifest) { model ->
            val bundled = javaClass.getResourceAsStream("/models/${model.name}")?.use { matches(it, model) }
            val copy = unpacked?.resolve(model.name)?.takeIf { Files.isRegularFile(it) }?.let { matches(it, model) }
            when {
                bundled == null -> null
                else -> bundled && copy != false
            }
        }
    }

    /** [verify] gives null for a model absent from the build, else whether every copy matched. */
    internal fun judge(models: List<Model>, verify: (Model) -> Boolean?): Status {
        val results = models.associateWith { runCatching { verify(it) }.getOrDefault(false) }
        val missing = results.filterValues { it == null }.keys.map { it.name }
        val bad = results.filterValues { it == false }.keys.map { it.name }
        return when {
            bad.isNotEmpty() -> Status.Mismatch(bad)
            missing.isNotEmpty() -> Status.Missing(missing)
            else -> Status.Verified
        }
    }

    internal fun matches(path: Path, model: Model): Boolean =
        Files.size(path) == model.size && Files.newInputStream(path).use { matches(it, model) }

    /** Revived's check: exact size and SHA-256. */
    internal fun matches(input: InputStream, model: Model): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
            size += count
        }
        return size == model.size && HexFormat.of().formatHex(digest.digest()) == model.sha256
    }
}

/** Settings > Playback, under "Automix performance": whether the bundled models passed their SHA-256 check. */
@Composable
internal fun ForkAutomixModelStatusRow() {
    val title = "Automix models"
    val state by ForkAutomixModels.status.collectAsState()
    LaunchedEffect(Unit) { ForkAutomixModels.check() }
    val line = when (val s = state) {
        ForkAutomixModels.Status.Checking -> "Checking…"
        ForkAutomixModels.Status.Verified -> "Bundled with this build, SHA-256 verified"
        is ForkAutomixModels.Status.Missing -> "Not in this build: ${s.names.joinToString()}"
        is ForkAutomixModels.Status.Mismatch -> "Failed SHA-256 verification: ${s.names.joinToString()}"
    }
    if (settingsRowVisible(title, line)) Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        ForkSettingsTitle(title, fontWeight = FontWeight.Medium, fork = true)
        Text(line, color = DesktopSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
