package ca.phantomnomad.larderlists.data

import android.content.Context
import ca.phantomnomad.larderlists.domain.Inventory
import ca.phantomnomad.larderlists.domain.PutAway
import ca.phantomnomad.larderlists.domain.nameKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Holds all lists in memory and saves them to a JSON file in the app's private storage.
 *
 * When signed in ([syncUserId] set), every local change is compared with the previous state and
 * the changed records are queued in [LarderData.outbox] for the sync engine to send.
 * Data arriving from the server goes through [applyServerSnapshot], which never queues anything.
 */
class LarderStore private constructor(private val file: File) {

    private val _data = MutableStateFlow(load())
    val data: StateFlow<LarderData> = _data.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null
    private val writeLock = Any()
    private val seq = AtomicLong(_data.value.outbox.maxOfOrNull { it.seq } ?: 0L)

    /** Server user id while signed in; null means local-only (nothing is queued). */
    @Volatile
    var syncUserId: String? = null

    /** Called after every local change, so the sync engine can send it. */
    @Volatile
    var onLocalChange: (() -> Unit)? = null

    /** Recipe photos kept on this phone. */
    val photos = RecipePhotos(File(file.parentFile, "recipe-photos"))

    // ---- Lists -------------------------------------------------------------

    /** Creates a list and returns its id. Grocery lists start grouped by aisle. */
    fun createList(name: String, type: ListType, householdId: String? = null): String {
        val list = ShoppingList(
            id = Ids.newId(),
            name = name.trim(),
            type = type,
            groupByCategory = type == ListType.GROCERY,
            createdAt = System.currentTimeMillis(),
            ownerId = syncUserId,
            householdId = householdId,
        )
        mutate { it.copy(lists = it.lists + list) }
        return list.id
    }

    fun deleteList(listId: String) = mutate { d ->
        d.copy(
            lists = d.lists.filterNot { it.id == listId },
            items = d.items.filterNot { it.listId == listId },
        )
    }

    fun setTrackPrices(listId: String, on: Boolean) = mutate { d ->
        d.copy(lists = d.lists.map { if (it.id == listId) it.copy(trackPrices = on) else it })
    }

    fun setGroupByCategory(listId: String, grouped: Boolean) = mutate { d ->
        d.copy(lists = d.lists.map { if (it.id == listId) it.copy(groupByCategory = grouped) else it })
    }

    // ---- Items -------------------------------------------------------------

    /** Adds an item (parentId == null) or a sub-item. Blank names are ignored. */
    fun addItem(listId: String, parentId: String?, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        mutate { d ->
            val siblings = d.items.filter { it.listId == listId && it.parentId == parentId }
            val item = Item(
                id = Ids.newId(),
                listId = listId,
                parentId = parentId,
                name = clean,
                // Sub-items always sit under their parent's category, so only top-level items look it up.
                categoryId = if (parentId == null) d.itemMemory[nameKey(clean)] else null,
                sortOrder = (siblings.maxOfOrNull { it.sortOrder } ?: 0L) + 1,
            )
            // A new, unbought sub-item means the parent is no longer fully bought.
            val items = if (parentId == null) d.items else d.items.map {
                if (it.id == parentId) it.copy(done = false) else it
            }
            d.copy(items = items + item)
        }
    }

    /**
     * Saves the details box: creates a new top-level item (existingId == null) or updates one,
     * removes sub-items not in [keepChildIds], and adds [newChildNames] as new sub-items.
     * For a sub-item, only name, quantity and note change.
     */
    fun saveItem(
        listId: String,
        existingId: String?,
        name: String,
        quantity: String,
        note: String,
        categoryId: String?,
        icon: String,
        keepChildIds: Set<String>,
        newChildNames: List<String>,
        priceCents: Long? = null,
    ) = mutate { d ->
        val existing = existingId?.let { id -> d.items.find { it.id == id } }
        val isSubItem = existing?.parentId != null
        val item = existing?.let { e ->
            e.copy(
                name = name,
                quantity = quantity,
                note = note,
                categoryId = if (isSubItem) e.categoryId else categoryId,
                icon = if (isSubItem) e.icon else icon,
                priceCents = priceCents,
            )
        } ?: Item(
            id = Ids.newId(),
            listId = listId,
            parentId = null,
            name = name,
            categoryId = categoryId,
            quantity = quantity,
            note = note,
            icon = icon,
            priceCents = priceCents,
            sortOrder = (d.items.filter { it.listId == listId && it.parentId == null }.maxOfOrNull { it.sortOrder } ?: 0L) + 1,
        )

        var items = d.items.filterNot { it.id == item.id } + item
        if (!isSubItem) {
            items = items.filterNot { it.parentId == item.id && it.id !in keepChildIds }
            var order = items.filter { it.parentId == item.id }.maxOfOrNull { it.sortOrder } ?: 0L
            items = items + newChildNames.map { childName ->
                order += 1
                Item(id = Ids.newId(), listId = listId, parentId = item.id, name = childName, sortOrder = order)
            }
        }

        val key = nameKey(name)
        val memory = if (isSubItem) d.itemMemory else {
            if (categoryId != null) d.itemMemory + (key to categoryId) else d.itemMemory - key
        }
        val icons = if (isSubItem) d.iconMemory else {
            if (icon.isNotBlank()) d.iconMemory + (key to icon) else d.iconMemory - key
        }
        // A newly entered price becomes this product's "last price".
        val householdId = d.lists.find { it.id == listId }?.householdId
        val products = if (priceCents != null && priceCents != existing?.priceCents) {
            withProduct(d, householdId, name, null, null, null, priceCents)
        } else {
            d.products
        }
        d.copy(items = syncParents(items), itemMemory = memory, iconMemory = icons, products = products)
    }

