package ca.phantomnomad.larderlists.ui

import ca.phantomnomad.larderlists.domain.Inventory
import androidx.compose.material3.FilterChip
import kotlinx.coroutines.channels.Channel
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.focusable
import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.AppSettings
import ca.phantomnomad.larderlists.data.Category
import ca.phantomnomad.larderlists.data.Item
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.data.categoriesFor
import ca.phantomnomad.larderlists.data.formatPrice
import ca.phantomnomad.larderlists.data.parsePrice
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.ScanMatching
import ca.phantomnomad.larderlists.domain.nameKey
import ca.phantomnomad.larderlists.domain.NameLanguage
import ca.phantomnomad.larderlists.domain.Plu
import ca.phantomnomad.larderlists.domain.OnHand
import ca.phantomnomad.larderlists.sync.FoundProduct
import ca.phantomnomad.larderlists.domain.ScanAlerts
import ca.phantomnomad.larderlists.sync.Lookup
import ca.phantomnomad.larderlists.sync.OpenFoodFacts
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.google.zxing.client.android.BeepManager
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/**
 * One scanned product waiting for the Add button: what it is, and what Add will do with it
 * (tick [matchId] on the list, or add it as a new item).
 */
private data class Pending(
    val id: Long,
    val code: String,
    val name: String,
    val icon: String,
    val aisleId: String?,
    val priceCents: Long?,
    /** How many times it was scanned. */
    val count: Int = 1,
    /** The item on the list this product looks like, if any. */
    val matchId: String? = null,
    /** Add it as a new item even though it looks like [matchId]. */
    val separate: Boolean = false,
    /** Inventory only: take [count] of [matchId] out, instead of adding. */
    val takeOut: Boolean = false,
    /** Its name came back in another language: shown, so it can be renamed. */
    val otherLanguage: Boolean = false,
    /** An English name to offer instead (from the product's categories). */
    val suggestion: String? = null,
    /** The language its name is in ("French"), when known. */
    val languageName: String? = null,
    /** A note for the item, like a produce code's variety ("Yellow (includes Cavendish)"). */
    val note: String = "",
    /** Going on a shopping list, but the household already has some: "Maple bacon: 2 in Freezer". */
    val onHand: List<String> = emptyList(),
    /** How many come in one package: each scan of a carton of 18 eggs counts 18. */
    val packSize: Int = 1,
)

/** A question the scan flow is waiting on: a name for an unknown barcode, or a price. */
private sealed interface Ask {
    /**
     * [failed]: it couldn't be looked up (no connection), rather than not being in the database.
     * [produce]: it's a produce code; [storeCode] when the store decides what it means.
     */
    data class Name(
        val code: String,
        val answer: CompletableDeferred<String?>,
        val failed: Boolean = false,
        val produce: Boolean = false,
        val storeCode: Boolean = false,
    ) : Ask
    data class Price(val name: String, val lastPrice: String?, val answer: CompletableDeferred<Long?>) : Ask
}

