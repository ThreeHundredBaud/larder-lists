package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Household
import ca.phantomnomad.larderlists.data.householdsOf
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.ListType
import ca.phantomnomad.larderlists.domain.ListText
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.ui.theme.larderBarColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(
    data: LarderData,
    onOpen: (String) -> Unit,
    onCreate: (String, ListType, String?) -> Unit,
    onAccount: () -> Unit,
    notice: String? = null,
    onNoticeShown: () -> Unit = {},
    hasDeals: Boolean = false,
    onDeals: () -> Unit = {},
    /** The list open beside this one on a tablet, shown highlighted. */
    selectedListId: String? = null,
    onRecipes: () -> Unit = {},
    /** Where a new list goes unless you choose otherwise. */
    defaultHouseholdId: String? = null,
    /** "Meal ideas" from what's on hand, when the server can do it. */
    onMealIdeas: (() -> Unit)? = null,
    /** The one-line box to use up (or add) something in any on-hand list by its barcode. */
    quickScan: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var showNewList by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(notice) {
        if (notice != null) {
            // Clear it only after it has been seen: clearing changes this effect's key, which would
            // cancel the snackbar part-way.
            snackbar.showSnackbar(notice, withDismissAction = true, duration = SnackbarDuration.Long)
            onNoticeShown()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Larder Lists") },
                colors = larderBarColors(),
                actions = {
                    IconButton(onClick = onRecipes) {
                        Text("📖", style = MaterialTheme.typography.titleLarge)
                    }
                    if (hasDeals) {
                        IconButton(onClick = onDeals) {
                            Text("🏷️", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    IconButton(onClick = onAccount) {
                        Icon(painterResource(R.drawable.ic_account), contentDescription = "Account and sync")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showNewList = true },
                containerColor = MaterialTheme.colorScheme.tertiary,
                contentColor = MaterialTheme.colorScheme.onTertiary,
            ) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = "New list")
            }
        },
    ) { padding ->
        if (data.lists.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EmojiBadge("🧺", size = 72.dp)
                    Spacer(Modifier.height(16.dp))
                    Text("Start your first list", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Groceries, gifts, or anything else you shop for together.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { showNewList = true }) { Text("Create list") }
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding).readableWidth(),
                contentPadding = PaddingValues(top = 12.dp, bottom = 88.dp),
            ) {
                val (inventories, lists) = data.lists.sortedBy { it.createdAt }.partition { it.isInventory }
                if (inventories.isNotEmpty() && lists.isNotEmpty()) {
                    item(key = "header-lists") { HomeHeader("Lists") }
                }
                items(lists, key = { it.id }) { list ->
                    ListCard(list, data, selected = list.id == selectedListId, onClick = { onOpen(list.id) })
                }
                if (inventories.isNotEmpty()) {
                    item(key = "header-inventory") {
                        HomeHeader("On hand") {
                            if (onMealIdeas != null) TextButton(onClick = onMealIdeas) { Text("🍳 Meal ideas") }
                            TextButton(onClick = {
                                sendText(context, "What's on hand", ListText.ofAll("What's on hand", inventories, data))
                            }) { Text("Send all") }
                        }
                    }
                    if (quickScan != null) item(key = "quick-scan") { quickScan() }
                }
                items(inventories, key = { it.id }) { list ->
                    ListCard(list, data, selected = list.id == selectedListId, onClick = { onOpen(list.id) })
                }
                item(key = "header-recipes") { HomeHeader("Recipes") }
                item(key = "recipes") { RecipesCard(data.recipes.size, onRecipes) }
            }
        }
    }

    if (showNewList) {
        NewListDialog(
            households = data.householdsOf(null),
            defaultHouseholdId = defaultHouseholdId,
            onDismiss = { showNewList = false },
            onCreate = { name, type, householdId ->
                showNewList = false
                onCreate(name, type, householdId)
            },
        )
    }
}

@Composable
private fun HomeHeader(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).padding(top = 8.dp, bottom = 4.dp),
        )
        action?.invoke()
    }
}

/** One list on the home screen: type emoji, name, what's left, and a progress bar. */
@Composable
private fun ListCard(list: ShoppingList, data: LarderData, selected: Boolean, onClick: () -> Unit) {
    val topLevel = data.items.filter { it.listId == list.id && it.parentId == null }
    val bought = topLevel.count { it.done }
    val left = topLevel.size - bought
    val progress = when {
        topLevel.isEmpty() -> "Empty"
        list.isInventory -> topLevel.size.let { if (it == 1) "1 item" else "$it items" }
        left == 0 -> "All bought"
        else -> "$left to buy"
    }
    val household = data.households.find { it.id == list.householdId }?.name
    val summary = listOfNotNull(list.type.label(), progress, household?.let { "🏡 $it" }).joinToString(" · ")
    Row(
        Modifier
            .cardPiece(
                CardPiece.SINGLE,
                if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
            )
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiBadge(list.type.emoji(), size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(list.name, style = MaterialTheme.typography.titleMedium)
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (topLevel.isNotEmpty() && !list.isInventory) {
                Spacer(Modifier.height(6.dp))
                ProgressBar(bought.toFloat() / topLevel.size)
            }
        }
    }
}

/** The way into the recipe holder, under the lists. */
@Composable
private fun RecipesCard(count: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiBadge("📖", size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Recipes", style = MaterialTheme.typography.titleMedium)
            Text(
                when (count) {
                    0 -> "Keep your recipes here, and send them to anyone"
                    1 -> "1 recipe"
                    else -> "$count recipes"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The right-hand side of the tablet layout when no list is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoListOpenPane() {
    Scaffold(
        topBar = { TopAppBar(title = {}, colors = larderBarColors()) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EmojiBadge("🛒", size = 72.dp)
                Spacer(Modifier.height(16.dp))
                Text("Pick a list", style = MaterialTheme.typography.titleMedium)
                Text(
                    "It opens here, next to your lists.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

fun ListType.emoji(): String = when (this) {
    ListType.GROCERY -> "🛒"
    ListType.GIFT -> "🎁"
    ListType.GENERAL -> "📝"
    ListType.INVENTORY -> "📦"
}

fun ListType.label(): String = when (this) {
    ListType.GROCERY -> "Grocery"
    ListType.GIFT -> "Gifts"
    ListType.GENERAL -> "General"
    ListType.INVENTORY -> "Inventory"
}

@Composable
private fun NewListDialog(
    households: List<Household>,
    defaultHouseholdId: String?,
    onDismiss: () -> Unit,
    onCreate: (String, ListType, String?) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(ListType.GROCERY) }
    // New lists go into your default household, if you have one.
    var householdId by remember {
        mutableStateOf(households.find { it.id == defaultHouseholdId }?.id ?: households.firstOrNull()?.id)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New list") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    placeholder = { Text(if (type == ListType.INVENTORY) "Freezer" else "Groceries") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                ListType.entries.forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = type == option, onClick = { type = option }, role = Role.RadioButton)
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = type == option, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "${option.emoji()}  ${option.label()}" +
                                if (option == ListType.INVENTORY) " · a freezer, a pantry" else "",
                        )
                    }
                }
                if (households.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Share with", style = MaterialTheme.typography.titleSmall)
                    val choices = listOf<Pair<String?, String>>(null to "Just me") + households.map { it.id to "🏡 ${it.name}" }
                    for ((id, label) in choices) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(selected = householdId == id, onClick = { householdId = id }, role = Role.RadioButton)
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = householdId == id, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onCreate(name, type, householdId) }) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
