package ca.phantomnomad.larderlists.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import ca.phantomnomad.larderlists.domain.NameLanguage
import ca.phantomnomad.larderlists.domain.PackSize
import java.util.concurrent.TimeUnit

/** What Open Food Facts knows about a barcode. */
data class FoundProduct(
    val name: String,
    val brand: String,
    /** Its Open Food Facts categories, like "en:dairies", "en:cheeses" (general first). */
    val categories: List<String> = emptyList(),
    /** False when the name isn't in the language you chose (only another language's name was there). */
    val inYourLanguage: Boolean = true,
    /** An English description from its categories ("Cheddar cheeses"), offered when the name isn't in English. */
    val suggestion: String? = null,
    /** The language the name is in, by name ("French", "Spanish"), when it isn't yours and it's known. */
    val nameLanguage: String? = null,
    /** How many in a package, from its quantity ("18 eggs") or name; null when it doesn't say. */
    val packSize: Int? = null,
)

/** The answer to a barcode lookup. */
sealed interface Lookup {
    data class Found(val product: FoundProduct) : Lookup
    /** Open Food Facts doesn't have this barcode (or has no name for it). */
    data object NotFound : Lookup
    /** No connection, or Open Food Facts didn't answer. */
    data object Failed : Lookup
}

/**
 * Looks up barcodes in Open Food Facts (openfoodfacts.org), a free, open database of food products.
 * Only the barcode number is sent.
 */
object OpenFoodFacts {
    private const val USER_AGENT = "LarderLists/0.6 (https://github.com/ThreeHundredBaud/larder-lists)"

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    /** The product, or null when it isn't known or there's no connection. */
    suspend fun lookup(code: String, language: String = "en"): FoundProduct? =
        (find(code, language) as? Lookup.Found)?.product

    /**
     * The product's name in [language] ("en", "fr") when Open Food Facts has one, otherwise the name
     * it does have (nothing is translated), marked as not in your language.
     */
    suspend fun find(code: String, language: String = "en"): Lookup = withContext(Dispatchers.IO) {
        if (code.isBlank() || !code.all { it.isDigit() }) return@withContext Lookup.NotFound
        val lang = language.lowercase().filter { it in 'a'..'z' }.take(3).ifEmpty { "en" }
        val fields = listOf(
            "lang", "product_name", "product_name_$lang", "generic_name_$lang", "abbreviated_product_name_$lang",
            "product_name_en", "product_name_fr", "brands", "categories_tags", "quantity",
        ).distinct().joinToString(",")
        val request = Request.Builder()
            .url("https://world.openfoodfacts.org/api/v2/product/$code.json?fields=$fields")
            .header("User-Agent", USER_AGENT)
            .build()
        try {
            http.newCall(request).execute().use { response ->
                // Open Food Facts answers 404 for a barcode it doesn't have.
                if (response.code == 404) return@use Lookup.NotFound
                if (!response.isSuccessful) return@use Lookup.Failed
                val json = JSONObject(response.body?.string().orEmpty())
                if (json.optInt("status", 0) != 1) return@use Lookup.NotFound
                val product = json.optJSONObject("product") ?: return@use Lookup.NotFound
                // "product_name" is in the product's own main language ("lang"), which for many
                // Canadian products is French. So: the name in your language first, then the main
                // name if that's already your language, then a short or general name in your
                // language ("Pie filling"), and only then whatever name there is.
                val mainIsMine = product.optString("lang").equals(lang, ignoreCase = true)
                val choices = listOfNotNull(
                    "product_name_$lang" to true,
                    ("product_name" to true).takeIf { mainIsMine },
                    "abbreviated_product_name_$lang" to true,
                    "generic_name_$lang" to true,
                    "product_name" to false,
                    "product_name_en" to (lang == "en"),
                    "product_name_fr" to (lang == "fr"),
                )
                val (field, name, mine) = choices
                    .map { (field, isMine) -> Triple(field, product.optString(field).trim(), isMine) }
                    .firstOrNull { it.second.isNotEmpty() }
                    ?: return@use Lookup.NotFound
                val tags = product.optJSONArray("categories_tags")
                val categories = (0 until (tags?.length() ?: 0)).map { tags!!.optString(it) }.filter { it.isNotBlank() }
                // A French name filed as the English one still counts as not English.
                val inYourLanguage = mine && !NameLanguage.looksWrong(name, lang)
                Lookup.Found(
                    FoundProduct(
                        name = name,
                        brand = product.optString("brands").substringBefore(',').trim(),
                        categories = categories,
                        packSize = PackSize.read(product.optString("quantity"), name),
                        inYourLanguage = inYourLanguage,
                        suggestion = if (inYourLanguage || lang != "en") null else englishCategory(categories),
                        nameLanguage = if (inYourLanguage) null else when (field) {
                            "product_name_en" -> null // filed as English but doesn't look it: unknown
                            "product_name_fr" -> "French"
                            else -> NameLanguage.languageName(product.optString("lang")).takeIf { !mine }
                        },
                    )
                )
            }
        } catch (_: Exception) {
            Lookup.Failed
        }
    }

    /** The most specific English category, as words: "en:cheddar-cheeses" becomes "Cheddar cheeses". */
    private fun englishCategory(categories: List<String>): String? =
        categories.lastOrNull { it.startsWith("en:") }
            ?.removePrefix("en:")
            ?.replace('-', ' ')
            ?.trim()
            ?.replaceFirstChar { it.uppercase() }
            ?.takeIf { it.length in 3..60 }
}
