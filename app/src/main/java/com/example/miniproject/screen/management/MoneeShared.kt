/*
 * ============================================================================
 * Monee — Shared UI Theme, Formatting Helpers & Components
 * File: MoneeShared.kt
 * ============================================================================
 * Place all 4 files (MoneeShared.kt, BudgetManagement.kt, SavingsManagement.kt,
 * FinancialReport.kt) inside the same package: com.monee.app
 * ============================================================================
 */
package com.example.miniproject.screen.management

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.miniproject.ui.theme.MoneeYellow
import com.example.miniproject.ui.theme.MoneeYellowLight
import com.example.miniproject.ui.theme.MoneeYellowSoft
import com.example.miniproject.ui.theme.MoneeThemeState
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// ============================================================================
// 1. DESIGN TOKENS & YELLOW/GOLD THEME PALETTE
// ============================================================================
object MoneeColors {
    val BrandYellow: Color get() = MoneeYellowLight
    val BrandGold: Color get() = MoneeYellow
    val BrandDeep: Color get() = if (MoneeThemeState.isDark) Color(0xFFFFD76A) else Color(0xFFE2B72F)
    val BrandDarkGold: Color get() = if (MoneeThemeState.isDark) Color(0xFFFFD76A) else Color(0xFFA16207)
    val BrandSoft: Color get() = MoneeYellowSoft
    val BrandLight: Color get() = if (MoneeThemeState.isDark) Color(0xFF39331C) else Color(0xFFFFFBEB)
    val BrandBadgeBg: Color get() = MoneeYellowSoft
    val HeroStart: Color get() = if (MoneeThemeState.isDark) Color(0xFF443C24) else Color(0xFFFFF9DF)
    val HeroMiddle: Color get() = if (MoneeThemeState.isDark) Color(0xFF554923) else Color(0xFFFFF0B8)
    val HeroEnd: Color get() = if (MoneeThemeState.isDark) Color(0xFF665526) else Color(0xFFFFE596)

    val SurfaceBg: Color get() = if (MoneeThemeState.isDark) Color(0xFF171717) else Color(0xFFF5F7FA)
    val CardWhite: Color get() = if (MoneeThemeState.isDark) Color(0xFF282828) else Color(0xFFFFFFFF)
    val InkDark: Color get() = if (MoneeThemeState.isDark) Color(0xFFF4F4F5) else Color(0xFF0F172A)
    val Slate700: Color get() = if (MoneeThemeState.isDark) Color(0xFFE4E4E7) else Color(0xFF334155)
    val Slate500: Color get() = if (MoneeThemeState.isDark) Color(0xFFC4C4CC) else Color(0xFF64748B)
    val Slate400: Color get() = if (MoneeThemeState.isDark) Color(0xFFA1A1AA) else Color(0xFF94A3B8)
    val Slate200: Color get() = if (MoneeThemeState.isDark) Color(0xFF52525B) else Color(0xFFE2E8F0)
    val Slate100: Color get() = if (MoneeThemeState.isDark) Color(0xFF3F3F46) else Color(0xFFF1F5F9)

    val WarningOrange = Color(0xFFF97316)
    val WarningBg: Color get() = if (MoneeThemeState.isDark) Color(0xFF422B16) else Color(0xFFFFF7ED)
    val WarningBorder: Color get() = if (MoneeThemeState.isDark) Color(0xFF8A5A24) else Color(0xFFFED7AA)
    val WarningText: Color get() = if (MoneeThemeState.isDark) Color(0xFFFFC078) else Color(0xFF9A3412)

    val DangerRed = Color(0xFFEF4444)
    val DangerBg: Color get() = if (MoneeThemeState.isDark) Color(0xFF442020) else Color(0xFFFEF2F2)
    val DangerBorder: Color get() = if (MoneeThemeState.isDark) Color(0xFF8C3A3A) else Color(0xFFFECACA)
    val DangerText: Color get() = if (MoneeThemeState.isDark) Color(0xFFFFA0A0) else Color(0xFF991B1B)

    val InfoBlue = Color(0xFF3B82F6)
    val InfoBg: Color get() = if (MoneeThemeState.isDark) Color(0xFF1E3248) else Color(0xFFEFF6FF)
    val InfoBorder: Color get() = if (MoneeThemeState.isDark) Color(0xFF3B668E) else Color(0xFFBFDBFE)
    val InfoText: Color get() = if (MoneeThemeState.isDark) Color(0xFFA9D4FF) else Color(0xFF1E3A8A)
}

