package com.example.miniproject.receipt

import android.util.Log
import com.example.miniproject.SupabaseClient as MySupabaseClient
import io.github.jan.supabase.auth.auth
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

/** What the AI returned, plus whether its numbers add up (items, tax and total agree). */
data class AiReceiptResult(val data: ReceiptData, val consistent: Boolean)

@Serializable
private data class AiResponse(val receipt: AiReceipt)

@Serializable
private data class AiItem(
    val name: String = "",
    val quantity: Double = 1.0,
    @SerialName("line_total") val lineTotal: Double = 0.0
)

@Serializable
private data class AiReceipt(
    val merchant: String? = null,
    val date: String? = null,
    val items: List<AiItem> = emptyList(),
    val subtotal: Double? = null,
    val discount: Double? = null,
    @SerialName("service_charge") val serviceCharge: Double? = null,
    val tax: Double? = null,
    val rounding: Double? = null,
    val total: Double? = null,
    val notes: List<String> = emptyList()
)

/**
 * Sends the OCR TEXT to the Supabase Edge Function "parse-receipt", which asks
 * an AI model (Google Gemini) to structure it. Returns null on error → falls back to rule parser.
 */
object ReceiptAiParser {
    private const val TAG = "ReceiptAI"

    private const val SUPABASE_URL = "https://zjgxmokfevzsjcfgyowk.supabase.co"
    private const val PUBLISHABLE_KEY = "sb_publishable_jGX42-TiobZfhdT9ydmWkA_YmWxK94N"
    private const val FUNCTION_URL = "$SUPABASE_URL/functions/v1/parse-receipt"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        prettyPrint = false
    }

    private val http by lazy {
        HttpClient(Android) {
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                requestTimeoutMillis = 25_000
                socketTimeoutMillis = 25_000
            }
            install(ContentNegotiation) {
                json(json)
            }
        }
    }

    // Phone numbers, card numbers, barcodes and emails are not needed
    private val EMAIL = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")
    private val LONG_DIGITS = Regex("""\d{9,}""")

    private fun redact(line: String): String =
        line.replace(EMAIL, "").replace(LONG_DIGITS, "#").trim().take(300)

    suspend fun parse(rows: List<String>, today: LocalDate = LocalDate.now()): AiReceiptResult? {
        if (rows.isEmpty()) return null
        return try {
            // The signed-in user's token: required when "Verify JWT" is on
            val token = MySupabaseClient.instance.auth.currentAccessTokenOrNull()
            if (token == null) {
                Log.w(TAG, "no auth token - the function will reject this if Verify JWT is on")
            }

            val payload = buildJsonObject {
                put("today", today.toString())
                put("rows", buildJsonArray {
                    rows.map { redact(it) }.filter { it.isNotEmpty() }.take(150)
                        .forEach { add(JsonPrimitive(it)) }
                })
            }

            val response = http.post(FUNCTION_URL) {
                header("apikey", PUBLISHABLE_KEY)
                if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(payload)
            }

            val responseText = response.bodyAsText()
            // Prints the method that was really sent, and the status that came back
            Log.d(TAG, "${response.call.request.method.value} parse-receipt -> ${response.status}")

            if (!response.status.isSuccess()) {
                Log.w(TAG, "function returned ${response.status}: ${responseText.take(300)}")
                return null
            }

            val result = toResult(json.decodeFromString<AiResponse>(responseText).receipt, rows, today)
            Log.i(TAG, "✅ AI result: consistent=${result.consistent}, items=${result.data.items.size}, total=${result.data.total}")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "❌ AI step failed, using the rule parser instead", e)
            null
        }
    }

    private fun round2(x: Double) = Math.round(x * 100.0) / 100.0

    private fun ratePercent(amount: Double?, basis: Double): Double? {
        if (amount == null || amount <= 0.0 || basis <= 0.0) return null
        val exact = amount / basis * 100
        for (decimals in 0..3) {
            val f = Math.pow(10.0, decimals.toDouble())
            val p = Math.round(exact * f) / f
            if (abs(basis * p / 100 - amount) <= 0.005) return p
        }
        return Math.round(exact * 1000) / 1000.0
    }

    private fun toResult(ai: AiReceipt, rows: List<String>, today: LocalDate): AiReceiptResult {
        val valid = ai.items.filter { it.name.isNotBlank() && it.lineTotal > 0.0 }
        val items = valid.map { i ->
            val qty = Math.round(i.quantity).toInt().coerceIn(1, 99)
            ReceiptItem(
                name = i.name.trim().take(80),
                quantity = qty,
                unitPrice = round2(i.lineTotal / qty)
            )
        }
        val itemsSum = round2(valid.sumOf { it.lineTotal })

        val subtotal = ai.subtotal?.takeIf { it > 0.0 }
        val discount = ai.discount?.let { abs(it) }?.takeIf { it > 0.0 } ?: 0.0
        val rounding = ai.rounding ?: 0.0
        val total = ai.total?.takeIf { it > 0.0 }
        var tax = ai.tax?.takeIf { it > 0.0 }
        var serviceCharge = ai.serviceCharge?.takeIf { it > 0.0 }

        val date = ai.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?.takeIf { !it.isAfter(today) && !it.isBefore(today.minusYears(10)) }
            ?.toString()

        val merchant = ai.merchant?.trim()?.takeIf { it.length in 2..60 }
        val warnings = mutableListOf<String>()
        val basis = subtotal ?: itemsSum

        if (total != null && (tax != null || serviceCharge != null) &&
            abs(total - (basis - discount + rounding)) <= 0.10
        ) {
            tax = null
            serviceCharge = null
            warnings += "Prices already include tax/service charge."
        }

        if (items.isEmpty()) warnings += "No items could be read - add them manually."
        if (discount > 0.0) {
            warnings += "Discount of %.2f found — apply it manually.".format(Locale.US, discount)
        }
        if (subtotal != null && items.isNotEmpty() && abs(subtotal - itemsSum) > 0.05) {
            warnings += "Items sum %.2f vs receipt subtotal %.2f — check missing items."
                .format(Locale.US, itemsSum, subtotal)
        }

        val expected = basis - discount + (tax ?: 0.0) + (serviceCharge ?: 0.0) + rounding
        val totalMatches = total == null || abs(expected - total) <= 0.10
        if (total != null && items.isNotEmpty() && !totalMatches) {
            warnings += "Expected %.2f but total is %.2f — check amounts."
                .format(Locale.US, expected, total)
        }

        val subtotalMatches = subtotal == null || items.isEmpty() || abs(subtotal - itemsSum) <= 0.05
        val consistent = items.isNotEmpty() && total != null && totalMatches && subtotalMatches

        return AiReceiptResult(
            data = ReceiptData(
                merchant = merchant,
                date = date,
                items = items,
                subtotal = subtotal,
                sstAmount = tax,
                serviceChargeAmount = serviceCharge,
                total = total,
                sstPercent = ratePercent(tax, basis),
                serviceChargePercent = ratePercent(serviceCharge, basis),
                warnings = warnings + ai.notes.map { it.trim().take(120) }.filter { it.isNotEmpty() }.take(3),
                rawText = rows.joinToString("\n")
            ),
            consistent = consistent
        )
    }
}