    /** Adds several top-level items to the end of a list at once (from recipe import). */
    fun addItems(listId: String, newItems: List<NewItem>) {
        if (newItems.isEmpty()) return
        mutate { d ->
            var order = d.items.filter { it.listId == listId && it.parentId == null }.maxOfOrNull { it.sortOrder } ?: 0L
            val added = newItems.map { n ->
                order += 1
                Item(
                    id = Ids.newId(),
                    listId = listId,
                    parentId = null,
                    name = n.name.trim(),
                    categoryId = n.categoryId,
                    quantity = n.quantity.trim(),
                    note = n.note.trim(),
                    icon = n.icon,
                    sortOrder = order,
                )
            }
            d.copy(items = d.items + added)
        }
    }

    /** Saves edited items, replacing the stored copies with the same ids. */
    fun replaceItems(updated: List<Item>) {
        if (updated.isEmpty()) return
        val byId = updated.associateBy { it.id }
        mutate { d -> d.copy(items = d.items.map { byId[it.id] ?: it }) }
    }

    /** Saves an edited item and remembers its category for next time. */
    fun updateItem(item: Item) = mutate { d ->
        val memory = if (item.parentId != null) d.itemMemory else {
            val key = nameKey(item.name)
            if (item.categoryId != null) d.itemMemory + (key to item.categoryId) else d.itemMemory - key
        }
        d.copy(items = d.items.map { if (it.id == item.id) item else it }, itemMemory = memory)
    }

    /** Deletes an item and its sub-items. Returns what was removed, for Undo. */
    fun deleteItem(itemId: String): List<Item> {
        val removed = _data.value.items.filter { it.id == itemId || it.parentId == itemId }
        if (removed.isEmpty()) return removed
        mutate { d -> d.copy(items = syncParents(d.items - removed.toSet())) }
        return removed
    }

    /** Removes every bought item and bought sub-item in a list. Returns what was removed, for Undo. */
    fun clearDone(listId: String): List<Item> {
        val items = _data.value.items.filter { it.listId == listId }
        val doneParents = items.filter { it.parentId == null && it.done }.map { it.id }.toSet()
        val removed = items.filter { it.done || it.parentId in doneParents }
        if (removed.isEmpty()) return removed
        mutate { d -> d.copy(items = syncParents(d.items - removed.toSet())) }
        return removed
    }

    /** What [putAway] changed, so Undo can put it all back. */
    data class PutAwayUndo(val removed: List<Item>, val inventoryBefore: List<Item>, val created: List<String>) {
        val isEmpty: Boolean get() = removed.isEmpty()
    }

    /**
     * Puts bought items away: each goes into its inventory (counted up if it's already there, by
     * name) and comes off its shopping list, with its sub-items. [moves]: shopping item id to inventory id.
     */
    fun putAway(moves: Map<String, String>): PutAwayUndo {
        val start = _data.value
        val removed = start.items.filter { it.id in moves || it.parentId in moves }
        val before = mutableListOf<Item>()
        val created = mutableListOf<String>()
        mutate { d ->
            // The change can be run more than once if another change lands at the same moment.
            before.clear()
            created.clear()
            var items = d.items
            var products = d.products
            var itemMemory = d.itemMemory
            var iconMemory = d.iconMemory
            for ((itemId, inventoryId) in moves) {
                val bought = d.items.find { it.id == itemId } ?: continue
                val inventory = d.lists.find { it.id == inventoryId && it.isInventory } ?: continue
                val key = nameKey(bought.name)
                // A carton of 18 eggs puts away 18.
                val pack = d.products.find { it.householdId == inventory.householdId && it.nameKey == key }?.packSize ?: 0
                val n = PutAway.howMany(bought) * pack.coerceAtLeast(1)
                val there = items.find { it.listId == inventoryId && it.parentId == null && nameKey(it.name) == key }
                items = if (there != null) {
                    before += there
                    val count = Inventory.count(there)
                    items.map { if (it.id == there.id && count != null) Inventory.withCount(it, count + n) else it }
                } else {
                    val order = (items.filter { it.listId == inventoryId && it.parentId == null }.maxOfOrNull { it.sortOrder } ?: 0L) + 1
                    val id = Ids.newId()
                    created += id
                    // A count goes in as the count; something like "2 kg" is kept as it is.
                    val quantity = when {
                        bought.quantity.trim().isEmpty() || bought.quantity.trim().toIntOrNull() != null -> if (n > 1) n.toString() else ""
                        else -> bought.quantity.trim()
                    }
                    items + Item(
                        id = id, listId = inventoryId, parentId = null, name = bought.name.trim(), quantity = quantity,
                        note = bought.note, categoryId = bought.categoryId, sortOrder = order, icon = bought.icon,
                    )
                }
                val code = d.products.find { it.householdId == inventory.householdId && it.nameKey == key }?.code
                products = withProduct(d.copy(products = products), inventory.householdId, bought.name, code, bought.icon, bought.categoryId, null)
                bought.categoryId?.let { itemMemory = itemMemory + (key to it) }
                if (bought.icon.isNotBlank()) iconMemory = iconMemory + (key to bought.icon)
            }
            d.copy(
                items = syncParents(items.filterNot { it.id in moves || it.parentId in moves }),
                products = products, itemMemory = itemMemory, iconMemory = iconMemory,
            )
        }
        return PutAwayUndo(removed, before, created)
    }

    /** Undoes [putAway]: the shopping items come back and the inventories are as they were. */
    fun undoPutAway(undo: PutAwayUndo) {
        mutate { d ->
            val back = undo.inventoryBefore.associateBy { it.id }
            val existing = d.items.map { it.id }.toSet()
            val items = d.items.filterNot { it.id in undo.created }.map { back[it.id] ?: it } +
                undo.removed.filterNot { it.id in existing }
            d.copy(items = syncParents(items))
        }
    }

