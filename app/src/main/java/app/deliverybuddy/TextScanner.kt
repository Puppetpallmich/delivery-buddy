package app.deliverybuddy

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.cos
import kotlin.math.sin

/** Reads text from a photo on the phone itself; nothing is uploaded. */
class TextScanner(context: Context) {
    private val app = context.applicationContext
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun read(image: Uri): List<TextLine> {
        val input = InputImage.fromFilePath(app, image)
        val text = suspendCancellableCoroutine { c ->
            recognizer.process(input).addOnSuccessListener { c.resume(it) }.addOnFailureListener { c.resumeWithException(it) }
        }
        val lines = text.textBlocks.flatMap { it.lines }.filter { it.cornerPoints?.size == 4 }
        if (lines.isEmpty()) return emptyList()
        // Undo the camera's tilt so that table rows are level.
        val tilt = Math.toRadians(-lines.map { it.angle.toDouble() }.sorted()[lines.size / 2])
        return lines.map { l ->
            val p = l.cornerPoints!!.map { (it.x * cos(tilt) - it.y * sin(tilt)).toFloat() to (it.x * sin(tilt) + it.y * cos(tilt)).toFloat() }
            TextLine(l.text, p.minOf { it.first }, p.minOf { it.second }, p.maxOf { it.first }, p.maxOf { it.second })
        }
    }
}
