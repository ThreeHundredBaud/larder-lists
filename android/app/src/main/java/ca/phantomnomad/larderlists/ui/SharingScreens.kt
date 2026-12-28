package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.defaultHouseholdFor
import ca.phantomnomad.larderlists.data.householdsOf
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.data.prettyPostal
import ca.phantomnomad.larderlists.sync.ApiException
import ca.phantomnomad.larderlists.sync.PocketBase
import ca.phantomnomad.larderlists.sync.SyncEngine
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// ---- Shared pieces ---------------------------------------------------------

/** Runs a server action, turning failures into a sentence for [onError]. */
fun CoroutineScope.runAction(
    onBusy: (Boolean) -> Unit,
    onError: (String?) -> Unit,
    onDone: () -> Unit = {},
    action: suspend () -> Unit,
) {
    launch {
        onBusy(true)
        onError(null)
        try {
            action()
            onDone()
        } catch (e: ApiException) {
            onError(e.serverMessage)
        } catch (e: Exception) {
            onError(
                if (PocketBase.isOffline(e)) "You're offline. Try again when you have a connection."
                else e.message ?: "Something went wrong."
            )
        }
        onBusy(false)
    }
}

/** A person (or pending invite) in a list of people, with an optional remove button. */
@Composable
private fun PersonRow(title: String, subtitle: String?, onRemove: (() -> Unit)?, removeLabel: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiBadge(title.firstOrNull()?.uppercase() ?: "?", size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "$removeLabel $title")
            }
        }
    }
}

/** Email box with an Invite button. */
@Composable
private fun InviteField(enabled: Boolean, onInvite: (String) -> Unit) {
    var email by remember { mutableStateOf("") }
    fun send() {
        if (email.isNotBlank()) {
            onInvite(email)
            email = ""
        }
    }
    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        label = { Text("Invite by email") },
        placeholder = { Text("name@example.com") },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Email,
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Send,
        ),
        keyboardActions = KeyboardActions(onSend = { send() }),
        trailingIcon = { TextButton(onClick = { send() }, enabled = enabled) { Text("Invite") } },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp),
    )
}

private const val INVITE_NOTE =
    "Invited. They'll join once they've signed up and their email is verified."

