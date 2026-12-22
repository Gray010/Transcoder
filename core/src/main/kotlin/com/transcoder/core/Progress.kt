package com.transcoder.core

import kotlin.math.roundToLong

fun progressFraction(timeMs: Long, durationMs: Long?): Float? =
    if (durationMs == null || durationMs <= 0) null
    else (timeMs.toFloat() / durationMs).coerceIn(0f, 1f)

fun remainingMs(fraction: Float?, elapsedMs: Long): Long? =
    if (fraction == null || fraction < 0.01f) null
    else (elapsedMs * (1 - fraction) / fraction).roundToLong()
