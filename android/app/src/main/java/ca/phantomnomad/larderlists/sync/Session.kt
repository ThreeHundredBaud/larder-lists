package ca.phantomnomad.larderlists.sync

import android.content.Context

/** Who is signed in, to which server. Stored in the app's private preferences. */
data class SessionInfo(
    val serverUrl: String,
    val token: String,
    val userId: String,
    val email: String,
    val name: String,
    val verified: Boolean,
    /** Your chosen default household (on your account on the server), or blank for none chosen. */
    val defaultHouseholdId: String = "",
)

class SessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("session", Context.MODE_PRIVATE)

    fun load(): SessionInfo? {
        val token = prefs.getString("token", null) ?: return null
        return SessionInfo(
            serverUrl = prefs.getString("serverUrl", "") ?: "",
            token = token,
            userId = prefs.getString("userId", "") ?: "",
            email = prefs.getString("email", "") ?: "",
            name = prefs.getString("name", "") ?: "",
            verified = prefs.getBoolean("verified", false),
            defaultHouseholdId = prefs.getString("defaultHousehold", "") ?: "",
        )
    }

    fun save(s: SessionInfo) {
        prefs.edit()
            .putString("serverUrl", s.serverUrl)
            .putString("token", s.token)
            .putString("userId", s.userId)
            .putString("email", s.email)
            .putString("name", s.name)
            .putBoolean("verified", s.verified)
            .putString("defaultHousehold", s.defaultHouseholdId)
            .apply()
    }

    /** Forgets the sign-in but keeps the server address, so signing back in is quicker. */
    fun clear() {
        val server = prefs.getString("serverUrl", null)
        prefs.edit().clear().putString("serverUrl", server).apply()
    }

    fun lastServerUrl(): String? = prefs.getString("serverUrl", null)
}
