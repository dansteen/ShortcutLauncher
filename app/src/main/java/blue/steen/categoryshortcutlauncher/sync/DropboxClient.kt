package blue.steen.categoryshortcutlauncher.sync

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.agnostic.apollo.taskerlaunchershortcut.R
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

open class DropboxException(message: String) : Exception(message)

/** The file changed in Dropbox between our download and our upload. */
class DropboxConflictException : DropboxException("The Dropbox copy changed during the sync")

/**
 * The little of Dropbox's HTTP API that settings sync needs, with no SDK:
 * sign-in by OAuth code flow with PKCE (no app secret; Dropbox shows the
 * user a code to paste back, so no redirect handling either), and
 * download / conditional upload of one file in the app's own folder.
 */
class DropboxClient(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("dropbox", Context.MODE_PRIVATE)
    private val appKey: String = appContext.getString(R.string.dropbox_app_key).trim()

    /** The build carries a Dropbox app key. */
    val configured: Boolean get() = appKey.isNotEmpty()

    val connected: Boolean get() = prefs.getString(PREF_REFRESH, null) != null

    /** Who is signed in, for display; null if unknown. */
    val accountLabel: String? get() = prefs.getString(PREF_ACCOUNT, null)

    class Download(val bytes: ByteArray, val rev: String)

    // ------------------------------------------------------------------ auth

    /**
     * Starts a sign-in: returns the Dropbox page to open. The user approves
     * there and is shown a code for [finishAuthorization].
     */
    fun beginAuthorization(): Uri {
        val verifier = ByteArray(48).also { SecureRandom().nextBytes(it) }.base64Url()
        prefs.edit().putString(PREF_VERIFIER, verifier).apply()
        val challenge = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII)).base64Url()
        return Uri.parse("https://www.dropbox.com/oauth2/authorize").buildUpon()
            .appendQueryParameter("client_id", appKey)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("token_access_type", "offline")
            .build()
    }

    val authorizationPending: Boolean get() = prefs.getString(PREF_VERIFIER, null) != null

    suspend fun finishAuthorization(code: String) {
        val verifier = prefs.getString(PREF_VERIFIER, null)
            ?: throw DropboxException("Start connecting again: the sign-in was not begun on this device")
        val response = tokenRequest(
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code.trim(),
                "code_verifier" to verifier,
                "client_id" to appKey
            )
        )
        val refresh = response.optString("refresh_token").ifEmpty {
            throw DropboxException("Dropbox did not return a long-lived token")
        }
        prefs.edit()
            .remove(PREF_VERIFIER)
            .putString(PREF_REFRESH, refresh)
            .apply()
        storeAccessToken(response)
        runCatching { fetchAccountLabel() }
    }

    fun disconnect() {
        prefs.edit().clear().apply()
    }

    private fun storeAccessToken(response: JSONObject): String {
        val token = response.getString("access_token")
        val lifetimeMs = response.optLong("expires_in", 14_400) * 1000
        prefs.edit()
            .putString(PREF_ACCESS, token)
            .putLong(PREF_ACCESS_EXPIRY, System.currentTimeMillis() + lifetimeMs - 60_000)
            .apply()
        return token
    }

    private suspend fun accessToken(forceRefresh: Boolean): String {
        if (!forceRefresh) {
            val cached = prefs.getString(PREF_ACCESS, null)
            if (cached != null && System.currentTimeMillis() < prefs.getLong(PREF_ACCESS_EXPIRY, 0)) {
                return cached
            }
        }
        val refresh = prefs.getString(PREF_REFRESH, null)
            ?: throw DropboxException("Not connected to Dropbox")
        val response = tokenRequest(
            mapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to refresh,
                "client_id" to appKey
            )
        )
        return storeAccessToken(response)
    }

    private suspend fun tokenRequest(form: Map<String, String>): JSONObject {
        val body = form.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }.toByteArray()
        val result = http(
            "https://api.dropboxapi.com/oauth2/token",
            mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            body
        )
        if (result.code != 200) {
            val error = runCatching { JSONObject(result.text) }.getOrNull()
            val description = error?.optString("error_description").orEmpty()
            if (error?.optString("error") == "invalid_grant" && form["grant_type"] == "refresh_token") {
                disconnect()
                throw DropboxException("Dropbox access was revoked — connect again")
            }
            throw DropboxException(
                "Dropbox sign-in failed" + if (description.isNotEmpty()) ": $description" else " (${result.code})"
            )
        }
        return JSONObject(result.text)
    }

    private suspend fun fetchAccountLabel() {
        val result = authorized { token ->
            http(
                "https://api.dropboxapi.com/2/users/get_current_account",
                // An argument-less RPC call still needs a JSON body.
                mapOf("Authorization" to "Bearer $token", "Content-Type" to "application/json"),
                "null".toByteArray()
            )
        }
        if (result.code == 200) {
            val email = JSONObject(result.text).optString("email")
            if (email.isNotEmpty()) prefs.edit().putString(PREF_ACCOUNT, email).apply()
        }
    }

    // ----------------------------------------------------------------- files

    /** The file at [path] (inside the app folder), or null if there is none. */
    suspend fun download(path: String): Download? {
        val result = authorized { token ->
            http(
                "https://content.dropboxapi.com/2/files/download",
                mapOf(
                    "Authorization" to "Bearer $token",
                    "Dropbox-API-Arg" to JSONObject().put("path", path).toString(),
                    "Content-Type" to "application/octet-stream"
                ),
                ByteArray(0)
            )
        }
        if (result.code == 409 && result.text.contains("not_found")) return null
        if (result.code != 200) throw DropboxException(describe("download", result))
        val rev = result.apiResult?.let { JSONObject(it).optString("rev") }.orEmpty()
        if (rev.isEmpty()) throw DropboxException("Dropbox download carried no revision")
        return Download(result.bytes, rev)
    }

    /**
     * Writes [bytes] to [path]. With [expectedRev] the write only succeeds
     * if the file is still at that revision; with null, only if the file
     * does not exist yet. Otherwise [DropboxConflictException].
     * Returns the new revision.
     */
    suspend fun upload(path: String, bytes: ByteArray, expectedRev: String?): String {
        val arg = JSONObject()
            .put("path", path)
            .put("autorename", false)
            .put("mute", true)
            .put("strict_conflict", true)
        if (expectedRev == null) {
            arg.put("mode", "add")
        } else {
            arg.put("mode", JSONObject().put(".tag", "update").put("update", expectedRev))
        }
        val result = authorized { token ->
            http(
                "https://content.dropboxapi.com/2/files/upload",
                mapOf(
                    "Authorization" to "Bearer $token",
                    "Dropbox-API-Arg" to arg.toString(),
                    "Content-Type" to "application/octet-stream"
                ),
                bytes
            )
        }
        if (result.code == 409 && result.text.contains("conflict")) throw DropboxConflictException()
        if (result.code != 200) throw DropboxException(describe("upload", result))
        return JSONObject(result.text).getString("rev")
    }

    private fun describe(what: String, result: HttpResult): String {
        val summary = runCatching { JSONObject(result.text).optString("error_summary") }
            .getOrNull().orEmpty()
        return "Dropbox $what failed (${result.code})" + if (summary.isNotEmpty()) ": $summary" else ""
    }

    /** Runs [call] with a token, once more with a fresh one if it is rejected. */
    private suspend fun authorized(call: suspend (String) -> HttpResult): HttpResult {
        val first = call(accessToken(forceRefresh = false))
        if (first.code != 401) return first
        return call(accessToken(forceRefresh = true))
    }

    // ------------------------------------------------------------------ http

    private class HttpResult(val code: Int, val bytes: ByteArray, val apiResult: String?) {
        val text: String get() = bytes.toString(Charsets.UTF_8)
    }

    /** A POST; [body] null sends no body at all. */
    private suspend fun http(
        url: String,
        headers: Map<String, String>,
        body: ByteArray?
    ): HttpResult = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.doOutput = true
            val payload = body ?: ByteArray(0)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            HttpResult(
                code,
                stream?.use { it.readBytes() } ?: ByteArray(0),
                connection.getHeaderField("Dropbox-API-Result")
            )
        } catch (e: java.io.IOException) {
            throw DropboxException("Could not reach Dropbox: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            connection.disconnect()
        }
    }

    private fun ByteArray.base64Url(): String =
        Base64.encodeToString(this, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private companion object {
        const val PREF_VERIFIER = "pkce_verifier"
        const val PREF_REFRESH = "refresh_token"
        const val PREF_ACCESS = "access_token"
        const val PREF_ACCESS_EXPIRY = "access_token_expiry"
        const val PREF_ACCOUNT = "account"
    }
}
