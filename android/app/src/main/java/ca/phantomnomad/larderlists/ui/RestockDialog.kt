package ca.phantomnomad.larderlists.ui

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.domain.nameKey

/** Which shopping list each thing went back on last time, kept on this phone. */
private fun restockPlaces(context: Context) = context.getSharedPreferences("restock", Context.MODE_PRIVATE)

/**
 * "Out of eggs. Put eggs on Groceries?" [item] was just used up from an on-hand list; [more] is how
 * many more are waiting to be asked about after this one.
 */
@Composable
fun RestockDialog(
    item: Item,
    more: Int,
    data: LarderData,
    store: LarderStore,
    onDone: (askNoMore: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val from = data.lists.find { it.id == item.listId }
    val shopping = data.lists.filter { !it.isInventory && it.householdId == from?.householdId }.sortedBy { it.createdAt }
    if (shopping.isEmpty()) {
        onDone(false)
        return
    }
    val key = nameKey(item.name)
    var chosen by remember(item.id) {
        val last = restockPlaces(context).getString(key, null)
        mutableStateOf(
            shopping.find { it.id == last }?.id
                ?: shopping.find { it.name.contains("grocer", ignoreCase = true) }?.id
                ?: shopping.first().id,
        )
    }
    val list = shopping.first { it.id == chosen }
    val already = data.items.any { it.listId == list.id && it.parentId == null && !it.done && nameKey(it.name) == key }

    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text("Out of ${item.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (already) "${item.name} is already on ${list.name}."
                    else "That was the last of it${from?.let { " in ${it.name}" } ?: ""}. Put it on a shopping list?",
                )
                if (shopping.size > 1) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (l in shopping) {
                            FilterChip(selected = l.id == chosen, onClick = { chosen = l.id }, label = { Text(l.name) })
                        }
                    }
                }
                if (more > 0) {
                    Text(
                        if (more == 1) "1 more thing ran out." else "$more more things ran out.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (already) TextButton(onClick = { onDone(false) }) { Text("OK") }
            else TextButton(onClick = {
                store.saveItem(list.id, null, item.name, "", "", item.categoryId, item.icon, emptySet(), emptyList())
                restockPlaces(context).edit().putString(key, list.id).apply()
                onDone(false)
            }) { Text("Add to ${list.name}") }
        },
        dismissButton = {
            Row {
                if (more > 0) TextButton(onClick = { onDone(true) }) { Text("None of them") }
                TextButton(onClick = { onDone(false) }) { Text("No thanks") }
            }
        },
    )
}