/**
 * Scan mode: the camera stays open and each barcode is looked up and added to a "Scanned" list on
 * this screen. Nothing changes on the shopping list until you press Add: then each product either
 * ticks off the matching item or is added as a new, already-bought item (in an inventory, it's
 * added, or one more of it). With Track prices on, each scan asks the price.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(store: LarderStore, data: LarderData, list: ShoppingList, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasCamera by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCamera = granted
    }

    // The classic scanner beep (it comes with the scanner library). Like other app sounds, it
    // follows the media volume, and stays quiet when the phone is on silent or vibrate.
    val beeper = remember(context) {
        context.findActivity()?.let { activity -> BeepManager(activity).apply { isBeepEnabled = true; isVibrateEnabled = false } }
    }

    // Spoken or beeped warnings for a scan that needs a second look.
    val alerts = remember(context) { ScanAlerts(context) }
    DisposableEffect(alerts) {
        alerts.warmUp()
        onDispose { alerts.release() }
    }

    val pending = remember { mutableStateListOf<Pending>() }
    // Inventory only: scanning things out (used up) instead of in.
    var scanOut by remember { mutableStateOf(false) }
    val settings = remember { AppSettings.get(context) }
    val cameraOn by settings.scanCamera.collectAsState()
    var ask by remember { mutableStateOf<Ask?>(null) }
    var editing by remember { mutableStateOf<Pending?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    val aisles = data.categoriesFor(list).sortedBy { it.sortOrder }
    var status by remember { mutableStateOf("Point the camera at a barcode.") }
    // While one scan is being handled (looking it up, asking a price), others are ignored.
    var busy by remember { mutableStateOf(false) }
    val recent = remember { mutableMapOf<String, Long>() }
    var nextId by remember { mutableStateOf(0L) }

    // Always read the latest data inside the scan flow, not the copy from when it started.
    val latest = remember { mutableStateOf(data) }
    latest.value = data

    /** Leaving with scans not yet added asks first. */
    fun leave() {
        if (pending.isEmpty()) onBack() else confirmLeave = true
    }
    BackHandler { leave() }

    /** The list item a product name looks like, if any (never one that's already been claimed). */
    fun matchFor(name: String, exceptId: Long? = null): String? {
        val claimed = pending.filter { it.id != exceptId && !it.separate }.mapNotNull { it.matchId }.toSet()
        val items = latest.value.items.filter { it.id !in claimed }
        return ScanMatching.findOnList(items, list.id, listOf(name))?.id
    }

    /**
     * Scanning out of an inventory: find the item this barcode was scanned in as (the household
     * remembers the barcode's name), else by Open Food Facts' name, else by a name that looks alike.
     * Nothing is asked: a product that isn't in the inventory is shown and skipped.
     */
    suspend fun takeOutScan(code: String) {
        val d = latest.value
        val inList = d.items.filter { it.listId == list.id && it.parentId == null }
        val known = d.products.filter { it.householdId == list.householdId && it.code == code }
        var item = known.firstNotNullOfOrNull { p -> inList.find { nameKey(it.name) == p.nameKey } }
        var name = known.firstOrNull()?.name
        if (item == null) {
            status = "Looking up $code…"
            val pluName = if (Plu.looksLikePlu(code)) Plu.lookup(context, code)?.name?.takeIf { it.isNotBlank() } else null
            val found = if (pluName == null && !Plu.looksLikePlu(code)) OpenFoodFacts.lookup(code, AppSettings.get(context).productLanguage.value) else null
            name = name ?: pluName ?: found?.name
            item = name?.let { n -> inList.find { nameKey(it.name) == nameKey(n) } ?: ScanMatching.findOnList(inList, list.id, listOf(n)) }
        }
        nextId += 1
        pending.add(
            0,
            Pending(
                id = nextId, code = code, name = item?.name ?: name ?: "Barcode $code",
                icon = item?.icon?.ifBlank { null } ?: known.firstOrNull()?.icon.orEmpty(),
                aisleId = item?.categoryId, priceCents = null, matchId = item?.id, takeOut = true,
                packSize = known.firstOrNull()?.packSize?.takeIf { it > 1 } ?: 1,
            ),
        )
        status = if (item != null) "Taking out ${item.name}. Scan the next one, or tap the button below."
        else "That isn't in ${list.name}, so it'll be skipped."
    }

    /** Looks up one barcode and adds it to the Scanned list (asking a name or price if needed). */
    suspend fun process(code: String, out: Boolean) {
        // Scanned again: one more of it.
        val again = pending.indexOfFirst { it.code == code && it.takeOut == out }
        if (again >= 0) {
            val p = pending[again]
            pending[again] = p.copy(count = p.count + 1)
            status = "${p.name} ×${p.count + 1}. Scan the next one, or tap the button below."
            return
        }
        if (out) {
            takeOutScan(code)
            return
        }
        val d = latest.value
        val aisles = d.categoriesFor(list)
        val inScope = d.products.filter { it.householdId == list.householdId }
        val known = inScope.filter { it.code == code }.maxByOrNull { it.lastPriceAt ?: 0L }

        // 1. What is it? Our own memory first, then the produce code list or Open Food Facts, then ask.
        status = "Looking up $code…"
        val language = AppSettings.get(context).productLanguage.value
        val produce = Plu.looksLikePlu(code)
        val plu = if (known == null && produce) Plu.lookup(context, code) else null
        val lookup = when {
            known != null -> null
            produce -> if (plu != null && plu.name.isNotBlank()) {
                Lookup.Found(FoundProduct(name = plu.name + if (plu.organic) " (organic)" else "", brand = "", categories = listOf("en:fruits-and-vegetables")))
            } else Lookup.NotFound
            else -> OpenFoodFacts.find(code, language)
        }
        val found = (lookup as? Lookup.Found)?.product
        val looked = (known?.name ?: found?.name)?.trim().orEmpty()
        val otherLanguage = found != null && !found.inYourLanguage
        when {
            // "Spanish name" when Open Food Facts says which language it is, else "Not in English".
            otherLanguage -> alerts.wrongLanguage(
                found?.nameLanguage?.let { "$it name" }
                    ?: if (language == "en") "Not in English" else "Other language"
            )
            lookup == Lookup.NotFound -> alerts.notFound()
            lookup == Lookup.Failed -> alerts.lookupFailed()
        }
        val name: String = if (looked.isNotEmpty()) looked else {
            val answer = CompletableDeferred<String?>()
            ask = Ask.Name(code, answer, failed = lookup == Lookup.Failed, produce = produce, storeCode = plu?.retailerAssigned == true)
            val typed = answer.await()?.trim().orEmpty()
            ask = null
            if (typed.isEmpty()) {
                status = "Skipped. Point the camera at the next barcode."
                return
            }
            typed
        }

        // 2. Does it look like something on the list? (Not for inventories: they just count.)
        val matchId = if (list.isInventory) null else matchFor(name)
        val match = matchId?.let { id -> d.items.find { it.id == id } }
        // Not on the list, so it'd be a new buy: do we already have some at home?
        val onHand = if (list.isInventory || match != null) emptyList() else OnHand.find(d, list, name)
        onHand.firstOrNull()?.let { first ->
            alerts.alreadyHave("Already have ${first.item.name}, ${first.howMuch}" + if (onHand.size > 1) ", and more" else "")
        }

        // 3. Price, if this list tracks prices.
        var price: Long? = null
        if (list.trackPrices && !list.isInventory) {
            val shownName = match?.name ?: name
            val last = known?.lastPriceCents
                ?: inScope.find { it.nameKey == nameKey(shownName) }?.lastPriceCents
            val answer = CompletableDeferred<Long?>()
            ask = Ask.Price(shownName, last?.let { formatPrice(it) }, answer)
            price = answer.await()
            ask = null
        }

        // Emoji and aisle: what your household chose before (for this name, then this
        // barcode), then what the name suggests, then Open Food Facts' categories.
        val byName = aisles.associateBy { nameKey(it.name) }
        fun firstAisle(names: List<String>) = names.firstNotNullOfOrNull { byName[nameKey(it)] }?.id
        val fromCategories = found?.let { Emoji.suggestFromCategories(it.categories) }
        val icon = d.iconMemory[nameKey(name)]
            ?: known?.icon?.takeIf { it.isNotBlank() }
            ?: Emoji.suggest(name)
            ?: fromCategories?.emoji
            ?: ""
        val aisle = d.itemMemory[nameKey(name)]?.takeIf { id -> aisles.any { it.id == id } }
            ?: known?.categoryId?.takeIf { id -> aisles.any { it.id == id } }
            ?: firstAisle(Emoji.suggestAisleNames(name))
            ?: fromCategories?.let { firstAisle(it.aisles) }
            ?: if (produce) firstAisle(listOf("Produce", "Fruits & vegetables", "Fruit and vegetables")) else null
        nextId += 1
        pending.add(
            0,
            Pending(
                nextId, code, name, icon, aisle, price, matchId = matchId,
                otherLanguage = otherLanguage, suggestion = found?.suggestion, languageName = found?.nameLanguage,
                note = plu?.note.orEmpty(),
                onHand = onHand.map { it.describe },
                packSize = known?.packSize?.takeIf { it > 0 } ?: found?.packSize ?: 1,
            ),
        )
        status = if (onHand.isNotEmpty()) "You already have ${onHand.joinToString("; ") { it.describe }}. Tap ✕ on it if you'd rather not buy more."
        else if (otherLanguage) "Scanned $name, which isn't in your language. Tap it to rename it, or scan the next one."
        else "Scanned $name. Scan the next one, or tap Add."
    }

    // Barcodes from the camera and from a Bluetooth scanner wait here and are handled one at a
    // time, so quick scans in a row aren't lost while a lookup or a question is under way.
    val queue = remember { Channel<Pair<String, Boolean>>(Channel.UNLIMITED) }
    LaunchedEffect(queue) {
        for ((code, out) in queue) {
            busy = true
            try {
                process(code, out)
            } finally {
                ask = null
                busy = false
            }
        }
    }

    /** A barcode read by the camera or typed by a Bluetooth scanner: beep, then queue it. */
    fun scanned(code: String) {
        beeper?.playBeepSoundAndVibrate()
        // Whether it's in or out is decided when it's scanned, even if the mode changes while it waits.
        queue.trySend(code to (list.isInventory && scanOut))
    }

    // A Bluetooth barcode scanner acts as a keyboard: each scan types the digits, then Enter.
    // The screen listens for that whenever no box is open for typing.
    val keys = remember { StringBuilder() }
    val focus = remember { FocusRequester() }
    // Typing in the produce-code box counts too: some phone keyboards send digits as key presses.
    var codeBoxFocused by remember { mutableStateOf(false) }
    val typingBoxOpen = ask != null || editing != null || confirmLeave || codeBoxFocused
    LaunchedEffect(typingBoxOpen) {
        if (!typingBoxOpen) runCatching { focus.requestFocus() }
    }
    fun onKey(event: KeyEvent): Boolean {
        if (typingBoxOpen || event.type != KeyEventType.KeyDown) return false
        return when (event.key) {
            Key.Enter, Key.NumPadEnter, Key.Tab -> {
                val code = keys.toString()
                keys.setLength(0)
                // Produce codes are 4-5 digits; UPC-E is 6-8, EAN-13 is 13, ITF-14 is 14.
                if (code.length in 4..14) scanned(code)
                true
            }
            else -> {
                val c = event.utf16CodePoint.toChar()
                if (c.isDigit()) {
                    keys.append(c)
                    true
                } else {
                    keys.setLength(0)
                    false
                }
            }
        }
    }

    /** Puts every scanned product on the list (or in the inventory), then goes back to it. */
    fun addAll() {
        for (p in pending.reversed()) {
            when {
                // Each scan out is one used (one egg from the carton), like the main screen's Use scanner.
                p.takeOut -> p.matchId?.let { id -> repeat(p.count) { store.takeOne(id) } }
                list.isInventory -> store.stockAdd(
                    list.id, p.name, p.code, p.icon, p.aisleId, note = p.note,
                    amount = p.count * p.packSize, packSize = p.packSize,
                )
                p.matchId != null && !p.separate && store.data.value.items.any { it.id == p.matchId } ->
                    store.scanTick(list.id, p.matchId, p.code, p.priceCents, packSize = p.packSize)
                else -> store.scanAdd(
                    list.id, p.name, p.code, p.icon, p.aisleId, p.priceCents,
                    quantity = if (p.count > 1) p.count.toString() else "",
                    note = p.note,
                    packSize = p.packSize,
                )
            }
        }
        pending.clear()
        onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            !list.isInventory -> "Scan · ${list.name}"
                            scanOut -> "Scan out of ${list.name}"
                            else -> "Scan into ${list.name}"
                        }
                    )
                },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = { leave() }) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { settings.setScanCamera(!cameraOn) }) {
                        Text(if (cameraOn) "Camera off" else "Camera on", color = MaterialTheme.colorScheme.onPrimary)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .readableWidth()
                .focusRequester(focus)
                .onPreviewKeyEvent { onKey(it) }
                .focusable(),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(if (cameraOn) Modifier.height(240.dp) else Modifier.heightIn(min = 96.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (!cameraOn) {
                    Text(
                        "Camera off. Scan with your Bluetooth scanner, or turn the camera on above.",
                        color = Color.White,
                        modifier = Modifier.padding(24.dp),
                    )
                } else if (hasCamera) {
                    CameraScanner(onCode = { code ->
                        val now = System.currentTimeMillis()
                        // The camera sees the same barcode many times a second: handle each once,
                        // and ignore a repeat of the same code within a few seconds.
                        if (ask == null && editing == null && now - (recent[code] ?: 0L) > 4000L) {
                            recent[code] = now
                            scanned(code)
                        }
                    })
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text("Larder Lists needs the camera to read barcodes.", color = Color.White)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { askCamera.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
                    }
                }
            }
            if (list.isInventory) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
                ) {
                    FilterChip(selected = !scanOut, onClick = { scanOut = false }, label = { Text("＋ Scan in") })
                    FilterChip(selected = scanOut, onClick = { scanOut = true }, label = { Text("− Scan out (used up)") })
                }
            }
            // For produce stickers (4011 for bananas), and barcodes that won't scan.
            CodeEntry(onCode = { scanned(it) }, onFocused = { codeBoxFocused = it })
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
                items(pending, key = { it.id }) { p ->
                    val match = p.matchId?.let { id -> data.items.find { it.id == id } }
                    PendingRow(
                        p = p,
                        match = match,
                        aisle = aisles.find { it.id == p.aisleId },
                        inventory = list.isInventory,
                        inventoryName = list.name,
                        onEdit = { if (!p.takeOut) editing = p },
                        onToggleSeparate = {
                            val i = pending.indexOfFirst { it.id == p.id }
                            if (i >= 0) pending[i] = p.copy(separate = !p.separate)
                        },
                        onRemove = { pending.removeAll { it.id == p.id } },
                    )
                }
            }
            val scannedTotal = pending.sumOf { (it.priceCents ?: 0L) * it.count }
            if (list.trackPrices && !list.isInventory && scannedTotal > 0) {
                Text(
                    "Scanned: ${formatPrice(scannedTotal)}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            val ins = pending.count { !it.takeOut }
            val outs = pending.filter { it.takeOut && it.matchId != null }.sumOf { it.count }
            Button(
                onClick = { addAll() },
                enabled = (ins > 0 || outs > 0) && !busy,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    when {
                        ins == 0 && outs == 0 -> if (scanOut) "Scan what you've used" else "Scan products to add them"
                        !list.isInventory -> "Add $ins ${if (ins == 1) "item" else "items"} to ${list.name}"
                        outs == 0 -> "Add $ins ${if (ins == 1) "product" else "products"} to ${list.name}"
                        ins == 0 -> "Take $outs out of ${list.name}"
                        else -> "Add $ins · Take out $outs"
                    }
                )
            }
        }
    }

    editing?.let { p ->
        EditPendingDialog(
            p = p,
            aisles = aisles,
            showPrice = list.trackPrices && !list.isInventory,
            onDismiss = { editing = null },
            onSave = { name, price, aisleId, pack ->
                editing = null
                val i = pending.indexOfFirst { it.id == p.id }
                if (i >= 0) {
                    val renamed = name != p.name
                    pending[i] = p.copy(
                        name = name,
                        // Renamed: the warning has done its job.
                        otherLanguage = p.otherLanguage && !renamed,
                        priceCents = price,
                        aisleId = aisleId,
                        packSize = pack,
                        // A new name may look like a different list item, or none.
                        matchId = if (renamed && !list.isInventory) matchFor(name, exceptId = p.id) else p.matchId,
                        separate = if (renamed) false else p.separate,
                    )
                }
            },
        )
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave without adding?") },
            text = {
                Text(
                    "${pending.size} scanned ${if (pending.size == 1) "product hasn't" else "products haven't"} been added yet. " +
                        "Leaving throws ${if (pending.size == 1) "it" else "them"} away."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    pending.clear()
                    onBack()
                }) { Text("Throw away", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Keep scanning") } },
        )
    }

    when (val current = ask) {
        is Ask.Name -> NameForBarcodeDialog(current)
        is Ask.Price -> PriceDialog(current)
        null -> Unit
    }
}

