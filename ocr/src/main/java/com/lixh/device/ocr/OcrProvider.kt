package com.lixh.device.ocr

import com.lixh.device.vision.ScreenFrame

sealed interface OcrRecognitionResult {
    data class Success(val result: OcrResult) : OcrRecognitionResult
    data class Failure(val reasonCode: String) : OcrRecognitionResult {
        init {
            require(reasonCode.isNotBlank() && reasonCode.length <= 64)
        }
    }
}

/**
 * Recognizes text locally from a captured frame.
 *
 * The caller retains ownership of [frame] and must keep it open until the callback fires.
 * Implementations must not upload frame pixels or recognized text.
 */
interface OcrProvider : AutoCloseable {
    val providerId: String

    fun recognize(frame: ScreenFrame, callback: (OcrRecognitionResult) -> Unit)
}
