package ca.phantomnomad.larderlists.ui

import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Category
import ca.phantomnomad.larderlists.data.ImportedItem
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.NewItem
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.data.categoriesFor
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.nameKey
import ca.phantomnomad.larderlists.sync.SyncEngine
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The biggest PDF we send. Larger ones are refused before uploading. */
private const val MAX_PDF_BYTES = 7 * 1024 * 1024

/** One row of the review list: what Claude found, plus the user's edits and choice. */
private data class ReviewRow(
    val found: ImportedItem,
    val name: String,
    val quantity: String,
    val categoryId: String?,
    val checked: Boolean,
    val alreadyOnList: Boolean,
)

private sealed interface Stage {
    data object Choose : Stage
    data object Reading : Stage
    data object Review : Stage
}

/**
 * Import a recipe: pick a PDF or paste text, the server has Claude make one combined shopping list,
 * then the user ticks what to buy (and tweaks names, amounts and aisles) before it's added.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(engine: SyncEngine, store: LarderStore, data: LarderData, list: ShoppingList, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val aisles = data.categoriesFor(list).sortedBy { it.sortOrder }

    var stage by remember { mutableStateOf<Stage>(Stage.Choose) }
    var error by remember { mutableStateOf<String?>(null) }
    var pasting by remember { mutableStateOf(false) }
    val rows = remember { mutableStateListOf<ReviewRow>() }
    var editingIndex by remember { mutableStateOf<Int?>(null) }

    /** The aisle for an item: Claude's pick if this list has it, else what the app would suggest itself. */
    fun aisleFor(found: ImportedItem): String? {
        val byName = aisles.associateBy { nameKey(it.name) }
        byName[nameKey(found.aisle)]?.let { return it.id }
        data.itemMemory[nameKey(found.name)]?.takeIf { id -> aisles.any { it.id == id } }?.let { return it }
        return Emoji.suggestAisleNames(found.name).firstNotNullOfOrNull { byName[nameKey(it)] }?.id
    }

    fun read(pdfBase64: String?, text: String?) {
        stage = Stage.Reading
        error = null
        scope.runAction(onBusy = {}, onError = { message ->
            if (message != null) {
                error = message
                stage = Stage.Choose
            }
        }) {
            val found = engine.importRecipe(pdfBase64, text, aisles.map { it.name })
            val onList = data.items
                .filter { it.listId == list.id && it.parentId == null && !it.done }
                .map { nameKey(it.name) }
                .toSet()
            rows.clear()
            rows.addAll(found.map { item ->
                val already = nameKey(item.name) in onList
                ReviewRow(
                    found = item,
                    name = item.name,
                    quantity = item.quantity,
                    categoryId = aisleFor(item),
                    checked = !item.staple && !item.optional && !already,
                    alreadyOnList = already,
                )
            })
            stage = if (rows.isEmpty()) {
                error = "No ingredients were found in that. Try another file, or paste the ingredient lists."
                Stage.Choose
            } else {
                Stage.Review
            }
        }
    }

    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.runAction(onBusy = {}, onError = { if (it != null) error = it }) {
            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } ?: throw IllegalStateException("Couldn't open that file.")
            if (bytes.size > MAX_PDF_BYTES) {
                throw IllegalStateException("That PDF is too big (over 7 MB). Try one with just the recipes.")
            }
            read(Base64.encodeToString(bytes, Base64.NO_WRAP), null)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (stage == Stage.Review) "Review ingredients" else "Import recipe") },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = {
                        if (stage == Stage.Review) stage = Stage.Choose else onBack()
                    }) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        when (stage) {
            Stage.Choose -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .readableWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Claude reads your recipes and makes one shopping list: the same ingredient across recipes " +
                        "becomes one item, amounts are added up, and everything is filed in your aisles. You choose " +
                        "what to add to ${list.name} before anything changes.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                ChoiceCard("📄", "Choose a PDF", "A recipe or a whole menu, up to 7 MB") {
                    pickPdf.launch(arrayOf("application/pdf"))
                }
                ChoiceCard("📋", "Paste recipe text", "From a website, an email or a note") { pasting = true }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text(
                    "Your recipe is sent to your Larder server, which passes it to Anthropic's Claude. " +
                        "Each import costs the server's owner a few cents.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Stage.Reading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(20.dp))
                    Text("Reading your recipe…", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "This usually takes 20 to 60 seconds.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Stage.Review -> Column(Modifier.fillMaxSize().padding(padding).readableWidth()) {
                val chosen = rows.count { it.checked }
                Text(
                    "Found ${rows.size} ingredients. Untick anything you already have. Tap an item to change it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
                )
                Row(Modifier.padding(horizontal = 12.dp)) {
                    TextButton(onClick = { rows.indices.forEach { rows[it] = rows[it].copy(checked = true) } }) { Text("Tick all") }
                    TextButton(onClick = { rows.indices.forEach { rows[it] = rows[it].copy(checked = false) } }) { Text("Untick all") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
                    itemsIndexed(rows) { index, row ->
                        ReviewItemRow(
                            row = row,
                            aisle = aisles.find { it.id == row.categoryId },
                            onToggle = { rows[index] = row.copy(checked = !row.checked) },
                            onEdit = { editingIndex = index },
                        )
                    }
                }
                Button(
                    onClick = {
                        store.addItems(list.id, rows.filter { it.checked }.map { row ->
                            val noteParts = listOfNotNull(
                                row.found.recipes.takeIf { it.isNotEmpty() }?.let { "For: " + it.joinToString(", ") },
                                row.found.note.takeIf { it.isNotBlank() },
                            )
                            NewItem(
                                name = row.name,
                                quantity = row.quantity,
                                note = noteParts.joinToString(" · "),
                                categoryId = row.categoryId,
                                icon = row.found.emoji,
                            )
                        })
                        onBack()
                    },
                    enabled = chosen > 0,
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
                    Text(
                        if (chosen == 1) "Add 1 item to ${list.name}" else "Add $chosen items to ${list.name}",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (pasting) {
        PasteDialog(
            onDismiss = { pasting = false },
            onRead = { text ->
                pasting = false
                read(null, text)
            },
        )
    }

    editingIndex?.let { index ->
        val row = rows.getOrNull(index)
        if (row != null) {
            EditRowDialog(
                row = row,
                aisles = aisles,
                onDismiss = { editingIndex = null },
                onSave = { updated ->
                    rows[index] = updated.copy(checked = true)
                    editingIndex = null
                },
            )
        }
    }
}

@Composable
private fun ChoiceCard(emoji: String, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiBadge(emoji, size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReviewItemRow(row: ReviewRow, aisle: Category?, onToggle: () -> Unit, onEdit: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val hint = when {
        row.alreadyOnList -> "Already on the list"
        row.found.staple -> "Usually in the cupboard"
        row.found.optional -> "Optional"
        else -> null
    }
    Row(
        Modifier
            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = row.checked, onCheckedChange = { onToggle() })
        Row(
            Modifier
                .weight(1f)
                .clickable(onClick = onEdit)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmojiBadge(row.found.emoji.ifBlank { Emoji.forAisle(aisle) })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge)
                val details = listOfNotNull(
                    row.quantity.takeIf { it.isNotBlank() },
                    aisle?.name ?: "No aisle",
                ).joinToString(" · ")
                Text(details, style = MaterialTheme.typography.bodySmall, color = muted)
                val forWhat = row.found.recipes.joinToString(", ")
                if (forWhat.isNotBlank()) {
                    Text("For: $forWhat", style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
            }
        }
    }
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onRead: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste recipe text") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("Paste one or more recipes here") },
                minLines = 6,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (text.isNotBlank()) onRead(text) }) { Text("Read recipe") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun EditRowDialog(row: ReviewRow, aisles: List<Category>, onDismiss: () -> Unit, onSave: (ReviewRow) -> Unit) {
    var name by remember { mutableStateOf(row.name) }
    var quantity by remember { mutableStateOf(row.quantity) }
    var categoryId by remember { mutableStateOf(row.categoryId) }
    var menuOpen by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = { Text("Quantity") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Box {
                    val current = aisles.find { it.id == categoryId }
                    OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Aisle: " + (current?.let { "${Emoji.forAisle(it)}  ${it.name}" } ?: "None"))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("None") }, onClick = { categoryId = null; menuOpen = false })
                        for (aisle in aisles) {
                            DropdownMenuItem(
                                text = { Text("${Emoji.forAisle(aisle)}  ${aisle.name}") },
                                onClick = { categoryId = aisle.id; menuOpen = false },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) onSave(row.copy(name = name.trim(), quantity = quantity.trim(), categoryId = categoryId))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
