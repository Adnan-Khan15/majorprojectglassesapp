package com.smartglasses.app.reading

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.smartglasses.app.ai.SceneDescriber
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Script
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Printed text from a photo: ML Kit's Latin and Devanagari recognisers plus language detection,
 * all bundled (no download, no network).
 */
class OcrEngine {
    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val devanagari by lazy { TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()) }
    private val languageId by lazy { LanguageIdentification.getClient() }

    /** The Latin pass alone: all that an ordinary question needs (Gemma's hint), so it costs no more than before. */
    class Scan(val bitmap: Bitmap, val latin: List<OcrLine>, val hint: String, val ms: Long) {
        val latinText get() = latin.joinToString("\n") { it.text }
    }

    suspend fun scan(jpeg: ByteArray): Scan = withContext(Dispatchers.Default) { scan(decode(jpeg)) }

    private fun decode(jpeg: ByteArray) = SceneDescriber.decodeDownscaled(jpeg, MAX_EDGE_PX)

    private suspend fun scan(bmp: Bitmap): Scan {
        val t0 = SystemClock.elapsedRealtime()
        val text = run(latin, bmp)
        // Largest blocks first, joined into one line: helps Gemma name the object. Never read out.
        val hint = text?.textBlocks.orEmpty().sortedByDescending { b -> b.boundingBox?.let { it.width() * it.height() } ?: 0 }
            .joinToString(" ") { it.text.replace('\n', ' ') }.trim()
        return Scan(bmp, lines(text), hint, SystemClock.elapsedRealtime() - t0)
    }

    /** Both recognisers, merged and in reading order. [scan] = a Latin pass already made of the same photo. */
    suspend fun page(jpeg: ByteArray, preferred: Lang, scan: Scan? = null): OcrPage = withContext(Dispatchers.Default) {
        coroutineScope {
            val bmp = scan?.bitmap ?: decode(jpeg)
            val deva = async { lines(run(devanagari, bmp)) }
            val sharp = async { sharpness(bmp) }
            val lat = scan ?: scan(bmp)
            val page = OcrMerge.page(lat.latin, deva.await(), bmp.width, bmp.height, lat.hint, sharp.await())
            page.copy(rows = page.rows.map { r ->
                if (Script.mostlyDevanagari(r.text)) r.copy(lang = Script.tag(r.text, detect(r.text), preferred)) else r
            })
        }
    }

    /** ML Kit's language code ("hi", "mr", "en"...), or null if it isn't sure. */
    suspend fun detect(text: String): String? = try {
        languageId.identifyLanguage(text).await().takeIf { it != "und" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "language detection failed", e)
        null
    }

    private suspend fun run(r: TextRecognizer, bmp: Bitmap): Text? = try {
        r.process(InputImage.fromBitmap(bmp, 0)).await()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "text recognition failed", e)
        null
    }

    /** 0 means the recogniser gave no confidence. */
    private fun conf(f: Float) = f.takeIf { it > 0f }

    private fun lines(t: Text?): List<OcrLine> = t?.textBlocks.orEmpty().flatMap { it.lines }.mapNotNull { l ->
        val b = l.boundingBox ?: return@mapNotNull null
        OcrLine(l.text, Box(b.left, b.top, b.right, b.bottom), conf(l.confidence), l.elements.map { OcrWord(it.text, conf(it.confidence)) })
    }

    companion object {
        private const val TAG = "OcrEngine"
        private const val MAX_EDGE_PX = 1600
        private const val SHARPNESS_PX = 640

        /** Variance of the Laplacian on a small grey copy: low = blurry. */
        private fun sharpness(src: Bitmap): Float {
            val scale = SHARPNESS_PX.toFloat() / maxOf(src.width, src.height)
            val b = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true) else src
            val w = b.width
            val h = b.height
            val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
            fun grey(i: Int) = px[i].let { ((it shr 16 and 0xFF) * 3 + (it shr 8 and 0xFF) * 6 + (it and 0xFF)) / 10 }
            var sum = 0.0
            var sq = 0.0
            var n = 0
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                val v = (4 * grey(i) - grey(i - 1) - grey(i + 1) - grey(i - w) - grey(i + w)).toDouble()
                sum += v; sq += v * v; n++
            }
            return if (n == 0) 0f else (sq / n - (sum / n) * (sum / n)).toFloat()
        }
    }
}
