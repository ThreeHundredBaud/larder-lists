package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.layout.Arrangement
import ca.phantomnomad.larderlists.domain.Emoji
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Category
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.formatPrice
import ca.phantomnomad.larderlists.data.parsePrice
import kotlinx.coroutines.delay

/** What the details box hands back on Save. */
data class ItemDetails(
    val name: String,
    val quantity: String,
    val note: String,
    val categoryId: String?,
    val icon: String,
    /** Price paid, in cents (only asked for on lists that track prices). */
    val priceCents: Long?,
    /** Existing sub-items to keep (any not listed were removed). */
    val keepChildIds: Set<String>,
    /** New sub-items to add, in order. */
    val newChildNames: List<String>,
)

/**
 * The details box, used both for adding an item (initial == null) and editing one.
 * Top-level items get an aisle picker and a sub-items section; sub-items just get name, quantity and note.
 */
@Composable
fun ItemDetailsDialog(
    initial: Item?,
    initialName: String,
    initialCategoryId: String?,
    children: List<Item>,
    categories: List<Category>,
    /** Emoji and aisle to suggest for a name while adding (from memory, then the built-in list). */
    suggestIcon: (String) -> String?,
    suggestAisle: (String) -> String?,
    /** Show a price field. */
    trackPrices: Boolean = false,
    /** "Last time: $6.49", shown under the price field. */
    lastPrice: (String) -> String? = { null },
    /** Barcodes (UPC/EAN) your household has scanned for this name, shown at the bottom. */
    barcodes: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (ItemDetails) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val isSubItem = initial?.parentId != null
    val key = initial?.id ?: "new:$initialName"
    var name by remember(key) { mutableStateOf(initial?.name ?: initialName) }
    var quantity by remember(key) { mutableStateOf(initial?.quantity.orEmpty()) }
    var note by remember(key) { mutableStateOf(initial?.note.orEmpty()) }
    var priceText by remember(key) { mutableStateOf(initial?.priceCents?.let { formatPrice(it).removePrefix("$") }.orEmpty()) }
    var priceError by remember { mutableStateOf(false) }
    var categoryId by remember(key) { mutableStateOf(initial?.categoryId ?: initialCategoryId) }
    var icon by remember(key) { mutableStateOf(initial?.icon.orEmpty()) }
    // Once the user picks an icon or aisle themselves, stop suggesting while they type.
    var iconChosen by remember(key) { mutableStateOf(initial != null) }
    var aisleChosen by remember(key) { mutableStateOf(initial != null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var removedChildIds by remember(key) { mutableStateOf(setOf<String>()) }
    var newChildren by remember(key) { mutableStateOf(listOf<String>()) }
    var subText by remember(key) { mutableStateOf("") }
    var aisleMenuOpen by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // When adding, put the cursor in Name with the keyboard up, ready to type.
    LaunchedEffect(Unit) {
        if (initial == null) {
            delay(150) // give the dialog a moment to appear first
            runCatching { nameFocus.requestFocus() }
            keyboard?.show()
        }
    }

    fun addSubItem() {
        val clean = subText.trim()
        if (clean.isNotEmpty()) {
            newChildren = newChildren + clean
            subText = ""
        }
    }

    val title = when {
        initial == null -> "Add item"
        isSubItem -> "Edit sub-item"
        else -> "Edit item"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!isSubItem) {
                        val shown = icon.ifBlank { Emoji.forAisle(categories.find { it.id == categoryId }) }
                        Box(
                            Modifier
                                .padding(end = 12.dp)
                                .clip(CircleShape)
                                .clickable { pickerOpen = true }
                        ) {
                            EmojiBadge(shown, size = 52.dp)
                        }
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            nameError = false
                            if (!iconChosen) icon = suggestIcon(it).orEmpty()
                            if (!aisleChosen) suggestAisle(it)?.let { aisle -> categoryId = aisle }
                        },
                        label = { Text("Name") },
                        isError = nameError,
                        supportingText = if (nameError) ({ Text("Enter a name.") }) else null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(nameFocus),
                    )
                }
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = { Text("Quantity") },
                    placeholder = { Text("2 cans") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (!isSubItem) {
                    val aisle = categories.find { it.id == categoryId }
                    val aisleName = aisle?.let { "${Emoji.forAisle(it)}  ${it.name}" } ?: "None"
                    Box {
                        OutlinedButton(onClick = { aisleMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Aisle: $aisleName")
                        }
                        DropdownMenu(expanded = aisleMenuOpen, onDismissRequest = { aisleMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("None") },
                                onClick = { categoryId = null; aisleChosen = true; aisleMenuOpen = false },
                            )
                            for (category in categories.sortedBy { it.sortOrder }) {
                                DropdownMenuItem(
                                    text = { Text("${Emoji.forAisle(category)}  ${category.name}") },
                                    onClick = { categoryId = category.id; aisleChosen = true; aisleMenuOpen = false },
                                )
                            }
                        }
                    }
                }

                if (trackPrices) {
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it; priceError = false },
                        label = { Text("Price paid") },
                        prefix = { Text("$") },
                        isError = priceError,
                        supportingText = {
                            Text(if (priceError) "Enter a price like 6.49" else lastPrice(name)?.let { "Last time: $it" } ?: "")
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (!isSubItem) {
                    Text(
                        "Sub-items",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    for (child in children.filter { it.id !in removedChildIds }) {
                        SubItemLine(child.name) { removedChildIds = removedChildIds + child.id }
                    }
                    newChildren.forEachIndexed { index, childName ->
                        SubItemLine(childName) {
                            newChildren = newChildren.filterIndexed { i, _ -> i != index }
                        }
                    }
                    OutlinedTextField(
                        value = subText,
                        onValueChange = { subText = it },
                        placeholder = { Text("Add a sub-item, like a flavour") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { addSubItem() }),
                        trailingIcon = {
                            IconButton(onClick = { addSubItem() }) {
                                Icon(painterResource(R.drawable.ic_add), contentDescription = "Add sub-item")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // Selectable, so a code can be copied (to look it up, or to type into another app).
                if (barcodes.isNotEmpty()) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            (if (barcodes.size == 1) "Barcode " else "Barcodes ") + barcodes.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cents = parsePrice(priceText)
                if (name.isBlank()) {
                    nameError = true
                } else if (trackPrices && priceText.isNotBlank() && cents == null) {
                    priceError = true
                } else {
                    // A sub-item typed but not yet added with Enter still counts.
                    val pendingSub = subText.trim()
                    onSave(
                        ItemDetails(
                            name = name.trim(),
                            quantity = quantity.trim(),
                            note = note.trim(),
                            categoryId = if (isSubItem) initial?.categoryId else categoryId,
                            icon = if (isSubItem) initial?.icon.orEmpty() else icon,
                            priceCents = if (trackPrices) cents else initial?.priceCents,
                            keepChildIds = children.map { it.id }.toSet() - removedChildIds,
                            newChildNames = if (pendingSub.isEmpty()) newChildren else newChildren + pendingSub,
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )

    if (pickerOpen) {
        EmojiPicker(
            onPick = { picked ->
                icon = picked
                iconChosen = true
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false },
        )
    }
}

/**
 * A grid of grocery and household emoji, plus a box for typing any emoji from the keyboard.
 * Picking "Use aisle icon" clears the item's own emoji so it shows its aisle's instead.
 */
@Composable
fun EmojiPicker(onPick: (String) -> Unit, onDismiss: () -> Unit, clearLabel: String = "Use aisle icon") {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose an icon") },
        text = {
            Column {
                // Plain rows rather than a lazy grid: lazy layouts can't be measured inside a dialog.
                Column(
                    Modifier
                        .height(280.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    for (row in Emoji.picker.chunked(6)) {
                        Row {
                            for (emoji in row) {
                                Box(
                                    Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .clickable { onPick(emoji) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(emoji, fontSize = 24.sp)
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.take(16) },
                    label = { Text("Or type any emoji") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (typed.isNotBlank()) onPick(typed.trim()) else onDismiss() }) {
                Text(if (typed.isNotBlank()) "Use typed emoji" else "Close")
            }
        },
        dismissButton = {
            TextButton(onClick = { onPick("") }) { Text(clearLabel) }
        },
    )
}

@Composable
private fun SubItemLine(name: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, modifier = Modifier.weight(1f).padding(start = 4.dp))
        IconButton(onClick = onRemove) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove $name")
        }
    }
}

