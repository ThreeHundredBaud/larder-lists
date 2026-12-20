package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Category
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.data.categoriesFor
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.ui.theme.larderBarColors

/**
 * Add, rename, re-emoji, reorder and delete the aisles a list uses. For a household list these
 * are the household's aisles, so changes apply to everyone in it and to all its lists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AislesScreen(store: LarderStore, data: LarderData, list: ShoppingList, onBack: () -> Unit) {
    val aisles = data.categoriesFor(list).sortedBy { it.sortOrder }
    val household = data.households.find { it.id == list.householdId }

    var editing by remember { mutableStateOf<Category?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    var pickingEmojiFor by remember { mutableStateOf<Category?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Aisles") },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).readableWidth()) {
            Text(
                if (household != null) "These are ${household.name}'s aisles, shared by everyone in it and all its lists. Put them in the order you walk the store."
                else "Your aisles, for lists that only you use. Put them in the order you walk the store.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                itemsIndexed(aisles, key = { _, aisle -> aisle.id }) { index, aisle ->
                    val itemCount = data.items.count { it.categoryId == aisle.id }
                    AisleRow(
                        aisle = aisle,
                        itemCount = itemCount,
                        canMoveUp = index > 0,
                        canMoveDown = index < aisles.lastIndex,
                        onEmoji = { pickingEmojiFor = aisle },
                        onRename = { editing = aisle },
                        onMoveUp = { store.moveCategory(aisle.id, -1) },
                        onMoveDown = { store.moveCategory(aisle.id, 1) },
                        onDelete = { deleting = aisle },
                    )
                }
            }
            Button(
                onClick = { adding = true },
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
                Text("Add aisle", style = MaterialTheme.typography.titleMedium)
            }
        }
    }

    if (adding) {
        AisleDialog(
            title = "Add aisle",
            initialName = "",
            initialIcon = "",
            onDismiss = { adding = false },
            onSave = { name, icon ->
                store.addCategory(list.householdId, name, icon)
                adding = false
            },
        )
    }

    editing?.let { aisle ->
        AisleDialog(
            title = "Rename aisle",
            initialName = aisle.name,
            initialIcon = aisle.icon,
            onDismiss = { editing = null },
            onSave = { name, icon ->
                store.updateCategory(aisle.id, name, icon)
                editing = null
            },
        )
    }

    pickingEmojiFor?.let { aisle ->
        EmojiPicker(
            onPick = { emoji ->
                store.updateCategory(aisle.id, aisle.name, emoji)
                pickingEmojiFor = null
            },
            onDismiss = { pickingEmojiFor = null },
            clearLabel = "Default icon",
        )
    }

    deleting?.let { aisle ->
        val count = data.items.count { it.categoryId == aisle.id }
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${aisle.name}?") },
            text = {
                Text(
                    if (count == 0) "Nothing is filed in this aisle."
                    else "Its $count ${if (count == 1) "item moves" else "items move"} to Uncategorized."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.deleteCategory(aisle.id)
                    deleting = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AisleRow(
    aisle: Category,
    itemCount: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEmoji: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
            .fillMaxWidth()
            .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.clip(CircleShape).clickable(onClick = onEmoji)) {
            EmojiBadge(Emoji.forAisle(aisle), size = 40.dp)
        }
        Column(
            Modifier
                .weight(1f)
                .clickable(onClick = onRename)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(aisle.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (itemCount == 1) "1 item" else "$itemCount items",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
        IconButton(onClick = onMoveUp, enabled = canMoveUp) {
            Icon(painterResource(R.drawable.ic_arrow_up), contentDescription = "Move ${aisle.name} up")
        }
        IconButton(onClick = onMoveDown, enabled = canMoveDown) {
            Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = "Move ${aisle.name} down")
        }
        IconButton(onClick = onDelete) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Delete ${aisle.name}", tint = muted)
        }
    }
}

/** Name and emoji for a new or renamed aisle. */
@Composable
private fun AisleDialog(
    title: String,
    initialName: String,
    initialIcon: String,
    onDismiss: () -> Unit,
    onSave: (name: String, icon: String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var icon by remember { mutableStateOf(initialIcon) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.clip(CircleShape).clickable { picking = true }) {
                    EmojiBadge(icon.ifBlank { "🧺" }, size = 52.dp)
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = false },
                    label = { Text("Name") },
                    placeholder = { Text("Bulk foods") },
                    isError = error,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.weight(1f),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isBlank()) error = true else onSave(name, icon) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (picking) {
        EmojiPicker(
            onPick = { icon = it; picking = false },
            onDismiss = { picking = false },
            clearLabel = "Default icon",
        )
    }
}