val CategoryColorsMap: Map<String, Color> =
    mapOf(
        "Food" to Color(0xFFEAB308),
        "Food & Dining" to Color(0xFFEAB308),
        "Transport" to Color(0xFF3B82F6),
        "Transportation" to Color(0xFF3B82F6),
        "Bills" to Color(0xFF06B6D4),
        "Bills & Utilities" to Color(0xFFCA8A04),
        "Entertainment" to Color(0xFFEF4444),
        "Shopping" to Color(0xFF8B5CF6),
        "Groceries" to Color(0xFF22C55E),
        "Education" to Color(0xFFFACC15),
        "Healthcare" to Color(0xFFEC4899),
        "Others" to Color(0xFF64748B),
        "Other" to Color(0xFF64748B),
    )

private val ReportCategoryPalette =
    listOf(
        Color(0xFFEAB308), Color(0xFF3B82F6), Color(0xFF22C55E),
        Color(0xFFEF4444), Color(0xFF8B5CF6), Color(0xFFEC4899),
        Color(0xFF06B6D4), Color(0xFFF97316), Color(0xFF14B8A6),
        Color(0xFF6366F1), Color(0xFF84CC16), Color(0xFFA855F7),
    )

/** Stable color so each category looks different and remains consistent across reports. */
fun reportCategoryColor(category: String): Color {
    CategoryColorsMap[category]?.let { return it }
    val index =
        (category.lowercase(Locale.ENGLISH).hashCode() and Int.MAX_VALUE) %
            ReportCategoryPalette.size
    return ReportCategoryPalette[index]
}

// ============================================================================
// 2. SHARED FORMATTING HELPERS
// ============================================================================
fun formatRM(amount: Double): String {
    val nf =
        NumberFormat.getNumberInstance(Locale("en", "MY")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
    return "RM ${nf.format(amount)}"
}

fun formatShortDate(isoDate: String): String {
    return try {
        val date = LocalDate.parse(isoDate)
        date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    } catch (_: Exception) {
        isoDate
    }
}

fun formatShortDate(date: LocalDate): String {
    return date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
}

fun formatDateTime(dt: LocalDateTime): String {
    return dt.format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH))
}

/** Read-only ISO date field using the same Material calendar style as Split Bill flows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneeDateField(
    value: String,
    label: String,
    onDateSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    var showCalendar by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                Icon(Icons.Default.DateRange, contentDescription = "Select $label")
            },
            isError = isError,
            supportingText = supportingText?.let { message ->
                {
                    Text(
                        message,
                        color = if (isError) MoneeColors.DangerRed else MoneeColors.Slate500,
                    )
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier =
                Modifier.matchParentSize().clickable(
                    onClickLabel = "Select $label",
                    onClick = { showCalendar = true },
                )
        )
    }

    if (showCalendar) {
        val selectedDate = runCatching { LocalDate.parse(value) }.getOrDefault(LocalDate.now())
        val pickerState =
            rememberDatePickerState(
                initialSelectedDateMillis =
                    selectedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            )
        DatePickerDialog(
            onDismissRequest = { showCalendar = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            onDateSelected(
                                Instant.ofEpochMilli(millis)
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate()
                                    .toString()
                            )
                        }
                        showCalendar = false
                    }
                ) {
                    Text("OK", color = MoneeColors.BrandDarkGold, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCalendar = false }) {
                    Text("Cancel", color = MoneeColors.Slate500)
                }
            },
        ) {
            DatePicker(
                state = pickerState,
                colors =
                    DatePickerDefaults.colors(
                        containerColor = MoneeColors.CardWhite,
                        titleContentColor = MoneeColors.InkDark,
                        headlineContentColor = MoneeColors.InkDark,
                        weekdayContentColor = MoneeColors.Slate700,
                        dayContentColor = MoneeColors.InkDark,
                        selectedDayContainerColor = MoneeColors.BrandGold,
                        selectedDayContentColor = Color(0xFF202020),
                        todayContentColor = MoneeColors.BrandDarkGold,
                        todayDateBorderColor = MoneeColors.BrandGold,
                    )
            )
        }
    }
}

// ============================================================================
// 3. SHARED REUSABLE UI COMPONENTS
// ============================================================================
@Composable
fun KpiCard(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Surface(
        color = MoneeColors.CardWhite,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MoneeColors.Slate100),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                label,
                fontSize = 11.sp,
                color = MoneeColors.Slate400,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = valueColor)
        }
    }
}

@Composable
fun InsightCard(title: String, body: String, bg: Color, border: Color, titleColor: Color) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = titleColor)
            Spacer(Modifier.height(2.dp))
            Text(body, fontSize = 10.sp, color = MoneeColors.Slate700, lineHeight = 14.sp)
        }
    }
}

@Composable
fun ConfirmDeleteDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(message, fontSize = 13.sp, color = MoneeColors.Slate700) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MoneeColors.DangerRed,
                        contentColor = Color.White,
                    ),
            ) {
                Text("Confirm", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = MoneeColors.Slate700) }
        },
    )
}
