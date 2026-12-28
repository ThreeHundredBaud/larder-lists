package ca.phantomnomad.larderlists.domain

import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.ShoppingList

/**
 * Putting the shopping away: guesses which inventory (Pantry, Freezer, Fresh fruit & veg...) each
 * bought item goes to. It's only a first guess; every one can be changed or skipped.
 */
object PutAway {
    /** The kinds of place an inventory can be, told apart by its name. */
    enum class Place { FREEZER, FRIDGE, PRODUCE, PANTRY, OTHER }

    fun placeOf(inventoryName: String): Place {
        val n = inventoryName.lowercase()
        return when {
            "freez" in n -> Place.FREEZER
            "fruit" in n || "veg" in n || "produce" in n -> Place.PRODUCE
            "fridge" in n || "refrig" in n -> Place.FRIDGE
            "pantry" in n || "cupboard" in n || "larder" in n || "cellar" in n -> Place.PANTRY
            else -> Place.OTHER
        }
    }

    /** An emoji for an inventory, from its name. */
    fun emojiFor(inventoryName: String): String = when (placeOf(inventoryName)) {
        Place.FREEZER -> "❄️"
        Place.FRIDGE -> "🧊"
        Place.PRODUCE -> "🥕"
        Place.PANTRY -> "🥫"
        Place.OTHER -> "📦"
    }

    private val frozenWords = listOf("frozen", "ice cream", "popsicle", "freezie", "gelato", "sherbet")
    private val fridgeWords = listOf(
        "milk", "cream", "yogurt", "yoghurt", "cheese", "butter", "egg", "juice", "deli", "salami", "ham",
        "hummus", "tofu", "sour cream", "cottage",
    )
    private val meatWords = listOf("bacon", "beef", "pork", "chicken", "turkey", "sausage", "steak", "lamb", "fish", "salmon", "shrimp", "ground")

    /** Aisles that aren't food: these stay on the list unless you pick a place. */
    private val notFoodAisles = listOf("household", "clean", "personal", "pharmacy", "health", "baby", "pet", "paper", "laundry", "beauty")

    /**
     * Where [name] most likely goes, among [inventories]: the one that already has it, the one it
     * was put away in last time ([lastTime]), then a guess from its name and [aisleName]. Null: skip.
     */
    fun guess(
        name: String,
        aisleName: String?,
        inventories: List<ShoppingList>,
        alreadyIn: List<String>,
        lastTime: String?,
    ): String? {
        if (inventories.isEmpty()) return null
        val ids = inventories.map { it.id }.toSet()
        alreadyIn.firstOrNull { it in ids }?.let { return it }
        lastTime?.takeIf { it in ids }?.let { return it }

        val n = name.lowercase()
        val aisle = aisleName.orEmpty().lowercase()
        fun first(vararg places: Place) =
            places.firstNotNullOfOrNull { p -> inventories.firstOrNull { placeOf(it.name) == p }?.id }

        return when {
            notFoodAisles.any { it in aisle } -> null
            frozenWords.any { it in n } || "frozen" in aisle || "freez" in aisle -> first(Place.FREEZER)
            "produce" in aisle || "fruit" in aisle || "veg" in aisle -> first(Place.PRODUCE, Place.FRIDGE)
            "meat" in aisle || meatWords.any { Regex("\\b$it").containsMatchIn(n) } -> first(Place.FRIDGE, Place.FREEZER)
            "dairy" in aisle || "deli" in aisle || fridgeWords.any { Regex("\\b$it").containsMatchIn(n) } ->
                first(Place.FRIDGE, Place.PANTRY)
            else -> first(Place.PANTRY, Place.OTHER)
        }
    }

    /** How many a bought item adds: its quantity when that's a plain number ("3"), else 1. */
    fun howMany(item: Item): Int = item.quantity.trim().toIntOrNull()?.takeIf { it in 1..999 } ?: 1
}
