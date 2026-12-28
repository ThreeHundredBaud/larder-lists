package ca.phantomnomad.larderlists.domain

import android.content.Context

/**
 * Produce codes (PLU): the 4- or 5-digit numbers on fruit and vegetable stickers, from the IFPS
 * list in assets/plu.tsv (made by tools/make_plu.py). 4011 is yellow bananas; a 9 in front (94011)
 * means organic.
 */
object Plu {
    /** What a produce code means. [name] is blank when the store decides (a "retailer assigned" code for any item). */
    data class Entry(
        val code: String,
        val name: String,
        /** Variety and size, like "Yellow (includes Cavendish)". */
        val detail: String,
        val category: String,
        /** The store assigns this code itself: it might be a particular variety there. */
        val retailerAssigned: Boolean,
        val organic: Boolean = false,
    ) {
        /** The note for the list item: "Organic · Yellow (includes Cavendish)", or "Your store's own code". */
        val note: String
            get() = listOfNotNull(
                "Organic".takeIf { organic },
                detail.takeIf { it.isNotBlank() },
                "Your store's own code".takeIf { retailerAssigned },
            ).joinToString(" · ")
    }

    @Volatile
    private var table: Map<String, Entry>? = null

    private fun load(context: Context): Map<String, Entry> {
        table?.let { return it }
        val parsed = runCatching {
            context.applicationContext.assets.open("plu.tsv").bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { line ->
                    val f = line.split('\t')
                    if (f.size < 5) null
                    else Entry(code = f[0], name = f[1], detail = f[2], category = f[3], retailerAssigned = f[4] == "1")
                }.associateBy { it.code }
            }
        }.getOrDefault(emptyMap())
        table = parsed
        return parsed
    }

    /** True for a number that's a produce code rather than a barcode: 4 digits, or 5 starting with 8 or 9. */
    fun looksLikePlu(code: String): Boolean =
        code.all { it.isDigit() } && (code.length == 4 || (code.length == 5 && (code[0] == '9' || code[0] == '8')))

    /** What [code] means, or null if it isn't in the list. */
    fun lookup(context: Context, code: String): Entry? {
        val t = load(context)
        return when {
            code.length == 5 && code[0] == '9' -> t[code.substring(1)]?.copy(code = code, organic = true)
            else -> t[code]
        }
    }
}
