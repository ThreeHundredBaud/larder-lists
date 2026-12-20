package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Deal
import ca.phantomnomad.larderlists.data.Flyer
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.categoriesFor
import ca.phantomnomad.larderlists.domain.DealMatching
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.nameKey
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import kotlinx.coroutines.launch

/**
 * This week's flier deals: the ones for things already on your lists first, then everything by
 * store, with a search box. Tapping a deal adds it to a list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DealsScreen(
    store: LarderStore,
    data: LarderData,
    deals: List<Deal>,
    preferredListId: String?,
    onBack: () -> Unit,
    flyers: List<Flyer> = emptyList(),
    onOpenFlyer: (String) -> Unit = {},
    // Kept by the caller, so the search and the picked store are still there after viewing a flier.
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    onlyStore: String? = null,
    onStoreChange: (String?) -> Unit = {},
) {
    val uriHandler = LocalUriHandler.current
    var adding by remember { mutableStateOf<Deal?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val now = remember { System.currentTimeMillis() }
    val current = remember(deals) {
        deals.filter { (it.validTo == null || it.validTo >= now) && (it.validFrom == null || it.validFrom <= now) }
    }

    val allIndex = remember(current) { DealMatching.Index(current) }
    val groceryIndex = remember(current) { DealMatching.Index(current.filter { it.grocery }) }

    // Deals for things on your shopping lists that you haven't bought yet.
    val wanted = remember(current, data.items, data.lists) {
        val shopping = data.lists.filterNot { it.isInventory }.map { it.id }.toSet()
        data.items
            .filter { it.listId in shopping && it.parentId == null && !it.done }
            .map { it.name }
            .distinctBy { nameKey(it) }
            .flatMap { name -> groceryIndex.matching(name, now).take(3).map { name to it } }
            .distinctBy { it.second.id }
    }
    val merchants = remember(current) { current.map { it.merchant }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER) }
    val shown = remember(current, query, onlyStore) {
        val q = query.trim()
        when {
            q.isEmpty() && onlyStore == null -> current
            q.isEmpty() -> current.filter { it.merchant == onlyStore }
            else -> allIndex.matching(q, now).filter { onlyStore == null || it.merchant == onlyStore }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("This week's deals") },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).readableWidth()) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                label = { Text("Search deals") },
                placeholder = { Text("Bacon, coffee, cheese…") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            if (merchants.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "all") {
                        FilterChip(selected = onlyStore == null, onClick = { onStoreChange(null) }, label = { Text("All stores") })
                    }
                    items(merchants, key = { it }) { m ->
                        FilterChip(
                            selected = onlyStore == m,
                            onClick = { onStoreChange(if (onlyStore == m) null else m) },
                            label = { Text(m) },
                        )
                    }
                }
            }
            // With one store picked, a big button for its flier (or fliers) as printed.
            val storeFlyers = onlyStore?.let { m -> flyers.filter { it.merchant == m && it.viewable } }.orEmpty()
            storeFlyers.forEachIndexed { i, f ->
                Button(
                    onClick = { onOpenFlyer(f.id) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(if (storeFlyers.size == 1) "📰  Open the ${f.merchant} flier" else "📰  ${f.merchant} flier ${i + 1}")
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
                if (current.isEmpty()) {
                    item(key = "none") {
                        Text(
                            "No deals right now. The server fetches fliers a few times a day.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
                if (query.isBlank() && onlyStore == null && wanted.isNotEmpty()) {
                    item(key = "h-wanted") { DealsHeader("🛒 For your lists", emptyList(), {}) }
                    items(wanted, key = { "w-" + it.second.id }) { (itemName, deal) ->
                        DealRow(deal, note = "For “$itemName”", onClick = { adding = deal })
                    }
                }
                if (query.isNotBlank() && shown.isEmpty() && current.isNotEmpty()) {
                    item(key = "nomatch") {
                        Text(
                            "Nothing on sale matches “${query.trim()}”.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
                for ((merchant, storeDeals) in shown.groupBy { it.merchant }.toSortedMap(String.CASE_INSENSITIVE_ORDER)) {
                    val flyerIds = storeDeals.map { it.flyerId }.filter { it.isNotBlank() }.distinct()
                    item(key = "h-$merchant") {
                        DealsHeader(
                            title = "🏪 $merchant · ${storeDeals.size}",
                            flyerIds = flyerIds,
                            // The flier inside the app when we have its pages; Flipp's website otherwise.
                            onViewFlyer = { id ->
                                if (flyers.any { it.id == id && it.viewable }) onOpenFlyer(id)
                                else runCatching { uriHandler.openUri("https://flipp.com/en-ca/flyer/$id") }
                            },
                        )
                    }
                    items(storeDeals, key = { it.id }) { deal -> DealRow(deal, note = null, onClick = { adding = deal }) }
                }
            }
        }
    }

    adding?.let { deal ->
        AddDealDialog(
            deal = deal,
            data = data,
            preferredListId = preferredListId,
            onDismiss = { adding = null },
            onAdd = { listId, name ->
                adding = null
                val listName = addDealToList(store, data, deal, listId, name)
                if (listName != null) scope.launch { snackbar.showSnackbar("Added to $listName") }
            },
        )
    }
}

/** A section title, with a "View flier" link for each of the store's fliers (opens Flipp's website). */
@Composable
private fun DealsHeader(title: String, flyerIds: List<String>, onViewFlyer: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).padding(vertical = 6.dp),
        )
        flyerIds.forEachIndexed { i, id ->
            TextButton(onClick = { onViewFlyer(id) }) {
                Text(if (flyerIds.size == 1) "View flier" else "Flier ${i + 1}")
            }
        }
    }
}

