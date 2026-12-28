package ca.phantomnomad.larderlists.data

import java.security.SecureRandom

/** INVENTORY is what you have on hand (a freezer, a pantry), not what to buy. */
enum class ListType { GROCERY, GIFT, GENERAL, INVENTORY }

data class ShoppingList(
    val id: String,
    val name: String,
    val type: ListType,
    val groupByCategory: Boolean,
    val createdAt: Long,
    /** Server user id of the owner. Null until the list is first synced. */
    val ownerId: String? = null,
    /** Household the list belongs to, or null for a personal list. */
    val householdId: String? = null,
    /** Ask for prices when items are scanned or bought, and show a running total. */
    val trackPrices: Boolean = false,
) {
    val isInventory: Boolean get() = type == ListType.INVENTORY
}

/** An aisle. Household aisles have householdId set; personal aisles don't. */
data class Category(
    val id: String,
    val name: String,
    val sortOrder: Int,
    val householdId: String? = null,
    val ownerId: String? = null,
    /** Emoji shown for the aisle; blank means "use the default for this aisle's name". */
    val icon: String = "",
)

/**
 * Product memory, shared by a household (or kept for yourself): a product's name, barcode, emoji,
 * aisle and the last price paid. Barcode scans look products up here first, and price boxes show
 * "last time" from here.
 */
data class Product(
    val id: String,
    val householdId: String?,
    val ownerId: String?,
    val nameKey: String,
    val name: String,
    val code: String = "",
    val icon: String = "",
    val categoryId: String? = null,
    val lastPriceCents: Long? = null,
    val lastPriceAt: Long? = null,
    /** How many come in one package (18 for a carton of eggs); 0 means one. */
    val packSize: Int = 0,
)

/** A household: a group of people who share all its lists and aisles. */
data class Household(
    val id: String,
    val name: String,
    val ownerId: String,
    /** Where its store fliers come from, like "T9W1B8"; blank means the server's default. */
    val postalCode: String = "",
    /** Which stores' fliers: "grocery", "all", or store names separated by commas; blank means the server's default. */
    val flyerStores: String = "",
    val createdAt: Long = 0L,
)

/** "T9W1B8" as "T9W 1B8"; anything else (a US ZIP code) as it is. */
fun prettyPostal(code: String): String =
    if (code.length == 6 && code[0].isLetter()) code.substring(0, 3) + " " + code.substring(3) else code

/** Someone in a household. [name] and [email] are copied onto the membership by the server. */
/** The households [userId] is in, oldest first. */
fun LarderData.householdsOf(userId: String?): List<Household> =
    households
        .filter { h -> members.any { it.householdId == h.id && (userId == null || it.userId == userId) } }
        .sortedWith(compareBy({ it.createdAt }, { it.name.lowercase() }))

/**
 * Where new lists and recipes go by default: the household [userId] chose ([chosen]) if they're
 * still in it, otherwise their oldest household, or null (just them) if they're in none.
 */
fun LarderData.defaultHouseholdFor(userId: String?, chosen: String?): String? {
    val mine = householdsOf(userId)
    return mine.find { it.id == chosen }?.id ?: mine.firstOrNull()?.id
}

data class Member(
    val id: String,
    val householdId: String,
    val userId: String,
    val role: String,
    val name: String,
    val email: String,
) {
    val displayName: String get() = name.ifBlank { email }
}

/** Someone a single list is shared with (outside any household). */
data class Share(
    val id: String,
    val listId: String,
    val userId: String,
    val role: String,
    val name: String,
    val email: String,
) {
    val displayName: String get() = name.ifBlank { email }
}

/** An invitation waiting for someone to sign up or verify their email. */
data class Invite(
    val id: String,
    val email: String,
    val householdId: String?,
    val listId: String?,
    val role: String,
)

/** One line of a recipe's ingredients: "2 cups" of "flour", with an optional note ("sifted"). */
data class Ingredient(
    val name: String,
    val quantity: String = "",
    val note: String = "",
)

/**
 * A saved recipe, kept for a household (or for yourself), like lists.
 *
 * [photo] is the photo's file name on the server (blank for none). A photo chosen on this phone
 * is kept in [RecipePhotos] and sent separately, so [photoLocal] is true until it has been uploaded.
 */
data class Recipe(
    val id: String,
    val householdId: String?,
    val ownerId: String?,
    val title: String,
    val icon: String = "",
    val servings: String = "",
    val prepTime: String = "",
    val cookTime: String = "",
    val ingredients: List<Ingredient> = emptyList(),
    val steps: List<String> = emptyList(),
    val notes: String = "",
    val source: String = "",
    /** Tags such as "Dinner, Baking", as typed. */
    val tags: String = "",
    val photo: String = "",
    val photoLocal: Boolean = false,
    val createdAt: Long = 0L,
) {
    val tagList: List<String> get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val hasPhoto: Boolean get() = photoLocal || photo.isNotBlank()
}

