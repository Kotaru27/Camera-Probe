package io.cameraprobe.scanner

import kotlin.math.abs
import kotlin.math.max

/** Pure functions shared with host-side tests. No device assumptions. */
object ProbePolicy {
    data class Manual(val iso: Int, val exposureNs: Long, val frameNs: Long)
    fun choose(isoMin: Int, isoMax: Int, expMin: Long, expMax: Long,
               maxFrame: Long, minFrame: Long, aeIso: Int?, aeExposure: Long?): Manual? {
        if (isoMin <= 0 || isoMax < isoMin || expMin <= 0 || expMax < expMin || maxFrame < expMin || minFrame > maxFrame) return null
        val cap = minOf(expMax, maxFrame)
        // Choose a safe, short exposure; prefer a small deviation from auto to demonstrate control.
        val ns = (aeExposure?.let { (it / 2).coerceAtLeast(1) } ?: 8_333_333L).coerceIn(expMin, cap)
        val iso = (aeIso?.let { (it.toLong() * 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() } ?: 200).coerceIn(isoMin, isoMax)
        return Manual(iso, ns, max(ns, minFrame).coerceAtLeast(1L))
    }
    fun match(requested: Long, actual: Long?): String {
        if (actual == null) return "UNVERIFIED"
        val tolerance = max(1.0, requested.toDouble() * 0.05)
        return if (abs(actual.toDouble() - requested.toDouble()) <= tolerance) "MATCH" else "MISMATCH"
    }
}
