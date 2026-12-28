package ca.phantomnomad.larderlists.domain

import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.ShoppingList

/**
 * "You already have some": finds an item about to go on a shopping list in the household's
 * inventories (pantry, freezer...). "Bacon" finds "Maple bacon", and a scanned
 * "Maple Leaf Ready Crisp Bacon 375 g" finds "Bacon".
 */
object OnHand {
    data class Match(val item: Item, val inventory: ShoppingList) {
        /** "2 in Freezer", or "2 kg in Freezer" when the quantity isn't a count. */
        val howMuch: String
            get() {
                val count = Inventory.count(item)
                val amount = when {
                    count != null -> count.toString()
                    else -> item.quantity.trim()
                }
                return "$amount in ${inventory.name}"
            }

        /** "Maple bacon: 2 in Freezer". */
        val describe: String get() = "${item.name}: $howMuch"
    }

    /** Words that don't say what the thing is. */
    private val filler = setOf(
        "a", "an", "and", "the", "of", "with", "in", "for", "or", "&",
        "fresh", "frozen", "organic", "pack", "package", "family", "size", "value", "large", "small", "medium",
    )

    /** "Chicken Breasts, 2 kg" -> {chicken, breast}. Numbers and units are dropped. */
    fun words(name: String): Set<String> =
        name.lowercase()
            .split(Regex("[^\\p{L}]+"))
            .filter { it.length > 1 && it !in filler && it !in units }
            .map(::singular)
            .toSet()

    private val units = setOf("g", "kg", "ml", "l", "lb", "lbs", "oz", "pk", "ct")

    private fun singular(w: String): String = when {
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
        w.length > 4 && (w.endsWith("oes") || w.endsWith("ches") || w.endsWith("shes")) -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    /** True when one name's words are all in the other's: "bacon" and "maple bacon". */
    fun sameThing(a: String, b: String): Boolean {
        val wa = words(a)
        val wb = words(b)
        if (wa.isEmpty() || wb.isEmpty()) return false
        return wb.containsAll(wa) || wa.containsAll(wb)
    }

    /** What the household of [list] already has of [name], in any of its inventories. */
    fun find(data: LarderData, list: ShoppingList, name: String): List<Match> {
        if (list.isInventory) return emptyList()
        val inventories = data.lists.filter { it.isInventory && it.householdId == list.householdId }.associateBy { it.id }
        if (inventories.isEmpty()) return emptyList()
        return data.items
            .filter { it.parentId == null && !it.done && it.listId in inventories && sameThing(name, it.name) }
            .map { Match(it, inventories.getValue(it.listId)) }
            .sortedBy { it.item.name.lowercase() }
    }
}
