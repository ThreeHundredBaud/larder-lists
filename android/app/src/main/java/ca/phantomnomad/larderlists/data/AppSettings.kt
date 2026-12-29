package ca.phantomnomad.larderlists.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings for this phone only (not synced). */
class AppSettings private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _productLanguage = MutableStateFlow(prefs.getString(KEY_PRODUCT_LANGUAGE, null) ?: DEFAULT_LANGUAGE)

    /**
     * The language to name scanned products in ("en", "fr"), when Open Food Facts has a name in it.
     * Nothing is translated: products with no name in this language keep the name they have.
     */
    val productLanguage: StateFlow<String> = _productLanguage.asStateFlow()

    private val _scanCamera = MutableStateFlow(prefs.getBoolean(KEY_SCAN_CAMERA, true))

    /** Whether the scan screen uses the camera; off when scanning with a Bluetooth scanner. */
    val scanCamera: StateFlow<Boolean> = _scanCamera.asStateFlow()

    fun setScanCamera(on: Boolean) {
        prefs.edit().putBoolean(KEY_SCAN_CAMERA, on).apply()
        _scanCamera.value = on
    }

    private val _textScale = MutableStateFlow(prefs.getFloat(KEY_TEXT_SCALE, 1f))

    /**
     * How much bigger to make the app's text than the phone's own font size, for a tablet on the
     * fridge read from across the kitchen. 1 is the same size as the rest of the phone.
     */
    val textScale: StateFlow<Float> = _textScale.asStateFlow()

    fun setTextScale(scale: Float) {
        prefs.edit().putFloat(KEY_TEXT_SCALE, scale).apply()
        _textScale.value = scale
    }

    private val _keepScreenOn = MutableStateFlow(
        ScreenOn.entries.find { it.name == prefs.getString(KEY_KEEP_SCREEN_ON, null) } ?: ScreenOn.NEVER
    )

    /** Whether the screen stays on while the app is open: for a tablet on the wall. */
    val keepScreenOn: StateFlow<ScreenOn> = _keepScreenOn.asStateFlow()

    fun setKeepScreenOn(mode: ScreenOn) {
        prefs.edit().putString(KEY_KEEP_SCREEN_ON, mode.name).apply()
        _keepScreenOn.value = mode
    }

    enum class ScreenOn(val label: String) {
        NEVER("Off"),
        WHILE_CHARGING("While charging"),
        ALWAYS("Always"),
    }

    private val _scanAlerts = MutableStateFlow(
        ScanAlerts.entries.find { it.name == prefs.getString(KEY_SCAN_ALERTS, null) } ?: ScanAlerts.SPOKEN
    )

    /** How a scan that needs a second look (another language, not found) is announced. */
    val scanAlerts: StateFlow<ScanAlerts> = _scanAlerts.asStateFlow()

    private val _askRestock = MutableStateFlow(prefs.getBoolean(KEY_ASK_RESTOCK, true))

    /** When the last of something on hand is used up, ask whether to put it on a shopping list. */
    val askRestock: StateFlow<Boolean> = _askRestock.asStateFlow()

    fun setAskRestock(on: Boolean) {
        prefs.edit().putBoolean(KEY_ASK_RESTOCK, on).apply()
        _askRestock.value = on
    }

    fun setScanAlerts(mode: ScanAlerts) {
        prefs.edit().putString(KEY_SCAN_ALERTS, mode.name).apply()
        _scanAlerts.value = mode
    }

    enum class ScanAlerts(val label: String) {
        SPOKEN("Spoken"),
        TONES("Tones"),
        OFF("Off"),
    }

    fun setProductLanguage(code: String) {
        prefs.edit().putString(KEY_PRODUCT_LANGUAGE, code).apply()
        _productLanguage.value = code
    }

    companion object {
        const val DEFAULT_LANGUAGE = "en"
        private const val KEY_PRODUCT_LANGUAGE = "productLanguage"
        private const val KEY_SCAN_CAMERA = "scanCamera"
        private const val KEY_TEXT_SCALE = "textScale"
        private const val KEY_KEEP_SCREEN_ON = "keepScreenOn"
        private const val KEY_ASK_RESTOCK = "ask_restock"
        private const val KEY_SCAN_ALERTS = "scanAlerts"

        /** The text sizes offered, as (scale, label). */
        val TEXT_SCALES = listOf(1f to "Normal", 1.15f to "Large", 1.3f to "Larger", 1.5f to "Largest")

        /** The languages offered, as (code, name in that language). */
        val LANGUAGES = listOf("en" to "English", "fr" to "Français")

        @Volatile
        private var instance: AppSettings? = null

        fun get(context: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(context).also { instance = it }
        }
    }
}
