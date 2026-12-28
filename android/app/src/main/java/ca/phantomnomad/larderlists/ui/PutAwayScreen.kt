package ca.phantomnomad.larderlists.ui

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.data.categoriesFor
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.OnHand
import ca.phantomnomad.larderlists.domain.PutAway
import ca.phantomnomad.larderlists.domain.nameKey

/** Where each thing went last time, kept on this phone: "bacon" -> the Freezer's id. */
private fun lastPlaces(context: Context) = context.getSharedPreferences("put_away", Context.MODE_PRIVATE)

/**
 * "We're home": every bought item on [list], each with the inventory it goes to (a guess you can
 * change, or Skip). [onPutAway] gets shopping item id -> inventory id.
 */
@Composable
fun PutAwayDialog(
    data: LarderData,
    list: ShoppingList,
    onDismiss: () -> Unit,
    onPutAway: (Map<String, String>) -> Unit,
) {
    val context = LocalContext.current
    val inventories = remember(data.lists, list) {
        data.lists.filter { it.isInventory && it.householdId == list.householdId }.sortedBy { it.createdAt }
    }
    val bought = remember(data.items, list) {
        data.items.filter { it.listId == list.id && it.parentId == null && it.done }.sortedBy { it.name.lowercase() }
    }
    val aisles = remember(data, list) { data.categoriesFor(list).associateBy { it.id } }
    // Item id -> inventory id, or null to skip it.
    val choice = remember {
        val prefs = lastPlaces(context)
        mutableStateMapOf<String, String?>().apply {
            for (item in bought) {
                val alreadyIn = OnHand.find(data, list, item.name)
                    .sortedByDescending { nameKey(it.item.name) == nameKey(item.name) }
                    .map { it.inventory.id }
                put(item.id, PutAway.guess(item.name, item.categoryId?.let { aisles[it]?.name }, inventories, alreadyIn, prefs.getString(nameKey(item.name), null)))
            }
        }
    }
    val going = bought.count { choice[it.id] != null }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp)) {
                    Text("🏠 Put away", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        when {
                            inventories.isEmpty() -> "There are no on-hand lists (like Pantry or Freezer) to put things in yet. Make one on the Lists screen."
                            bought.isEmpty() -> "Nothing is ticked as bought on ${list.name}."
                            else -> "Where does each go? Tap to change. Skipped items stay on ${list.name}."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
                    if (inventories.isNotEmpty()) items(bought, key = { it.id }) { item ->
                        PutAwayRow(
                            item = item,
                            emoji = Emoji.forItem(item, item.categoryId?.let { aisles[it] }),
                            inventories = inventories,
                            chosen = choice[item.id],
                            onChoose = { choice[item.id] = it },
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(
                        enabled = going > 0,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            val moves = bought.mapNotNull { item -> choice[item.id]?.let { item.id to it } }.toMap()
                            val edit = lastPlaces(context).edit()
                            for (item in bought) choice[item.id]?.let { edit.putString(nameKey(item.name), it) }
                            edit.apply()
                            onPutAway(moves)
                        },
                    ) { Text(if (going == 1) "Put away 1 item" else "Put away $going items") }
                }
            }
        }
    }
}

@Composable
private fun PutAwayRow(
    item: Item,
    emoji: String,
    inventories: List<ShoppingList>,
    chosen: String?,
    onChoose: (String?) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(emoji)
            Spacer(Modifier.width(12.dp))
            Text(
                item.name + (item.quantity.trim().takeIf { it.isNotEmpty() }?.let { "  ($it)" } ?: ""),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(start = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (inv in inventories) {
                FilterChip(
                    selected = chosen == inv.id,
                    onClick = { onChoose(inv.id) },
                    label = { Text("${PutAway.emojiFor(inv.name)} ${inv.name}") },
                )
            }
            FilterChip(selected = chosen == null, onClick = { onChoose(null) }, label = { Text("Skip") })
        }
    }
}