    /** Puts back items removed by deleteItem or clearDone. */
    fun restoreItems(items: List<Item>) {
        if (items.isEmpty()) return
        mutate { d ->
            val existing = d.items.map { it.id }.toSet()
            d.copy(items = syncParents(d.items + items.filterNot { it.id in existing }))
        }
    }

    /** After sub-items change, make each parent's done flag match "all its sub-items are done". */
    private fun syncParents(items: List<Item>): List<Item> {
        val children = items.filter { it.parentId != null }.groupBy { it.parentId }
        return items.map { item ->
            val kids = children[item.id]
            if (item.parentId == null && !kids.isNullOrEmpty()) item.copy(done = kids.all { it.done }) else item
        }
    }

    // ---- Scanning and prices ------------------------------------------------

    /**
     * A scanned product matched an item already on the list: tick it (and its sub-items) bought,
     * record the price, and remember the barcode under the list's name for it.
     * Returns the items as they were, for "Add separately" or Undo.
     */
    fun scanTick(listId: String, itemId: String, code: String, priceCents: Long?, packSize: Int? = null): List<Item> {
        val before = _data.value.items.filter { it.id == itemId || it.parentId == itemId }
        mutate { d ->
            val item = d.items.find { it.id == itemId } ?: return@mutate d
            val householdId = d.lists.find { it.id == listId }?.householdId
            d.copy(
                items = d.items.map {
                    when {
                        it.id == itemId -> it.copy(done = true, priceCents = priceCents ?: it.priceCents)
                        it.parentId == itemId -> it.copy(done = true)
                        else -> it
                    }
                },
                products = withProduct(d, householdId, item.name, code, item.icon, item.categoryId, priceCents, packSize),
            )
        }
        return before
    }

    /** A scanned product isn't on the list: add it, already bought. Returns the new item's id. */
    fun scanAdd(
        listId: String,
        name: String,
        code: String,
        icon: String,
        categoryId: String?,
        priceCents: Long?,
        quantity: String = "",
        note: String = "",
        packSize: Int? = null,
    ): String {
        val id = Ids.newId()
        mutate { d ->
            val householdId = d.lists.find { it.id == listId }?.householdId
            val order = (d.items.filter { it.listId == listId && it.parentId == null }.maxOfOrNull { it.sortOrder } ?: 0L) + 1
            val item = Item(
                id = id,
                listId = listId,
                parentId = null,
                name = name.trim(),
                quantity = quantity,
                note = note,
                categoryId = categoryId,
                done = true,
                sortOrder = order,
                icon = icon,
                priceCents = priceCents,
            )
            val key = nameKey(name)
            d.copy(
                items = d.items + item,
                products = withProduct(d, householdId, name, code, icon, categoryId, priceCents, packSize),
                itemMemory = if (categoryId != null) d.itemMemory + (key to categoryId) else d.itemMemory,
                iconMemory = if (icon.isNotBlank()) d.iconMemory + (key to icon) else d.iconMemory,
            )
        }
        return id
    }

    /**
     * Adds or updates the product memory record for [name] in a household (or your own, for
     * householdId == null). Blank or null values leave what's remembered unchanged.
     */
    private fun withProduct(
        d: LarderData,
        householdId: String?,
        name: String,
        code: String?,
        icon: String?,
        categoryId: String?,
        priceCents: Long?,
        packSize: Int? = null,
    ): List<Product> {
        val key = nameKey(name)
        if (key.isEmpty()) return d.products
        val existing = d.products.find { it.householdId == householdId && it.nameKey == key }
        val base = existing ?: Product(Ids.newId(), householdId, syncUserId, key, name.trim())
        val updated = base.copy(
            name = name.trim(),
            code = code?.takeIf { it.isNotBlank() } ?: base.code,
            icon = icon?.takeIf { it.isNotBlank() } ?: base.icon,
            categoryId = categoryId ?: base.categoryId,
            lastPriceCents = priceCents ?: base.lastPriceCents,
            lastPriceAt = if (priceCents != null) System.currentTimeMillis() else base.lastPriceAt,
            packSize = packSize ?: base.packSize,
        )
        if (updated == existing) return d.products
        return d.products.filterNot { it.id == updated.id } + updated
    }

    // ---- Recipes -------------------------------------------------------------

    /** Saves a new or edited recipe (matched by id). Blank ingredients and steps are left out. */
    fun saveRecipe(recipe: Recipe) = mutate { d ->
        val existing = d.recipes.find { it.id == recipe.id }
        val clean = recipe.copy(
            title = recipe.title.trim(),
            ingredients = recipe.ingredients
                .map { it.copy(name = it.name.trim(), quantity = it.quantity.trim(), note = it.note.trim()) }
                .filter { it.name.isNotEmpty() },
            steps = recipe.steps.map { it.trim() }.filter { it.isNotEmpty() },
            ownerId = existing?.ownerId ?: recipe.ownerId ?: syncUserId,
            // Photos are changed only through setRecipePhoto and removeRecipePhoto.
            photo = existing?.photo ?: recipe.photo,
            photoLocal = existing?.photoLocal ?: recipe.photoLocal,
            createdAt = existing?.createdAt ?: recipe.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
        )
        d.copy(recipes = d.recipes.filterNot { it.id == recipe.id } + clean)
    }

    fun deleteRecipe(recipeId: String) {
        mutate({ d -> d.copy(recipes = d.recipes.filterNot { it.id == recipeId }) }) { outbox ->
            // A photo still waiting to go up would only fail once the recipe is gone.
            outbox.filterNot { it.collection == Collections.RECIPE_PHOTOS && it.id == recipeId }
        }
        photos.removeAll(recipeId)
    }

