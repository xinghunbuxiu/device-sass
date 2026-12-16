package com.lixh.device.ocr

import java.util.Collections

enum class OcrScript {
    LATIN,
    CHINESE
}

/** Coordinates are pixel positions in the returned ScreenFrame bitmap, already oriented as displayed. */
data class OcrBoundingBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    init {
        require(left >= 0 && top >= 0)
        require(right > left && bottom > top)
    }

    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

data class TextObservation(
    val text: String,
    val boundingBox: OcrBoundingBox,
    val confidence: Float?,
    val languageCode: String? = null
) {
    init {
        require(text.isNotBlank() && text.length <= 2048)
        require(confidence == null || (confidence.isFinite() && confidence in 0f..1f))
        require(languageCode == null || (languageCode.isNotBlank() && languageCode.length <= 35))
    }
}

class OcrResult(
    val providerId: String,
    val script: OcrScript,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val sourceCapturedAtEpochMillis: Long,
    val recognizedAtEpochMillis: Long,
    val processingDurationMillis: Long,
    observations: List<TextObservation>
) {
    val observations: List<TextObservation> =
        Collections.unmodifiableList(ArrayList(observations))

    init {
        require(providerId.isNotBlank() && providerId.length <= 128)
        require(sourceWidth > 0 && sourceHeight > 0)
        require(sourceCapturedAtEpochMillis > 0 && recognizedAtEpochMillis > 0)
        require(processingDurationMillis >= 0)
        require(this.observations.all {
            it.boundingBox.right <= sourceWidth && it.boundingBox.bottom <= sourceHeight
        })
    }
}
