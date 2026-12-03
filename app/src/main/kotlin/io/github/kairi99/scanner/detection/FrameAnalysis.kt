// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.detection

import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs [detect] on [frame] and always closes the frame once. A failure goes to [onError] and gives null.
 * [CancellationException] is thrown again (after the frame is closed) and is not passed to [onError];
 * errors such as OutOfMemoryError are not caught.
 */
fun <F : AutoCloseable> analyzeFrame(
    frame: F, detect: (F) -> DetectionResult, onError: (Exception) -> Unit
): DetectionResult? = try {
    frame.use(detect)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    onError(e)
    null
}
