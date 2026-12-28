package ca.phantomnomad.larderlists.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Ids
import ca.phantomnomad.larderlists.data.Ingredient
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.ListType
import ca.phantomnomad.larderlists.data.Recipe
import ca.phantomnomad.larderlists.data.RecipePhotos
import ca.phantomnomad.larderlists.data.householdsOf
import ca.phantomnomad.larderlists.domain.RecipeShare
import ca.phantomnomad.larderlists.ui.theme.LarderCream
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** The emoji a recipe shows when it has neither a photo nor an emoji of its own. */
private const val DEFAULT_RECIPE_EMOJI = "🍲"

private fun Recipe.emoji(): String = icon.ifBlank { DEFAULT_RECIPE_EMOJI }

/** Households you're in, for choosing who a new recipe is kept for. */
private fun LarderData.myHouseholds() = householdsOf(null)

// ---- The recipe holder -----------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipesScreen(
    data: LarderData,
    store: LarderStore,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    /** The recipe open beside this one on a tablet, shown highlighted. */
    selectedId: String? = null,
    /** Shown when the server is too old to keep recipes, so they stay on this phone. */
    serverNote: String? = null,
    /** "Fill in with Claude", when the server can do it. */
    onFillIn: (() -> Unit)? = null,
) {
    var chooseHow by remember { mutableStateOf(false) }
    val startNew = { if (onFillIn != null) chooseHow = true else onNew() }
    var query by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    val allTags = remember(data.recipes) {
        data.recipes.flatMap { it.tagList }.distinctBy { it.lowercase(Locale.ROOT) }.sortedBy { it.lowercase(Locale.ROOT) }
    }
    val shown = remember(data.recipes, query, tag) {
        val q = query.trim().lowercase(Locale.ROOT)
        data.recipes
            .filter { r -> tag == null || r.tagList.any { it.equals(tag, ignoreCase = true) } }
            .filter { r ->
                q.isEmpty() || r.title.lowercase(Locale.ROOT).contains(q) ||
                    r.tags.lowercase(Locale.ROOT).contains(q) ||
                    r.ingredients.any { it.name.lowercase(Locale.ROOT).contains(q) }
            }
            .sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Recipes") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                colors = larderBarColors(),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = startNew,
                containerColor = MaterialTheme.colorScheme.tertiary,
                contentColor = MaterialTheme.colorScheme.onTertiary,
            ) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = "New recipe")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).readableWidth()) {
            serverNote?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (data.recipes.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        EmojiBadge("📖", size = 72.dp)
                        Spacer(Modifier.height(16.dp))
                        Text("No recipes yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Type in a family favourite, then add its ingredients to a list or send it to anyone.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onNew) { Text("Type one in") }
                        if (onFillIn != null) TextButton(onClick = onFillIn) { Text("✨ Fill one in with Claude") }
                    }
                }
                return@Column
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search recipes or ingredients") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            if (allTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) {
                    for (t in allTags) {
                        FilterChip(
                            selected = tag.equals(t, ignoreCase = true),
                            onClick = { tag = if (tag.equals(t, ignoreCase = true)) null else t },
                            label = { Text(t) },
                        )
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp)) {
                if (shown.isEmpty()) item(key = "none") {
                    Text(
                        "No recipes match.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                items(shown, key = { it.id }) { r ->
                    RecipeCard(r, data, store, selected = r.id == selectedId, onClick = { onOpen(r.id) })
                }
            }
        }
    }

    if (chooseHow && onFillIn != null) {
        AlertDialog(
            onDismissRequest = { chooseHow = false },
            title = { Text("New recipe") },
            text = {
                Column {
                    HowRow("✨", "Fill in with Claude", "From a web page, photos of a book, a PDF or text") {
                        chooseHow = false
                        onFillIn()
                    }
                    HowRow("✏️", "Type it in", "Start with an empty recipe") {
                        chooseHow = false
                        onNew()
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { chooseHow = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HowRow(emoji: String, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiBadge(emoji, size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RecipeCard(r: Recipe, data: LarderData, store: LarderStore, selected: Boolean, onClick: () -> Unit) {
    val household = data.households.find { it.id == r.householdId }?.name
    val summary = listOfNotNull(
        RecipeShare.summary(r).takeIf { it.isNotBlank() },
        r.tagList.takeIf { it.isNotEmpty() }?.joinToString(", "),
        household?.let { "🏡 $it" },
    ).joinToString(" · ")
    Row(
        Modifier
            .cardPiece(
                CardPiece.SINGLE,
                if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
            )
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RecipeThumb(r, store, size = 52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (summary.isNotBlank()) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The recipe's photo as a small square, or its emoji. */
@Composable
private fun RecipeThumb(r: Recipe, store: LarderStore, size: Dp) {
    val version by store.photos.version.collectAsState()
    val file = remember(r.id, r.photo, r.photoLocal, version) { store.photos.fileFor(r) }
    val bitmap = rememberPhoto(file, version, targetPx = 256)
    if (bitmap != null) {
        Image(
            bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp)),
        )
    } else {
        EmojiBadge(r.emoji(), size = size)
    }
}

/** Loads a photo file off the main thread, shrunk to about [targetPx] wide. Null while loading or if missing. */
@Composable
private fun rememberPhoto(file: File?, version: Int, targetPx: Int): ImageBitmap? {
    val value by produceState<ImageBitmap?>(null, file?.path, version) {
        value = if (file == null) null else withContext(Dispatchers.IO) { decodeSampled(file.path, targetPx) }
    }
    return value
}

private fun decodeSampled(path: String, targetPx: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetPx) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

/** The right-hand side of the tablet layout when no recipe is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoRecipeOpenPane() {
    Scaffold(topBar = { TopAppBar(title = {}, colors = larderBarColors()) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EmojiBadge("📖", size = 72.dp)
                Spacer(Modifier.height(16.dp))
                Text("Pick a recipe", style = MaterialTheme.typography.titleMedium)
                Text(
                    "It opens here, next to your recipes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---- One recipe ------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipeScreen(
    data: LarderData,
    store: LarderStore,
    recipe: Recipe,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    /** Your default household: its grocery list is offered first for a personal recipe. */
    defaultHouseholdId: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var addToList by remember { mutableStateOf(false) }
    var makingPdf by remember { mutableStateOf(false) }
    // Ingredients ticked for "Add to list": all of them to start with.
    val unticked = remember(recipe.id) { mutableStateListOf<Int>() }
    val version by store.photos.version.collectAsState()
    val photoFile = remember(recipe.id, recipe.photo, recipe.photoLocal, version) { store.photos.fileFor(recipe) }
    val photo = rememberPhoto(photoFile, version, targetPx = 1200)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(recipe.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = onEdit) { Text("Edit", color = LarderCream) }
                    IconButton(onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Send as text…") },
                            onClick = {
                                menu = false
                                RecipeShare.sendText(context, recipe)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Send as PDF…") },
                            enabled = !makingPdf,
                            onClick = {
                                menu = false
                                makingPdf = true
                                scope.launch {
                                    try {
                                        val pdf = withContext(Dispatchers.IO) { RecipeShare.makePdf(context, recipe, photoFile) }
                                        RecipeShare.startShare(context, recipe, pdf)
                                    } catch (e: Exception) {
                                        snackbar.showSnackbar("Couldn't make the PDF: ${e.message ?: e.javaClass.simpleName}")
                                    } finally {
                                        makingPdf = false
                                    }
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete recipe") },
                            onClick = {
                                menu = false
                                confirmDelete = true
                            },
                        )
                    }
                },
                colors = larderBarColors(),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .readableWidth()
                .padding(16.dp),
        ) {
            if (photo != null) {
                Image(
                    photo,
                    contentDescription = recipe.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(16.dp)),
                )
                Spacer(Modifier.height(12.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (photo == null) {
                    EmojiBadge(recipe.emoji(), size = 48.dp)
                    Spacer(Modifier.width(12.dp))
                }
                Text(recipe.title, style = MaterialTheme.typography.headlineSmall)
            }
            RecipeShare.summary(recipe).takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (recipe.tagList.isNotEmpty()) {
                Text(
                    recipe.tagList.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (recipe.ingredients.isNotEmpty()) {
                SectionHeading("Ingredients")
                recipe.ingredients.forEachIndexed { i, ing ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { if (i in unticked) unticked.remove(i) else unticked.add(i) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = i !in unticked, onCheckedChange = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            RecipeShare.ingredientLine(ing.quantity, ing.name, ing.note),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { addToList = true },
                    enabled = recipe.ingredients.size > unticked.size,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    val n = recipe.ingredients.size - unticked.size
                    Text(if (n == recipe.ingredients.size) "Add ingredients to a list" else "Add $n ingredients to a list")
                }
                Text(
                    "Untick what you already have.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            if (recipe.steps.isNotEmpty()) {
                SectionHeading("Method")
                recipe.steps.forEachIndexed { i, step ->
                    Row(Modifier.padding(vertical = 6.dp)) {
                        Text(
                            "${i + 1}.",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(32.dp),
                        )
                        Text(step, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
            }

            if (recipe.notes.isNotBlank()) {
                SectionHeading("Notes")
                Text(recipe.notes, style = MaterialTheme.typography.bodyLarge)
            }
            if (recipe.source.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "From: ${recipe.source}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${recipe.title}”?") },
            text = {
                Text(
                    if (recipe.householdId != null) "It's deleted for everyone in your household too."
                    else "This can't be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    store.deleteRecipe(recipe.id)
                    onBack()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    if (addToList) {
        AddToListDialog(
            data = data,
            recipe = recipe,
            defaultHouseholdId = defaultHouseholdId,
            onDismiss = { addToList = false },
            onAdd = { listId ->
                addToList = false
                val picked = recipe.ingredients.filterIndexed { i, _ -> i !in unticked }
                store.addRecipeToList(listId, recipe, picked)
                val name = data.lists.find { it.id == listId }?.name.orEmpty()
                scope.launch {
                    snackbar.showSnackbar("Added ${picked.size} ${if (picked.size == 1) "item" else "items"} to $name")
                }
            },
        )
    }
}

@Composable
private fun SectionHeading(text: String) {
    Spacer(Modifier.height(20.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 6.dp))
}

/** Picks the list to add a recipe's ingredients to: grocery and general lists, groceries first. */
@Composable
internal fun AddToListDialog(
    data: LarderData,
    recipe: Recipe,
    defaultHouseholdId: String?,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
) {
    val lists = remember(data.lists) {
        data.lists
            .filter { it.type == ListType.GROCERY || it.type == ListType.GENERAL }
            .sortedWith(compareBy({ it.type != ListType.GROCERY }, { it.createdAt }))
    }
    var chosen by remember {
        mutableStateOf(
            // The recipe's own household's grocery list, else your default household's, else any.
            (
                lists.firstOrNull { it.type == ListType.GROCERY && recipe.householdId != null && it.householdId == recipe.householdId }
                    ?: lists.firstOrNull { it.type == ListType.GROCERY && it.householdId == defaultHouseholdId }
                    ?: lists.firstOrNull()
                )?.id
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to which list?") },
        text = {
            if (lists.isEmpty()) {
                Text("Make a grocery list first, then come back to add these.")
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (l in lists) {
                        val household = data.households.find { it.id == l.householdId }?.name
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(selected = chosen == l.id, onClick = { chosen = l.id }, role = Role.RadioButton)
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = chosen == l.id, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text("${l.type.emoji()}  ${l.name}" + (household?.let { " · 🏡 $it" } ?: ""))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { chosen?.let(onAdd) }, enabled = chosen != null) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---- Adding or editing a recipe ----------------------------------------------

/** Editable copy of an ingredient line. */
private class IngredientRow(quantity: String, name: String, note: String) {
    var quantity by mutableStateOf(quantity)
    var name by mutableStateOf(name)
    var note by mutableStateOf(note)
}

/** Editable copy of a step. */
private class StepRow(text: String) {
    var text by mutableStateOf(text)
}

/**
 * The form for a new recipe ([existing] == null) or for editing one. [onSaved] gets the recipe's id.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeEditScreen(
    data: LarderData,
    store: LarderStore,
    existing: Recipe?,
    onDone: () -> Unit,
    onSaved: (String) -> Unit,
    /** A new recipe's starting point, such as what Claude read. Ignored when editing [existing]. */
    draft: Recipe? = null,
    /** A photo to start a new recipe with (a web page's photo). */
    draftPhoto: Uri? = null,
    /** Where a new recipe is kept unless you choose otherwise. */
    defaultHouseholdId: String? = null,
) {
    val context = LocalContext.current
    val start = existing ?: draft
    val id = remember { existing?.id ?: Ids.newId() }
    var title by remember { mutableStateOf(start?.title.orEmpty()) }
    var icon by remember { mutableStateOf(start?.icon.orEmpty()) }
    var servings by remember { mutableStateOf(start?.servings.orEmpty()) }
    var prep by remember { mutableStateOf(start?.prepTime.orEmpty()) }
    var cook by remember { mutableStateOf(start?.cookTime.orEmpty()) }
    var tags by remember { mutableStateOf(start?.tags.orEmpty()) }
    var notes by remember { mutableStateOf(start?.notes.orEmpty()) }
    var source by remember { mutableStateOf(start?.source.orEmpty()) }
    val households = remember(data.households, data.members) { data.myHouseholds() }
    var householdId by remember {
        mutableStateOf(existing?.householdId ?: households.find { it.id == defaultHouseholdId }?.id ?: households.firstOrNull()?.id)
    }
    val ingredients = remember {
        mutableStateListOf<IngredientRow>().apply {
            start?.ingredients?.forEach { add(IngredientRow(it.quantity, it.name, it.note)) }
            if (isEmpty()) add(IngredientRow("", "", ""))
        }
    }
    val steps = remember {
        mutableStateListOf<StepRow>().apply {
            start?.steps?.forEach { add(StepRow(it)) }
            if (isEmpty()) add(StepRow(""))
        }
    }
    // Photo changes are applied when the recipe is saved.
    var pickedPhoto by remember { mutableStateOf(if (existing == null) draftPhoto else null) }
    var removePhoto by remember { mutableStateOf(false) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            pickedPhoto = uri
            removePhoto = false
        }
    }
    var confirmDiscard by remember { mutableStateOf(false) }

    fun save() {
        val recipe = Recipe(
            id = id,
            householdId = existing?.householdId ?: householdId,
            ownerId = existing?.ownerId,
            title = title,
            icon = icon.trim(),
            servings = servings.trim(),
            prepTime = prep.trim(),
            cookTime = cook.trim(),
            ingredients = ingredients.map { Ingredient(it.name, it.quantity, it.note) },
            steps = steps.map { it.text },
            notes = notes.trim(),
            source = source.trim(),
            tags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "),
        )
        store.saveRecipe(recipe)
        when {
            pickedPhoto != null -> store.attachRecipePhoto(context, id, pickedPhoto!!)
            removePhoto -> store.removeRecipePhoto(id)
        }
        onSaved(id)
    }

    val canSave = title.isNotBlank()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (existing != null) "Edit recipe" else if (draft != null) "Check the recipe" else "New recipe") },
                navigationIcon = {
                    IconButton(onClick = { confirmDiscard = true }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel")
                    }
                },
                actions = {
                    TextButton(onClick = { save() }, enabled = canSave) {
                        Text(
                            "Save",
                            color = if (canSave) LarderCream else LarderCream.copy(alpha = 0.5f),
                        )
                    }
                },
                colors = larderBarColors(),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .readableWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (draft != null && existing == null) {
                Text(
                    "Claude filled this in. Check it against the recipe, fix anything it got wrong, then save.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = icon,
                    onValueChange = { if (it.length <= 8) icon = it },
                    label = { Text("Emoji") },
                    placeholder = { Text(DEFAULT_RECIPE_EMOJI) },
                    singleLine = true,
                    modifier = Modifier.width(96.dp),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Name") },
                    placeholder = { Text("Grandma's chicken pottage") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.weight(1f),
                )
            }

            if (existing == null && households.isNotEmpty()) {
                Text("Keep for", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                val choices = listOf<Pair<String?, String>>(null to "Just me") + households.map { it.id to "🏡 ${it.name}" }
                for ((hid, label) in choices) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = householdId == hid, onClick = { householdId = hid }, role = Role.RadioButton)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = householdId == hid, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(label)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = servings, onValueChange = { servings = it }, label = { Text("Serves") },
                    placeholder = { Text("4") }, singleLine = true, modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = prep, onValueChange = { prep = it }, label = { Text("Prep") },
                    placeholder = { Text("15 min") }, singleLine = true, modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = cook, onValueChange = { cook = it }, label = { Text("Cook") },
                    placeholder = { Text("1 hr") }, singleLine = true, modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it },
                label = { Text("Tags") },
                placeholder = { Text("Dinner, Christmas") },
                supportingText = { Text("Separate tags with commas") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )

            // Photo
            Text("Photo", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            val version by store.photos.version.collectAsState()
            val currentFile = remember(existing, version, removePhoto) {
                if (removePhoto || existing == null) null else store.photos.fileFor(existing)
            }
            val preview = rememberPickedPhoto(pickedPhoto) ?: rememberPhoto(currentFile, version, targetPx = 800)
            if (preview != null) {
                Image(
                    preview,
                    contentDescription = "Recipe photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (preview != null || existing?.hasPhoto == true && !removePhoto) "Change photo" else "Add photo") }
                if (pickedPhoto != null || (existing?.hasPhoto == true && !removePhoto)) {
                    TextButton(onClick = {
                        pickedPhoto = null
                        removePhoto = existing?.hasPhoto == true
                    }) { Text("Remove photo") }
                }
            }

            // Ingredients
            Text("Ingredients", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            ingredients.forEachIndexed { i, row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = row.quantity,
                        onValueChange = { row.quantity = it },
                        placeholder = { Text("2 cups") },
                        singleLine = true,
                        modifier = Modifier.weight(0.35f),
                    )
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(
                        value = row.name,
                        onValueChange = { row.name = it },
                        placeholder = { Text(if (i == 0) "Flour" else "Ingredient") },
                        singleLine = true,
                        modifier = Modifier.weight(0.65f),
                    )
                    IconButton(onClick = {
                        ingredients.removeAt(i)
                        if (ingredients.isEmpty()) ingredients.add(IngredientRow("", "", ""))
                    }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove ingredient")
                    }
                }
                // Claude puts things like "sifted" or "for the sauce" here; shown only when there's one.
                if (row.note.isNotBlank()) {
                    OutlinedTextField(
                        value = row.note,
                        onValueChange = { row.note = it },
                        label = { Text("Note") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 48.dp),
                    )
                }
            }
            TextButton(onClick = { ingredients.add(IngredientRow("", "", "")) }) { Text("+ Add ingredient") }

            // Steps
            Text("Method", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            steps.forEachIndexed { i, row ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        "${i + 1}.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(28.dp).padding(top = 16.dp),
                    )
                    OutlinedTextField(
                        value = row.text,
                        onValueChange = { row.text = it },
                        placeholder = { Text("What to do") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        steps.removeAt(i)
                        if (steps.isEmpty()) steps.add(StepRow(""))
                    }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove step")
                    }
                }
            }
            TextButton(onClick = { steps.add(StepRow("")) }) { Text("+ Add step") }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                minLines = 2,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            OutlinedTextField(
                value = source,
                onValueChange = { source = it },
                label = { Text("Where it's from") },
                placeholder = { Text("A web address, a cookbook, Grandma") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(if (existing == null) "Discard this recipe?" else "Discard your changes?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    onDone()
                }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
        )
    }
}

/**
 * Shows a picture straight from its address (a just-picked photo, or a page photo), the right way
 * up and shrunk to about [targetPx] on its long side.
 */
@Composable
internal fun rememberPickedPhoto(uri: Uri?, targetPx: Int = 800): ImageBitmap? {
    val context = LocalContext.current
    val value by produceState<ImageBitmap?>(null, uri) {
        value = if (uri == null) null else withContext(Dispatchers.IO) {
            runCatching { RecipePhotos.loadUpright(context, uri, targetPx).asImageBitmap() }.getOrNull()
        }
    }
    return value
}
