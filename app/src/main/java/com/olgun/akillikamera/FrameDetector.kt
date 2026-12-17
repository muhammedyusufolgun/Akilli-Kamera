package com.olgun.akillikamera

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** MediaPipe owns only a disposable copy, never the bitmap displayed by the UI. */
class FrameDetector private constructor(private val detector: ObjectDetector) : AutoCloseable {
    fun find(frame: Bitmap, threshold: Float): List<Finding> {
        require(!frame.isRecycled) { "Kamera karesi artık geçerli değil" }
        val width = frame.width
        val height = frame.height
        val copy = checkNotNull(frame.copy(Bitmap.Config.ARGB_8888, false)) { "Kamera karesi kopyalanamadı" }
        try {
            val input = BitmapImageBuilder(copy).build()
            try {
                return detector.detect(input).detections().mapNotNull { detection ->
                    val category = detection.categories().firstOrNull() ?: return@mapNotNull null
                    if (category.score() < threshold) return@mapNotNull null
                    val box = detection.boundingBox()
                    val label = category.categoryName().ifBlank { "Sınıf ${category.index()}" }
                    Finding(TurkishLabels.translate(label), category.score(),
                        (box.left / width).coerceIn(0f, 1f), (box.top / height).coerceIn(0f, 1f),
                        (box.right / width).coerceIn(0f, 1f), (box.bottom / height).coerceIn(0f, 1f))
                }
            } finally { input.close() }
        } finally {
            // BitmapImageContainer may release the input bitmap when MPImage is closed.
            if (!copy.isRecycled) copy.recycle()
        }
    }

    override fun close() { detector.close() }

    companion object {
        fun create(context: Context, custom: File? = null): FrameDetector {
            val base = BaseOptions.builder()
            if (custom != null) {
                val bytes = custom.readBytes()
                val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
                buffer.put(bytes).rewind()
                base.setModelAssetBuffer(buffer)
            } else {
                base.setModelAssetPath("efficientdet_lite0.tflite")
            }
            val options = ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(base.build())
                .setRunningMode(RunningMode.IMAGE)
                .setScoreThreshold(.15f)
                .setMaxResults(100)
                .build()
            return FrameDetector(ObjectDetector.createFromOptions(context.applicationContext, options))
        }
    }
}
