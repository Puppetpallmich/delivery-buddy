package app.deliverybuddy

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Reads the orders in a photo on the phone itself; nothing is uploaded. */
class TextScanner(context: Context) {
    private val app = context.applicationContext
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun read(image: Uri): Scan = withContext(Dispatchers.Default) {
        val input = InputImage.fromFilePath(app, image)
        val first = text(input)
        val scan = OrderParser.read(Level.level(first))
        val picture = input.bitmapInternal
        if (!scan.board || picture == null) return@withContext scan
        // Read it again at other sizes, and compare. Small text is enlarged instead of shrunk.
        val size = first.map { it.height }.sorted()[first.size / 2]
        val scans = mutableListOf(scan)
        for (s in if (size >= 30) listOf(0.5f, 0.75f) else listOf(1.5f, 0.8f)) {
            val w = (picture.width * s).toInt(); val h = (picture.height * s).toInt()
            if (w.toLong() * h > 40_000_000L) continue
            val scaled = Bitmap.createScaledBitmap(picture, w, h, true)
            scans += OrderParser.read(Level.level(text(InputImage.fromBitmap(scaled, input.rotationDegrees))))
        }
        Readings.agree(scans.filter { it.board })
    }

    private suspend fun text(input: InputImage): List<RawText> {
        val t = suspendCancellableCoroutine<Text> { c ->
            recognizer.process(input).addOnSuccessListener { c.resume(it) }.addOnFailureListener { c.resumeWithException(it) }
        }
        fun raw(text: String, p: Array<android.graphics.Point>, words: List<RawText>, sure: Float = 1f) = RawText(text, FloatArray(4) { p[it].x.toFloat() }, FloatArray(4) { p[it].y.toFloat() }, words, sure)
        return t.textBlocks.flatMap { it.lines }.filter { it.cornerPoints?.size == 4 }.map { l ->
            raw(l.text, l.cornerPoints!!, l.elements.filter { it.cornerPoints?.size == 4 }.map { w -> raw(w.text, w.cornerPoints!!, emptyList(), w.symbols.filter { it.text.any(Char::isDigit) }.minOfOrNull { it.confidence } ?: 1f) })
        }
    }
}
