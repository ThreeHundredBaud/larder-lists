package ca.phantomnomad.larderlists.sync

import android.util.Log
import android.content.Context
import ca.phantomnomad.larderlists.data.Collections
import ca.phantomnomad.larderlists.data.Deal
import ca.phantomnomad.larderlists.data.Deals
import ca.phantomnomad.larderlists.data.DealsStore
import ca.phantomnomad.larderlists.data.DealsStore.Companion.floatOrNull
import ca.phantomnomad.larderlists.domain.DealMatching
import ca.phantomnomad.larderlists.data.ImportedItem
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.defaultHouseholdFor
import ca.phantomnomad.larderlists.data.Ids
import ca.phantomnomad.larderlists.data.Ingredient
import ca.phantomnomad.larderlists.data.MealIdea
import ca.phantomnomad.larderlists.data.Recipe
import ca.phantomnomad.larderlists.data.OpKind
import ca.phantomnomad.larderlists.data.PendingOp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.sse.EventSource
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** The server's store flier settings: on or off, and what households get unless they choose. */
data class FlyerSettings(val on: Boolean = false, val defaultPostal: String = "", val defaultStores: String = "")

sealed interface SyncStatus {
    data object SignedOut : SyncStatus
    data object Syncing : SyncStatus
    data class Synced(val at: Long) : SyncStatus
    data class Offline(val pending: Int) : SyncStatus
    data class Problem(val message: String) : SyncStatus
    /** The saved sign-in expired or was revoked; the user needs to sign in again. */
    data object NeedsSignIn : SyncStatus
}

/**
 * Keeps the local store and the server in step while the app is open:
 * sends queued changes, pulls everything the user can see, and listens for live changes.
 */
