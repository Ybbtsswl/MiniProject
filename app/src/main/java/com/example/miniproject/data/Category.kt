package com.example.miniproject.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Category(
    @SerialName("category_id") val categoryId: String = "",
    val name: String = "",
    val icon: String? = null,
    val description: String? = null,
    @SerialName("user_id") val userId: String? = null
) {
    companion object {
        fun userCreated(
            userId: String,
            name: String,
            icon: String,
            description: String? = null,
        ): Category {
            require(name.isNotBlank()) { "Enter a category name." }
            return Category(
                name = name.trim(),
                icon = icon.trim().ifBlank { "•" },
                description = description?.trim()?.takeIf { it.isNotBlank() },
                userId = userId,
            )
        }
    }
}

data class CategoryDefinition(
    val key: String,
    val name: String,
    val icon: String,
    val aliases: Set<String> = emptySet(),
) {
    fun matches(value: String): Boolean {
        return name.equals(value, ignoreCase = true) ||
                aliases.any { alias -> alias.equals(value, ignoreCase = true) }
    }
}

object Categories {
    val Food =
        CategoryDefinition(
            key = "food",
            name = "Food & Dining",
            icon = "🍔",
            aliases = setOf("Food", "Food & drinks"),
        )

    val Housing =
        CategoryDefinition(
            key = "housing",
            name = "Housing & Utilities",
            icon = "🏠",
            aliases = setOf("Bills"),
        )

    val Transportation =
        CategoryDefinition(
            key = "transportation",
            name = "Transportation",
            icon = "🚗",
            aliases = setOf("Transport"),
        )

    val Shopping = CategoryDefinition(key = "shopping", name = "Shopping", icon = "🛍️")

    val Entertainment =
        CategoryDefinition(key = "entertainment", name = "Entertainment", icon = "🎬")

    val Other = CategoryDefinition(key = "other", name = "Other", icon = "💰")

    val all: List<CategoryDefinition> =
        listOf(Food, Housing, Transportation, Shopping, Entertainment, Other)

    fun findByName(value: String): CategoryDefinition? {
        return all.firstOrNull { category -> category.matches(value) }
    }
}
