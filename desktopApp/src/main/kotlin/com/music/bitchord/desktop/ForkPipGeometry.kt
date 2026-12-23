package com.music.bitchord.desktop

import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Rectangle
import java.awt.Toolkit
import kotlin.math.ceil

/** Where the picture-in-picture window was last left, in AWT's logical desktop pixels. */
internal data class ForkPipBounds(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Where the picture-in-picture window may sit and how small it may get (fork; ported from BitChord
 * Desktop Revived v1.10.1 `DesktopPipGeometry.kt`).
 *
 * AWT coordinates are logical desktop pixels and a monitor left of or above the primary one has a
 * negative origin, so a saved place is matched to the monitor it overlaps most and pulled back on
 * screen when that monitor is gone (Revived's case: a laptop undocked from its second screen
 * reopened the window off every display).
 */
internal object ForkPipGeometry {
    const val MIN_WIDTH = 340
    const val MIN_HEIGHT = 210

    /**
     * The native minimum for a 320 x 180 dp client area. Revived (c475e57e) found the minimum
     * applied twice on scaled screens: the compact controls are in dp while AWT's minimum is in its
     * own (already scaled) units, so the dp size is divided by the native scale before the frame's
     * decorations are added, and never exceeds the monitor's work area.
     */
    fun minimumSize(
        contentDensity: Float,
        awtScaleX: Double,
        awtScaleY: Double,
        frameInsets: Insets,
        workArea: Rectangle,
    ): Dimension {
        val density = contentDensity.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 1.0
        fun minimum(clientDp: Int, nativeScale: Double, decorations: Int, legacyMinimum: Int, available: Int): Int {
            val scale = nativeScale.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            val client = ceil(clientDp * density / scale).toInt()
            return maxOf(legacyMinimum, client + decorations).coerceAtMost(available.coerceAtLeast(1))
        }
        return Dimension(
            minimum(320, awtScaleX, frameInsets.left + frameInsets.right, MIN_WIDTH, workArea.width),
            minimum(180, awtScaleY, frameInsets.top + frameInsets.bottom, MIN_HEIGHT, workArea.height),
        )
    }

    /** Each monitor's work area (the taskbar left out). Empty on a headless machine. */
    fun screens(): List<Rectangle> = runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { device ->
            val config = device.defaultConfiguration
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
            Rectangle(config.bounds).apply {
                x += insets.left; y += insets.top
                width -= insets.left + insets.right; height -= insets.top + insets.bottom
            }
        }.filter { it.width > 0 && it.height > 0 }
    }.getOrDefault(emptyList())

    /**
     * The saved place on the monitor it overlaps most, or 500 x 340 in the bottom-right corner of the
     * first monitor; always whole on one screen.
     */
    fun restore(saved: ForkPipBounds?, monitors: List<Rectangle>): ForkPipBounds {
        val screens = monitors.filter { it.width > 0 && it.height > 0 }.ifEmpty { listOf(Rectangle(0, 0, 1280, 720)) }
        val screen = saved?.let { bounds ->
            val area = Rectangle(bounds.x, bounds.y, bounds.width.coerceAtLeast(0), bounds.height.coerceAtLeast(0))
            screens.maxByOrNull { it.intersection(area).let { r -> r.width.coerceAtLeast(0).toLong() * r.height.coerceAtLeast(0) } }
                ?.takeIf { it.intersects(area) }
        } ?: screens.first()
        val width = (saved?.width?.takeIf { it > 0 } ?: 500).coerceIn(minOf(MIN_WIDTH, screen.width), screen.width)
        val height = (saved?.height?.takeIf { it > 0 } ?: 340).coerceIn(minOf(MIN_HEIGHT, screen.height), screen.height)
        return ForkPipBounds(
            (saved?.x ?: (screen.x + screen.width - width - 24)).coerceIn(screen.x, screen.x + screen.width - width),
            (saved?.y ?: (screen.y + screen.height - height - 24)).coerceIn(screen.y, screen.y + screen.height - height),
            width,
            height,
        )
    }
}
