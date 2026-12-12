package com.example.miniproject.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.miniproject.data.Category
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeChip
import com.example.miniproject.ui.theme.MoneeGradientButton
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.moneeFieldColors

/** Shared category picker used by Expenses and Budget Management. */
@Composable
fun CategorySelector(
    categories: List<Category>,
    selectedCategoryId: String?,
    isLoading: Boolean,
    onSelect: (Category) -> Unit,
    onAddCategory: () -> Unit,
) {
    when {
        isLoading -> Text("Loading categories...", fontSize = 13.sp, color = MoneeMuted)
        else ->
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(categories, key = { it.categoryId.ifBlank { it.name } }) { category ->
                    MoneeChip(
                        selected = selectedCategoryId == category.categoryId,
                        onClick = { onSelect(category) },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(category.icon ?: "•", fontSize = 16.sp)
                        Text(
                            category.name,
                            fontSize = 13.sp,
                            fontWeight =
                                if (selectedCategoryId == category.categoryId) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                        )
                    }
                }

                item {
                    MoneeChip(
                        selected = false,
                        onClick = onAddCategory,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Text("Add category", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
    }
}

// Shared white "Add category" dialog used for expenses, income, and budget management (name max 30 characters)
private val CATEGORY_ICONS = listOf(
    "💰", "🍜", "🚌", "🛍️", "🛒", "📄", "🎬", "🏠", "💊", "🎓", "✈️", "🎁", "💼", "📈"
)

/** Reusable form for creating a user-owned category in Expenses, Income, and Budget Management. */
@Composable
fun AddCategoryDialog(
    title: String = "Add category",
    isSaving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (name: String, icon: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf(CATEGORY_ICONS.first()) }
    var nameError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = { if (!isSaving) onDismiss() }) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MoneeBorder)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MoneeInk
                )
                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        if (it.length <= 30) {
                            name = it
                            nameError = null
                        } else {
                            nameError = "Category name cannot exceed 30 characters"
                        }
                    },
                    label = { Text("Category name") },
                    singleLine = true,
                    enabled = !isSaving,
                    isError = nameError != null,
                    supportingText = {
                        if (nameError != null) {
                            Text(nameError ?: "", color = MaterialTheme.colorScheme.error)
                        } else {
                            Text("${name.length}/30")
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = moneeFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = icon,
                    onValueChange = { icon = it.trim().take(4) },
                    label = { Text("Emoji icon") },
                    placeholder = { Text("Choose or type an emoji") },
                    singleLine = true,
                    enabled = !isSaving,
                    shape = RoundedCornerShape(12.dp),
                    colors = moneeFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("Suggestions", fontSize = 12.sp, color = MoneeMuted)
                Spacer(modifier = Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(CATEGORY_ICONS) { emoji ->
                        MoneeChip(
                            selected = icon == emoji,
                            onClick = { icon = emoji },
                            shape = RoundedCornerShape(12.dp)
                        ) { Text(emoji, fontSize = 18.sp) }
                    }
                }

                error?.let {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                Spacer(modifier = Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(50.dp),
                        border = BorderStroke(1.dp, MoneeBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneeInk)
                    ) { Text("Cancel") }
                    MoneeGradientButton(
                        onClick = {
                            val trimmed = name.trim()
                            when {
                                trimmed.isEmpty() -> nameError = "Category name is required"
                                trimmed.length > 30 -> nameError = "Category name cannot exceed 30 characters"
                                else -> onSave(trimmed, icon)
                            }
                        },
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text(if (isSaving) "Saving..." else "Save", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}