class SyncEngine private constructor(
    private val store: LarderStore,
    private val sessions: SessionStore,
    private val dealsStore: DealsStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.SignedOut)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    /** A one-off message for the user, such as a change the server refused. Clear it once shown. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun clearNotice() {
        _notice.value = null
    }

    private val _flyers = MutableStateFlow(FlyerSettings())
    /** Whether the server fetches store fliers, and its default area and stores. */
    val flyers: StateFlow<FlyerSettings> = _flyers.asStateFlow()

    private val _recipeImport = MutableStateFlow(false)
    /** True when the server can import recipes (it has an AI key set up). */
    val recipeImport: StateFlow<Boolean> = _recipeImport.asStateFlow()

    private val _recipeRead = MutableStateFlow(false)
    /** True when the server can have Claude read a recipe into the recipe form. */
    val recipeRead: StateFlow<Boolean> = _recipeRead.asStateFlow()

    private val _mealIdeas = MutableStateFlow(false)
    /** True when the server can suggest meals from what's on hand. */
    val mealIdeas: StateFlow<Boolean> = _mealIdeas.asStateFlow()

    private val _recipesOnServer = MutableStateFlow(false)
    /**
     * True when the server keeps recipes. Until it does (an older server), recipes stay on this
     * phone and their changes wait in the outbox.
     */
    val recipesOnServer: StateFlow<Boolean> = _recipesOnServer.asStateFlow()

    private val _session = MutableStateFlow(sessions.load())
    val session: StateFlow<SessionInfo?> = _session.asStateFlow()

    private var client: PocketBase? = null
    private var realtime: EventSource? = null
    private var debounceJob: Job? = null
    private var retryJob: Job? = null
    private var reconnectJob: Job? = null
    private var foreground = false

    init {
        _session.value?.let { s ->
            client = PocketBase(s.serverUrl).also { it.token = s.token }
            store.syncUserId = s.userId
            _status.value = SyncStatus.Synced(0)
        }
        store.onLocalChange = { requestSync() }
    }

    val lastServerUrl: String? get() = sessions.lastServerUrl()

    // ---- Sign in / out -----------------------------------------------------

    /** Signs in, uploads anything already on this phone, and does a first sync. Throws on failure. */
    suspend fun signIn(serverUrl: String, email: String, password: String) = withContext(Dispatchers.IO) {
        val pb = PocketBase(normalizeUrl(serverUrl))
        val reply = pb.signIn(normalizeEmail(email), password)
        finishSignIn(pb, reply)
    }

    /** Creates an account, asks the server to send the verification email, then signs in. Throws on failure. */
    suspend fun createAccount(serverUrl: String, name: String, email: String, password: String) =
        withContext(Dispatchers.IO) {
            val pb = PocketBase(normalizeUrl(serverUrl))
            val cleanEmail = normalizeEmail(email)
            pb.createAccount(name, cleanEmail, password)
            // If the server has no mail set up this fails; the account still works, so don't stop here.
            runCatching { pb.requestVerification(cleanEmail) }
            val reply = pb.signIn(cleanEmail, password)
            finishSignIn(pb, reply)
        }

    private suspend fun finishSignIn(pb: PocketBase, reply: JSONObject) {
        val record = reply.getJSONObject("record")
        val info = SessionInfo(
            serverUrl = pb.baseUrl,
            token = pb.token.orEmpty(),
            userId = record.getString("id"),
            email = record.optString("email"),
            name = record.optString("name"),
            verified = record.optBoolean("verified", false),
            defaultHouseholdId = record.optString("default_household"),
        )
        // Merge local aisles with any this account already has on the server (from another phone).
        val serverPersonal = pb.listAll(Collections.CATEGORIES, "household = ''").map(Mapping::categoryFrom)
        store.adopt(info.userId, serverPersonal)

        sessions.save(info)
        client = pb
        _session.value = info
        // Run the first sync in the engine's own scope: the sign-in screen closes as soon as
        // the session appears, and its coroutines are cancelled with it.
        scope.launch {
            refreshFeatures()
            syncNow()
            if (foreground) connectRealtime()
        }
    }

    /** Signs out and clears this phone's copy of the lists (they stay on the server). */
    fun signOut() {
        disconnectRealtime()
        retryJob?.cancel()
        debounceJob?.cancel()
        client = null
        sessions.clear()
        _session.value = null
        store.resetLocal()
        dealsStore.clear()
        _status.value = SyncStatus.SignedOut
    }

    /**
     * Deletes your account on the server. Call [signOut] afterwards to clear this phone. Throws
     * [ApiException] (with the server's message, like a wrong password) if the server refuses.
     * Returns a sentence about any households that were passed on or deleted.
     */
    suspend fun deleteAccount(password: String): String = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        val reply = pb.deleteAccount(password)
        fun names(key: String): List<String> {
            val arr = reply.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        }
        val passed = names("householdsPassedOn")
        val deleted = names("householdsDeleted")
        listOfNotNull(
            "Your account has been deleted.",
            passed.takeIf { it.isNotEmpty() }?.let { "Passed on to another member: ${it.joinToString(", ")}." },
            deleted.takeIf { it.isNotEmpty() }?.let { "Deleted: ${it.joinToString(", ")}." },
        ).joinToString(" ")
    }

    /** Asks the server to send the verification email again. */
    suspend fun resendVerification() = withContext(Dispatchers.IO) {
        val s = _session.value ?: return@withContext
        client?.requestVerification(s.email)
    }

    // ---- Lifecycle ---------------------------------------------------------

    /** App came to the foreground: refresh the sign-in, sync, and start listening for changes. */
    fun start() {
        foreground = true
        if (client == null) return
        scope.launch {
            refreshSession()
            refreshFeatures()
            syncNow()
            connectRealtime()
        }
    }

    /** App went to the background: stop listening. Queued changes are sent next time. */
    fun stop() {
        foreground = false
        disconnectRealtime()
    }

    /** Sync soon, grouping a burst of quick changes into one round. */
    fun requestSync() {
        if (client == null) return
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(400)
            syncNow()
        }
    }

    // ---- Syncing -----------------------------------------------------------

    suspend fun syncNow() {
        val pb = client ?: return
        syncLock.withLock {
            _status.value = SyncStatus.Syncing
            try {
                sendOutbox(pb)
                pull(pb)
                retryJob?.cancel()
                _status.value = SyncStatus.Synced(System.currentTimeMillis())
            } catch (e: ApiException) {
                if (e.status == 401) {
                    _status.value = SyncStatus.NeedsSignIn
                } else {
                    _status.value = SyncStatus.Problem(e.serverMessage)
                    scheduleRetry()
                }
            } catch (e: Exception) {
                if (PocketBase.isOffline(e)) {
                    _status.value = SyncStatus.Offline(store.data.value.outbox.size)
                } else {
                    _status.value = SyncStatus.Problem(e.message ?: e.javaClass.simpleName)
                }
                scheduleRetry()
            }
        }
    }

    /** Sends queued changes oldest first. Stops (and retries later) on network or server trouble. */
    private fun sendOutbox(pb: PocketBase) {
        val userId = store.syncUserId ?: return
        while (true) {
            val recipesOn = _recipesOnServer.value
            val op = store.data.value.outbox.firstOrNull { recipesOn || it.collection !in RECIPE_COLLECTIONS } ?: return
            try {
                send(pb, op, userId)
                store.completeOp(op)
            } catch (e: ApiException) {
                when {
                    e.status == 401 || e.status >= 500 || e.status == 429 -> throw e
                    // The server refused this change (e.g. no longer allowed). Drop it rather than
                    // blocking every later change; the next pull restores the server's version.
                    else -> {
                        val what = describeOp(op)
                        store.completeOp(op)
                        _notice.value = refusedMessage(op, what) + " (The server said: ${e.serverMessage.trimEnd('.')}.)"
                        Log.w("LarderSync", "Server refused ${op.kind} ${op.collection}/${op.id} ($what): ${e.status} ${e.body}")
                    }
                }
            }
        }
    }

    /** The name of what an op is about ("Mexicana Mild Cheese"), while it's still on this phone. */
    private fun describeOp(op: PendingOp): String {
        val d = store.data.value
        return when (op.collection) {
            Collections.ITEMS -> d.items.find { it.id == op.id }?.name
            Collections.LISTS -> d.lists.find { it.id == op.id }?.name
            Collections.CATEGORIES -> d.categories.find { it.id == op.id }?.name
            Collections.PRODUCTS -> d.products.find { it.id == op.id }?.name
            Collections.RECIPES, Collections.RECIPE_PHOTOS -> d.recipes.find { it.id == op.id }?.title
            else -> null
        }.orEmpty()
    }

    private fun refusedMessage(op: PendingOp, what: String): String {
        val named = if (what.isBlank()) "" else " “$what”"
        return when {
            op.collection == Collections.LISTS && op.kind == OpKind.DELETE ->
                "The server didn't let you delete the list$named, so it's back. Only its owner or someone in its household can delete it."
            op.collection == Collections.LISTS -> "The server didn't accept a change to the list$named, so it's been undone."
            op.collection == Collections.CATEGORIES -> "The server didn't accept a change to the aisle$named, so it's been undone."
            op.collection == Collections.PRODUCTS -> "The server didn't accept the saved product$named, so it's been undone."
            op.collection == Collections.RECIPES -> "The server didn't accept a change to the recipe$named, so it's been undone."
            op.collection == Collections.RECIPE_PHOTOS -> "The server didn't accept the photo for the recipe$named."
            else -> "The server didn't accept the item$named, so it's been undone."
        }
    }

    private fun send(pb: PocketBase, op: PendingOp, userId: String) {
        if (op.collection == Collections.RECIPE_PHOTOS) return sendPhoto(pb, op)
        when (op.kind) {
            OpKind.DELETE -> try {
                pb.delete(op.collection, op.id)
            } catch (e: ApiException) {
                if (e.status != 404) throw e // already gone, or never reached the server: fine
            }

            OpKind.UPSERT -> {
                val bodies = Mapping.bodiesFor(store.data.value, op.collection, op.id, userId) ?: return
                try {
                    pb.update(op.collection, op.id, bodies.update)
                } catch (e: ApiException) {
                    if (e.status == 404) pb.create(op.collection, bodies.create) else throw e
                }
            }
        }
    }

    /** Uploads a recipe's new photo, or removes it on the server. */
    private fun sendPhoto(pb: PocketBase, op: PendingOp) {
        try {
            when (op.kind) {
                OpKind.UPSERT -> {
                    val file = store.photos.localFile(op.id)
                    if (!file.exists()) return
                    val record = pb.uploadFile(Collections.RECIPES, op.id, "photo", file, "image/jpeg")
                    store.recipePhotoUploaded(op, record.optString("photo"))
                }
                OpKind.DELETE -> pb.update(Collections.RECIPES, op.id, JSONObject().put("photo", ""))
            }
        } catch (e: ApiException) {
            if (e.status != 404) throw e // the recipe is gone from the server: nothing to do
        }
    }

    private fun pull(pb: PocketBase) {
        val lists = pb.listAll(Collections.LISTS).map(Mapping::listFrom)
        val categories = pb.listAll(Collections.CATEGORIES).map(Mapping::categoryFrom)
        val items = pb.listAll(Collections.ITEMS).map(Mapping::itemFrom)
        val products = pb.listAll(Collections.PRODUCTS).map(Mapping::productFrom)
        val recipes = if (_recipesOnServer.value) pb.listAll(Collections.RECIPES).map(Mapping::recipeFrom) else null
        store.applyServerSnapshot(lists, items, categories, products, recipes)
        if (recipes != null) downloadPhotos(pb)

        val households = pb.listAll(HOUSEHOLDS).map(Mapping::householdFrom)
        val members = pb.listAll(MEMBERS).map(Mapping::memberFrom)
        val shares = pb.listAll(SHARES).map(Mapping::shareFrom)
        val invites = pb.listAll(INVITES).map(Mapping::inviteFrom)
        store.applySharing(households, members, shares, invites)
        pullDefaultHousehold(pb)
    }

    /** Picks up a default household chosen on another phone or on the web. */
    private fun pullDefaultHousehold(pb: PocketBase) {
        val current = _session.value ?: return
        val chosen = runCatching {
            pb.get("users", current.userId).optString("default_household")
        }.getOrNull() ?: return
        if (chosen != current.defaultHouseholdId) {
            val updated = current.copy(defaultHouseholdId = chosen)
            sessions.save(updated)
            _session.value = updated
        }
    }

    /** Makes [householdId] your default household, on your account so every device agrees. */
    suspend fun setDefaultHousehold(householdId: String) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        val current = _session.value ?: return@withContext
        pb.update("users", current.userId, JSONObject().put("default_household", householdId))
        val updated = current.copy(defaultHouseholdId = householdId)
        sessions.save(updated)
        _session.value = updated
        // Fliers follow the default household.
        if (_flyers.value.on) runCatching { refreshDeals(pb) }
    }

    /** Fetches recipe photos that are new on the server, and tidies away ones no longer needed. */
    private fun downloadPhotos(pb: PocketBase) {
        val recipes = store.data.value.recipes
        val missing = recipes.filter { store.photos.needsDownload(it) }
        if (missing.isNotEmpty()) {
            val fileToken = runCatching { pb.fileToken() }.getOrNull()
            if (fileToken != null) for (r in missing) {
                runCatching {
                    val bytes = pb.downloadFile(Collections.RECIPES, r.id, r.photo, fileToken, thumb = "1200x0")
                    if (bytes.isNotEmpty()) store.photos.saveDownloaded(r.id, r.photo, bytes)
                }.onFailure { Log.w("LarderSync", "Couldn't download the photo for recipe ${r.id}: $it") }
            }
        }
        store.photos.cleanUp(store.data.value.recipes)
    }

    // ---- Households and sharing --------------------------------------------
    // These change the server directly (they need a connection), then sync to pick up the result.

    private fun requireSignedIn(): Pair<PocketBase, String> {
        val pb = client ?: throw IllegalStateException("Sign in first.")
        val userId = store.syncUserId ?: throw IllegalStateException("Sign in first.")
        return pb to userId
    }

    /** Creates a household with you as owner. The server adds you as a member and sets up its aisles. */
    suspend fun createHousehold(name: String) = withContext(Dispatchers.IO) {
        val (pb, userId) = requireSignedIn()
        pb.create(HOUSEHOLDS, JSONObject().put("name", name.trim()).put("owner", userId))
        syncNow()
    }

    /**
     * Sets where a household's fliers come from: a postal code (blank for the server's default) and
     * which stores ("grocery", "all", or names separated by commas; blank for the server's default).
     * The server fetches a new postal code within 15 minutes.
     */
    suspend fun setHouseholdFlyers(householdId: String, postalCode: String, stores: String) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        pb.update(
            HOUSEHOLDS, householdId,
            JSONObject().put("postal_code", postalCode.trim()).put("flyer_stores", stores.trim()),
        )
        syncNow()
        runCatching { refreshDeals(pb) }
    }

    suspend fun renameHousehold(householdId: String, name: String) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        pb.update(HOUSEHOLDS, householdId, JSONObject().put("name", name.trim()))
        syncNow()
    }

    /** Deletes a household. Its lists and aisles go with it, for everyone in it. */
    suspend fun deleteHousehold(householdId: String) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        pb.delete(HOUSEHOLDS, householdId)
        syncNow()
    }

    /** Invites someone to a household (listId == null) or to a single list (householdId == null). */
    suspend fun invite(email: String, householdId: String?, listId: String?) = withContext(Dispatchers.IO) {
        val (pb, userId) = requireSignedIn()
        pb.create(
            INVITES,
            JSONObject()
                .put("email", normalizeEmail(email))
                .put("household", householdId ?: "")
                .put("list", listId ?: "")
                .put("role", if (householdId != null) "member" else "editor")
                .put("invited_by", userId),
        )
        syncNow()
    }

    suspend fun cancelInvite(inviteId: String) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        pb.delete(INVITES, inviteId)
        syncNow()
    }

    /** Removes someone from a household, or leaves it when it's your own membership. */
    suspend fun removeMember(memberId: String) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        pb.delete(MEMBERS, memberId)
        syncNow()
    }

    /** Stops sharing a list with someone, or removes a list someone shared with you. */
    suspend fun removeShare(shareId: String) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        pb.delete(SHARES, shareId)
        syncNow()
    }

    /** Moves one of your lists into a household (or back to just you, with null). */
    suspend fun moveList(listId: String, householdId: String?) = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        // Send any queued changes first, so the list exists on the server before it's moved.
        syncNow()
        pb.update(Collections.LISTS, listId, JSONObject().put("household", householdId ?: ""))
        store.moveListLocal(listId, householdId)
        syncNow()
    }

    private fun refreshSession() {
        val pb = client ?: return
        val current = _session.value ?: return
        try {
            val record = pb.refresh().getJSONObject("record")
            val updated = current.copy(
                token = pb.token.orEmpty(),
                name = record.optString("name", current.name),
                verified = record.optBoolean("verified", current.verified),
                defaultHouseholdId = record.optString("default_household", current.defaultHouseholdId),
            )
            sessions.save(updated)
            _session.value = updated
        } catch (e: ApiException) {
            if (e.status == 401) _status.value = SyncStatus.NeedsSignIn
        } catch (_: Exception) {
            // Offline: keep the saved token and try again next time.
        }
    }

    private fun refreshFeatures() {
        val pb = client ?: return
        val features = runCatching { pb.features() }.getOrNull() ?: return
        _recipeImport.value = features.optBoolean("recipeImport", false)
        _recipeRead.value = features.optBoolean("recipeRead", false)
        _mealIdeas.value = features.optBoolean("mealIdeas", false)
        val recipesBefore = _recipesOnServer.value
        _recipesOnServer.value = features.optBoolean("recipes", false)
        // The server was just updated: listen for recipe changes too.
        if (!recipesBefore && _recipesOnServer.value && realtime != null) {
            disconnectRealtime()
            if (foreground) connectRealtime()
        }
        _flyers.value = FlyerSettings(
            on = features.optBoolean("flyers", false),
            defaultPostal = features.optString("flyersDefaultPostal"),
            defaultStores = features.optString("flyersDefaultStores"),
        )
        if (_flyers.value.on) {
            runCatching { refreshDeals(pb) }
        } else if (dealsStore.deals.value.on) {
            dealsStore.clear()
        }
    }

    /**
     * The household whose fliers this phone shows: your default household, or none (the server's
     * default area) if you're not in one.
     */
    private fun dealsHousehold(): String {
        val me = store.syncUserId ?: return ""
        return store.data.value.defaultHouseholdFor(me, _session.value?.defaultHouseholdId).orEmpty()
    }

    /** Downloads this week's flier deals, unless the server says nothing has changed. */
    private fun refreshDeals(pb: PocketBase) {
        val current = dealsStore.deals.value
        val householdId = dealsHousehold()
        // Deals saved by an older version of the app, or for another household, are fetched again.
        val upToDate = current.on && current.format == Deals.FORMAT && current.householdId == householdId
        val reply = pb.deals(if (upToDate) current.updated else "", householdId)
        if (!reply.optBoolean("on", false)) {
            dealsStore.clear()
            return
        }
        if (reply.optBoolean("unchanged", false)) return
        val arr = reply.optJSONArray("deals") ?: JSONArray()
        val deals = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Deal(
                id = o.optString("id"),
                merchant = o.optString("merchant"),
                name = o.optString("name"),
                priceCents = if (o.isNull("priceCents")) null else o.optLong("priceCents"),
                priceText = o.optString("priceText"),
                unit = o.optString("unit"),
                saleStory = o.optString("saleStory"),
                validFrom = DealMatching.parseServerDate(o.optString("validFrom")),
                validTo = DealMatching.parseServerDate(o.optString("validTo")),
                flyerId = o.optString("flyerId"),
                grocery = o.optBoolean("grocery", true),
                left = o.floatOrNull("left"),
                top = o.floatOrNull("top"),
                right = o.floatOrNull("right"),
                bottom = o.floatOrNull("bottom"),
                imageUrl = o.optString("imageUrl"),
            )
        }
        val fa = reply.optJSONArray("flyers") ?: JSONArray()
        val flyers = (0 until fa.length()).map { DealsStore.flyerFrom(fa.getJSONObject(it)) }
        dealsStore.replace(
            Deals(
                on = true, updated = reply.optString("updated"), deals = deals, flyers = flyers,
                householdId = householdId, area = reply.optString("area"),
            )
        )
    }

    /**
     * Sends a recipe PDF (base64) or text to the server, which asks Claude for one combined
     * shopping list. [aisleNames] are the aisles Claude may file items under. Throws on failure.
     */
    suspend fun importRecipe(pdfBase64: String?, text: String?, aisleNames: List<String>): List<ImportedItem> =
        withContext(Dispatchers.IO) {
            val (pb, _) = requireSignedIn()
            val body = JSONObject().put("aisles", JSONArray(aisleNames))
            if (pdfBase64 != null) body.put("pdf", pdfBase64) else body.put("text", text.orEmpty())
            val items = pb.importRecipe(body).optJSONArray("items") ?: JSONArray()
            (0 until items.length()).map { i ->
                val o = items.getJSONObject(i)
                val recipes = o.optJSONArray("recipes")
                ImportedItem(
                    name = o.optString("name").trim(),
                    quantity = o.optString("quantity").trim(),
                    recipes = if (recipes == null) emptyList() else (0 until recipes.length()).map { recipes.optString(it) },
                    aisle = o.optString("aisle").trim(),
                    emoji = o.optString("emoji").trim(),
                    staple = o.optBoolean("staple", false),
                    optional = o.optBoolean("optional", false),
                    note = o.optString("note").trim(),
                )
            }.filter { it.name.isNotEmpty() }
        }

    /** What Claude read: one or more recipes (not saved yet), and the web page's photo, if it had one. */
    class ReadRecipes(val recipes: List<Recipe>, val imageUrl: String)

    /**
     * Has Claude read a recipe from a web page ([url]), photos of book pages in order ([pagesBase64]),
     * a PDF or text. The recipes come back unsaved, for the person to check in the recipe form.
     */
    suspend fun readRecipe(
        url: String? = null,
        pagesBase64: List<String> = emptyList(),
        pdfBase64: String? = null,
        text: String? = null,
    ): ReadRecipes = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        val body = JSONObject()
        when {
            url != null -> body.put("url", url)
            pagesBase64.isNotEmpty() -> body.put("images", JSONArray(pagesBase64))
            pdfBase64 != null -> body.put("pdf", pdfBase64)
            else -> body.put("text", text.orEmpty())
        }
        val reply = pb.readRecipe(body)
        val found = reply.optJSONArray("recipes") ?: JSONArray()
        val recipes = (0 until found.length()).mapNotNull { i ->
            val o = found.optJSONObject(i) ?: return@mapNotNull null
            val ingredients = o.optJSONArray("ingredients") ?: JSONArray()
            val steps = o.optJSONArray("steps") ?: JSONArray()
            val tags = o.optJSONArray("tags") ?: JSONArray()
            Recipe(
                id = Ids.newId(),
                householdId = null,
                ownerId = null,
                title = o.optString("title").trim(),
                icon = o.optString("emoji").trim(),
                servings = o.optString("servings").trim(),
                prepTime = o.optString("prep_time").trim(),
                cookTime = o.optString("cook_time").trim(),
                ingredients = (0 until ingredients.length()).mapNotNull { j ->
                    ingredients.optJSONObject(j)?.let {
                        Ingredient(it.optString("name").trim(), it.optString("quantity").trim(), it.optString("note").trim())
                    }
                }.filter { it.name.isNotEmpty() },
                steps = (0 until steps.length()).map { steps.optString(it).trim() }.filter { it.isNotEmpty() },
                notes = o.optString("notes").trim(),
                source = o.optString("source").trim(),
                tags = (0 until tags.length()).map { tags.optString(it).trim() }.filter { it.isNotEmpty() }.joinToString(", "),
            )
        }.filter { it.title.isNotEmpty() || it.ingredients.isNotEmpty() }
        ReadRecipes(recipes, reply.optString("imageUrl"))
    }

    /**
     * Asks Claude for [meal] ideas ("dinner", "lunch", "breakfast") taking [time] ("fast", "30",
     * "long"), from [items] on hand (name, quantity, which inventory). [avoid]: titles already shown.
     */
    suspend fun mealIdeas(
        items: List<Triple<String, String, String>>,
        meal: String,
        time: String,
        avoid: List<String> = emptyList(),
    ): List<MealIdea> = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        val body = JSONObject()
            .put("items", JSONArray().apply {
                items.forEach { (name, quantity, where) -> put(JSONObject().put("name", name).put("quantity", quantity).put("where", where)) }
            })
            .put("meal", meal)
            .put("time", time)
            .put("avoid", JSONArray(avoid))
        val found = pb.mealIdeas(body).optJSONArray("ideas") ?: JSONArray()
        fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it).trim() }.filter { it.isNotEmpty() }
        (0 until found.length()).mapNotNull { i ->
            val o = found.optJSONObject(i) ?: return@mapNotNull null
            val ingredients = o.optJSONArray("ingredients") ?: JSONArray()
            MealIdea(
                title = o.optString("title").trim(),
                emoji = o.optString("emoji").trim(),
                summary = o.optString("summary").trim(),
                totalTime = o.optString("total_time").trim(),
                servings = o.optString("servings").trim(),
                uses = strings(o.optJSONArray("uses")),
                alsoNeed = strings(o.optJSONArray("also_need")),
                ingredients = (0 until ingredients.length()).mapNotNull { j ->
                    ingredients.optJSONObject(j)?.let { Ingredient(it.optString("name").trim(), it.optString("quantity").trim(), it.optString("note").trim()) }
                }.filter { it.name.isNotEmpty() },
                steps = strings(o.optJSONArray("steps")),
                tags = strings(o.optJSONArray("tags")),
            )
        }.filter { it.title.isNotEmpty() }
    }

    /** Downloads a recipe page's photo into [dest]. False if it couldn't be had. */
    suspend fun downloadPicture(url: String, dest: java.io.File): Boolean = withContext(Dispatchers.IO) {
        val (pb, _) = requireSignedIn()
        val bytes = runCatching { pb.downloadPicture(url) }.getOrNull() ?: return@withContext false
        dest.parentFile?.mkdirs()
        dest.writeBytes(bytes)
        true
    }

    private fun scheduleRetry() {
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            delay(15_000)
            syncNow()
        }
    }

    // ---- Realtime ----------------------------------------------------------

    private fun connectRealtime() {
        val pb = client ?: return
        if (realtime != null || !foreground) return
        realtime = pb.openRealtime(
            topics = (
                listOf(
                    Collections.LISTS, Collections.ITEMS, Collections.CATEGORIES, Collections.PRODUCTS,
                    HOUSEHOLDS, MEMBERS, SHARES, INVITES,
                ) + listOfNotNull(Collections.RECIPES.takeIf { _recipesOnServer.value })
            )
                .map { "$it/*" },
            handleChange = { requestSync() },
            handleClosed = {
                realtime = null
                if (foreground && client != null) {
                    reconnectJob?.cancel()
                    reconnectJob = scope.launch {
                        delay(5_000)
                        // Something may have changed while we weren't listening.
                        syncNow()
                        connectRealtime()
                    }
                }
            },
        )
    }

    private fun disconnectRealtime() {
        reconnectJob?.cancel()
        realtime?.cancel()
        realtime = null
    }

    companion object {
        private const val HOUSEHOLDS = "households"
        private const val MEMBERS = "household_members"
        private const val SHARES = "list_shares"
        private const val INVITES = "invites"
        private val RECIPE_COLLECTIONS = setOf(Collections.RECIPES, Collections.RECIPE_PHOTOS)

        @Volatile
        private var instance: SyncEngine? = null

        fun get(context: Context): SyncEngine = instance ?: synchronized(this) {
            instance ?: SyncEngine(LarderStore.get(context), SessionStore(context), DealsStore.get(context)).also { instance = it }
        }

        /**
         * "larder.jackpoint.ca" -> "https://larder.jackpoint.ca". Also forgives a pasted admin or API
         * address ("…/_/", "…/api/") by keeping only the scheme and host (and port).
         */
        fun normalizeUrl(input: String): String {
            // Server names are never case-sensitive, and keyboards like to capitalize the first letter.
            var url = input.trim().lowercase(Locale.ROOT)
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
            val schemeEnd = url.indexOf("://") + 3
            val pathStart = url.indexOf('/', schemeEnd)
            return if (pathStart < 0) url else url.substring(0, pathStart)
        }

        /** Emails are stored lowercase, matching how invites are stored. */
        fun normalizeEmail(input: String): String = input.trim().lowercase(Locale.ROOT)
    }
}
