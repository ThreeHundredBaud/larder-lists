package ca.phantomnomad.larderlists.domain

import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.data.categoriesFor
import ca.phantomnomad.larderlists.data.formatPrice
import java.text.DateFormat
import java.util.Date

/**
 * Lists as plain text, for sending to other apps: an AI chat to plan meals from what's on hand,
 * an email, a note. Grouped by aisle, with counts, quantities, notes and sub-items.
 */
object ListText {

    /** One list, with its name as a heading. */
    fun of(list: ShoppingList, data: LarderData): String = buildString {
        val top = data.items.filter { it.listId == list.id && it.parentId == null }
        append(list.name)
        append(if (list.isInventory) " (on hand)" else "")
        append('\n')
        append("=".repeat(list.name.length + if (list.isInventory) 10 else 0))
        append('\n')
        if (top.isEmpty()) {
            append(if (list.isInventory) "Nothing in here.\n" else "Nothing on this list.\n")
            return@buildString
        }
        val aisles = data.categoriesFor(list).sortedBy { it.sortOrder }
        val byAisle = top.groupBy { item -> aisles.find { it.id == item.categoryId } }
        val sections = aisles.mapNotNull { a -> byAisle[a]?.let { a.name to it } } +
            listOfNotNull(byAisle[null]?.let { (if (aisles.isEmpty()) "" else "Other") to it })
        for ((aisle, items) in sections) {
            append('\n')
            if (aisle.isNotEmpty()) append(aisle).append(":\n")
            val ordered = if (list.isInventory) items.sortedBy { it.name.trim().lowercase() } else items.sortedBy { it.sortOrder }
            for (item in ordered) {
                append(line(item, list))
                for (kid in data.items.filter { it.parentId == item.id }.sortedBy { it.sortOrder }) {
                    append("    ").append(line(kid, list))
                }
            }
        }
    }

    /** Several lists (such as every inventory), headed with today's date. */
    fun ofAll(title: String, lists: List<ShoppingList>, data: LarderData): String = buildString {
        append(title).append(" — ").append(DateFormat.getDateInstance(DateFormat.LONG).format(Date())).append("\n\n")
        lists.forEachIndexed { i, list ->
            if (i > 0) append("\n\n")
            append(of(list, data))
        }
    }

    /** "- Chicken breasts ×3 (frozen Dec 1)" in an inventory, "- [x] Milk, 2 L — 2%" on a shopping list. */
    private fun line(item: Item, list: ShoppingList): String = buildString {
        append("- ")
        if (!list.isInventory) append(if (item.done) "[x] " else "[ ] ")
        append(item.name)
        val count = if (list.isInventory) Inventory.count(item) else null
        when {
            count != null && count > 1 -> append(" ×").append(count)
            count == null && item.quantity.isNotBlank() -> append(", ").append(item.quantity.trim())
        }
        if (item.note.isNotBlank()) append(" — ").append(item.note.trim().replace('\n', ' '))
        if (!list.isInventory && list.trackPrices) item.priceCents?.let { append(" (").append(formatPrice(it)).append(')') }
        append('\n')
    }
}
