package ca.phantomnomad.larderlists.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.AppSettings
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.defaultHouseholdFor
import ca.phantomnomad.larderlists.data.householdsOf
import ca.phantomnomad.larderlists.sync.ApiException
import ca.phantomnomad.larderlists.sync.PocketBase
import ca.phantomnomad.larderlists.sync.SessionInfo
import ca.phantomnomad.larderlists.sync.SyncEngine
import ca.phantomnomad.larderlists.sync.SyncStatus
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Date

/**
 * Confirms deleting the account with the password, explains what happens to shared things, and
 * shows the result; closing that signs out and clears this phone.
 */
@Composable
private fun DeleteAccountDialog(engine: SyncEngine, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<String?>(null) }

    val finished = done
    if (finished != null) {
        val close = {
            engine.signOut()
            onDismiss()
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Account deleted") },
            text = { Text(finished) },
            confirmButton = { TextButton(onClick = close) { Text("OK") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Delete your account?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "This deletes your account, your personal lists and your remembered products from your " +
                        "server straight away. It can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Shared things stay with the people you share them with: a household you own passes to " +
                        "its longest-standing other member, and lists you made in a shared household stay with it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("Your password") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.isNotEmpty() && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            done = engine.deleteAccount(password)
                        } catch (e: ApiException) {
                            error = e.serverMessage
                        } catch (e: Exception) {
                            error = "Couldn't reach your server. Check your connection and try again."
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(if (busy) "Deleting…" else "Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

/** Which language scanned products are named in, when Open Food Facts has a name in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductLanguageSetting() {
    val context = LocalContext.current
    val settings = remember { AppSettings.get(context) }
    val current by settings.productLanguage.collectAsState()
    val alerts by settings.scanAlerts.collectAsState()
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text("Product names", style = MaterialTheme.typography.titleSmall)
        Text(
            "When you scan a barcode, use the product's name in this language if it has one.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            for ((code, name) in AppSettings.LANGUAGES) {
                FilterChip(
                    selected = current == code,
                    onClick = { settings.setProductLanguage(code) },
                    label = { Text(name) },
                )
            }
        }
        val askRestock by settings.askRestock.collectAsState()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Ask to buy more", style = MaterialTheme.typography.titleSmall)
                Text(
                    "When the last of something on hand is used up, ask whether to put it on a shopping list.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = askRestock, onCheckedChange = { settings.setAskRestock(it) })
        }
        Text("Scan warnings", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
        Text(
            "When a scanned product's name is only in another language, or the barcode isn't known. " +
                "The phone also buzzes, so you feel it on vibrate.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            for (mode in AppSettings.ScanAlerts.entries) {
                FilterChip(
                    selected = alerts == mode,
                    onClick = { settings.setScanAlerts(mode) },
                    label = { Text(mode.label) },
                )
            }
        }
    }
}

/** Text size and keeping the screen on: mostly for a tablet on the fridge or the wall. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DisplaySettings() {
    val context = LocalContext.current
    val settings = remember { AppSettings.get(context) }
    val scale by settings.textScale.collectAsState()
    val screenOn by settings.keepScreenOn.collectAsState()
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text("Text size", style = MaterialTheme.typography.titleSmall)
        Text(
            "Bigger text in Larder Lists only, on top of this device's own font size. Handy on a tablet " +
                "you read from across the room.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            for ((value, label) in AppSettings.TEXT_SCALES) {
                FilterChip(
                    selected = scale == value,
                    onClick = { settings.setTextScale(value) },
                    label = { Text(label) },
                )
            }
        }
        Text("Keep screen on", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
        Text(
            "Stops the screen going dark while Larder Lists is open. \"While charging\" suits a tablet " +
                "that's plugged in on the wall.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            for (mode in AppSettings.ScreenOn.entries) {
                FilterChip(
                    selected = screenOn == mode,
                    onClick = { settings.setKeepScreenOn(mode) },
                    label = { Text(mode.label) },
                )
            }
        }
    }
}

/** The privacy policy: your server's copy when signed in (with its contact), else the one on GitHub. */
@Composable
private fun PrivacyLink(engine: SyncEngine) {
    val session by engine.session.collectAsState()
    val uriHandler = LocalUriHandler.current
    val url = session?.serverUrl?.trimEnd('/')?.takeIf { it.isNotBlank() }?.let { "$it/privacy" }
        ?: "https://github.com/ThreeHundredBaud/larder-lists/blob/main/docs/PRIVACY.md"
    TextButton(
        onClick = { runCatching { uriHandler.openUri(url) } },
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
    ) { Text("Privacy policy") }
}

/** "Larder Lists 0.5.7 (14)", so you can tell which build is on the phone. */
@Composable
private fun AppVersion() {
    val context = LocalContext.current
    val text = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)
            "Larder Lists ${info.versionName} ($code)"
        }.getOrDefault("Larder Lists")
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    engine: SyncEngine,
    data: LarderData,
    onBack: () -> Unit,
    onOpenHousehold: (String) -> Unit,
    onOpenRemembered: () -> Unit = {},
) {
    val session by engine.session.collectAsState()
    val status by engine.status.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Account") },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val current = session
            if (current == null) {
                SignInForm(engine)
            } else {
                SignedInPanel(engine, current, status, pending = data.outbox.size)
                HouseholdsSection(engine, data, current.userId, onOpenHousehold)
            }
            ProductLanguageSetting()
            DisplaySettings()
            OutlinedButton(onClick = onOpenRemembered, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text("Remembered products…")
            }
            PrivacyLink(engine)
            AppVersion()
        }
    }
}

@Composable
private fun SignInForm(engine: SyncEngine) {
    var creating by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf(engine.lastServerUrl?.removePrefix("https://").orEmpty()) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Text(if (creating) "Create an account" else "Sign in to sync", style = MaterialTheme.typography.titleLarge)
    Text(
        "Your lists sync through your own Larder Lists server, so family members can share them.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    OutlinedTextField(
        value = server,
        onValueChange = { server = it; error = null },
        label = { Text("Server") },
        placeholder = { Text("larder.example.com") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    if (creating) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; error = null },
            label = { Text("Your name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedTextField(
        value = email,
        onValueChange = { email = it; error = null },
        label = { Text("Email") },
        placeholder = { Text("name@example.com") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Email,
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
        ),
        // Tell password managers this is the sign-in name, so they fill here and not the server field.
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentType = ContentType.Username },
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it; error = null },
        label = { Text("Password") },
        supportingText = if (creating) ({ Text("At least 8 characters") }) else null,
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentType = if (creating) ContentType.NewPassword else ContentType.Password },
    )

    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

    Button(
        onClick = {
            error = when {
                server.isBlank() -> "Enter your server address."
                creating && name.isBlank() -> "Enter your name."
                email.isBlank() -> "Enter your email."
                password.length < 8 -> "Your password needs at least 8 characters."
                else -> null
            }
            if (error == null && !busy) {
                busy = true
                scope.launch {
                    try {
                        if (creating) engine.createAccount(server, name, email, password)
                        else engine.signIn(server, email, password)
                    } catch (e: ApiException) {
                        error = describe(e, creating)
                    } catch (e: Exception) {
                        error = if (PocketBase.isOffline(e)) {
                            "Couldn't reach the server. Check the address and your connection."
                        } else {
                            e.message ?: "Something went wrong."
                        }
                    }
                    busy = false
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            when {
                busy -> "One moment…"
                creating -> "Create account"
                else -> "Sign in"
            }
        )
    }
    TextButton(onClick = { creating = !creating; error = null }) {
        Text(if (creating) "I already have an account" else "Create an account")
    }
    Text(
        "Lists already on this phone are added to your account when you sign in.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun HouseholdsSection(engine: SyncEngine, data: LarderData, me: String, onOpen: (String) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    val mine = data.householdsOf(me)
    val session by engine.session.collectAsState()
    val defaultId = data.defaultHouseholdFor(me, session?.defaultHouseholdId)

    Spacer(Modifier.height(16.dp))
    Text("Households", style = MaterialTheme.typography.titleMedium)
    if (mine.isEmpty()) {
        Text(
            "A household shares all its lists and aisles with everyone in it, like your family.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    for (household in mine) {
        val people = data.members.count { it.householdId == household.id }
        val lists = data.lists.count { it.householdId == household.id }
        Row(
            Modifier
                .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
                .fillMaxWidth()
                .clickable { onOpen(household.id) }
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmojiBadge("🏡", size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    household.name + if (mine.size > 1 && household.id == defaultId) "  ⭐" else "",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "$people ${if (people == 1) "person" else "people"} · $lists ${if (lists == 1) "list" else "lists"}" +
                        if (mine.size > 1 && household.id == defaultId) " · Default" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    OutlinedButton(onClick = { creating = true }, modifier = Modifier.fillMaxWidth()) { Text("Create a household") }

    if (creating) CreateHouseholdDialog(engine, onDismiss = { creating = false })
}

/** Turns a PocketBase error into a sentence. */
private fun describe(e: ApiException, creating: Boolean): String {
    if (!creating && e.status == 400) return "That email and password don't match an account on this server."
    if (e.status == 404 || e.status == 405) {
        return "That address doesn't look like a Larder Lists server. Enter just the server name, like larder.example.com."
    }
    // Validation errors look like {"data": {"email": {"message": "Value must be unique."}}}
    val fields = runCatching { JSONObject(e.body).optJSONObject("data") }.getOrNull()
    if (fields != null && fields.length() > 0) {
        return fields.keys().asSequence().joinToString(" ") { key ->
            val message = fields.optJSONObject(key)?.optString("message").orEmpty()
            when {
                key == "email" && message.contains("unique", ignoreCase = true) -> "There's already an account with that email."
                else -> "${key.replaceFirstChar { it.uppercase() }}: $message"
            }
        }
    }
    return e.serverMessage
}

@Composable
private fun SignedInPanel(engine: SyncEngine, session: SessionInfo, status: SyncStatus, pending: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmSignOut by remember { mutableStateOf(false) }
    var verifyNote by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }

    Text(session.name.ifBlank { session.email }, style = MaterialTheme.typography.titleLarge)
    Text(session.email, style = MaterialTheme.typography.bodyMedium)
    Text(
        session.serverUrl.removePrefix("https://"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (!session.verified) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Verify your email", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Invitations to households and shared lists reach you once your email is verified. Click the link in the verification email, or if none arrives, ask whoever runs your server to verify you.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                verifyNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = {
                    scope.launch {
                        verifyNote = try {
                            engine.resendVerification()
                            "Sent. Check your inbox (and spam folder)."
                        } catch (e: Exception) {
                            "Couldn't send it. This server may not send email; ask whoever runs it to verify you."
                        }
                    }
                }) { Text("Send the email again") }
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    val statusText = when (status) {
        SyncStatus.Syncing -> "Syncing…"
        is SyncStatus.Synced -> if (status.at == 0L) "Not synced yet" else
            "Synced at " + DateFormat.getTimeFormat(context).format(Date(status.at))
        is SyncStatus.Offline -> "Offline. " + if (status.pending > 0) "${status.pending} changes waiting to send." else "Will sync when you're back online."
        is SyncStatus.Problem -> "Sync problem: ${status.message}"
        SyncStatus.NeedsSignIn -> "Your sign-in has expired. Sign out, then sign in again."
        SyncStatus.SignedOut -> ""
    }
    Text(statusText, style = MaterialTheme.typography.bodyMedium)

    OutlinedButton(onClick = { engine.requestSync() }, modifier = Modifier.fillMaxWidth()) { Text("Sync now") }
    Button(onClick = { confirmSignOut = true }, modifier = Modifier.fillMaxWidth()) { Text("Sign out") }
    TextButton(onClick = { deleting = true }, modifier = Modifier.fillMaxWidth()) {
        Text("Delete my account", color = MaterialTheme.colorScheme.error)
    }

    if (deleting) {
        DeleteAccountDialog(engine, onDismiss = { deleting = false })
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = {
                Text(
                    (if (pending > 0) "$pending changes haven't reached the server yet and will be lost. " else "") +
                        "Your lists will be removed from this phone. They stay on your server."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    engine.signOut()
                }) { Text("Sign out", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}
