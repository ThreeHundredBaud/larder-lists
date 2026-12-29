package ca.phantomnomad.larderlists

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ca.phantomnomad.larderlists.data.AppSettings
import ca.phantomnomad.larderlists.ui.NoListOpenPane
import ca.phantomnomad.larderlists.ui.NoRecipeOpenPane
import ca.phantomnomad.larderlists.ui.RecipeReadScreen
import ca.phantomnomad.larderlists.ui.SharedRecipe
import ca.phantomnomad.larderlists.ui.firstUrlIn
import ca.phantomnomad.larderlists.ui.RecipeEditScreen
import ca.phantomnomad.larderlists.ui.RecipeScreen
import ca.phantomnomad.larderlists.ui.RecipesScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.sync.SyncEngine
import ca.phantomnomad.larderlists.ui.AccountScreen
import ca.phantomnomad.larderlists.ui.AislesScreen
import ca.phantomnomad.larderlists.ui.HouseholdScreen
import ca.phantomnomad.larderlists.ui.ImportScreen
import ca.phantomnomad.larderlists.ui.ListScreen
import ca.phantomnomad.larderlists.ui.ListsScreen
import ca.phantomnomad.larderlists.ui.ScanScreen
import ca.phantomnomad.larderlists.ui.DealsScreen
import ca.phantomnomad.larderlists.ui.FlyerScreen
import ca.phantomnomad.larderlists.ui.RememberedScreen
import ca.phantomnomad.larderlists.data.DealsStore
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.data.defaultHouseholdFor
import ca.phantomnomad.larderlists.ui.theme.LarderListsTheme

class MainActivity : ComponentActivity() {

    private val store by lazy { LarderStore.get(this) }
    private val engine by lazy { SyncEngine.get(this) }
    private val dealsStore by lazy { DealsStore.get(this) }

