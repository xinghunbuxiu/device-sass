package com.lixh.device.ocr

import android.graphics.Rect
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.lixh.device.vision.ScreenFrame
import java.util.concurrent.atomic.AtomicBoolean

/** On-device, bundled ML Kit recognizer. No image or text is sent to a remote service. */
class MlKitOcrProvider(
    private val script: OcrScript
) : OcrProvider {
    override val providerId: String = when (script) {
        OcrScript.LATIN -> "google.mlkit.text.latin"
        OcrScript.CHINESE -> "google.mlkit.text.chinese"
    }

    private val closed = AtomicBoolean(false)
    private val recognizer: TextRecognizer = when (script) {
        OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        OcrScript.CHINESE -> TextRecognition.getClient(
            ChineseTextRecognizerOptions.Builder().build()
        )
    }

    override fun recognize(frame: ScreenFrame, callback: (OcrRecognitionResult) -> Unit) {
        if (closed.get()) {
            callback(OcrRecognitionResult.Failure("ocr_provider_closed"))
            return
        }

        val startedAt = SystemClock.elapsedRealtime()
        try {
            val image = InputImage.fromBitmap(frame.bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { recognizedText ->
                    val observations = recognizedText.textBlocks
                        .flatMap { block -> block.lines }
                        .flatMap { line -> line.elements }
                        .mapNotNull { element ->
                            val bounds = element.boundingBox ?: return@mapNotNull null
                            val box = bounds.toFrameBounds(frame.bitmap.width, frame.bitmap.height)
                                ?: return@mapNotNull null
                            TextObservation(
                                text = element.text,
                                boundingBox = box,
                                confidence = element.confidence.takeIf {
                                    it.isFinite() && it in 0f..1f
                                },
                                languageCode = element.recognizedLanguage.takeUnless {
                                    it.isBlank() || it == "und"
                                }
                            )
                        }

                    callback(
                        OcrRecognitionResult.Success(
                            OcrResult(
                                providerId = providerId,
                                script = script,
                                sourceWidth = frame.metadata.width,
                                sourceHeight = frame.metadata.height,
                                sourceCapturedAtEpochMillis = frame.metadata.capturedAtEpochMillis,
                                recognizedAtEpochMillis = System.currentTimeMillis(),
                                processingDurationMillis =
                                    (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0),
                                observations = observations
                            )
                        )
                    )
                }
                .addOnFailureListener {
                    callback(OcrRecognitionResult.Failure("ocr_recognition_failed"))
                }
        } catch (_: Exception) {
            callback(OcrRecognitionResult.Failure("ocr_input_unavailable"))
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) recognizer.close()
    }

    private fun Rect.toFrameBounds(width: Int, height: Int): OcrBoundingBox? {
        val safeLeft = left.coerceIn(0, width)
        val safeTop = top.coerceIn(0, height)
        val safeRight = right.coerceIn(safeLeft, width)
        val safeBottom = bottom.coerceIn(safeTop, height)
        if (safeRight <= safeLeft || safeBottom <= safeTop) return null
        return OcrBoundingBox(safeLeft, safeTop, safeRight, safeBottom)
    }
}
