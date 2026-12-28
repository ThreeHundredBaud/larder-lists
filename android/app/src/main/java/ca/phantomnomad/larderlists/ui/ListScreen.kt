package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.clickable
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.OnHand
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Deal
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.domain.DealMatching
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.sync.SyncEngine
import ca.phantomnomad.larderlists.data.categoriesFor
import ca.phantomnomad.larderlists.data.formatPrice
import ca.phantomnomad.larderlists.domain.CheckState
import ca.phantomnomad.larderlists.domain.Inventory
import ca.phantomnomad.larderlists.domain.ListText
import ca.phantomnomad.larderlists.domain.buildSections
import ca.phantomnomad.larderlists.domain.checkState
import ca.phantomnomad.larderlists.domain.nameKey
import ca.phantomnomad.larderlists.domain.toggleChild
import ca.phantomnomad.larderlists.domain.toggleParent
import kotlinx.coroutines.launch

/** Indent for sub-item rows, so their checkboxes line up under the parent's name. */
private val SubItemIndent = 40.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListScreen(
    store: LarderStore,
    engine: SyncEngine,
    data: LarderData,
    list: ShoppingList,
    onBack: () -> Unit,
    onOpenAisles: () -> Unit,
    canImport: Boolean,
    onImport: () -> Unit,
    onScan: () -> Unit,
    deals: List<Deal> = emptyList(),
    onDeals: () -> Unit = {},
    /** A message from syncing, such as a change the server refused; shown here too, not just at home. */
    notice: String? = null,
    onNoticeShown: () -> Unit = {},
) {
    val listItems = data.items.filter { it.listId == list.id }
    val topLevel = listItems.filter { it.parentId == null }
    val childrenOf: Map<String, List<Item>> = listItems
        .mapNotNull { item -> item.parentId?.let { parentId -> parentId to item } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, kids) -> kids.sortedBy { it.sortOrder } }
    val categories = data.categoriesFor(list)
    // Pantries and freezers read A to Z, so things are easy to find.
    val sections = buildSections(topLevel, categories, list.groupByCategory, alphabetical = list.isInventory)

    /** Aisle for a name: what this household filed it under before, else the built-in word list. */
    fun suggestAisle(name: String): String? {
        data.itemMemory[nameKey(name)]?.takeIf { id -> categories.any { it.id == id } }?.let { return it }
        // The first of the suggested aisle names that this household actually has.
        val byName = categories.associateBy { nameKey(it.name) }
        return Emoji.suggestAisleNames(name).firstNotNullOfOrNull { byName[nameKey(it)] }?.id
    }

    // Only grocery fliers: a pet store's "cat milk" shouldn't tag your milk.
    val groceryDeals = remember(deals) { DealMatching.Index(deals.filter { it.grocery }) }

    /** "🏷 $3.97 at Walmart · until Thu", for an unbought item on a shopping list with a deal this week. */
    fun dealTag(item: Item): String? {
        if (list.isInventory || item.done || deals.isEmpty()) return null
        val deal = groceryDeals.best(item.name) ?: return null
        val paid = data.products.find { it.householdId == list.householdId && it.nameKey == nameKey(item.name) }?.lastPriceCents
        val compare = if (paid != null && deal.priceCents != null && deal.unit.isBlank() && deal.priceCents < paid) {
            " · you paid ${formatPrice(paid)}"
        } else ""
        val until = DealMatching.untilText(deal.validTo)
        return "🏷 ${deal.priceText.ifBlank { "On sale" }} at ${deal.merchant}" +
            (if (until.isNotBlank()) " · $until" else "") + compare
    }

    /** "Last time" price for a product name, from the household's product memory. */
    /** Barcodes your household has scanned for this name, newest first. */
    fun barcodesFor(name: String): List<String> =
        data.products
            .filter { it.householdId == list.householdId && it.nameKey == nameKey(name) && it.code.isNotBlank() }
            .sortedByDescending { it.lastPriceAt ?: 0L }
            .map { it.code }
            .distinct()

    fun lastPriceFor(name: String): String? =
        data.products.find { it.householdId == list.householdId && it.nameKey == nameKey(name) }
            ?.lastPriceCents?.let { formatPrice(it) }

    var expanded by remember(list.id) { mutableStateOf(setOf<String>()) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    var puttingAway by remember { mutableStateOf(false) }
    // An item being added to a shopping list that's already at home: asks before adding it.
    var alreadyHave by remember { mutableStateOf<Pair<ItemDetails, List<OnHand.Match>>?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val session by engine.session.collectAsState()
    val me = session?.userId
    // Someone a single list was shared with can't delete it, only take it off their own phone.
    val myShare = data.shares.find { it.listId == list.id && it.userId == me }
    val inHousehold = list.householdId != null &&
        data.members.any { it.householdId == list.householdId && it.userId == me }
    val canDelete = me == null || list.ownerId == null || list.ownerId == me || inHousehold
    var confirmRemoveShare by remember { mutableStateOf(false) }
    val removeScope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(notice) {
        if (notice != null) {
            // Cleared only after it has been seen (clearing changes this effect's key).
            snackbar.showSnackbar(notice, withDismissAction = true, duration = SnackbarDuration.Long)
            onNoticeShown()
        }
    }
    val scope = rememberCoroutineScope()

    fun offerMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message, withDismissAction = true) }
    }

    /** Inventory: ticking an item takes one out, with Undo. */
    fun takeOne(item: Item) {
        val before = store.takeOne(item.id)
        if (before.isEmpty()) return
        val left = Inventory.count(item)?.minus(1) ?: 0
        val message = if (left > 0) "Took out one ${item.name} · $left left" else "${item.name} is all gone"
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) store.putBack(before)
        }
    }

    fun offerUndo(message: String, removed: List<Item>) {
        if (removed.isEmpty()) return
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) store.restoreItems(removed)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(list.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onScan) {
                        Icon(painterResource(R.drawable.ic_barcode), contentDescription = "Scan barcodes")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Share…") },
                                onClick = {
                                    menuOpen = false
                                    sharing = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Send as text…") },
                                onClick = {
                                    menuOpen = false
                                    sendText(context, list.name, ListText.of(list, data))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Group by aisle") },
                                trailingIcon = { Checkbox(checked = list.groupByCategory, onCheckedChange = null) },
                                onClick = {
                                    store.setGroupByCategory(list.id, !list.groupByCategory)
                                    menuOpen = false
                                },
                            )
                            if (canImport && !list.isInventory) {
                                DropdownMenuItem(
                                    text = { Text("Import recipe…") },
                                    onClick = {
                                        menuOpen = false
                                        onImport()
                                    },
                                )
                            }
                            if (deals.isNotEmpty() && !list.isInventory) DropdownMenuItem(
                                text = { Text("This week's deals…") },
                                onClick = {
                                    menuOpen = false
                                    onDeals()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Aisles…") },
                                onClick = {
                                    menuOpen = false
                                    onOpenAisles()
                                },
                            )
                            if (!list.isInventory) DropdownMenuItem(
                                text = { Text("Track prices") },
                                trailingIcon = { Checkbox(checked = list.trackPrices, onCheckedChange = null) },
                                onClick = {
                                    store.setTrackPrices(list.id, !list.trackPrices)
                                    menuOpen = false
                                },
                            )
                            if (!list.isInventory) DropdownMenuItem(
                                text = { Text("Put away bought items…") },
                                onClick = {
                                    menuOpen = false
                                    puttingAway = true
                                },
                            )
                            if (!list.isInventory) DropdownMenuItem(
                                text = { Text("Clear bought items") },
                                onClick = {
                                    menuOpen = false
                                    offerUndo("Bought items cleared", store.clearDone(list.id))
                                },
                            )
                            if (canDelete) {
                                DropdownMenuItem(
                                    text = { Text("Delete list") },
                                    onClick = {
                                        menuOpen = false
                                        confirmDelete = true
                                    },
                                )
                            } else if (myShare != null) {
                                DropdownMenuItem(
                                    text = { Text("Remove from my lists") },
                                    onClick = {
                                        menuOpen = false
                                        confirmRemoveShare = true
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .readableWidth()
        ) {
            val card = MaterialTheme.colorScheme.surfaceContainerLowest
            val aisles = categories.associateBy { it.id }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
            ) {
                if (topLevel.isEmpty()) {
                    item(key = "empty") { EmptyList(list.isInventory) }
                }
                for (section in sections) {
                    val title = section.title
                    if (title != null) {
                        item(key = "header-${section.categoryId ?: "none"}") {
                            SectionHeader(
                                emoji = section.categoryId?.let { Emoji.forAisle(aisles[it]) } ?: "🧺",
                                title = title,
                            )
                        }
                    }
                    for (parent in section.items) {
                        val kids = childrenOf[parent.id].orEmpty()
                        val isOpen = parent.id in expanded
                        // In an inventory, a plain-number quantity is a count, shown as "×3" at the right.
                        val onHand = if (list.isInventory) Inventory.count(parent) else null
                        item(key = parent.id) {
                            ItemRow(
                                item = if (onHand != null) parent.copy(quantity = "") else parent,
                                emoji = Emoji.forItem(parent, parent.categoryId?.let { aisles[it] }),
                                price = when {
                                    onHand != null -> if (onHand > 1) "×$onHand" else null
                                    list.trackPrices -> parent.priceCents?.let { formatPrice(it) }
                                    else -> null
                                },
                                kids = kids,
                                deal = dealTag(parent),
                                expanded = isOpen,
                                modifier = Modifier.cardPiece(if (isOpen) CardPiece.TOP else CardPiece.SINGLE, card),
                                onToggle = {
                                    if (list.isInventory) takeOne(parent) else store.replaceItems(toggleParent(parent, kids))
                                },
                                onEdit = { editing = parent },
                                onExpand = { expanded = if (isOpen) expanded - parent.id else expanded + parent.id },
                            )
                        }
                        if (isOpen) {
                            for (kid in kids) {
                                item(key = kid.id) {
                                    SubItemRow(
                                        item = kid,
                                        modifier = Modifier.cardPiece(CardPiece.MIDDLE, card),
                                        onToggle = { store.replaceItems(toggleChild(parent, kids, kid)) },
                                        onEdit = { editing = kid },
                                    )
                                }
                            }
                            item(key = "add-${parent.id}") {
                                AddField(
                                    placeholder = "Add to ${parent.name}",
                                    modifier = Modifier.cardPiece(CardPiece.BOTTOM, card),
                                    onAdd = { store.addItem(list.id, parent.id, it) },
                                )
                            }
                        }
                    }
                }
            }
            if (list.trackPrices && !list.isInventory) {
                val spent = listItems.filter { it.done }.sumOf { it.priceCents ?: 0L }
                val left = topLevel.count { !it.done }
                Text(
                    "In the cart: ${formatPrice(spent)} · $left still to buy",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
                )
            }
            // Home from the store: send what was bought to the pantry, freezer...
            val boughtCount = if (list.isInventory) 0 else topLevel.count { it.done }
            val hasInventories = !list.isInventory && data.lists.any { it.isInventory && it.householdId == list.householdId }
            if (boughtCount > 0 && hasInventories) {
                FilledTonalButton(
                    onClick = { puttingAway = true },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp)
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        if (boughtCount == 1) "🏠 Put away 1 bought item" else "🏠 Put away $boughtCount bought items",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            AddItemButton(onClick = { adding = "" })
        }
    }

    editing?.let { item ->
        ItemDetailsDialog(
            initial = item,
            initialName = item.name,
            // An item with no aisle yet gets a suggestion, so older items can be filed by opening and saving.
            initialCategoryId = item.categoryId ?: if (item.parentId == null) suggestAisle(item.name) else null,
            children = childrenOf[item.id].orEmpty(),
            categories = categories,
            suggestIcon = { null },
            suggestAisle = { null },
            trackPrices = list.trackPrices && !list.isInventory,
            lastPrice = ::lastPriceFor,
            barcodes = if (item.parentId == null) barcodesFor(item.name) else emptyList(),
            onDismiss = { editing = null },
            onSave = { d ->
                store.saveItem(
                    list.id, item.id, d.name, d.quantity, d.note, d.categoryId, d.icon, d.keepChildIds, d.newChildNames,
                    priceCents = d.priceCents,
                )
                editing = null
            },
            onDelete = {
                editing = null
                offerUndo("Deleted ${item.name}", store.deleteItem(item.id))
            },
        )
    }

    adding?.let { name ->
        ItemDetailsDialog(
            initial = null,
            initialName = name,
            initialCategoryId = data.itemMemory[nameKey(name)],
            children = emptyList(),
            categories = categories,
            suggestIcon = { typed -> data.iconMemory[nameKey(typed)] ?: Emoji.suggest(typed) },
            suggestAisle = { typed -> suggestAisle(typed) },
            trackPrices = list.trackPrices && !list.isInventory,
            lastPrice = ::lastPriceFor,
            onDismiss = { adding = null },
            onSave = { d ->
                val have = OnHand.find(data, list, d.name)
                if (have.isNotEmpty()) alreadyHave = d to have
                else store.saveItem(
                    list.id, null, d.name, d.quantity, d.note, d.categoryId, d.icon, d.keepChildIds, d.newChildNames,
                    priceCents = d.priceCents,
                )
                adding = null
            },
            onDelete = null,
        )
    }

    if (puttingAway) {
        PutAwayDialog(
            data = data,
            list = list,
            onDismiss = { puttingAway = false },
            onPutAway = { moves ->
                puttingAway = false
                val undo = store.putAway(moves)
                if (!undo.isEmpty) scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val n = moves.size
                    val result = snackbar.showSnackbar(
                        if (n == 1) "Put away 1 item" else "Put away $n items",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) store.undoPutAway(undo)
                }
            },
        )
    }

    alreadyHave?.let { (d, have) ->
        AlertDialog(
            onDismissRequest = { alreadyHave = null },
            title = { Text("You already have ${d.name.trim()}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (m in have) Text("🏠 ${m.describe}")
                    Spacer(Modifier.height(4.dp))
                    Text("Add it to ${list.name} anyway?", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    store.saveItem(
                        list.id, null, d.name, d.quantity, d.note, d.categoryId, d.icon, d.keepChildIds, d.newChildNames,
                        priceCents = d.priceCents,
                    )
                    alreadyHave = null
                }) { Text("Add anyway") }
            },
            dismissButton = { TextButton(onClick = { alreadyHave = null }) { Text("Don't add") } },
        )
    }

    if (sharing) {
        ShareListDialog(engine = engine, data = data, list = list, onDismiss = { sharing = false })
    }

    if (confirmRemoveShare && myShare != null) {
        AlertDialog(
            onDismissRequest = { confirmRemoveShare = false },
            title = { Text("Remove ${list.name}?") },
            text = { Text("It disappears from your lists. It isn't deleted for whoever shared it with you.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoveShare = false
                    removeScope.runAction({}, { message -> message?.let { offerMessage(it) } }, onDone = onBack) {
                        engine.removeShare(myShare.id)
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveShare = false }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${list.name}?") },
            text = { Text("This deletes the list and everything on it.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    store.deleteList(list.id)
                    onBack()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun EmptyList(inventory: Boolean) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 64.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EmojiBadge("🧺", size = 72.dp)
        Spacer(Modifier.height(16.dp))
        Text(if (inventory) "Nothing in here yet" else "Nothing on this list yet", style = MaterialTheme.typography.titleMedium)
        Text(
            if (inventory) "Scan what's in it with the barcode button, or tap Add item." else "Tap Add item to start.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionHeader(emoji: String, title: String) {
    Row(
        Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(emoji, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

private fun CheckState.toToggleable(): ToggleableState = when (this) {
    CheckState.NONE -> ToggleableState.Off
    CheckState.PARTIAL -> ToggleableState.Indeterminate
    CheckState.ALL -> ToggleableState.On
}

@Composable
private fun ItemRow(
    item: Item,
    emoji: String,
    price: String?,
    kids: List<Item>,
    deal: String?,
    expanded: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onExpand: () -> Unit,
) {
    val state = checkState(item, kids)
    val bought = state == CheckState.ALL
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .padding(start = 2.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TriStateCheckbox(state = state.toToggleable(), onClick = onToggle)
        Row(
            Modifier
                .weight(1f)
                .clickable(onClick = onEdit)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmojiBadge(emoji)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (bought) TextDecoration.LineThrough else null,
                    color = if (bought) muted else MaterialTheme.colorScheme.onSurface,
                )
                val details = listOf(item.quantity, item.note).filter { it.isNotBlank() }.joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(
                        details,
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (deal != null) {
                    Text(
                        deal,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (price != null) {
            Text(
                text = price,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
        if (kids.isNotEmpty()) {
            Text(
                text = "${kids.count { it.done }}/${kids.size}",
                style = MaterialTheme.typography.labelMedium,
                color = muted,
            )
        }
        IconButton(onClick = onExpand) {
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = if (expanded) "Collapse ${item.name}" else "Expand ${item.name}",
                tint = if (kids.isEmpty()) muted.copy(alpha = 0.4f) else muted,
                modifier = Modifier.rotate(if (expanded) 0f else -90f),
            )
        }
    }
}

@Composable
private fun SubItemRow(item: Item, modifier: Modifier, onToggle: () -> Unit, onEdit: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(start = SubItemIndent, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = item.done, onCheckedChange = { onToggle() })
        Text(
            text = if (item.quantity.isBlank()) item.name else "${item.name}  ·  ${item.quantity}",
            style = MaterialTheme.typography.bodyMedium,
            textDecoration = if (item.done) TextDecoration.LineThrough else null,
            color = if (item.done) muted else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onEdit)
                .padding(vertical = 10.dp),
        )
    }
}

/** The terracotta button at the bottom of the list that opens the Add item box. */
@Composable
private fun AddItemButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.tertiary,
            contentColor = MaterialTheme.colorScheme.onTertiary,
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .heightIn(min = 52.dp),
    ) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Add item", style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * The quick field under an expanded item: adds a sub-item when Enter is pressed and stays
 * focused, so several can be typed in a row.
 */
@Composable
private fun AddField(placeholder: String, modifier: Modifier, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }

    fun submit() {
        if (text.isNotBlank()) {
            onAdd(text)
            text = ""
        }
    }

    Row(
        modifier
            .fillMaxWidth()
            .padding(start = SubItemIndent, end = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(12.dp))
        Icon(
            painterResource(R.drawable.ic_add),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}
