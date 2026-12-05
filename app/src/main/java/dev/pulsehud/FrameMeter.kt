package dev.pulsehud

import android.view.Choreographer
import kotlin.math.max

/**
 * Fallback when Shizuku isn't available: measures vsync callback timing on this device.
 * This reflects display/compositor pacing, not the game's own presented frames, so the
 * pill shows a hollow dot while this source is active. Runs only while it is needed.
 */
class FrameMeter : Choreographer.FrameCallback {
    private var running = false
    private var lastNs = 0L
    private var frames = 0
    private var sumNs = 0L
    private var worstNs = 0L
    private var windowStart = 0L

    /** Main thread only. */
    fun start() {
        if (running) return
        running = true
        synchronized(this) { lastNs = 0L; frames = 0; sumNs = 0L; worstNs = 0L; windowStart = 0L }
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** Main thread only. */
    fun stop() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        synchronized(this) {
            if (lastNs != 0L) {
                val dt = frameTimeNanos - lastNs
                frames++; sumNs += dt; worstNs = max(worstNs, dt)
            } else windowStart = frameTimeNanos
            lastNs = frameTimeNanos
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** Any thread. Returns the window since the previous snapshot and starts a new one. */
    @Synchronized
    fun snapshot(): FrameSample? {
        if (frames == 0 || sumNs <= 0L) return null
        val fps = frames * 1e9f / sumNs
        val s = FrameSample(fps, 1000f / fps, worstNs / 1e6f, false)
        frames = 0; sumNs = 0L; worstNs = 0L
        return s
    }
}
