package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import ca.phantomnomad.larderlists.R
import ca.phantomnomad.larderlists.data.LarderData
import ca.phantomnomad.larderlists.data.LarderStore
import ca.phantomnomad.larderlists.data.formatPrice
import ca.phantomnomad.larderlists.domain.Emoji
import ca.phantomnomad.larderlists.domain.nameKey
import ca.phantomnomad.larderlists.ui.theme.larderBarColors
import java.util.Locale

/** One remembered product name, gathered from this phone's notes and the household's saved products. */
private data class Remembered(
    val key: String,
    val name: String,
    val emoji: String,
    val aisle: String?,
    val barcodes: List<String>,
    val lastPrice: String?,
)

/**
 * Everything the app remembers about products: the aisle and emoji this phone uses for a name, and
 * the barcodes and last prices your household has saved. Forgetting one makes the next scan or add
 * treat it as new (handy when a wrong name, aisle or emoji keeps coming back).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RememberedScreen(store: LarderStore, data: LarderData, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var forgetting by remember { mutableStateOf<Remembered?>(null) }

    val all = remember(data.itemMemory, data.iconMemory, data.products, data.categories) {
        val keys = (data.itemMemory.keys + data.iconMemory.keys + data.products.map { it.nameKey }).toSortedSet()
        keys.map { key ->
            val products = data.products.filter { it.nameKey == key }
            val aisle = (data.itemMemory[key] ?: products.firstNotNullOfOrNull { it.categoryId })
                ?.let { id -> data.categories.find { it.id == id } }
            Remembered(
                key = key,
                name = products.firstOrNull()?.name ?: key.replaceFirstChar { it.titlecase(Locale.getDefault()) },
                emoji = data.iconMemory[key] ?: products.firstNotNullOfOrNull { it.icon.takeIf { i -> i.isNotBlank() } }
                    ?: aisle?.let { Emoji.forAisle(it) } ?: "🛒",
                aisle = aisle?.name,
                barcodes = products.mapNotNull { it.code.takeIf { c -> c.isNotBlank() } }.distinct(),
                lastPrice = products.mapNotNull { it.lastPriceCents }.firstOrNull()?.let { formatPrice(it) },
            )
        }.sortedBy { it.name.lowercase(Locale.getDefault()) }
    }
    val shown = remember(all, query) {
        val q = nameKey(query)
        if (q.isEmpty()) all else all.filter { it.key.contains(q) || it.barcodes.any { b -> b.contains(query.trim()) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Remembered products") },
                colors = larderBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).readableWidth()) {
            Text(
                "The aisle, emoji, barcode and last price the app fills in for each product. " +
                    "Forget one to have it looked up fresh next time. Items already on your lists stay as they are.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search by name or barcode") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
                if (shown.isEmpty()) {
                    item(key = "none") {
                        Text(
                            if (all.isEmpty()) "Nothing remembered yet." else "Nothing matches “${query.trim()}”.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
                items(shown, key = { it.key }) { r ->
                    Row(
                        Modifier
                            .cardPiece(CardPiece.SINGLE, MaterialTheme.colorScheme.surfaceContainerLowest)
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EmojiBadge(r.emoji)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.name, style = MaterialTheme.typography.bodyLarge)
                            val details = listOfNotNull(
                                r.aisle ?: "No aisle",
                                r.lastPrice?.let { "last $it" },
                                r.barcodes.takeIf { it.isNotEmpty() }?.joinToString(", "),
                            ).joinToString(" · ")
                            Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { forgetting = r }) { Text("Forget") }
                    }
                }
            }
        }
    }

    forgetting?.let { r ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("Forget ${r.name}?") },
            text = {
                Text(
                    "The next time you scan or add it, it'll be treated as new: its name looked up again, and its " +
                        "aisle and emoji suggested afresh. This also forgets it for everyone in your household" +
                        (if (r.barcodes.isNotEmpty()) ", along with its barcode" else "") +
                        (if (r.lastPrice != null) " and last price" else "") + "."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.forgetRemembered(r.key)
                    forgetting = null
                }) { Text("Forget", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } },
        )
    }
}
