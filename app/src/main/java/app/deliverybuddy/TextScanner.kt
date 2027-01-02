package app.deliverybuddy

import android.content.Context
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
        OrderParser.read(Level.level(text(input)))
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
