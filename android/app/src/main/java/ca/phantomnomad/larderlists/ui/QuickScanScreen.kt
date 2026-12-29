package ca.phantomnomad.larderlists.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.AppSettings
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.Inventory
import ca.phantomnomad.larderlists.domain.OnHand
import ca.phantomnomad.larderlists.domain.Plu
import ca.phantomnomad.larderlists.domain.PutAway
import ca.phantomnomad.larderlists.domain.ScanAlerts
import ca.phantomnomad.larderlists.domain.nameKey
import ca.phantomnomad.larderlists.sync.Lookup
import ca.phantomnomad.larderlists.sync.OpenFoodFacts
import com.google.zxing.client.android.BeepManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** One thing the scanner did, with a way to take it back. */
private data class Done(val id: Long, val text: String, val undo: (() -> Unit)?, val failed: Boolean = false)

/**
 * The main screen's scanner, for every on-hand list at once. Use (the default): finds what was
 * scanned in whichever inventory has it and takes one out. Add: puts it into the inventory it's
 * already in, or where it went last time, or a guess (or the one you pick).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickScanScreen(store: LarderStore, data: LarderData, defaultHouseholdId: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val latest = rememberUpdatedState(data)
    var hasCamera by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it }
    LaunchedEffect(Unit) { if (!hasCamera) askCamera.launch(Manifest.permission.CAMERA) }
    val beeper = remember(context) {
        context.findActivity()?.let { BeepManager(it).apply { isBeepEnabled = true; isVibrateEnabled = false } }
    }
    val alerts = remember(context) { ScanAlerts(context) }
    DisposableEffect(alerts) {
        alerts.warmUp()
        onDispose { alerts.release() }
    }

    var adding by remember { mutableStateOf(false) }
    // Add: null means "work out where", else that inventory's id.
    var target by remember { mutableStateOf<String?>(null) }
    var askName by remember { mutableStateOf<Pair<String, CompletableDeferred<String?>>?>(null) }
    var typing by remember { mutableStateOf(false) }
    val history = remember { mutableStateListOf<Done>() }
    var nextId by remember { mutableStateOf(0L) }
    val recent = remember { mutableStateMapOf<String, Long>() }
    val scope = rememberCoroutineScope()
    val queue = remember { Channel<Pair<String, Boolean>>(Channel.UNLIMITED) }

    val addTo = data.lists.filter { it.isInventory && (defaultHouseholdId == null || it.householdId == defaultHouseholdId) }
        .ifEmpty { data.lists.filter { it.isInventory } }
        .sortedBy { it.createdAt }

    fun report(text: String, undo: (() -> Unit)? = null, failed: Boolean = false) {
        nextId += 1
        history.add(0, Done(nextId, text, undo, failed))
        if (history.size > 30) history.removeAt(history.lastIndex)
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
        val listId = target
            ?: there?.listId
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

    fun scanned(code: String) {
        beeper?.playBeepSoundAndVibrate()
        queue.trySend(code to adding)
    }

    // A Bluetooth scanner types the digits and Enter.
    val keys = remember { StringBuilder() }
    val focus = remember { FocusRequester() }
    val boxOpen = askName != null || typing
    LaunchedEffect(boxOpen) { if (!boxOpen) runCatching { focus.requestFocus() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scan") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .focusRequester(focus)
                .onPreviewKeyEvent { event ->
                    if (boxOpen || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter, Key.Tab -> {
                            val code = keys.toString()
                            keys.setLength(0)
                            if (code.length in 4..14) scanned(code)
                            true
                        }
                        else -> {
                            val c = event.utf16CodePoint.toChar()
                            if (c.isDigit()) { keys.append(c); true } else { keys.setLength(0); false }
                        }
                    }
                }
                .focusable(),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                SegmentedButton(selected = !adding, onClick = { adding = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                    Text("− Use one")
                }
                SegmentedButton(selected = adding, onClick = { adding = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                    Text("＋ Add")
                }
            }
            if (adding && addTo.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(selected = target == null, onClick = { target = null }, label = { Text("✨ Where it goes") })
                    for (inv in addTo) {
                        FilterChip(
                            selected = target == inv.id,
                            onClick = { target = inv.id },
                            label = { Text("${PutAway.emojiFor(inv.name)} ${inv.name}") },
                        )
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth().height(220.dp).padding(top = 8.dp).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (hasCamera) {
                    CameraScanner(onCode = { code ->
                        val now = System.currentTimeMillis()
                        // The camera sees a barcode many times a second: once per few seconds.
                        if (askName == null && now - (recent[code] ?: 0L) > 3000L) {
                            recent[code] = now
                            scanned(code)
                        }
                    })
                } else {
                    Button(onClick = { askCamera.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
                }
            }
            CodeEntry(onCode = { scanned(it) }, onFocused = { typing = it })
            Text(
                if (adding) "Scan what you're putting away. It goes where it already is, or where it went last time."
                else "Scan what you're using. One comes off whichever on-hand list has it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(history, key = { it.id }) { done ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            (if (done.failed) "⚠️ " else "✓ ") + done.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (done.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        done.undo?.let { undo ->
                            TextButton(onClick = {
                                undo()
                                val i = history.indexOfFirst { it.id == done.id }
                                if (i >= 0) history[i] = done.copy(text = "Undone: ${done.text}", undo = null)
                            }) { Text("Undo") }
                        }
                    }
                }
            }
        }
    }

    askName?.let { (code, answer) ->
        var text by remember(code) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { answer.complete(null) },
            title = { Text("What is it?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Barcode $code isn't known yet. Name it once and your household's phones will know it next time.")
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { answer.complete(text) }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { answer.complete(null) }) { Text("Skip") } },
        )
    }
}
