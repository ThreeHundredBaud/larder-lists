package ca.phantomnomad.larderlists.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** An error reply from the server (anything that isn't 2xx). */
class ApiException(val status: Int, val body: String) : Exception("Server replied $status") {
    /** PocketBase's human-readable message, when there is one. */
    val serverMessage: String
        get() = runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty().ifBlank { "Server replied $status" }
}

/**
 * Minimal PocketBase REST + realtime client. All calls block, so call them off the main thread.
 */
class PocketBase(baseUrl: String, private val http: OkHttpClient = defaultClient) {

    val baseUrl: String = baseUrl.trim().trimEnd('/')

    @Volatile
    var token: String? = null

    // ---- Auth --------------------------------------------------------------

    /** Signs in and returns the auth reply ({ token, record }). Sets [token]. */
    fun signIn(email: String, password: String): JSONObject {
        val reply = request(
            "POST", "/api/collections/users/auth-with-password",
            JSONObject().put("identity", email.trim()).put("password", password),
        )
        token = reply.getString("token")
        return reply
    }

    fun createAccount(name: String, email: String, password: String): JSONObject = request(
        "POST", "/api/collections/users/records",
        JSONObject()
            .put("name", name.trim())
            .put("email", email.trim())
            .put("password", password)
            .put("passwordConfirm", password),
    )

    fun requestVerification(email: String) {
        request("POST", "/api/collections/users/request-verification", JSONObject().put("email", email.trim()))
    }

    /** Exchanges the current token for a fresh one (tokens expire). Sets [token]. */
    fun refresh(): JSONObject {
        val reply = request("POST", "/api/collections/users/auth-refresh", JSONObject())
        token = reply.getString("token")
        return reply
    }

    // ---- Records -----------------------------------------------------------

    /** Every record in a collection that the signed-in user may see. */
    fun listAll(collection: String, filter: String? = null): List<JSONObject> {
        val perPage = 500
        val all = mutableListOf<JSONObject>()
        var page = 1
        while (true) {
            var path = "/api/collections/$collection/records?page=$page&perPage=$perPage&skipTotal=1"
            if (filter != null) path += "&filter=" + URLEncoder.encode(filter, "UTF-8")
            val items = request("GET", path).optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) all += items.getJSONObject(i)
            if (items.length() < perPage) return all
            page++
        }
    }

    fun create(collection: String, body: JSONObject): JSONObject =
        request("POST", "/api/collections/$collection/records", body)

    fun get(collection: String, id: String): JSONObject =
        request("GET", "/api/collections/$collection/records/$id")

    fun update(collection: String, id: String, body: JSONObject): JSONObject =
        request("PATCH", "/api/collections/$collection/records/$id", body)

    fun delete(collection: String, id: String) {
        request("DELETE", "/api/collections/$collection/records/$id")
    }

    // ---- Files -------------------------------------------------------------

    /** Uploads [file] into a record's file field, replacing what was there. Returns the record. */
    fun uploadFile(collection: String, id: String, field: String, file: java.io.File, mimeType: String): JSONObject {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(field, file.name, file.asRequestBody(mimeType.toMediaType()))
            .build()
        val builder = Request.Builder().url("$baseUrl/api/collections/$collection/records/$id").patch(body)
        token?.let { builder.header("Authorization", it) }
        http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw ApiException(response.code, text)
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    /** A short-lived token for downloading protected files. */
    fun fileToken(): String = request("POST", "/api/files/token", JSONObject()).getString("token")

    /** Downloads a record's file (with [thumb], a smaller copy like "1200x0"). */
    fun downloadFile(collection: String, id: String, name: String, fileToken: String, thumb: String? = null): ByteArray {
        var url = "$baseUrl/api/files/$collection/$id/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20") +
            "?token=" + URLEncoder.encode(fileToken, "UTF-8")
        if (thumb != null) url += "&thumb=$thumb"
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, response.body?.string().orEmpty())
            return response.body?.bytes() ?: ByteArray(0)
        }
    }

    // ---- Recipe import -----------------------------------------------------

    /** { "recipeImport": true } when the server has an AI key set up. */
    fun features(): JSONObject = request("GET", "/api/larder/features")

    /**
     * This week's flier deals. With [since] (the "updated" from the last reply), the server answers
     * just {"unchanged": true} when it hasn't fetched new fliers since.
     */
    fun deals(since: String, householdId: String): JSONObject {
        val params = listOfNotNull(
            householdId.takeIf { it.isNotBlank() }?.let { "household=" + URLEncoder.encode(it, "UTF-8") },
            since.takeIf { it.isNotBlank() }?.let { "since=" + URLEncoder.encode(it, "UTF-8") },
        )
        return request("GET", "/api/larder/deals" + if (params.isEmpty()) "" else "?" + params.joinToString("&"))
    }

    /** Sends a recipe (PDF or text) to be turned into a shopping list. Can take a minute. */
    /** Deletes the signed-in account (the password is checked again). Replies with what happened to its households. */
    fun deleteAccount(password: String): JSONObject =
        request("POST", "/api/larder/delete-account", JSONObject().put("password", password))

    fun importRecipe(body: JSONObject): JSONObject = request("POST", "/api/larder/import-recipe", body, slowHttp)

    fun readRecipe(body: JSONObject): JSONObject = request("POST", "/api/larder/read-recipe", body, slowHttp)

    fun mealIdeas(body: JSONObject): JSONObject = request("POST", "/api/larder/meal-ideas", body, slowHttp)

    /** Downloads a picture from the web (a recipe page's photo). Null if it isn't one. */
    fun downloadPicture(url: String, maxBytes: Int = 15 * 1024 * 1024): ByteArray? {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) return null
            val type = response.header("Content-Type").orEmpty()
            if (!type.startsWith("image/")) return null
            val length = response.body?.contentLength() ?: -1
            if (length > maxBytes) return null
            return response.body?.bytes()?.takeIf { it.size <= maxBytes }
        }
    }

    private val slowHttp: OkHttpClient by lazy { http.newBuilder().readTimeout(240, TimeUnit.SECONDS).build() }

    // ---- Realtime ----------------------------------------------------------

    /**
     * Opens the realtime stream and subscribes to [topics] (e.g. "items/ *" without the space).
     * [handleChange] runs for every record event; [handleClosed] when the stream drops, so the caller can reconnect.
     */
    fun openRealtime(topics: List<String>, handleChange: () -> Unit, handleClosed: (Throwable?) -> Unit): EventSource {
        val streamClient = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
        val streamRequest = Request.Builder()
            .url("$baseUrl/api/realtime")
            .header("Accept", "text/event-stream")
            .build()
        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (type == "PB_CONNECT") {
                    // The first event carries our client id; tell the server what we want to hear about.
                    val clientId = JSONObject(data).getString("clientId")
                    Thread {
                        try {
                            request(
                                "POST", "/api/realtime",
                                JSONObject().put("clientId", clientId).put("subscriptions", JSONArray(topics)),
                            )
                        } catch (e: Exception) {
                            eventSource.cancel()
                            handleClosed(e)
                        }
                    }.start()
                } else {
                    handleChange()
                }
            }

            override fun onClosed(eventSource: EventSource) = handleClosed(null)

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) = handleClosed(t)
        }
        return EventSources.createFactory(streamClient).newEventSource(streamRequest, listener)
    }

    // ---- Plumbing ----------------------------------------------------------

    private fun request(method: String, path: String, body: JSONObject? = null, client: OkHttpClient = http): JSONObject {
        val builder = Request.Builder().url(baseUrl + path)
        token?.let { builder.header("Authorization", it) }
        val requestBody = body?.toString()?.toRequestBody(JSON)
        builder.method(method, requestBody)
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw ApiException(response.code, text)
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        private val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        /** True for network-level failures (no signal, server unreachable) as opposed to server errors. */
        fun isOffline(e: Throwable): Boolean = e is IOException
    }
}
