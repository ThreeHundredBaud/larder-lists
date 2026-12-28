package ca.phantomnomad.larderlists.domain

import java.util.Locale

/**
 * Guesses whether a product name isn't in English, for warning when a scan comes back in another
 * language while names are set to English. Open Food Facts often has only a product's French (or
 * other) name, and sometimes has it filed as the English one, so the name itself is checked too.
 */
object NameLanguage {
    /** Letters with accents that English names almost never use (French, Spanish, German, Nordic, Polish…). */
    private val accented = Regex("[àâäáãåæçéèêëíìîïñóòôöõøœúùûüýÿßąćęłńśźżčřšžőű]", RegexOption.IGNORE_CASE)

    /** English words that keep their accents, so they don't count against a name. */
    private val accentedEnglish = setOf(
        "café", "jalapeño", "jalapeños", "crème", "brûlée", "purée", "entrée", "sauté", "sautéed", "rosé", "piña",
        "açaí", "frappé", "crêpe", "crêpes", "flambé", "pâté", "consommé", "über", "fiancé", "soufflé", "déjà",
        "habañero", "mañana", "señor", "touché", "naïve", "protéine",
    )

    /** Food words from French, Spanish, Italian, German and Dutch names: each counts twice. */
    private val foreignFood = setOf(
        "fromage", "lait", "beurre", "poulet", "boeuf", "jus", "sucre", "farine", "oeufs", "pain", "pommes",
        "fraises", "croustilles", "yogourt", "soupe", "riz", "huile", "poivre", "eau", "boisson", "legumes",
        "chocolat", "saveur", "melange", "tranches", "pates", "queso", "leche", "pollo", "arroz", "formaggio",
        "pomodoro", "olio", "milch", "kaas", "brot", "wasser",
    )

    /** Small words common in those languages' names and rare in English ones: each counts once. */
    private val foreignSmall = setOf(
        "de", "du", "des", "au", "aux", "avec", "sans", "pour", "et", "le", "la", "les", "sel", "nature",
        "noir", "blanc", "rouge", "vert", "gros", "petit", "petits", "entier", "ecreme", "salsa",
        "con", "sin", "y", "el", "los", "las", "del", "di", "il", "alla", "al",
        "mit", "ohne", "und", "der", "die", "das", "met", "zonder", "en", "het",
    )

    /** Words that make a name English even if a foreign-looking word is in it (like a brand). */
    private val englishWords = setOf(
        "the", "and", "with", "of", "chicken", "cheese", "milk", "butter", "bread", "juice", "sugar", "flour",
        "sauce", "rice", "water", "soup", "cookies", "chips", "original", "whole", "organic", "salted", "unsalted",
    )

    /** True when the name looks like it isn't English. */
    fun looksNotEnglish(name: String): Boolean {
        if (name.isBlank()) return false
        // Letters from another alphabet (Cyrillic, Greek, Arabic, Chinese, Japanese, Korean…).
        if (name.any { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }) return true
        val words = name.lowercase(Locale.ROOT).split(Regex("[^\\p{L}']+"))
            .map { it.substringAfter("'") } // "d'orange" → "orange"
            .filter { it.isNotEmpty() }
        val english = words.count { it in englishWords } * 2
        val foreign = words.sumOf { w ->
            when {
                w in foreignFood -> 2
                w in foreignSmall -> 1
                w !in accentedEnglish && accented.containsMatchIn(w) -> 2
                else -> 0
            }.toInt()
        }
        // One small word ("La Molisana", "Del Monte") isn't enough: it's usually a brand.
        return foreign >= 2 && foreign > english
    }

    /** True when [name] doesn't look like it's in [language] ("en", "fr"). Only "not English" is guessed. */
    fun looksWrong(name: String, language: String): Boolean = language == "en" && looksNotEnglish(name)

    /** "Spanish" for "es", or null if [code] isn't a language code. */
    fun languageName(code: String?): String? {
        val c = code?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.length in 2..3 } ?: return null
        val name = Locale(c).getDisplayLanguage(Locale.ENGLISH)
        return name.takeIf { it.isNotBlank() && !it.equals(c, ignoreCase = true) }
    }
}
