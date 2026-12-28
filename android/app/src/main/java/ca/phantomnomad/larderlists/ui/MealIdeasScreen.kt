package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Ids
import ca.phantomnomad.larderlists.data.Ingredient
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.MealIdea
import ca.phantomnomad.larderlists.data.Recipe
import ca.phantomnomad.larderlists.sync.ApiException
import ca.phantomnomad.larderlists.sync.PocketBase
import ca.phantomnomad.larderlists.sync.SyncEngine
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import kotlinx.coroutines.launch
import java.net.SocketTimeoutException

/**
 * What the Meal ideas screen has chosen and found. Kept outside the screen, so the ideas are still
 * there after opening one in the recipe form and coming back.
 */
class MealIdeasState {
    var meal by mutableStateOf("dinner")
    var time by mutableStateOf("30")
    /** Inventories left out (all are in, to start with). */
    val leftOut = mutableStateListOf<String>()
    val ideas = mutableStateListOf<MealIdea>()
    var open by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

private val MEALS = listOf("dinner" to "🍽️ Dinner", "lunch" to "🥪 Lunch", "breakfast" to "🍳 Breakfast")
private val TIMES = listOf("fast" to "⚡ 15 min or less", "30" to "⏱️ 30 min or less", "long" to "🍲 Over 30 min")

/** An idea as an unsaved recipe, for the recipe form or for adding what's missing to a list. */
fun MealIdea.asRecipe(): Recipe = Recipe(
    id = Ids.newId(),
    householdId = null,
    ownerId = null,
    title = title,
    icon = emoji,
    servings = servings,
    cookTime = totalTime,
    ingredients = ingredients,
    steps = steps,
    notes = summary,
    source = "Meal idea from Claude",
    tags = tags.joinToString(", "),
)

/**
 * Meal ideas: sends what's in your pantry and freezer to Claude and shows dinner (or lunch, or
 * breakfast) ideas that use it, within the time you pick. Each idea can be saved as a recipe, and
 * anything it needs that isn't on hand can go on a grocery list.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MealIdeasScreen(
    data: LarderData,
    store: LarderStore,
    engine: SyncEngine,
    state: MealIdeasState,
    defaultHouseholdId: String?,
    onBack: () -> Unit,
    onSaveRecipe: (Recipe) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val available by engine.mealIdeas.collectAsState()
    val inventories = data.lists.filter { it.isInventory }.sortedBy { it.createdAt }
    val chosen = inventories.filter { it.id !in state.leftOut }
    val onHand = chosen.flatMap { inv ->
        data.items.filter { it.listId == inv.id && it.parentId == null }.map { Triple(it.name, it.quantity, inv.name) }
    }
    var addingMissing by remember { mutableStateOf<MealIdea?>(null) }

    fun ask(more: Boolean) {
        state.loading = true
        state.error = null
        if (!more) {
            state.ideas.clear()
            state.open = null
        }
        scope.launch {
            try {
                val found = engine.mealIdeas(onHand, state.meal, state.time, avoid = state.ideas.map { it.title })
                if (found.isEmpty()) state.error = "Claude didn't come up with anything. Try again, or another meal or time."
                state.ideas.addAll(found.filter { f -> state.ideas.none { it.title.equals(f.title, ignoreCase = true) } })
            } catch (e: ApiException) {
                state.error = e.serverMessage
            } catch (e: SocketTimeoutException) {
                state.error = "Claude took too long to answer. Try again."
            } catch (e: Exception) {
                state.error = if (PocketBase.isOffline(e)) "You're offline. Try again when you have a connection." else e.message ?: "Something went wrong."
            } finally {
                state.loading = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Meal ideas") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!available) {
                Text(
                    "Meal ideas need your Larder server to have an Anthropic API key and a recent update. Ask whoever runs your server.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }
            if (inventories.isEmpty()) {
                Text(
                    "Meal ideas come from what's in your pantry and freezer. Make an inventory list (like Pantry or Freezer) and add what you have first.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }

            Text(
                "Claude suggests meals made mostly from what you have. It assumes pantry basics (salt, oil, flour, rice, pasta, spices) " +
                    "and fridge staples (onions, garlic, tomatoes, lettuce, sauces, dips and dressings) are in the kitchen too.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Meal", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in MEALS) {
                    FilterChip(selected = state.meal == value, onClick = { state.meal = value }, label = { Text(label) })
                }
            }
            Text("How long", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in TIMES) {
                    FilterChip(selected = state.time == value, onClick = { state.time = value }, label = { Text(label) })
                }
            }
            if (inventories.size > 1) {
                Text("From", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (inv in inventories) {
                        val count = data.items.count { it.listId == inv.id && it.parentId == null }
                        FilterChip(
                            selected = inv.id !in state.leftOut,
                            onClick = { if (inv.id in state.leftOut) state.leftOut.remove(inv.id) else state.leftOut.add(inv.id) },
                            label = { Text("📦 ${inv.name} ($count)") },
                        )
                    }
                }
            }
            Button(
                onClick = { ask(more = false) },
                enabled = !state.loading && onHand.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp),
            ) {
                Text(if (onHand.isEmpty()) "Nothing on hand to use" else "Get ideas from ${onHand.size} ${if (onHand.size == 1) "item" else "items"}")
            }
            Text(
                "Your pantry and freezer items are sent through your Larder server to Anthropic's Claude.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.error?.let {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                    Text(it, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(12.dp))
                }
            }

            for (idea in state.ideas) {
                IdeaCard(
                    idea = idea,
                    open = state.open == idea.title,
                    onToggle = { state.open = if (state.open == idea.title) null else idea.title },
                    onSave = { onSaveRecipe(idea.asRecipe()) },
                    onAddMissing = { addingMissing = idea },
                )
            }
            if (state.loading) {
                Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Spacer(Modifier.width(16.dp))
                    Text("Claude is thinking of meals…")
                }
            } else if (state.ideas.isNotEmpty()) {
                OutlinedButton(onClick = { ask(more = true) }, modifier = Modifier.fillMaxWidth()) { Text("More ideas") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    addingMissing?.let { idea ->
        val recipe = idea.asRecipe()
        AddToListDialog(
            data = data,
            recipe = recipe,
            defaultHouseholdId = defaultHouseholdId,
            onDismiss = { addingMissing = null },
            onAdd = { listId ->
                addingMissing = null
                store.addRecipeToList(listId, recipe, idea.alsoNeed.map { Ingredient(name = it) })
                val name = data.lists.find { it.id == listId }?.name.orEmpty()
                scope.launch { snackbar.showSnackbar("Added ${idea.alsoNeed.size} to $name") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdeaCard(idea: MealIdea, open: Boolean, onToggle: () -> Unit, onSave: () -> Unit, onAddMissing: () -> Unit) {
    Column(
        Modifier
            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EmojiBadge(idea.emoji.ifBlank { "🍲" }, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(idea.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(idea.totalTime.takeIf { it.isNotBlank() }, idea.servings.takeIf { it.isNotBlank() }?.let { "Serves $it" })
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (idea.summary.isNotBlank()) Text(idea.summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        if (idea.uses.isNotEmpty()) {
            Text(
                "Uses: " + idea.uses.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Text(
            if (idea.alsoNeed.isEmpty()) "✓ Nothing else to buy" else "You'd also need: " + idea.alsoNeed.joinToString(", "),
            style = MaterialTheme.typography.bodySmall,
            color = if (idea.alsoNeed.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
        )
        if (open) {
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            if (idea.ingredients.isNotEmpty()) {
                Text("Ingredients", style = MaterialTheme.typography.titleSmall)
                for (ing in idea.ingredients) {
                    Text(
                        "• " + listOf(ing.quantity, ing.name).filter { it.isNotBlank() }.joinToString(" ") + if (ing.note.isNotBlank()) " (${ing.note})" else "",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (idea.steps.isNotEmpty()) {
                Text("Method", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                idea.steps.forEachIndexed { i, step ->
                    Text("${i + 1}. $step", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                Button(onClick = onSave) { Text("Save as recipe") }
                if (idea.alsoNeed.isNotEmpty()) OutlinedButton(onClick = onAddMissing) { Text("Add what's missing to a list") }
            }
        } else {
            Text("Tap for the recipe", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
