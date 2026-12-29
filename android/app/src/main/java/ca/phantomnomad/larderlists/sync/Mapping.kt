package ca.phantomnomad.larderlists.sync

import ca.phantomnomad.larderlists.data.Category
import ca.phantomnomad.larderlists.data.Collections
import ca.phantomnomad.larderlists.data.Household
import ca.phantomnomad.larderlists.data.Ingredient
import ca.phantomnomad.larderlists.data.Invite
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.ListType
import ca.phantomnomad.larderlists.data.Member
import ca.phantomnomad.larderlists.data.Product
import ca.phantomnomad.larderlists.data.Recipe
import ca.phantomnomad.larderlists.data.Share
import ca.phantomnomad.larderlists.data.ShoppingList
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Converts between app records and PocketBase records.
 *
 * Each record has a "create" body (every field) and an "update" body. Update bodies leave out
 * fields the server forbids changing after creation (owner, household, which list an item is on).
 */
object Mapping {

    class Bodies(val create: JSONObject, val update: JSONObject)

    /** Request bodies for the current local copy of a record, or null if it no longer exists locally. */
    fun bodiesFor(data: LarderData, collection: String, id: String, userId: String): Bodies? = when (collection) {
        Collections.LISTS -> data.lists.find { it.id == id }?.let { listBodies(it, userId) }
        Collections.ITEMS -> data.items.find { it.id == id }?.let { itemBodies(it) }
        Collections.CATEGORIES -> data.categories.find { it.id == id }?.let { categoryBodies(it, userId) }
        Collections.PRODUCTS -> data.products.find { it.id == id }?.let { productBodies(it, userId) }
        Collections.RECIPES -> data.recipes.find { it.id == id }?.let { recipeBodies(it, userId) }
        else -> null
    }

    private fun listBodies(l: ShoppingList, userId: String): Bodies {
        val update = JSONObject()
            .put("name", l.name)
            .put("type", l.type.name.lowercase(Locale.ROOT))
            .put("group_by_category", l.groupByCategory)
            .put("track_costs", l.trackPrices)
        val create = JSONObject(update.toString())
            .put("id", l.id)
            .put("owner", l.ownerId ?: userId)
            .put("household", l.householdId ?: "")
            .put("currency", "CAD")
        return Bodies(create, update)
    }

    private fun itemBodies(i: Item): Bodies {
        val update = JSONObject()
            .put("name", i.name)
            .put("parent", i.parentId ?: "")
            .put("quantity", i.quantity)
            .put("note", i.note)
            .put("category", i.categoryId ?: "")
            .put("done", i.done)
            .put("sort_order", i.sortOrder)
            .put("icon", i.icon)
            .put("actual_price_cents", i.priceCents ?: JSONObject.NULL)
        val create = JSONObject(update.toString())
            .put("id", i.id)
            .put("list", i.listId)
        return Bodies(create, update)
    }

    private fun productBodies(p: Product, userId: String): Bodies {
        val update = JSONObject()
            .put("name_key", p.nameKey)
            .put("name", p.name)
            .put("code", p.code)
            .put("icon", p.icon)
            .put("category", p.categoryId ?: "")
            .put("last_price_cents", p.lastPriceCents ?: JSONObject.NULL)
            .put("last_price_at", p.lastPriceAt?.let { formatDate(it) } ?: "")
            .put("pack_size", p.packSize)
        val create = JSONObject(update.toString())
            .put("id", p.id)
            .put("owner", p.ownerId ?: userId)
            .put("household", p.householdId ?: "")
        return Bodies(create, update)
    }

    /** The photo isn't in here: it goes up as a file on its own (see Collections.RECIPE_PHOTOS). */
    private fun recipeBodies(r: Recipe, userId: String): Bodies {
        val update = JSONObject()
            .put("title", r.title)
            .put("icon", r.icon)
            .put("servings", r.servings)
            .put("prep_time", r.prepTime)
            .put("cook_time", r.cookTime)
            .put("ingredients", JSONArray().apply {
                r.ingredients.forEach { put(JSONObject().put("name", it.name).put("quantity", it.quantity).put("note", it.note)) }
            })
            .put("steps", JSONArray(r.steps))
            .put("notes", r.notes)
            .put("source", r.source)
            .put("tags", r.tags)
        val create = JSONObject(update.toString())
            .put("id", r.id)
            .put("owner", r.ownerId ?: userId)
            .put("household", r.householdId ?: "")
        return Bodies(create, update)
    }

    private fun categoryBodies(c: Category, userId: String): Bodies {
        val update = JSONObject()
            .put("name", c.name)
            .put("sort_order", c.sortOrder)
            .put("icon", c.icon)
        val create = JSONObject(update.toString())
            .put("id", c.id)
            .put("owner", c.ownerId ?: userId)
            .put("household", c.householdId ?: "")
        return Bodies(create, update)
    }