/** A meal Claude suggested from what's on hand, with its recipe. */
data class MealIdea(
    val title: String,
    val emoji: String,
    val summary: String,
    val totalTime: String,
    val servings: String,
    /** The on-hand items it uses. */
    val uses: List<String>,
    /** What you'd need to buy for it. */
    val alsoNeed: List<String>,
    val ingredients: List<Ingredient>,
    val steps: List<String>,
    val tags: List<String>,
)

/** One line of a shopping list Claude made from a recipe, before the user reviews it. */
data class ImportedItem(
    val name: String,
    val quantity: String,
    val recipes: List<String>,
    val aisle: String,
    val emoji: String,
    val staple: Boolean,
    val optional: Boolean,
    val note: String,
)

/** An item to add to a list in one go (from recipe import). */
data class NewItem(
    val name: String,
    val quantity: String,
    val note: String,
    val categoryId: String?,
    val icon: String,
)

enum class OpKind { UPSERT, DELETE }

/**
 * A local change waiting to be sent to the server. The record itself isn't stored here:
 * the current local copy is sent when the op goes out, so several edits become one request.
 * [seq] changes whenever the op is touched again, so a change made while a send is in
 * flight is never mistaken for one that was already sent.
 */
data class PendingOp(
    val collection: String,
    val id: String,
    val kind: OpKind,
    val seq: Long,
)

/** A list entry. Top-level items have parentId == null; sub-items point at their parent (one level only). */
data class Item(
    val id: String,
    val listId: String,
    val parentId: String?,
    val name: String,
    val categoryId: String? = null,
    val quantity: String = "",
    val note: String = "",
    val done: Boolean = false,
    val sortOrder: Long = 0,
    /** The item's own emoji; blank means "show its aisle's emoji". */
    val icon: String = "",
    /** What was paid for it, in cents, if recorded. */
    val priceCents: Long? = null,
)

data class LarderData(
    val lists: List<ShoppingList> = emptyList(),
    val categories: List<Category> = emptyList(),
    val items: List<Item> = emptyList(),
    /** Lower-cased item name -> category id, so "milk" lands in Dairy automatically next time. */
    val itemMemory: Map<String, String> = emptyMap(),
    /** Lower-cased item name -> emoji, so carrots get their carrot again next time. */
    val iconMemory: Map<String, String> = emptyMap(),
    /** Changes not yet sent to the server, oldest first. Empty when not signed in. */
    val outbox: List<PendingOp> = emptyList(),
    /** Product memory: barcodes, names and last prices. */
    val products: List<Product> = emptyList(),
    // Sharing information. Read from the server on each sync and changed only through it,
    // so it isn't queued in the outbox.
    val households: List<Household> = emptyList(),
    val members: List<Member> = emptyList(),
    val shares: List<Share> = emptyList(),
    val invites: List<Invite> = emptyList(),
    val recipes: List<Recipe> = emptyList(),
)

/** The aisles that apply to a list: its household's aisles, or your personal ones. */
fun LarderData.categoriesFor(list: ShoppingList): List<Category> =
    categories.filter { it.householdId == list.householdId }

object Collections {
    const val LISTS = "lists"
    const val ITEMS = "items"
    const val CATEGORIES = "categories"
    const val PRODUCTS = "products"
    const val RECIPES = "recipes"

    /**
     * Not a server collection: an op here means "upload (or remove) this recipe's photo", sent
     * after the recipe itself, since photos go up as a file rather than in the record's JSON.
     */
    const val RECIPE_PHOTOS = "recipe_photos"
}

/** "$6.49" from 649 cents. */
fun formatPrice(cents: Long): String = "$" + String.format(java.util.Locale.US, "%d.%02d", cents / 100, cents % 100)

/** 649 cents from "6.49", "$6.49", "6,49" or "6"; null if it isn't a price. */
fun parsePrice(text: String): Long? {
    val clean = text.trim().removePrefix("$").replace(',', '.').trim()
    if (clean.isEmpty()) return null
    val value = clean.toBigDecimalOrNull() ?: return null
    if (value.signum() < 0) return null
    return value.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
}

/** Default aisles with their emoji, in a typical store-walking order. */
val DEFAULT_CATEGORIES = listOf(
    "Produce" to "🥕",
    "Meat and Seafood" to "🥩",
    "Deli" to "🧀",
    "Dairy and Eggs" to "🥛",
    "Bread and Bakery" to "🍞",
    "Frozen Foods" to "❄️",
    "Pantry Staples" to "🥫",
    "Breakfast and Cereal" to "🥣",
    "Baking Supplies" to "🧁",
    "Snacks" to "🍿",
    "Candy" to "🍬",
    "Beverages" to "🥤",
    "Alcohol" to "🍷",
    "Household" to "🧻",
    "Pet" to "🐾",
    "Pharmacy" to "💊",
    "Clothes" to "👕",
    "Electronics" to "🔌",
    "Toys" to "🧸",
    "Sporting Goods" to "⚽",
    "Camping" to "⛺",
    "Automotive" to "🚗",
    "Seasonal" to "🎄",
)

/** 15-character lowercase ids, the same format PocketBase uses, so records can keep their id when synced. */
object Ids {
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
    private val random = SecureRandom()

    fun newId(): String = buildString(15) {
        repeat(15) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }
}
