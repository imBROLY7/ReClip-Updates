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
                    val deltaSec = (now - lastTimestampNs)