    /** A recipe shared in from another app (a web page, photos, a PDF), waiting to be read. */
    private val incoming = mutableStateOf<SharedRecipe?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // The title bars are always green, so status bar icons are always light.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // Only a fresh start: after a rotation the share has already been handled.
        if (savedInstanceState == null) incoming.value = sharedRecipe(intent)
        setContent {
            val settings = remember { AppSettings.get(this) }
            val textScale by settings.textScale.collectAsState()
            val screenOn by settings.keepScreenOn.collectAsState()
            val charging = isCharging(watch = screenOn == AppSettings.ScreenOn.WHILE_CHARGING)
            KeepScreenOn(
                screenOn == AppSettings.ScreenOn.ALWAYS ||
                    (screenOn == AppSettings.ScreenOn.WHILE_CHARGING && charging)
            )
            WithTextScale(textScale) {
                LarderListsTheme {
                    LarderApp(store, engine, dealsStore, incoming.value, onIncomingHandled = { incoming.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedRecipe(intent)?.let { incoming.value = it }
    }

    /** What another app shared with Larder Lists, if anything. */
    private fun sharedRecipe(intent: Intent?): SharedRecipe? {
        if (intent == null) return null
        val type = intent.type.orEmpty()
        return when (intent.action) {
            Intent.ACTION_SEND -> when {
                type.startsWith("image/") -> intent.streamUri()?.let { SharedRecipe(pages = listOf(it)) }
                type == "application/pdf" -> intent.streamUri()?.let { SharedRecipe(pdf = it) }
                else -> {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                    val url = firstUrlIn(text)
                    when {
                        url != null -> SharedRecipe(url = url)
                        text.isNotBlank() -> SharedRecipe(text = text)
                        else -> null
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> intent.streamUris().takeIf { it.isNotEmpty() }?.let { SharedRecipe(pages = it) }
            else -> null
        }
    }

    private fun Intent.streamUri(): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") getParcelableExtra(Intent.EXTRA_STREAM)

    private fun Intent.streamUris(): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()

    override fun onStart() {
        super.onStart()
        engine.start()
    }

    override fun onStop() {
        super.onStop()
        engine.stop()
        // Make sure the latest changes are on disk before Android might close the app.
        store.flush()
    }
}

/**
 * Makes all the app's text [scale] times the phone's own font size. At 1 nothing is changed, so
 * Android's own (non-linear) scaling of very large fonts is kept.
 */
@Composable
private fun WithTextScale(scale: Float, content: @Composable () -> Unit) {
    if (scale == 1f) {
        content()
        return
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * scale),
        content = content,
    )
}

/** Keeps the screen from sleeping while [on] and the app is showing. */
@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** Whether the device is plugged in, followed only while [watch] is true. */
@Composable
private fun isCharging(watch: Boolean): Boolean {
    val context = LocalContext.current
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(context, watch) {
        if (!watch) return@DisposableEffect onDispose {}
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
        }
        // Battery changes are a sticky broadcast: registering delivers the current state at once.
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return charging
}

/** Screens this wide (a tablet in landscape) show the lists and the open list side by side. */
private const val TwoPaneMinWidthDp = 840

/** editingRecipeId for a recipe that doesn't exist yet. */
private const val NEW_RECIPE = "new"

/** Width of the lists pane in the side-by-side layout. */
private val ListsPaneWidth = 360.dp

@Composable
fun LarderApp(
    store: LarderStore,
    engine: SyncEngine,
    dealsStore: DealsStore,
    incoming: SharedRecipe? = null,
    onIncomingHandled: () -> Unit = {},
) {
    val data by store.data.collectAsState()
    val deals by dealsStore.deals.collectAsState()
    var showDeals by rememberSaveable { mutableStateOf(false) }
    var openFlyerId by rememberSaveable { mutableStateOf<String?>(null) }
    // The deals page's search and picked store, kept here so they survive opening a flier.
    var dealsQuery by rememberSaveable { mutableStateOf("") }
    var dealsPickedStore by rememberSaveable { mutableStateOf<String?>(null) }
    val openFlyer = openFlyerId?.let { id -> deals.flyers.find { it.id == id && it.viewable } }
    var openListId by rememberSaveable { mutableStateOf<String?>(null) }
    var showAccount by rememberSaveable { mutableStateOf(false) }
    var showRemembered by rememberSaveable { mutableStateOf(false) }
    var openHouseholdId by rememberSaveable { mutableStateOf<String?>(null) }
    var showAisles by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var showScan by rememberSaveable { mutableStateOf(false) }
    var showRecipes by rememberSaveable { mutableStateOf(false) }
    var openRecipeId by rememberSaveable { mutableStateOf<String?>(null) }
    // The recipe being edited, or NEW_RECIPE for a new one.
    var editingRecipeId by rememberSaveable { mutableStateOf<String?>(null) }
    val recipesOnServer by engine.recipesOnServer.collectAsState()
    val canRead by engine.recipeRead.collectAsState()
    val canSuggest by engine.mealIdeas.collectAsState()
    var showMealIdeas by rememberSaveable { mutableStateOf(false) }
    val mealIdeasState = remember { ca.phantomnomad.larderlists.ui.MealIdeasState() }
    // "Fill in with Claude": open, and what it should start with (something shared in).
    var showReader by remember { mutableStateOf(false) }
    var readerInput by remember { mutableStateOf<SharedRecipe?>(null) }
    // What Claude read, waiting in the recipe form to be checked and saved.
    var recipeDraft by remember { mutableStateOf<Pair<ca.phantomnomad.larderlists.data.Recipe, Uri?>?>(null) }
    LaunchedEffect(incoming) {
        if (incoming != null) {
            readerInput = incoming
            showReader = true
            showDeals = false
            openFlyerId = null
            openHouseholdId = null
            showAccount = false
            showRemembered = false
            showRecipes = true
            openRecipeId = null
            editingRecipeId = null
            onIncomingHandled()
        }
    }
    val session by engine.session.collectAsState()
    val canImport by engine.recipeImport.collectAsState()
    val notice by engine.notice.collectAsState()
    val openList = openListId?.let { id -> data.lists.find { it.id == id } }
    val openRecipe = openRecipeId?.let { id -> data.recipes.find { it.id == id } }
    val defaultHousehold = data.defaultHouseholdFor(session?.userId, session?.defaultHouseholdId)
    val wide = LocalConfiguration.current.screenWidthDp >= TwoPaneMinWidthDp

    val listScreen: @Composable (ShoppingList) -> Unit = { list ->
        // Keyed by list, so picking another list in the side-by-side layout starts its screen fresh.
        key(list.id) { ListScreen(
            store = store,
            engine = engine,
            data = data,
            list = list,
            onBack = { openListId = null },
            onOpenAisles = { showAisles = true },
            canImport = canImport,
            onImport = { showImport = true },
            onScan = { showScan = true },
            deals = deals.deals,
            onDeals = { showDeals = true },
            notice = notice,
            onNoticeShown = { engine.clearNotice() },
        ) }
    }
    val listsScreen: @Composable (String?, String?) -> Unit = { selected, shownNotice ->
        ListsScreen(
            data = data,
            onOpen = { openListId = it },
            onCreate = { name, type, householdId -> openListId = store.createList(name, type, householdId) },
            onAccount = { showAccount = true },
            notice = shownNotice,
            onNoticeShown = { engine.clearNotice() },
            hasDeals = deals.on && deals.deals.isNotEmpty(),
            onDeals = { showDeals = true },
            selectedListId = selected,
            onRecipes = { showRecipes = true },
            defaultHouseholdId = defaultHousehold,
            onMealIdeas = if (canSuggest && session != null) ({ showMealIdeas = true }) else null,
            quickScan = { ca.phantomnomad.larderlists.ui.QuickScanBar(store = store, data = data, defaultHouseholdId = defaultHousehold) },
        )
    }
    val recipesScreen: @Composable (String?) -> Unit = { selected ->
        RecipesScreen(
            data = data,
            store = store,
            onBack = {
                showRecipes = false
                openRecipeId = null
            },
            onOpen = { openRecipeId = it },
            onNew = {
                recipeDraft = null
                editingRecipeId = NEW_RECIPE
            },
            onFillIn = if (canRead && session != null) {
                {
                    readerInput = null
                    showReader = true
                }
            } else null,
            selectedId = selected,
            serverNote = if (session != null && !recipesOnServer) {
                "Your Larder server needs an update before recipes can be shared with your household. " +
                    "Until then they're kept on this phone, and they'll go up once it's updated."
            } else null,
        )
    }
    val recipeScreen: @Composable (ca.phantomnomad.larderlists.data.Recipe) -> Unit = { recipe ->
        key(recipe.id) {
            RecipeScreen(
                data = data,
                store = store,
                recipe = recipe,
                onBack = { openRecipeId = null },
                onEdit = { editingRecipeId = recipe.id },
                defaultHouseholdId = defaultHousehold,
            )
        }
    }

    // Used the last of something: ask whether to buy more. Several at once (a scan batch) are asked in turn.
    val ranOut = remember { androidx.compose.runtime.mutableStateListOf<ca.phantomnomad.larderlists.data.Item>() }
    val restockContext = androidx.compose.ui.platform.LocalContext.current
    val askRestock by ca.phantomnomad.larderlists.data.AppSettings.get(restockContext).askRestock.collectAsState()
    val askRestockNow = androidx.compose.runtime.rememberUpdatedState(askRestock)
    LaunchedEffect(store) {
        store.ranOut.collect { item ->
            if (askRestockNow.value && ranOut.none { it.name.equals(item.name, ignoreCase = true) }) ranOut.add(item)
        }
    }
    ranOut.firstOrNull()?.let { item ->
        ca.phantomnomad.larderlists.ui.RestockDialog(
            item = item,
            more = ranOut.size - 1,
            data = data,
            store = store,
            onDone = { noMore -> if (noMore) ranOut.clear() else ranOut.removeAt(0) },
        )
    }

    when {
        openHouseholdId != null -> {
            BackHandler { openHouseholdId = null }
            HouseholdScreen(engine = engine, data = data, householdId = openHouseholdId!!, onBack = { openHouseholdId = null })
        }

        openFlyer != null -> {
            BackHandler { openFlyerId = null }
            FlyerScreen(
                store = store,
                data = data,
                flyer = openFlyer,
                deals = deals.deals,
                preferredListId = openListId,
                onBack = { openFlyerId = null },
            )
        }

        showDeals -> {
            BackHandler {
                showDeals = false
                // Leaving the deals page starts it fresh next time.
                dealsQuery = ""
                dealsPickedStore = null
            }
            DealsScreen(
                store = store,
                data = data,
                deals = deals.deals,
                preferredListId = openListId,
                onBack = {
                    showDeals = false
                    dealsQuery = ""
                    dealsPickedStore = null
                },
                flyers = deals.flyers,
                onOpenFlyer = { openFlyerId = it },
                query = dealsQuery,
                onQueryChange = { dealsQuery = it },
                onlyStore = dealsPickedStore,
                onStoreChange = { dealsPickedStore = it },
            )
        }

        editingRecipeId != null -> {
            BackHandler {
                editingRecipeId = null
                recipeDraft = null
            }
            val existing = editingRecipeId.takeIf { it != NEW_RECIPE }?.let { id -> data.recipes.find { it.id == id } }
            key(editingRecipeId, recipeDraft) {
                RecipeEditScreen(
                    data = data,
                    store = store,
                    existing = existing,
                    draft = recipeDraft?.first.takeIf { existing == null },
                    draftPhoto = recipeDraft?.second.takeIf { existing == null },
                    defaultHouseholdId = defaultHousehold,
                    onDone = {
                        editingRecipeId = null
                        recipeDraft = null
                    },
                    onSaved = { id ->
                        editingRecipeId = null
                        recipeDraft = null
                        // A meal idea saved as a recipe: show it with the other recipes.
                        showMealIdeas = false
                        showRecipes = true
                        openRecipeId = id
                    },
                )
            }
        }

        showMealIdeas -> {
            BackHandler { showMealIdeas = false }
            ca.phantomnomad.larderlists.ui.MealIdeasScreen(
                data = data,
                store = store,
                engine = engine,
                state = mealIdeasState,
                defaultHouseholdId = defaultHousehold,
                onBack = { showMealIdeas = false },
                onSaveRecipe = { recipe ->
                    recipeDraft = recipe to null
                    editingRecipeId = NEW_RECIPE
                },
            )
        }

        showReader -> {
            BackHandler { showReader = false }
            key(readerInput) {
                RecipeReadScreen(
                    engine = engine,
                    shared = readerInput,
                    onBack = {
                        showReader = false
                        readerInput = null
                    },
                    onRead = { recipe, photo ->
                        showReader = false
                        readerInput = null
                        recipeDraft = recipe to photo
                        editingRecipeId = NEW_RECIPE
                    },
                )
            }
        }

        showRecipes && wide -> {
            BackHandler {
                if (openRecipe != null) openRecipeId = null else showRecipes = false
            }
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(ListsPaneWidth).fillMaxHeight()) { recipesScreen(openRecipe?.id) }
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (openRecipe != null) recipeScreen(openRecipe) else NoRecipeOpenPane()
                }
            }
        }

        showRecipes && openRecipe != null -> {
            BackHandler { openRecipeId = null }
            recipeScreen(openRecipe)
        }

        showRecipes -> {
            BackHandler { showRecipes = false }
            recipesScreen(null)
        }

        showRemembered -> {
            BackHandler { showRemembered = false }
            RememberedScreen(store = store, data = data, onBack = { showRemembered = false })
        }

        showAccount -> {
            BackHandler { showAccount = false }
            AccountScreen(
                engine = engine,
                data = data,
                onBack = { showAccount = false },
                onOpenHousehold = { openHouseholdId = it },
                onOpenRemembered = { showRemembered = true },
            )
        }

        openList != null && showScan -> {
            BackHandler { showScan = false }
            ScanScreen(store = store, data = data, list = openList, onBack = { showScan = false })
        }

        openList != null && showImport -> {
            BackHandler { showImport = false }
            ImportScreen(engine = engine, store = store, data = data, list = openList, onBack = { showImport = false })
        }

        openList != null && showAisles -> {
            BackHandler { showAisles = false }
            AislesScreen(store = store, data = data, list = openList, onBack = { showAisles = false })
        }

        wide -> {
            BackHandler(enabled = openList != null) { openListId = null }
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(ListsPaneWidth).fillMaxHeight()) {
                    // Sync messages show in one pane only: the open list's, or this one when none is open.
                    listsScreen(openList?.id, if (openList == null) notice else null)
                }
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (openList != null) listScreen(openList) else NoListOpenPane()
                }
            }
        }

        openList != null -> {
            BackHandler { openListId = null }
            listScreen(openList)
        }

        else -> listsScreen(null, notice)
    }
}