    /**
     * Shrinks a picked picture and makes it the recipe's photo, in the background (so it finishes
     * even after the edit screen closes). [onError] gets a message if the picture can't be read.
     */
    fun attachRecipePhoto(context: Context, recipeId: String, uri: android.net.Uri, onError: (String) -> Unit = {}) {
        val app = context.applicationContext
        scope.launch {
            try {
                photos.prepare(app, uri, recipeId)
                setRecipePhoto(recipeId)
            } catch (e: Exception) {
                onError(e.message ?: "That picture couldn't be used.")
            }
        }
    }

    /** Call after [RecipePhotos.prepare] has saved a new local photo for the recipe. */
    fun setRecipePhoto(recipeId: String) {
        mutate({ d ->
            d.copy(recipes = d.recipes.map { if (it.id == recipeId) it.copy(photoLocal = true) else it })
        }) { outbox ->
            if (syncUserId == null) outbox else enqueue(outbox, Collections.RECIPE_PHOTOS, recipeId, OpKind.UPSERT)
        }
    }

    fun removeRecipePhoto(recipeId: String) {
        val hadServerPhoto = _data.value.recipes.find { it.id == recipeId }?.photo?.isNotBlank() == true
        mutate({ d ->
            d.copy(recipes = d.recipes.map { if (it.id == recipeId) it.copy(photo = "", photoLocal = false) else it })
        }) { outbox ->
            when {
                syncUserId == null -> outbox
                hadServerPhoto -> enqueue(outbox, Collections.RECIPE_PHOTOS, recipeId, OpKind.DELETE)
                // Never uploaded: just forget the upload.
                else -> outbox.filterNot { it.collection == Collections.RECIPE_PHOTOS && it.id == recipeId }
            }
        }
        photos.removeAll(recipeId)
    }

    /**
     * The server has the photo [op] sent, under [serverName]. If another photo was chosen while it
     * was uploading, that one stays local and goes up next.
     */
    fun recipePhotoUploaded(op: PendingOp, serverName: String) {
        val current = _data.value.outbox.any { it.collection == op.collection && it.id == op.id && it.seq == op.seq }
        _data.update { d ->
            d.copy(recipes = d.recipes.map {
                if (it.id != op.id) it
                else if (current) it.copy(photo = serverName, photoLocal = false)
                else it.copy(photo = serverName)
            })
        }
        if (current) photos.uploaded(op.id, serverName)
        scheduleSave()
    }

    /**
     * Adds some of a recipe's ingredients to a list, filed in the aisles and with the emoji those
     * names had before. Each item gets a note saying which recipe it's for.
     */
    fun addRecipeToList(listId: String, recipe: Recipe, ingredients: List<Ingredient>) {
        val d = _data.value
        val list = d.lists.find { it.id == listId } ?: return
        val aisles = d.categoriesFor(list).map { it.id }.toSet()
        addItems(listId, ingredients.map { ing ->
            val key = nameKey(ing.name)
            NewItem(
                name = ing.name,
                quantity = ing.quantity,
                note = listOf(ing.note, "For ${recipe.title}").filter { it.isNotBlank() }.joinToString(" · "),
                categoryId = d.itemMemory[key]?.takeIf { it in aisles },
                icon = d.iconMemory[key].orEmpty(),
            )
        })
    }

    // ---- Remembered products -------------------------------------------------

    /**
     * Forgets everything remembered about a product name: this phone's aisle and emoji for it, and
     * the household's saved products of that name (with their barcodes and last prices). The next
     * scan or add treats it as new. Items already on lists aren't touched.
     */
    fun forgetRemembered(key: String) = mutate { d ->
        d.copy(
            itemMemory = d.itemMemory - key,
            iconMemory = d.iconMemory - key,
            products = d.products.filterNot { it.nameKey == key },
        )
    }

    // ---- Inventories ---------------------------------------------------------
    // An inventory item's quantity is how many are on hand: blank means one.

    /**
     * Scanned into an inventory: one more of it if an item of that name is already there, otherwise
     * a new item. Returns the item's id and the item as it was before (null if it's new), for Undo.
     */
    /** Adds [amount] of [name] to an inventory (counting up one that's there). [packSize]: remember how many come in its package. */
    fun stockAdd(
        listId: String,
        name: String,
        code: String,
        icon: String,
        categoryId: String?,
        note: String = "",
        amount: Int = 1,
        packSize: Int? = null,
    ): Pair<String, Item?> {
        val key = nameKey(name)
        val before = _data.value.items.find {
            it.listId == listId && it.parentId == null && nameKey(it.name) == key && Inventory.count(it) != null
        }
        val id = before?.id ?: Ids.newId()
        mutate { d ->
            val householdId = d.lists.find { it.id == listId }?.householdId
            val current = d.items.find { it.id == id }
            val items = if (current != null) {
                d.items.map { if (it.id == id) Inventory.withCount(it, (Inventory.count(it) ?: 1) + amount) else it }
            } else {
                val order = (d.items.filter { it.listId == listId && it.parentId == null }.maxOfOrNull { it.sortOrder } ?: 0L) + 1
                d.items + Item(
                    id = id,
                    listId = listId,
                    parentId = null,
                    name = name.trim(),
                    quantity = if (amount > 1) amount.toString() else "",
                    note = note,
                    categoryId = categoryId,
                    sortOrder = order,
                    icon = icon,
                )
            }
            d.copy(
                items = items,
                products = withProduct(d, householdId, name, code, icon, categoryId, null, packSize),
                itemMemory = if (categoryId != null) d.itemMemory + (key to categoryId) else d.itemMemory,
                iconMemory = if (icon.isNotBlank()) d.iconMemory + (key to icon) else d.iconMemory,
            )
        }
        return id to before
    }

