package ca.phantomnomad.larderlists.domain

import ca.phantomnomad.larderlists.data.Category
import ca.phantomnomad.larderlists.data.Item

/** What a row's checkbox shows. PARTIAL is the dash: some sub-items bought, not all. */
enum class CheckState { NONE, PARTIAL, ALL }

fun checkState(item: Item, children: List<Item>): CheckState {
    if (children.isEmpty()) return if (item.done) CheckState.ALL else CheckState.NONE
    return when (children.count { it.done }) {
        0 -> CheckState.NONE
        children.size -> CheckState.ALL
        else -> CheckState.PARTIAL
    }
}

/**
 * Tapping a top-level checkbox. With no sub-items it simply flips.
 * With sub-items it checks them all, unless they're all checked already, in which case it unchecks them all.
 * Returns every item that changed.
 */
fun toggleParent(parent: Item, children: List<Item>): List<Item> {
    if (children.isEmpty()) return listOf(parent.copy(done = !parent.done))
    val target = checkState(parent, children) != CheckState.ALL
    return listOf(parent.copy(done = target)) + children.map { it.copy(done = target) }
}

/** Tapping a sub-item checkbox. The parent's own done flag follows "all sub-items done". */
fun toggleChild(parent: Item, children: List<Item>, child: Item): List<Item> {
    val updatedChild = child.copy(done = !child.done)
    val newChildren = children.map { if (it.id == child.id) updatedChild else it }
    return listOf(updatedChild, parent.copy(done = newChildren.all { it.done }))
}

/** Key used to remember an item's category: "  Milk " and "milk" are the same item. */
fun nameKey(name: String): String = name.trim().lowercase()

/** A block of rows under one heading. title == null means "no heading" (grouping turned off). */
data class Section(val title: String?, val categoryId: String?, val items: List<Item>)

/**
 * Splits a list's top-level items into aisle sections in the user's category order.
 * Uncategorized items (or ones whose category was deleted) come first so they get noticed and filed.
 * Empty categories are left out.
 */
fun buildSections(
    topLevel: List<Item>,
    categories: List<Category>,
    grouped: Boolean,
    /** A to Z by name (pantries and freezers), instead of the order they were added. */
    alphabetical: Boolean = false,
): List<Section> {
    val sorted = if (alphabetical) {
        topLevel.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it: Item -> it.name.trim() }.thenBy { it.sortOrder })
    } else topLevel.sortedBy { it.sortOrder }
    if (!grouped) return if (sorted.isEmpty()) emptyList() else listOf(Section(null, null, sorted))

    val known = categories.associateBy { it.id }
    val byCategory = sorted.groupBy { item -> item.categoryId?.takeIf { it in known } }

    val result = mutableListOf<Section>()
    byCategory[null]?.let { result += Section("Uncategorized", null, it) }
    for (category in categories.sortedBy { it.sortOrder }) {
        byCategory[category.id]?.let { result += Section(category.name, category.id, it) }
    }
    return result
}