/** The camera preview that reads grocery barcodes (UPC and EAN) continuously. */
@Composable
internal fun CameraScanner(onCode: (String) -> Unit) {
    val context = LocalContext.current
    // The activity owns the lifecycle: the camera pauses when the app goes to the background.
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    val view = remember {
        DecoratedBarcodeView(context).apply {
            barcodeView.decoderFactory = DefaultDecoderFactory(
                listOf(BarcodeFormat.UPC_A, BarcodeFormat.UPC_E, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8)
            )
            setStatusText("")
        }
    }
    val latestOnCode = remember { mutableStateOf(onCode) }
    latestOnCode.value = onCode

    DisposableEffect(lifecycleOwner) {
        view.decodeContinuous(object : BarcodeCallback {
            override fun barcodeResult(result: BarcodeResult) {
                result.text?.let { latestOnCode.value(it) }
            }

            override fun possibleResultPoints(resultPoints: List<ResultPoint>) = Unit
        })
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> view.pause()
                else -> Unit
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        view.resume()
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
            view.pause()
        }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
}

/** The activity behind a Compose context, unwrapping any ContextWrappers. */
internal fun Context.findActivity(): android.app.Activity? {
    var current: Context? = this
    while (current != null) {
        if (current is android.app.Activity) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}

/** The activity (a LifecycleOwner) behind a Compose context, unwrapping any ContextWrappers. */
private fun Context.findLifecycleOwner(): LifecycleOwner? {
    var current: Context? = this
    while (current != null) {
        if (current is LifecycleOwner) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}

/** One scanned product, with what Add will do with it. Tap it to fix its name or price. */
@Composable
private fun PendingRow(
    p: Pending,
    match: Item?,
    aisle: Category?,
    inventory: Boolean,
    inventoryName: String,
    onEdit: () -> Unit,
    onToggleSeparate: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier
            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiBadge(p.icon.ifBlank { if (inventory) "📦" else "🛒" })
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name + if (p.count > 1) "  ×${p.count}" else "", style = MaterialTheme.typography.bodyLarge)
            val adding = !p.takeOut && (inventory || match == null || p.separate)
            val where = if (adding) " · ${aisle?.let { "${Emoji.forAisle(it)} ${it.name}" } ?: "no aisle"}" else ""
            val what = when {
                p.takeOut && match != null -> "− Will take out ${p.count} · ${Inventory.count(match) ?: 1} on hand"
                p.takeOut -> "Not in $inventoryName, so it'll be skipped"
                inventory && p.packSize > 1 -> "＋ Will add ${p.count * p.packSize} to $inventoryName (pack of ${p.packSize})"
                inventory -> "＋ Will add to $inventoryName"
                match != null && !p.separate -> "✓ Will tick “${match.name}”"
                else -> "＋ Will add, already bought"
            } + where
            Text(
                what + (p.priceCents?.let { " · ${formatPrice(it)}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (p.onHand.isNotEmpty()) {
                Text(
                    "🏠 Already have " + p.onHand.joinToString("; "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (p.otherLanguage) {
                Text(
                    "🌐 " + (p.languageName?.let { "$it name" } ?: "Not in your language") +
                        ": tap to rename" + (p.suggestion?.let { " (maybe “$it”)" } ?: ""),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (match != null && !inventory && !p.takeOut) {
                Text(
                    if (p.separate) "Tick “${match.name}” instead" else "Add separately",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable(onClick = onToggleSeparate)
                        .padding(top = 4.dp, bottom = 2.dp),
                )
            }
        }
        TextButton(onClick = onRemove) { Text("✕", style = MaterialTheme.typography.titleMedium) }
    }
}

/** Fix a scanned product's name (and price) before it's added. */
@Composable
private fun EditPendingDialog(
    p: Pending,
    aisles: List<Category>,
    showPrice: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Long?, String?, Int) -> Unit,
) {
    var name by remember(p.id) { mutableStateOf(p.name) }
    var packText by remember(p.id) { mutableStateOf(p.packSize.toString()) }
    var aisleId by remember(p.id) { mutableStateOf(p.aisleId) }
    var aisleMenuOpen by remember(p.id) { mutableStateOf(false) }
    var priceText by remember(p.id) { mutableStateOf(p.priceCents?.let { formatPrice(it).removePrefix("$") }.orEmpty()) }
    var priceError by remember(p.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scanned product") },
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
                if (p.otherLanguage) {
                    Text(
                        "This name is only in another language in the product database. Type the name you use; " +
                            "your household's phones will remember it for this barcode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    p.suggestion?.takeIf { it != name }?.let { s ->
                        OutlinedButton(onClick = { name = s }) { Text("Use “$s”") }
                    }
                }
                if (showPrice) {
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it; priceError = false },
                        label = { Text("Price") },
                        prefix = { Text("$") },
                        isError = priceError,
                        supportingText = if (priceError) ({ Text("Enter a price like 6.49") }) else null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box {
                    val aisle = aisles.find { it.id == aisleId }
                    OutlinedButton(onClick = { aisleMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Aisle: " + (aisle?.let { "${Emoji.forAisle(it)}  ${it.name}" } ?: "None"))
                    }
                    DropdownMenu(expanded = aisleMenuOpen, onDismissRequest = { aisleMenuOpen = false }) {
                        DropdownMenuItem(text = { Text("None") }, onClick = { aisleId = null; aisleMenuOpen = false })
                        for (a in aisles) {
                            DropdownMenuItem(
                                text = { Text("${Emoji.forAisle(a)}  ${a.name}") },
                                onClick = { aisleId = a.id; aisleMenuOpen = false },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = packText,
                    onValueChange = { v -> packText = v.filter { it.isDigit() }.take(3) },
                    label = { Text("How many in a package") },
                    supportingText = { Text("A carton of 18 eggs: 18. Each scan then counts them all.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Barcode ${p.code}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    val cents = if (showPrice && priceText.isNotBlank()) parsePrice(priceText) else null
                    if (showPrice && priceText.isNotBlank() && cents == null) priceError = true
                    else onSave(name.trim(), if (showPrice) cents else p.priceCents, aisleId, packText.toIntOrNull()?.coerceIn(1, 999) ?: 1)
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun NameForBarcodeDialog(ask: Ask.Name) {
    var name by remember(ask) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { ask.answer.complete(null) },
        title = { Text("What is this?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        ask.storeCode -> "Produce code ${ask.code} is one your store assigns itself, so it can mean different things in different stores. Name it once and your household's phones will know it next time."
                        ask.produce -> "Produce code ${ask.code} isn't in the list of produce codes. Name it once and your household's phones will know it next time."
                        ask.failed -> "Barcode ${ask.code} couldn't be looked up (no connection?). Name it now, or skip it and scan it again later."
                        else -> "Barcode ${ask.code} isn't in the product database yet. Name it once and your household's phones will know it next time."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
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
        confirmButton = { TextButton(onClick = { ask.answer.complete(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { ask.answer.complete(null) }) { Text("Skip") } },
    )
}

@Composable
private fun PriceDialog(ask: Ask.Price) {
    var text by remember(ask) { mutableStateOf("") }
    var error by remember(ask) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { ask.answer.complete(null) },
        title = { Text("Price of ${ask.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    ask.lastPrice?.let { "Last time: $it" } ?: "No price recorded before.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; error = false },
                    label = { Text("Price") },
                    placeholder = { Text(ask.lastPrice ?: "0.00") },
                    prefix = { Text("$") },
                    isError = error,
                    supportingText = if (error) ({ Text("Enter a price like 6.49") }) else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cents = parsePrice(text)
                if (text.isNotBlank() && cents == null) error = true else ask.answer.complete(cents)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { ask.answer.complete(null) }) { Text("No price") } },
    )
}

/** A box to type a produce code (the number on a fruit or vegetable sticker) or a barcode's digits. */
@Composable
internal fun CodeEntry(onCode: (String) -> Unit, onFocused: (Boolean) -> Unit) {
    var text by remember { mutableStateOf("") }
    val submit = {
        val code = text.filter { it.isDigit() }
        if (code.length in 4..14) {
            onCode(code)
            text = ""
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { v -> text = v.filter { it.isDigit() }.take(14) },
        placeholder = { Text("Type a produce code (like 4011) or barcode") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submit() }),
        trailingIcon = {
            TextButton(onClick = { submit() }, enabled = text.length >= 4) { Text("Add") }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .onFocusChanged { onFocused(it.isFocused) },
    )
}