    /**
     * Takes one out of an inventory: counts down, and removes the item (with its sub-items) at zero
     * or when its quantity isn't a plain number. Returns what it was before, for Undo with [putBack].
     */
    fun takeOne(itemId: String): List<Item> {
        val item = _data.value.items.find { it.id == itemId } ?: return emptyList()
        val count = Inventory.count(item)
        if (count != null && count > 1) {
            mutate { d -> d.copy(items = d.items.map { if (it.id == itemId) Inventory.withCount(it, count - 1) else it }) }
            return listOf(item)
        }
        val removed = deleteItem(itemId)
        if (removed.isNotEmpty() && _data.value.lists.any { it.id == item.listId && it.isInventory }) _ranOut.tryEmit(item)
        return removed
    }

    private val _ranOut = MutableSharedFlow<Item>(extraBufferCapacity = 32)

    /** The last of something on hand was used up (by a tap, a scan or the Use box): maybe buy more. */
    val ranOut: SharedFlow<Item> = _ranOut.asSharedFlow()

    /** Puts items back exactly as they were, whether they were changed or removed. */
    fun putBack(items: List<Item>) {
        if (items.isEmpty()) return
        mutate { d ->
            val byId = items.associateBy { it.id }
            val existing = d.items.map { it.id }.toSet()
            d.copy(items = syncParents(d.items.map { byId[it.id] ?: it } + items.filterNot { it.id in existing }))
        }
    }

    // ---- Aisles ------------------------------------------------------------
    // Aisles belong to a household (householdId set) or to you alone (null), like lists.

    /** Adds an aisle at the end of the household's (or your personal) aisles. */
    fun addCategory(householdId: String?, name: String, icon: String) = mutate { d ->
        val last = d.categories.filter { it.householdId == householdId }.maxOfOrNull { it.sortOrder } ?: 0
        val category = Category(
            id = Ids.newId(),
            name = name.trim(),
            sortOrder = last + 10,
            householdId = householdId,
            ownerId = syncUserId,
            icon = icon,
        )
        d.copy(categories = d.categories + category)
    }

    fun updateCategory(categoryId: String, name: String, icon: String) = mutate { d ->
        d.copy(categories = d.categories.map { if (it.id == categoryId) it.copy(name = name.trim(), icon = icon) else it })
    }

    /** Moves an aisle up (by = -1) or down (by = 1), renumbering its household's aisles 10, 20, 30… */
    fun moveCategory(categoryId: String, by: Int) = mutate { d ->
        val target = d.categories.find { it.id == categoryId } ?: return@mutate d
        val ordered = d.categories.filter { it.householdId == target.householdId }.sortedBy { it.sortOrder }.toMutableList()
        val from = ordered.indexOfFirst { it.id == categoryId }
        val to = (from + by).coerceIn(0, ordered.lastIndex)
        if (from == to) return@mutate d
        ordered.add(to, ordered.removeAt(from))
        val renumbered = ordered.mapIndexed { i, c -> c.copy(sortOrder = (i + 1) * 10) }.associateBy { it.id }
        d.copy(categories = d.categories.map { renumbered[it.id] ?: it })
    }

    /** Deletes an aisle. Its items become Uncategorized, and the app forgets it for those names. */
    fun deleteCategory(categoryId: String) = mutate { d ->
        d.copy(
            categories = d.categories.filterNot { it.id == categoryId },
            items = d.items.map { if (it.categoryId == categoryId) it.copy(categoryId = null) else it },
            itemMemory = d.itemMemory.filterValues { it != categoryId },
        )
    }

    // ---- Sync support ------------------------------------------------------

    /**
     * First sign-in on this phone: take ownership of local lists and aisles and queue them all for upload.
     * Local aisles whose names match aisles already on the server (from another phone) are merged
     * into those instead of being uploaded twice.
     */
    fun adopt(userId: String, serverPersonalCategories: List<Category>) {
        syncUserId = userId
        _data.update { d ->
            val serverByName = serverPersonalCategories.associateBy { nameKey(it.name) }
            val remap = mutableMapOf<String, String>()
            val keptCategories = d.categories.filter { c ->
                val match = if (c.householdId == null) serverByName[nameKey(c.name)] else null
                if (match != null) remap[c.id] = match.id
                match == null
            }.map { if (it.ownerId == null) it.copy(ownerId = userId) else it }

            val lists = d.lists.map { if (it.ownerId == null) it.copy(ownerId = userId) else it }
            val items = d.items.map { item ->
                val newCategory = item.categoryId?.let { remap[it] }
                if (newCategory != null) item.copy(categoryId = newCategory) else item
            }
            val memory = d.itemMemory.mapValues { (_, categoryId) -> remap[categoryId] ?: categoryId }

            var outbox = d.outbox
            keptCategories.forEach { outbox = enqueue(outbox, Collections.CATEGORIES, it.id, OpKind.UPSERT) }
            lists.forEach { outbox = enqueue(outbox, Collections.LISTS, it.id, OpKind.UPSERT) }
            items.sortedBy { if (it.parentId == null) 0 else 1 }
                .forEach { outbox = enqueue(outbox, Collections.ITEMS, it.id, OpKind.UPSERT) }
            d.products.forEach { outbox = enqueue(outbox, Collections.PRODUCTS, it.id, OpKind.UPSERT) }
            d.recipes.forEach { outbox = enqueue(outbox, Collections.RECIPES, it.id, OpKind.UPSERT) }
            d.recipes.filter { it.photoLocal }
                .forEach { outbox = enqueue(outbox, Collections.RECIPE_PHOTOS, it.id, OpKind.UPSERT) }

            d.copy(
                categories = keptCategories,
                lists = lists,
                items = items,
                itemMemory = memory,
                outbox = outbox,
                products = d.products.map { if (it.ownerId == null) it.copy(ownerId = userId) else it },
                recipes = d.recipes.map { if (it.ownerId == null) it.copy(ownerId = userId) else it },
            )
        }
        scheduleSave()
    }