// ---- Household screen ------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen(engine: SyncEngine, data: LarderData, householdId: String, onBack: () -> Unit) {
    val session by engine.session.collectAsState()
    val me = session?.userId
    val household = data.households.find { it.id == householdId }
    if (household == null) {
        // Deleted, or we were removed: go back.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val isOwner = household.ownerId == me
    val members = data.members.filter { it.householdId == householdId }.sortedBy { if (it.role == "owner") 0 else 1 }
    val invites = data.invites.filter { it.householdId == householdId }
    val listCount = data.lists.count { it.householdId == householdId }
    val myMembership = members.find { it.userId == me }
    val isDefault = data.defaultHouseholdFor(me, session?.defaultHouseholdId) == householdId
    val householdCount = data.householdsOf(me).size

    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var editingFlyers by remember { mutableStateOf(false) }
    val flyerSettings by engine.flyers.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(household.name) },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                actions = {
                    if (isOwner) TextButton(onClick = { renaming = true }) {
                        Text("Rename", color = MaterialTheme.colorScheme.onPrimary)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .readableWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "Everyone here sees the household's $listCount ${if (listCount == 1) "list" else "lists"} and shares its aisles.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (myMembership != null && householdCount > 1) {
                if (isDefault) {
                    Text(
                        "⭐ Your default household: new lists and recipes go here unless you choose otherwise, and its store fliers are the ones you see.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else {
                    OutlinedButton(
                        onClick = { scope.runAction({ busy = it }, { error = it }) { engine.setDefaultHousehold(householdId) } },
                        enabled = !busy,
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text("⭐ Make this my default household") }
                }
            }

            SectionTitle("People")
            for (member in members) {
                val subtitle = listOfNotNull(
                    if (member.userId == me) "You" else null,
                    if (member.role == "owner") "Owner" else null,
                    member.email.takeIf { it.isNotBlank() && it != member.displayName },
                ).joinToString(" · ").ifBlank { null }
                PersonRow(
                    title = member.displayName,
                    subtitle = subtitle,
                    removeLabel = "Remove",
                    onRemove = if (isOwner && member.userId != me) ({
                        scope.runAction({ busy = it }, { error = it }) { engine.removeMember(member.id) }
                    }) else null,
                )
            }
            for (invite in invites) {
                PersonRow(
                    title = invite.email,
                    subtitle = INVITE_NOTE,
                    removeLabel = "Cancel invite for",
                    onRemove = if (isOwner) ({
                        scope.runAction({ busy = it }, { error = it }) { engine.cancelInvite(invite.id) }
                    }) else null,
                )
            }

            if (isOwner) {
                Spacer(Modifier.padding(4.dp))
                InviteField(enabled = !busy) { email ->
                    scope.runAction({ busy = it }, { error = it }) { engine.invite(email, householdId, null) }
                }
            }

            if (flyerSettings.on) {
                SectionTitle("Store fliers")
                val postal = household.postalCode.ifBlank { flyerSettings.defaultPostal }
                val stores = household.flyerStores.ifBlank { flyerSettings.defaultStores }
                Text(
                    if (postal.isBlank()) "📍 No area chosen yet" else "📍 Near ${prettyPostal(postal)}" +
                        if (household.postalCode.isBlank()) " (the server's area)" else "",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "🏪 ${storesLabel(stores)}" + if (household.flyerStores.isBlank()) " (the server's choice)" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isOwner) {
                    OutlinedButton(onClick = { editingFlyers = true }, enabled = !busy, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Change area or stores")
                    }
                } else {
                    Text(
                        "The household's owner can change these.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }

            Spacer(Modifier.padding(12.dp))
            if (isOwner) {
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Delete household") }
            } else if (myMembership != null) {
                OutlinedButton(onClick = { confirmLeave = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Leave household")
                }
            }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(household.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename household") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    renaming = false
                    if (name.isNotBlank()) {
                        scope.runAction({ busy = it }, { error = it }) { engine.renameHousehold(householdId, name) }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }

    if (editingFlyers) {
        FlyerAreaDialog(
            postalCode = household.postalCode,
            stores = household.flyerStores,
            defaultPostal = flyerSettings.defaultPostal,
            onDismiss = { editingFlyers = false },
            onSave = { postal, chosen ->
                editingFlyers = false
                scope.runAction({ busy = it }, { error = it }) { engine.setHouseholdFlyers(householdId, postal, chosen) }
            },
        )
    }

    if (confirmLeave && myMembership != null) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave ${household.name}?") },
            text = { Text("You'll stop seeing its lists. Someone in the household can invite you back.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    scope.runAction({ busy = it }, { error = it }, onDone = onBack) { engine.removeMember(myMembership.id) }
                }) { Text("Leave", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${household.name}?") },
            text = {
                Text(
                    "This deletes the household's $listCount ${if (listCount == 1) "list" else "lists"} and its aisles " +
                        "for everyone in it. It can't be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.runAction({ busy = it }, { error = it }, onDone = onBack) { engine.deleteHousehold(householdId) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

// ---- Store fliers -----------------------------------------------------------

/** "Grocery stores", "All stores" or "Only Walmart, Co-op", for a choice of stores. */
private fun storesLabel(stores: String): String {
    val parts = stores.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    return when {
        parts.any { it.equals("all", ignoreCase = true) || it == "*" } -> "All stores"
        parts.none { !it.equals("grocery", ignoreCase = true) } -> "Grocery stores"
        else -> "Only " + parts.filterNot { it.equals("grocery", ignoreCase = true) }.joinToString(", ")
    }
}

private enum class StoreChoice { DEFAULT, GROCERY, ALL, ONLY }

/** The household owner's choice of postal code and stores for its fliers. */
@Composable
private fun FlyerAreaDialog(
    postalCode: String,
    stores: String,
    defaultPostal: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var postal by remember { mutableStateOf(prettyPostal(postalCode)) }
    val startChoice = when {
        stores.isBlank() -> StoreChoice.DEFAULT
        stores.trim().equals("grocery", ignoreCase = true) -> StoreChoice.GROCERY
        stores.split(',').any { it.trim().equals("all", ignoreCase = true) } -> StoreChoice.ALL
        else -> StoreChoice.ONLY
    }
    var choice by remember { mutableStateOf(startChoice) }
    var names by remember { mutableStateOf(if (startChoice == StoreChoice.ONLY) stores else "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Store fliers") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = postal,
                    onValueChange = { postal = it.uppercase() },
                    label = { Text("Postal code") },
                    placeholder = { Text(if (defaultPostal.isBlank()) "T9W 1B8" else prettyPostal(defaultPostal)) },
                    supportingText = {
                        Text(
                            if (defaultPostal.isBlank()) "Fliers from stores near here."
                            else "Leave it empty to use the server's area (${prettyPostal(defaultPostal)})."
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Which stores", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                val options = listOf(
                    StoreChoice.DEFAULT to "The server's choice",
                    StoreChoice.GROCERY to "Grocery stores",
                    StoreChoice.ALL to "All stores (pet, hardware, drug stores…)",
                    StoreChoice.ONLY to "Only these stores:",
                )
                for ((option, label) in options) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = choice == option, onClick = { choice = option }, role = Role.RadioButton)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == option, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(label)
                    }
                }
                if (choice == StoreChoice.ONLY) {
                    OutlinedTextField(
                        value = names,
                        onValueChange = { names = it },
                        placeholder = { Text("Walmart, Co-op, PetSmart") },
                        supportingText = { Text("Separate with commas. Part of a name is enough.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val chosen = when (choice) {
                        StoreChoice.DEFAULT -> ""
                        StoreChoice.GROCERY -> "grocery"
                        StoreChoice.ALL -> "all"
                        StoreChoice.ONLY -> names.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
                    }
                    onSave(postal.replace(" ", ""), chosen)
                },
                enabled = choice != StoreChoice.ONLY || names.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---- Create household ------------------------------------------------------

@Composable
fun CreateHouseholdDialog(engine: SyncEngine, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create a household") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Everyone in a household shares its lists and aisles. You can invite people next.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    placeholder = { Text("Home") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isNotBlank() && !busy) {
                        scope.runAction({ busy = it }, { error = it }, onDone = onDismiss) { engine.createHousehold(name) }
                    }
                },
            ) { Text(if (busy) "One moment…" else "Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---- Share a list ----------------------------------------------------------

/**
 * The Share box for a list: which household it belongs to, and who else it's shared with.
 * Only the list's owner can change these; everyone else sees who has it.
 */
@Composable
fun ShareListDialog(engine: SyncEngine, data: LarderData, list: ShoppingList, onDismiss: () -> Unit) {
    val session by engine.session.collectAsState()
    val me = session?.userId
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val isOwner = me != null && list.ownerId == me
    val myHouseholds = data.households.filter { h -> data.members.any { it.householdId == h.id && it.userId == me } }
    val shares = data.shares.filter { it.listId == list.id }
    val invites = data.invites.filter { it.listId == list.id }
    val currentHousehold = data.households.find { it.id == list.householdId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share ${list.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (session == null) {
                    Text("Sign in (from the person icon on the main screen) to share lists with your family.")
                    return@Column
                }

                SectionTitle("Household")
                if (isOwner) {
                    val options = listOf<Pair<String?, String>>(null to "Just me") + myHouseholds.map { it.id to it.name }
                    for ((id, label) in options) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = list.householdId == id,
                                    enabled = !busy,
                                    role = Role.RadioButton,
                                    onClick = {
                                        if (list.householdId != id) {
                                            scope.runAction({ busy = it }, { error = it }) { engine.moveList(list.id, id) }
                                        }
                                    },
                                )
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = list.householdId == id, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                    if (myHouseholds.isEmpty()) {
                        Text(
                            "Create a household from your account page to share all your lists with your family.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        currentHousehold?.let { "In ${it.name}." } ?: "Shared with you by its owner.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                SectionTitle("Also shared with")
                if (shares.isEmpty() && invites.isEmpty()) {
                    Text(
                        "No one else.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for (share in shares) {
                    PersonRow(
                        title = share.displayName,
                        subtitle = if (share.userId == me) "You" else share.email.takeIf { it != share.displayName },
                        removeLabel = "Stop sharing with",
                        onRemove = if (isOwner || share.userId == me) ({
                            scope.runAction({ busy = it }, { error = it }) { engine.removeShare(share.id) }
                        }) else null,
                    )
                }
                for (invite in invites) {
                    PersonRow(
                        title = invite.email,
                        subtitle = INVITE_NOTE,
                        removeLabel = "Cancel invite for",
                        onRemove = if (isOwner) ({
                            scope.runAction({ busy = it }, { error = it }) { engine.cancelInvite(invite.id) }
                        }) else null,
                    )
                }
                if (isOwner) {
                    Spacer(Modifier.padding(4.dp))
                    InviteField(enabled = !busy) { email ->
                        scope.runAction({ busy = it }, { error = it }) { engine.invite(email, null, list.id) }
                    }
                }

                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