@Composable
private fun DealRow(deal: Deal, note: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(deal.name, style = MaterialTheme.typography.bodyLarge)
            val details = listOfNotNull(
                note,
                deal.merchant.takeIf { note != null },
                deal.saleStory.ifBlank { null },
                DealMatching.untilText(deal.validTo).ifBlank { null },
            ).joinToString(" · ")
            if (details.isNotEmpty()) {
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            deal.priceText,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

/**
 * Adds a deal to a list as a new item, filed under the aisle and emoji it would get if typed in,
 * with the price, store and end date as its note. Returns the list's name, or null if it's gone.
 */
fun addDealToList(store: LarderStore, data: LarderData, deal: Deal, listId: String, name: String): String? {
    val list = data.lists.find { it.id == listId } ?: return null
    val aisles = data.categoriesFor(list)
    val byName = aisles.associateBy { nameKey(it.name) }
    val aisle = data.itemMemory[nameKey(name)]?.takeIf { id -> aisles.any { it.id == id } }
        ?: Emoji.suggestAisleNames(name).firstNotNullOfOrNull { byName[nameKey(it)] }?.id
    val icon = data.iconMemory[nameKey(name)] ?: Emoji.suggest(name).orEmpty()
    val until = DealMatching.untilText(deal.validTo)
    val note = listOf("${deal.priceText} at ${deal.merchant}".trim(), until).filter { it.isNotBlank() }.joinToString(" · ")
    store.saveItem(list.id, null, name, "", note, aisle, icon, emptySet(), emptyList())
    return list.name
}

@Composable
fun AddDealDialog(
    deal: Deal,
    data: LarderData,
    preferredListId: String?,
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit,
) {
    val lists = data.lists.filterNot { it.isInventory }.sortedBy { it.createdAt }
    var listId by remember { mutableStateOf(lists.find { it.id == preferredListId }?.id ?: lists.firstOrNull()?.id) }
    var name by remember { mutableStateOf(deal.name) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to a list") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name on the list") },
                    supportingText = { Text("${deal.priceText} at ${deal.merchant}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (lists.isEmpty()) {
                    Text("Make a shopping list first.", style = MaterialTheme.typography.bodyMedium)
                }
                for (l in lists) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = listId == l.id, onClick = { listId = l.id }, role = Role.RadioButton)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = listId == l.id, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text("${l.type.emoji()}  ${l.name}")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { listId?.let { id -> if (name.isNotBlank()) onAdd(id, name.trim()) } },
                enabled = listId != null && name.isNotBlank(),
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
