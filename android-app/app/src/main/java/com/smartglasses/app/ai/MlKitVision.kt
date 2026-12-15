package com.smartglasses.app.ai

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.tasks.await

/** ML Kit image labels, bundled (works offline from first launch): the describer while there is no Gemma. Text: reading/OcrEngine. */
class MlKitVision {
    private val labeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()
    )

    /** Best ImageNet-style label, e.g. "Cup". */
    suspend fun topLabel(bitmap: Bitmap): String? =
        labeler.process(InputImage.fromBitmap(bitmap, 0)).await()
            .maxByOrNull { it.confidence }?.text
}
