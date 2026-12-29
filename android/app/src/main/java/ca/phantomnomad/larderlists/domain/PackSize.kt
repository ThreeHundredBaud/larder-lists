package ca.phantomnomad.larderlists.domain

/**
 * How many things come in one package: 18 for a carton of 18 eggs, 12 for "12 x 355 mL" cans.
 * Read from the product database's quantity ("18 eggs") or the name ("Large eggs, 18 pack").
 * A weight or volume on its own ("500 g", "2 L") is one thing, not many.
 */
object PackSize {
    private val things = "eggs?|pack|pk|ct|count|pcs?|pieces?|cans?|bottles?|bars?|rolls?|pods?|bags?|cups?|sticks?|units?|portions?|servings?|tablets?|capsules?|buns?|rolls?|muffins?|bagels?|cookies?|patties|patty|wieners?|sausages?|slices?"
    private val sized = "large|extra[ -]large|xl|medium|small|jumbo|white|brown|free[ -]run|free[ -]range|omega[ -]3|organic"

    /** "12 x 355 mL", "6x100g": a count of smaller packages. */
    private val times = Regex("""(?i)^\s*(\d{1,3})\s*[x×*]\s*\d""")
    /** "18 eggs", "18 large eggs", "24 pack", "12ct". */
    private val counted = Regex("""(?i)\b(\d{1,3})\s*(?:-\s*)?(?:(?:$sized)\s+)*(?:$things)\b""")
    /** "pack of 6", "box of 12". */
    private val packOf = Regex("""(?i)\b(?:pack|box|case|carton|bag|tray)\s+of\s+(\d{1,3})\b""")
    /** The whole quantity is just a number: "18". */
    private val bare = Regex("""^\s*(\d{1,3})\s*$""")

    /** The count in [quantity] (the database's "quantity" field), then in [name]; null if neither says. */
    fun read(quantity: String?, name: String?): Int? =
        listOfNotNull(quantity, name).firstNotNullOfOrNull { text -> fromText(text) }
            ?: quantity?.let { q -> bare.find(q)?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it in 2..500 }

    private fun fromText(text: String): Int? {
        val n = times.find(text)?.groupValues?.get(1)
            ?: packOf.find(text)?.groupValues?.get(1)
            ?: counted.find(text)?.groupValues?.get(1)
        return n?.toIntOrNull()?.takeIf { it in 2..500 }
    }
}
