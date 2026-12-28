package com.music.myusiq.utils

import kotlinx.coroutines.sync.Semaphore

/**
 * Device-wide cap on concurrent audio decodes. Hardware audio decoders are a
 * scarce resource (often 1-4 instances), so waveform extraction and spectral
 * fingerprinting share one limit instead of opening their own.
 */
internal object AudioDecodeGate {
    val permits = Semaphore(2)
}