    /**
     * Replaces local data with what the server has, except records with changes still waiting to be
     * sent: those keep their local version. Records gone from the server are removed locally.
     */
    fun applyServerSnapshot(
        lists: List<ShoppingList>,
        items: List<Item>,
        categories: List<Category>,
        products: List<Product>,
        /** Null when the server doesn't keep recipes yet: the ones on this phone are left alone. */
        recipes: List<Recipe>? = null,
    ) {
        _data.update { d ->
            fun <T> merge(collection: String, local: List<T>, server: List<T>, id: (T) -> String): List<T> {
                val pending = d.outbox.filter { it.collection == collection }.associateBy { it.id }
                val fromServer = server.filter { pending[id(it)] == null }
                val keptLocal = local.filter { pending[id(it)]?.kind == OpKind.UPSERT }
                return fromServer + keptLocal
            }
            d.copy(
                lists = merge(Collections.LISTS, d.lists, lists) { it.id },
                items = merge(Collections.ITEMS, d.items, items) { it.id },
                categories = merge(Collections.CATEGORIES, d.categories, categories) { it.id },
                products = merge(Collections.PRODUCTS, d.products, products) { it.id },
                recipes = if (recipes == null) d.recipes else {
                    // A photo still waiting to go up (or to be removed) keeps this phone's version of it.
                    val photoPending = d.outbox.filter { it.collection == Collections.RECIPE_PHOTOS }.map { it.id }.toSet()
                    val localById = d.recipes.associateBy { it.id }
                    merge(Collections.RECIPES, d.recipes, recipes) { it.id }.map { r ->
                        val local = localById[r.id]
                        if (local != null && r.id in photoPending) r.copy(photo = local.photo, photoLocal = local.photoLocal) else r
                    }
                },
            )
        }
        scheduleSave()
    }

    /** Replaces the sharing information (households, members, shares, invites) with the server's. */
    fun applySharing(households: List<Household>, members: List<Member>, shares: List<Share>, invites: List<Invite>) {
        _data.update { it.copy(households = households, members = members, shares = shares, invites = invites) }
        scheduleSave()
    }

    /**
     * After the server has moved a list into (or out of) a household: record that locally and move
     * its items onto the matching aisles there (matched by name), since aisles belong to a household.
     */
    fun moveListLocal(listId: String, householdId: String?) = mutate { d ->
        val oldAisles = d.categories.associateBy { it.id }
        val newAisles = d.categories.filter { it.householdId == householdId }.associateBy { nameKey(it.name) }
        d.copy(
            lists = d.lists.map { if (it.id == listId) it.copy(householdId = householdId) else it },
            items = d.items.map { item ->
                if (item.listId != listId || item.categoryId == null) item
                else {
                    val oldName = oldAisles[item.categoryId]?.name
                    item.copy(categoryId = oldName?.let { newAisles[nameKey(it)]?.id })
                }
            },
        )
    }

    /** Marks an op as sent, unless it was touched again while the request was in flight. */
    fun completeOp(op: PendingOp) {
        _data.update { d ->
            d.copy(outbox = d.outbox.filterNot { it.collection == op.collection && it.id == op.id && it.seq == op.seq })
        }
        scheduleSave()
    }

    /** Sign-out: forget everything on this phone (it stays on the server). */
    fun resetLocal() {
        syncUserId = null
        saveJob?.cancel()
        _data.value = freshData()
        flush()
        photos.clear()
    }

    /** Applies a local change and queues it. [thenQueue] can adjust the outbox afterwards (photo uploads). */
    private fun mutate(change: (LarderData) -> LarderData, thenQueue: (List<PendingOp>) -> List<PendingOp>) {
        val signedIn = syncUserId != null
        _data.update { old ->
            val new = change(old)
            if (signedIn) new.copy(outbox = thenQueue(queueChanges(old, new))) else new
        }
        scheduleSave()
        onLocalChange?.invoke()
    }

    private fun mutate(change: (LarderData) -> LarderData) {
        val signedIn = syncUserId != null
        _data.update { old ->
            val new = change(old)
            if (signedIn) new.copy(outbox = queueChanges(old, new)) else new
        }
        scheduleSave()
        onLocalChange?.invoke()
    }

    /** Compares two states and queues an op for every added, changed or removed record. */
    private fun queueChanges(old: LarderData, new: LarderData): List<PendingOp> {
        var outbox = new.outbox
        fun <T> diff(
            collection: String,
            before: List<T>,
            after: List<T>,
            upserts: Boolean = true,
            deletes: Boolean = true,
            id: (T) -> String,
        ) {
            val beforeById = before.associateBy(id)
            val afterIds = after.map(id).toSet()
            if (upserts) for (record in after) {
                if (beforeById[id(record)] != record) outbox = enqueue(outbox, collection, id(record), OpKind.UPSERT)
            }
            if (deletes) for (record in before) {
                if (id(record) !in afterIds) outbox = enqueue(outbox, collection, id(record), OpKind.DELETE)
            }
        }
        // New and changed aisles first, so items can be filed in them...
        diff(Collections.CATEGORIES, old.categories, new.categories, deletes = false) { it.id }
        diff(Collections.LISTS, old.lists, new.lists) { it.id }
        diff(Collections.PRODUCTS, old.products, new.products) { it.id }
        diff(Collections.RECIPES, old.recipes, new.recipes) { it.id }
        // Parents before sub-items, so a parent always reaches the server first. Items of a deleted list
        // aren't deleted one by one: the server removes them with the list, and if it refuses to delete
        // the list, the items must still be there when it comes back.
        val deletedLists = old.lists.map { it.id }.toSet() - new.lists.map { it.id }.toSet()
        diff(
            Collections.ITEMS,
            old.items.filterNot { it.listId in deletedLists },
            new.items.sortedBy { if (it.parentId == null) 0 else 1 },
        ) { it.id }
        // ...and deleted aisles last, after their items have been moved out of them.
        diff(Collections.CATEGORIES, old.categories, new.categories, upserts = false) { it.id }
        return outbox
    }