    // ---- From the server ---------------------------------------------------

    fun listFrom(o: JSONObject) = ShoppingList(
        id = o.getString("id"),
        name = o.optString("name"),
        type = runCatching { ListType.valueOf(o.optString("type").uppercase(Locale.ROOT)) }.getOrDefault(ListType.GENERAL),
        groupByCategory = o.optBoolean("group_by_category", true),
        trackPrices = o.optBoolean("track_costs", false),
        createdAt = parseDate(o.optString("created")),
        ownerId = o.optString("owner").ifBlank { null },
        householdId = o.optString("household").ifBlank { null },
    )

    fun itemFrom(o: JSONObject) = Item(
        id = o.getString("id"),
        listId = o.optString("list"),
        parentId = o.optString("parent").ifBlank { null },
        name = o.optString("name"),
        categoryId = o.optString("category").ifBlank { null },
        quantity = o.optString("quantity"),
        note = o.optString("note"),
        done = o.optBoolean("done", false),
        sortOrder = o.optLong("sort_order", 0L),
        icon = o.optString("icon"),
        // The server stores "no price" as 0.
        priceCents = o.optLong("actual_price_cents", 0L).takeIf { it > 0 },
    )

    fun productFrom(o: JSONObject) = Product(
        id = o.getString("id"),
        householdId = o.optString("household").ifBlank { null },
        ownerId = o.optString("owner").ifBlank { null },
        nameKey = o.optString("name_key"),
        name = o.optString("name"),
        code = o.optString("code"),
        icon = o.optString("icon"),
        categoryId = o.optString("category").ifBlank { null },
        lastPriceCents = o.optLong("last_price_cents", 0L).takeIf { it > 0 },
        lastPriceAt = parseDate(o.optString("last_price_at")).takeIf { it > 0 },
        packSize = o.optInt("pack_size", 0),
    )

    fun recipeFrom(o: JSONObject): Recipe {
        val ingredients = o.optJSONArray("ingredients") ?: JSONArray()
        val steps = o.optJSONArray("steps") ?: JSONArray()
        return Recipe(
            id = o.getString("id"),
            householdId = o.optString("household").ifBlank { null },
            ownerId = o.optString("owner").ifBlank { null },
            title = o.optString("title"),
            icon = o.optString("icon"),
            servings = o.optString("servings"),
            prepTime = o.optString("prep_time"),
            cookTime = o.optString("cook_time"),
            ingredients = (0 until ingredients.length()).mapNotNull { i ->
                ingredients.optJSONObject(i)?.let {
                    Ingredient(it.optString("name"), it.optString("quantity"), it.optString("note"))
                }
            },
            steps = (0 until steps.length()).map { steps.optString(it) },
            notes = o.optString("notes"),
            source = o.optString("source"),
            tags = o.optString("tags"),
            photo = o.optString("photo"),
            createdAt = parseDate(o.optString("created")),
        )
    }

    fun categoryFrom(o: JSONObject) = Category(
        id = o.getString("id"),
        name = o.optString("name"),
        sortOrder = o.optInt("sort_order", 0),
        householdId = o.optString("household").ifBlank { null },
        ownerId = o.optString("owner").ifBlank { null },
        icon = o.optString("icon"),
    )

    fun householdFrom(o: JSONObject) = Household(
        id = o.getString("id"),
        name = o.optString("name"),
        ownerId = o.optString("owner"),
        postalCode = o.optString("postal_code"),
        flyerStores = o.optString("flyer_stores"),
        createdAt = parseDate(o.optString("created")),
    )

    fun memberFrom(o: JSONObject) = Member(
        id = o.getString("id"),
        householdId = o.optString("household"),
        userId = o.optString("user"),
        role = o.optString("role"),
        name = o.optString("name"),
        email = o.optString("email"),
    )

    fun shareFrom(o: JSONObject) = Share(
        id = o.getString("id"),
        listId = o.optString("list"),
        userId = o.optString("user"),
        role = o.optString("role"),
        name = o.optString("name"),
        email = o.optString("email"),
    )

    fun inviteFrom(o: JSONObject) = Invite(
        id = o.getString("id"),
        email = o.optString("email"),
        householdId = o.optString("household").ifBlank { null },
        listId = o.optString("list").ifBlank { null },
        role = o.optString("role"),
    )

    /** PocketBase dates look like "2026-12-12 19:39:21.123Z". */
    private fun dateFormat() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private fun parseDate(s: String): Long {
        if (s.isBlank()) return 0L
        return runCatching { dateFormat().parse(s)?.time }.getOrNull() ?: 0L
    }

    private fun formatDate(millis: Long): String = dateFormat().format(java.util.Date(millis))
}
