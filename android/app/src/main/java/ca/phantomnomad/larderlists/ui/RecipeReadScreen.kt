package ca.phantomnomad.larderlists.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Base64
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.Recipe
import ca.phantomnomad.larderlists.data.RecipePhotos
import ca.phantomnomad.larderlists.sync.ApiException
import ca.phantomnomad.larderlists.sync.SyncEngine
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.SocketTimeoutException

/** Something shared into Larder Lists from another app, for Claude to read. */
data class SharedRecipe(
    val url: String? = null,
    val text: String? = null,
    val pages: List<Uri> = emptyList(),
    val pdf: Uri? = null,
)

/** Most book pages one recipe can be read from. */
private const val MAX_PAGES = 8

/** Biggest PDF sent to be read. */
private const val MAX_READ_PDF_BYTES = 7 * 1024 * 1024

private val UrlPattern = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

/** The first web address in some shared text, if it has one. */
fun firstUrlIn(text: String): String? = UrlPattern.find(text)?.value?.trimEnd('.', ',', ')', ']', '!', '?')

/**
 * "Fill in with Claude": reads a recipe from a web page, photos of book pages (in order, across as
 * many pages as it takes), a PDF or pasted text. [onRead] gets the recipe, unsaved, and a photo for
 * it (a web page's own photo), to open in the recipe form.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipeReadScreen(
    engine: SyncEngine,
    shared: SharedRecipe?,
    onBack: () -> Unit,
    onRead: (Recipe, Uri?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val available by engine.recipeRead.collectAsState()
    val session by engine.session.collectAsState()

    var url by remember { mutableStateOf(shared?.url.orEmpty()) }
    var text by remember { mutableStateOf(shared?.text.orEmpty()) }
    var showText by remember { mutableStateOf(!shared?.text.isNullOrBlank()) }
    val pages = remember { mutableStateListOf<Uri>().apply { shared?.pages?.take(MAX_PAGES)?.let { addAll(it) } } }
    var reading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // More than one recipe came back: the person picks one.
    var choices by remember { mutableStateOf<List<Recipe>>(emptyList()) }
    var choicePhoto by remember { mutableStateOf<String?>(null) }

    fun finish(recipe: Recipe, imageUrl: String?) {
        scope.launch {
            val photo: Uri? = if (imageUrl.isNullOrBlank()) null else {
                val file = File(File(context.cacheDir, "pages"), "web-${System.currentTimeMillis()}.jpg")
                if (runCatching { engine.downloadPicture(imageUrl, file) }.getOrDefault(false)) Uri.fromFile(file) else null
            }
            reading = false
            onRead(recipe, photo)
        }
    }

    fun read(what: suspend () -> SyncEngine.ReadRecipes) {
        reading = true
        error = null
        scope.launch {
            try {
                val result = what()
                when (result.recipes.size) {
                    0 -> {
                        reading = false
                        error = "Claude didn't find a recipe in that. Check it's the right page, or try clearer photos."
                    }
                    1 -> finish(result.recipes.first(), result.imageUrl)
                    else -> {
                        reading = false
                        choicePhoto = result.imageUrl
                        choices = result.recipes
                    }
                }
            } catch (e: ApiException) {
                reading = false
                error = e.serverMessage
            } catch (e: SocketTimeoutException) {
                reading = false
                error = "Claude took too long to answer. Try again, or try fewer pages at a time."
            } catch (e: Exception) {
                reading = false
                error = if (ca.phantomnomad.larderlists.sync.PocketBase.isOffline(e)) {
                    "You're offline. Try again when you have a connection."
                } else e.message ?: "Something went wrong."
            }
        }
    }

    fun readUrl() {
        val address = firstUrlIn(url) ?: url.trim().takeIf { it.isNotEmpty() }?.let { "https://$it" }
        if (address == null) {
            error = "Type or paste the recipe's web address."
            return
        }
        read { engine.readRecipe(url = address) }
    }

    fun readPages() {
        val chosen = pages.toList()
        read {
            val encoded = withContext(Dispatchers.IO) { chosen.map { RecipePhotos.encodeForReading(context, it) } }
            engine.readRecipe(pagesBase64 = encoded)
        }
    }

    fun readPdf(uri: Uri) {
        read {
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
                ?: throw IllegalStateException("Couldn't open that file.")
            if (bytes.size > MAX_READ_PDF_BYTES) throw IllegalStateException("That PDF is too big (over 7 MB). Try one with just the recipe.")
            engine.readRecipe(pdfBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
    }

    // Taking photos of book pages: each one goes to a new file the camera app writes into.
    var pendingShot by remember { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val shot = pendingShot
        pendingShot = null
        if (ok && shot != null && pages.size < MAX_PAGES) pages.add(shot)
    }
    fun launchCamera() {
        val dir = File(context.cacheDir, "pages").apply { mkdirs() }
        val file = File(dir, "page-${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        pendingShot = uri
        runCatching { takePicture.launch(uri) }.onFailure {
            pendingShot = null
            error = "Couldn't open the camera."
        }
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else error = "Larder Lists needs the camera to photograph pages. You can choose pictures instead."
    }
    fun takePagePhoto() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) launchCamera() else askCamera.launch(Manifest.permission.CAMERA)
    }
    val pickPictures = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PAGES)) { uris ->
        pages.addAll(uris.take(MAX_PAGES - pages.size))
    }
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readPdf(uri)
    }

    // A web page or PDF shared into the app is read straight away; shared photos wait, in case
    // the recipe carries on onto another page.
    LaunchedEffect(Unit) {
        // Page photos and web photos from earlier readings aren't needed after a day.
        withContext(Dispatchers.IO) {
            val dayAgo = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            File(context.cacheDir, "pages").listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
        }
        if (available && session != null) when {
            shared?.pdf != null -> readPdf(shared.pdf)
            !shared?.url.isNullOrBlank() -> readUrl()
            !shared?.text.isNullOrBlank() -> read { engine.readRecipe(text = shared!!.text) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Fill in with Claude") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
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
                .verticalScroll(rememberScrollState())
                .readableWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                session == null -> Explain(
                    "Sign in first",
                    "Claude reads recipes through your Larder server, so you need to be signed in. Go to Account to sign in.",
                )
                !available -> Explain(
                    "Not set up on your server",
                    "Reading recipes with Claude needs your Larder server to have an Anthropic API key, and a recent " +
                        "server update. Ask whoever runs your server.",
                )
                reading -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text("Claude is reading the recipe…", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "This can take a minute, longer for several pages.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                choices.isNotEmpty() -> {
                    Text("Claude found ${choices.size} recipes", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Pick one to check and save. You can come back for the others.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    for ((i, r) in choices.withIndex()) {
                        Row(
                            Modifier
                                .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
                                .fillMaxWidth()
                                .clickable {
                                    reading = true
                                    // A page's photo belongs to its main recipe, which comes first.
                                    finish(r, choicePhoto.takeIf { i == 0 })
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            EmojiBadge(r.icon.ifBlank { "🍲" }, size = 40.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(r.title.ifBlank { "Untitled recipe" }, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${r.ingredients.size} ingredients · ${r.steps.size} steps",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    TextButton(onClick = { choices = emptyList() }) { Text("Read something else") }
                }
                else -> {
                    Text(
                        "Claude reads the recipe and fills in the form. You check it, add a photo if you like, and save.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    error?.let {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                            Text(it, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(12.dp))
                        }
                    }

                    SectionTitle("🌐  From a web page")
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        placeholder = { Text("https://…") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { readUrl() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { readUrl() }, enabled = url.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Read the page")
                    }
                    Hint("Or share a page from your browser to Larder Lists.")

                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    SectionTitle("📷  From a book")
                    Hint("Photograph each page in order. A recipe can run over several pages (up to $MAX_PAGES).")
                    if (pages.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            pages.forEachIndexed { i, uri ->
                                PageThumb(number = i + 1, uri = uri, onRemove = { pages.removeAt(i) })
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { takePagePhoto() }, enabled = pages.size < MAX_PAGES) {
                            Text(if (pages.isEmpty()) "Take a photo" else "Take next page")
                        }
                        OutlinedButton(
                            onClick = { pickPictures.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = pages.size < MAX_PAGES,
                        ) { Text("Choose pictures") }
                    }
                    if (pages.isNotEmpty()) {
                        Button(onClick = { readPages() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (pages.size == 1) "Read this page" else "Read these ${pages.size} pages")
                        }
                    }

                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    SectionTitle("📄  From a PDF or text")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pickPdf.launch(arrayOf("application/pdf")) }) { Text("Choose a PDF") }
                        OutlinedButton(onClick = { showText = !showText }) { Text("Paste text") }
                    }
                    if (showText) {
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            placeholder = { Text("Paste the recipe here") },
                            minLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { read { engine.readRecipe(text = text) } },
                            enabled = text.isNotBlank(),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Read the text") }
                    }
                    Spacer(Modifier.height(16.dp))
                    Hint("What you choose is sent through your Larder server to Anthropic's Claude to be read.")
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Explain(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        EmojiBadge("📖", size = 64.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A numbered page photo, with a button to take it out. */
@Composable
private fun PageThumb(number: Int, uri: Uri, onRemove: () -> Unit) {
    val bitmap = rememberPickedPhoto(uri, targetPx = 300)
    Box(Modifier.size(width = 84.dp, height = 112.dp)) {
        if (bitmap != null) {
            Image(
                bitmap,
                contentDescription = "Page $number",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
            )
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxSize()) {}
        }
        Surface(
            color = MaterialTheme.colorScheme.primary,
            shape = CircleShape,
            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
        ) {
            Text(
                "$number",
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            shape = CircleShape,
            modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(28.dp).clickable(onClick = onRemove),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove page $number", modifier = Modifier.size(16.dp))
            }
        }
    }
}
