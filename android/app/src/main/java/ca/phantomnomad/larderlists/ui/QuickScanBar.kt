package ca.phantomnomad.larderlists.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.data.AppSettings
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.Inventory
import ca.phantomnomad.larderlists.domain.OnHand
import ca.phantomnomad.larderlists.domain.Plu
import ca.phantomnomad.larderlists.domain.PutAway
import ca.phantomnomad.larderlists.domain.ScanAlerts
import ca.phantomnomad.larderlists.domain.nameKey
import ca.phantomnomad.larderlists.sync.Lookup
import ca.phantomnomad.larderlists.sync.OpenFoodFacts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

/** What the last scan did, with a way to take it back. */
private data class Done(val id: Long, val text: String, val undo: (() -> Unit)?, val failed: Boolean = false)

/**
 * One small line on the Lists screen for every on-hand list at once: type a barcode or produce code,
 * or scan with a Bluetooth scanner. Use (the default) takes one out of whichever inventory has it;
 * Add puts it where it already is, where it went last time, or a guess. Tap the toggle to switch.
 */
@Composable
fun QuickScanBar(store: LarderStore, data: LarderData, defaultHouseholdId: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val latest = rememberUpdatedState(data)
    val alerts = remember(context) { ScanAlerts(context) }
    DisposableEffect(alerts) {
        alerts.warmUp()
        onDispose { alerts.release() }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var askName by remember { mutableStateOf<Pair<String, CompletableDeferred<String?>>?>(null) }
    var last by remember { mutableStateOf<Done?>(null) }
    var nextId by remember { mutableStateOf(0L) }
    val queue = remember { Channel<Pair<String, Boolean>>(Channel.UNLIMITED) }

    val addTo = data.lists.filter { it.isInventory && (defaultHouseholdId == null || it.householdId == defaultHouseholdId) }
        .ifEmpty { data.lists.filter { it.isInventory } }
        .sortedBy { it.createdAt }
    fun report(text: String, undo: (() -> Unit)? = null, failed: Boolean = false) {
        nextId += 1
        last = Done(nextId, text, undo, failed)
    }

    /** What this barcode is called: what a household named it, the produce list, then Open Food Facts. */
    suspend fun nameOf(code: String, d: LarderData): Triple<String?, Int, Boolean> {
        val known = d.products.filter { it.code == code }.maxByOrNull { it.lastPriceAt ?: 0L }
        if (known != null) return Triple(known.name, known.packSize, false)
        if (Plu.looksLikePlu(code)) {
            val plu = Plu.lookup(context, code)?.name?.takeIf { it.isNotBlank() }
            return Triple(plu, 0, false)
        }
        return when (val found = OpenFoodFacts.find(code, AppSettings.get(context).productLanguage.value)) {
            is Lookup.Found -> Triple(found.product.name, found.product.packSize ?: 0, false)
            Lookup.NotFound -> Triple(null, 0, false)
            Lookup.Failed -> Triple(null, 0, true)
        }
    }

    suspend fun use(code: String) {
        val d = latest.value
        val inventories = d.lists.filter { it.isInventory }.associateBy { it.id }
        val onHand = d.items.filter { it.parentId == null && !it.done && it.listId in inventories }
        // The names households gave this barcode find it fastest, in that household's lists.
        val named = d.products.filter { it.code == code }
        var item: Item? = named.firstNotNullOfOrNull { p ->
            onHand.find { nameKey(it.name) == p.nameKey && inventories[it.listId]?.householdId == p.householdId }
        }
        var name = named.firstOrNull()?.name
        var failed = false
        if (item == null) {
            val (looked, _, lookupFailed) = if (name == null) nameOf(code, d) else Triple(name, 0, false)
            name = looked
            failed = lookupFailed
            item = looked?.let { n ->
                onHand.find { nameKey(it.name) == nameKey(n) } ?: onHand.firstOrNull { OnHand.sameThing(n, it.name) }
            }
        }
        if (item == null) {
            if (failed) alerts.lookupFailed() else alerts.notOnHand()
            report(
                when {
                    failed -> "Couldn't look up $code (no connection?)"
                    name != null -> "$name isn't in any on-hand list"
                    else -> "Barcode $code isn't known, and isn't on hand"
                },
                failed = true,
            )
            return
        }
        val where = inventories.getValue(item.listId).name
        val count = Inventory.count(item)
        val before = store.takeOne(item.id)
        val text = if (count != null && count > 1) "Used 1 ${item.name} from $where · ${count - 1} left"
        else "Used up ${item.name} from $where"
        report(text, undo = { store.putBack(before) })
    }

    suspend fun add(code: String) {
        val d = latest.value
        if (addTo.isEmpty()) {
            report("There are no on-hand lists to add to. Make one on the Lists screen.", failed = true)
            return
        }
        val (looked, pack, failed) = nameOf(code, d)
        if (looked == null) {
            if (failed) alerts.lookupFailed() else alerts.notFound()
        }
        val name = looked ?: run {
            val answer = CompletableDeferred<String?>()
            askName = code to answer
            val typed = answer.await()?.trim().orEmpty()
            askName = null
            typed.ifEmpty {
                report("Skipped barcode $code", failed = true)
                return
            }
        }
        val known = d.products.filter { it.code == code || it.nameKey == nameKey(name) }.maxByOrNull { it.lastPriceAt ?: 0L }
        val ids = addTo.map { it.id }.toSet()
        val there = d.items.find { it.parentId == null && it.listId in ids && nameKey(it.name) == nameKey(name) }
        val aisleName = known?.categoryId?.let { id -> d.categories.find { it.id == id }?.name }
        val prefs = context.getSharedPreferences("put_away", Context.MODE_PRIVATE)
        val listId = there?.listId
            ?: PutAway.guess(
                name, aisleName, addTo,
                alreadyIn = d.items.filter { it.parentId == null && it.listId in ids && OnHand.sameThing(name, it.name) }.map { it.listId },
                lastTime = prefs.getString(nameKey(name), null),
            )
            ?: addTo.first().id
        val list = addTo.first { it.id == listId }
        val amount = pack.coerceAtLeast(1)
        val icon = d.iconMemory[nameKey(name)] ?: known?.icon?.takeIf { it.isNotBlank() } ?: Emoji.suggest(name).orEmpty()
        val aisle = d.itemMemory[nameKey(name)] ?: known?.categoryId
        val (id, before) = store.stockAdd(list.id, name, code, icon, aisle, amount = amount, packSize = pack.takeIf { it > 0 })
        prefs.edit().putString(nameKey(name), list.id).apply()
        val now = latest.value.items.find { it.id == id }?.let { Inventory.count(it) }
        val what = if (amount > 1) "$amount $name" else name
        report(
            "Added $what to ${list.name}" + (now?.takeIf { it > 1 }?.let { " · $it now" } ?: ""),
            undo = { if (before != null) store.putBack(listOf(before)) else store.deleteItem(id) },
        )
    }

    LaunchedEffect(queue) {
        for ((code, add) in queue) {
            runCatching { if (add) add(code) else use(code) }
                .onFailure { report("Something went wrong with $code", failed = true) }
        }
    }
    // The result line goes away after a while.
    LaunchedEffect(last?.id) {
        if (last != null) {
            delay(10_000)
            last = null
        }
    }

    fun submit() {
        val code = text.filter { it.isDigit() }
        if (code.length in 4..14) {
            queue.trySend(code to adding)
            text = ""
        }
    }

    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().height(40.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = { adding = !adding },
                    shape = RoundedCornerShape(20.dp),
                    color = if (adding) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.padding(4.dp).height(32.dp),
                ) {
                    Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text(if (adding) "＋ Add" else "− Use", style = MaterialTheme.typography.labelLarge)
                    }
                }
                Box(Modifier.weight(1f).padding(start = 6.dp, end = 8.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) {
                        Text(
                            if (adding) "Barcode or produce code to add" else "Barcode or produce code used",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { v -> text = v.filter { it.isDigit() }.take(14) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        // A Bluetooth scanner ends each code with Enter.
                        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                            if ((e.key == Key.Enter || e.key == Key.NumPadEnter) && e.type == KeyEventType.KeyDown) {
                                submit()
                                true
                            } else false
                        },
                    )
                }
                if (text.length >= 4) {
                    TextButton(onClick = { submit() }) { Text("Go") }
                }
            }
        }
        last?.let { done ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)) {
                Text(
                    (if (done.failed) "⚠️ " else "✓ ") + done.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (done.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                done.undo?.let { undo ->
                    TextButton(onClick = {
                        undo()
                        last = done.copy(text = "Undone: ${done.text}", undo = null)
                    }) { Text("Undo") }
                }
            }
        }
    }

    askName?.let { (code, answer) ->
        var name by remember(code) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { answer.complete(null) },
            title = { Text("What is it?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Barcode $code isn't known yet. Name it once and your household's phones will know it next time.")
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { answer.complete(name) }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { answer.complete(null) }) { Text("Skip") } },
        )
    }
}