    /**
     * Adds an op, or updates the existing op for the same record *in place*. Keeping its place
     * matters: a parent queued before its sub-items must still be sent before them.
     */
    private fun enqueue(outbox: List<PendingOp>, collection: String, id: String, kind: OpKind): List<PendingOp> {
        val op = PendingOp(collection, id, kind, seq.incrementAndGet())
        val index = outbox.indexOfFirst { it.collection == collection && it.id == id }
        return if (index < 0) outbox + op else outbox.toMutableList().also { it[index] = op }
    }

    // ---- Saving ------------------------------------------------------------

    /** Waits a moment so a burst of changes (typing several sub-items) becomes one write. */
    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(300)
            write(_data.value)
        }
    }

    /** Writes immediately. Called when the app goes into the background. */
    fun flush() {
        saveJob?.cancel()
        write(_data.value)
    }

    private fun write(d: LarderData) {
        synchronized(writeLock) {
            // Write to a temp file, then rename, so a crash mid-write can't leave a half-written file.
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(toJson(d).toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private fun load(): LarderData {
        if (!file.exists()) return freshData()
        return try {
            fromJson(JSONObject(file.readText()))
        } catch (e: Exception) {
            // Keep the unreadable file for troubleshooting rather than silently losing it.
            file.copyTo(File(file.parentFile, "larder-unreadable-${System.currentTimeMillis()}.json"), overwrite = true)
            freshData()
        }
    }

    private fun freshData() = LarderData(
        categories = DEFAULT_CATEGORIES.mapIndexed { i, (name, icon) ->
            Category(Ids.newId(), name, (i + 1) * 10, icon = icon)
        },
    )

    companion object {
        private const val FORMAT_VERSION = 4

        @Volatile
        private var instance: LarderStore? = null

        fun get(context: Context): LarderStore = instance ?: synchronized(this) {
            instance ?: LarderStore(File(context.applicationContext.filesDir, "larder.json")).also { instance = it }
        }

        private fun toJson(d: LarderData): JSONObject = JSONObject().apply {
            put("version", FORMAT_VERSION)
            put("lists", JSONArray().apply {
                d.lists.forEach { l ->
                    put(JSONObject().apply {
                        put("id", l.id)
                        put("name", l.name)
                        put("type", l.type.name)
                        put("groupByCategory", l.groupByCategory)
                        put("createdAt", l.createdAt)
                        put("ownerId", l.ownerId ?: JSONObject.NULL)
                        put("householdId", l.householdId ?: JSONObject.NULL)
                        put("trackPrices", l.trackPrices)
                    })
                }
            })
            put("categories", JSONArray().apply {
                d.categories.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("name", c.name)
                        put("sortOrder", c.sortOrder)
                        put("householdId", c.householdId ?: JSONObject.NULL)
                        put("ownerId", c.ownerId ?: JSONObject.NULL)
                        put("icon", c.icon)
                    })
                }
            })
            put("items", JSONArray().apply {
                d.items.forEach { i ->
                    put(JSONObject().apply {
                        put("id", i.id)
                        put("listId", i.listId)
                        put("parentId", i.parentId ?: JSONObject.NULL)
                        put("name", i.name)
                        put("categoryId", i.categoryId ?: JSONObject.NULL)
                        put("quantity", i.quantity)
                        put("note", i.note)
                        put("done", i.done)
                        put("sortOrder", i.sortOrder)
                        put("icon", i.icon)
                        put("priceCents", i.priceCents ?: JSONObject.NULL)
                    })
                }
            })
            put("itemMemory", JSONObject().apply {
                d.itemMemory.forEach { (k, v) -> put(k, v) }
            })
            put("iconMemory", JSONObject().apply {
                d.iconMemory.forEach { (k, v) -> put(k, v) }
            })
            put("products", JSONArray().apply {
                d.products.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("householdId", p.householdId ?: JSONObject.NULL)
                        put("ownerId", p.ownerId ?: JSONObject.NULL)
                        put("nameKey", p.nameKey)
                        put("name", p.name)
                        put("code", p.code)
                        put("icon", p.icon)
                        put("categoryId", p.categoryId ?: JSONObject.NULL)
                        put("lastPriceCents", p.lastPriceCents ?: JSONObject.NULL)
                        put("lastPriceAt", p.lastPriceAt ?: JSONObject.NULL)
                    })
                }
            })
            put("recipes", JSONArray().apply {
                d.recipes.forEach { r -> put(recipeToJson(r)) }
            })
            put("households", JSONArray().apply {
                d.households.forEach { h ->
                    put(JSONObject().put("id", h.id).put("name", h.name).put("ownerId", h.ownerId)
                        .put("postalCode", h.postalCode).put("flyerStores", h.flyerStores))
                }
            })
            put("members", JSONArray().apply {
                d.members.forEach { m ->
                    put(
                        JSONObject().put("id", m.id).put("householdId", m.householdId).put("userId", m.userId)
                            .put("role", m.role).put("name", m.name).put("email", m.email)
                    )
                }
            })
            put("outbox", JSONArray().apply {
                d.outbox.forEach { op ->
                    put(JSONObject().apply {
                        put("collection", op.collection)
                        put("id", op.id)
                        put("kind", op.kind.name)
                        put("seq", op.seq)
                    })
                }
            })
        }

        private fun JSONObject.nullableString(key: String): String? =
            if (!has(key) || isNull(key)) null else getString(key)

        private fun JSONObject.nullableLong(key: String): Long? =
            if (!has(key) || isNull(key)) null else optLong(key)

        private fun fromJson(o: JSONObject): LarderData {
            val lists = o.optJSONArray("lists").objects().map { l ->
                ShoppingList(
                    id = l.getString("id"),
                    name = l.getString("name"),
                    type = runCatching { ListType.valueOf(l.getString("type")) }.getOrDefault(ListType.GENERAL),
                    groupByCategory = l.optBoolean("groupByCategory", true),
                    createdAt = l.optLong("createdAt", 0L),
                    ownerId = l.nullableString("ownerId"),
                    householdId = l.nullableString("householdId"),
                    trackPrices = l.optBoolean("trackPrices", false),
                )
            }
            val categories = o.optJSONArray("categories").objects().map { c ->
                Category(
                    id = c.getString("id"),
                    name = c.getString("name"),
                    sortOrder = c.optInt("sortOrder", 0),
                    householdId = c.nullableString("householdId"),
                    ownerId = c.nullableString("ownerId"),
                    icon = c.optString("icon", ""),
                )
            }
            val items = o.optJSONArray("items").objects().map { i ->
                Item(
                    id = i.getString("id"),
                    listId = i.getString("listId"),
                    parentId = i.nullableString("parentId"),
                    name = i.getString("name"),
                    categoryId = i.nullableString("categoryId"),
                    quantity = i.optString("quantity", ""),
                    note = i.optString("note", ""),
                    done = i.optBoolean("done", false),
                    sortOrder = i.optLong("sortOrder", 0L),
                    icon = i.optString("icon", ""),
                    priceCents = i.nullableLong("priceCents"),
                )
            }
            val memory = mutableMapOf<String, String>()
            o.optJSONObject("itemMemory")?.let { m ->
                m.keys().forEach { k -> memory[k] = m.getString(k) }
            }
            val icons = mutableMapOf<String, String>()
            o.optJSONObject("iconMemory")?.let { m ->
                m.keys().forEach { k -> icons[k] = m.getString(k) }
            }
            val outbox = o.optJSONArray("outbox").objects().mapNotNull { op ->
                val kind = runCatching { OpKind.valueOf(op.getString("kind")) }.getOrNull() ?: return@mapNotNull null
                PendingOp(op.getString("collection"), op.getString("id"), kind, op.optLong("seq", 0L))
            }
            val products = o.optJSONArray("products").objects().map { p ->
                Product(
                    id = p.getString("id"),
                    householdId = p.nullableString("householdId"),
                    ownerId = p.nullableString("ownerId"),
                    nameKey = p.optString("nameKey"),
                    name = p.optString("name"),
                    code = p.optString("code", ""),
                    icon = p.optString("icon", ""),
                    categoryId = p.nullableString("categoryId"),
                    lastPriceCents = p.nullableLong("lastPriceCents"),
                    lastPriceAt = p.nullableLong("lastPriceAt"),
                )
            }
            val households = o.optJSONArray("households").objects().map { h ->
                Household(
                    h.getString("id"), h.optString("name"), h.optString("ownerId"),
                    postalCode = h.optString("postalCode"), flyerStores = h.optString("flyerStores"),
                )
            }
            val members = o.optJSONArray("members").objects().map { m ->
                Member(
                    m.getString("id"), m.optString("householdId"), m.optString("userId"),
                    m.optString("role"), m.optString("name"), m.optString("email"),
                )
            }
            val recipes = o.optJSONArray("recipes").objects().map(::recipeFromJson)
            return LarderData(
                lists, categories, items, memory, icons, outbox,
                households = households, members = members, products = products, recipes = recipes,
            )
        }

        private fun recipeToJson(r: Recipe): JSONObject = JSONObject().apply {
            put("id", r.id)
            put("householdId", r.householdId ?: JSONObject.NULL)
            put("ownerId", r.ownerId ?: JSONObject.NULL)
            put("title", r.title)
            put("icon", r.icon)
            put("servings", r.servings)
            put("prepTime", r.prepTime)
            put("cookTime", r.cookTime)
            put("ingredients", JSONArray().apply {
                r.ingredients.forEach { put(JSONObject().put("name", it.name).put("quantity", it.quantity).put("note", it.note)) }
            })
            put("steps", JSONArray(r.steps))
            put("notes", r.notes)
            put("source", r.source)
            put("tags", r.tags)
            put("photo", r.photo)
            put("photoLocal", r.photoLocal)
            put("createdAt", r.createdAt)
        }

        private fun recipeFromJson(r: JSONObject) = Recipe(
            id = r.getString("id"),
            householdId = r.nullableString("householdId"),
            ownerId = r.nullableString("ownerId"),
            title = r.optString("title"),
            icon = r.optString("icon"),
            servings = r.optString("servings"),
            prepTime = r.optString("prepTime"),
            cookTime = r.optString("cookTime"),
            ingredients = r.optJSONArray("ingredients").objects().map {
                Ingredient(it.optString("name"), it.optString("quantity"), it.optString("note"))
            },
            steps = r.optJSONArray("steps").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) } },
            notes = r.optString("notes"),
            source = r.optString("source"),
            tags = r.optString("tags"),
            photo = r.optString("photo"),
            photoLocal = r.optBoolean("photoLocal", false),
            createdAt = r.optLong("createdAt", 0L),
        )

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
    }
}
