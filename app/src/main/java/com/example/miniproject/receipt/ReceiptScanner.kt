package com.example.miniproject.receipt

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

private data class OcrLine(val text: String, val left: Int, val centerY: Double, val height: Int)

object ReceiptScanner {

    suspend fun scan(context: Context, uri: Uri): ReceiptData {
        // fromFilePath also applies the photo's EXIF rotation
        val image = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val text = recognizer.process(image).await()
            val rows = toRows(text)
            Log.i("ReceiptScan", "OCR rows:\n" + rows.joinToString("\n"))
            return interpret(rows)
        } finally {
            recognizer.close()
        }
    }

    // The rule parser says so itself when something does not add up or needs a manual step
    private fun rulesLookConsistent(d: ReceiptData): Boolean =
        d.total != null && d.items.isNotEmpty() &&
                d.warnings.none { it.startsWith("Items ") || it.startsWith("Discount") || it.startsWith("No items") }

    private suspend fun interpret(rows: List<String>): ReceiptData {
        val rawText = rows.joinToString("\n")
        val rules = ReceiptParser.parse(rows).copy(rawText = rawText)
        val ai = ReceiptAiParser.parse(rows)

        val chosen = when {
            ai == null -> rules                                   // offline / not logged in / error
            ai.consistent -> ai.data                              // AI numbers add up: best case
            rulesLookConsistent(rules) ->                         // only the rules add up: keep them,
                rules.copy(                                       // but take what they are missing from the AI
                    merchant = rules.merchant ?: ai.data.merchant,
                    date = rules.date ?: ai.data.date
                )
            ai.data.hasAnything -> ai.data                        // neither adds up: AI + review warnings
            else -> rules
        }
        Log.i(
            "ReceiptScan",
            "used=" + when {
                chosen === rules -> "rules"
                chosen === ai?.data -> "ai"
                else -> "rules+ai"
            }
        )
        return chosen
    }

    private fun toRows(text: Text): List<String> {
        val lines = text.textBlocks
            .flatMap { it.lines }
            .mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                OcrLine(line.text, box.left, box.exactCenterY().toDouble(), box.height())
            }
        if (lines.isEmpty()) return emptyList()

        val medianHeight = lines.map { it.height }.sorted()[lines.size / 2].coerceAtLeast(1)
        val tolerance = medianHeight * 0.6

        val rows = mutableListOf<MutableList<OcrLine>>()
        for (line in lines.sortedBy { it.centerY }) {
            val current = rows.lastOrNull()
            if (current != null && abs(line.centerY - current.map { it.centerY }.average()) < tolerance) {
                current += line
            } else {
                rows += mutableListOf(line)
            }
        }
        return rows.map { row -> row.sortedBy { it.left }.joinToString(" ") { it.text } }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }
}
