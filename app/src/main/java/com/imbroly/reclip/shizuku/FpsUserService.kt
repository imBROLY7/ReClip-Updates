package com.imbroly.reclip.shizuku

import com.imbroly.reclip.IFpsService
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

class FpsUserService : IFpsService.Stub() {
    private var lastFrameCount: Long = -1L
    private var lastTimestampNs: Long = -1L

    override fun destroy() {
        exitProcess(0)
    }

    override fun getRealGameFps(): Float {
        // Primary method: SurfaceFlinger active foreground layer latency timestamps
        try {
            val layer = findActiveGameLayer()
            if (layer != null) {
                val fps = readSurfaceFlingerLatency(layer)
                if (fps >= 0f) return fps
            }
        } catch (_: Throwable) { }

        // Fallback method: SurfaceFlinger total flip count delta (service call SurfaceFlinger 1013)
        try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "service call SurfaceFlinger 1013"))
            val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
            proc.waitFor()
            val match = Regex("Parcel\\(\\s*([0-9a-fA-F]+)").find(out)
            if (match != null) {
                val count = match.groupValues[1].toLong(16)
                val now = System.nanoTime()
                val fps = if (lastFrameCount >= 0 && lastTimestampNs > 0 && now > lastTimestampNs) {
                    val deltaFrames = (count - lastFrameCount).coerceAtLeast(0L)
                    val deltaSec = (now - lastTimestampNs) / 1_000_000_000.0
                    (deltaFrames / deltaSec).toFloat().coerceIn(0f, 240f)
                } else {
                    0f
                }
                lastFrameCount = count
                lastTimestampNs = now
                return fps
            }
        } catch (_: Throwable) { }

        return -1f
    }

    private fun findActiveGameLayer(): String? {
        val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "dumpsys SurfaceFlinger --list"))
        val reader = BufferedReader(InputStreamReader(proc.inputStream))
        var candidate: String? = null
        reader.forEachLine { line ->
            val trimmed = line.trim()
            if (trimmed.contains("SurfaceView[") && !trimmed.contains("ReClip")) {
                candidate = trimmed
            }
        }
        proc.waitFor()
        return candidate
    }

    private fun readSurfaceFlingerLatency(layer: String): Float {
        val safeLayer = layer.replace("\"", "\\\"")
        val proc = Runtime.getRuntime().exec(
            arrayOf("sh", "-c", "dumpsys SurfaceFlinger --latency \"$safeLayer\"")
        )
        val lines = BufferedReader(InputStreamReader(proc.inputStream)).readLines()
        proc.waitFor()
        if (lines.size < 3) return -1f

        val timestamps = ArrayList<Long>()
        val nowCutoff = Long.MAX_VALUE / 2
        for (i in 1 until lines.size) {
            val parts = lines[i].trim().split(Regex("\\s+"))
            if (parts.size >= 2) {
                val presentNs = parts[1].toLongOrNull() ?: continue
                if (presentNs > 0L && presentNs < nowCutoff) {
                    timestamps.add(presentNs)
                }
            }
        }
        if (timestamps.size < 2) return 0f
        val newest = timestamps.last()
        val windowStart = newest - 1_000_000_000L
        val recentCount = timestamps.count { it >= windowStart }
        val firstInWindow = timestamps.firstOrNull { it >= windowStart } ?: return 0f
        val spanSec = ((newest - firstInWindow) / 1_000_000_000.0).coerceAtLeast(0.1)
        return ((recentCount - 1).coerceAtLeast(0) / spanSec).toFloat().coerceIn(0f, 240f)
    }
}
