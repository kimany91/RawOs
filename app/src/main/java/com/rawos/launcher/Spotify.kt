package com.rawos.launcher

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** The only network access of the app. Replaced in tests. */
fun interface Web {
    class Reply(val code: Int, val text: String, val retryAfter: Int = 0)

    fun call(url: String, token: String?, form: Map<String, String>?): Reply

    companion object {
        val real = Web { url, token, form ->
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 6000
                c.readTimeout = 8000
                c.instanceFollowRedirects = false
                if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
                if (form != null) {
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { o -> o.write(form.entries.joinToString("&") { Uri.encode(it.key) + "=" + Uri.encode(it.value) }.toByteArray()) }
                }
                val code = c.responseCode
                val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                Reply(code, body, c.getHeaderField("Retry-After")?.toIntOrNull() ?: 0)
            } finally { c.disconnect() }
        }
    }
}

/**
 * Talks to the Spotify Web API with the user's own client id (authorization code with PKCE:
 * no secret, no password seen here). Blocking calls: never use it on the main thread,
 * apart from the properties and [login].
 */
class Spotify(c: Context) {
    enum class Type { PLAYLIST, ARTIST, TRACK, ALBUM }
    class Item(val type: Type, val name: String, val by: String, val uri: String, val image: String?) {
        val search = Search.normalize(name)
        val more = Search.normalize("$name $by")
    }

    // Kept out of backups, see res/xml
    private val sp = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val file = File(c.noBackupFilesDir, "spotify.json")
    private val recent = LruCache<String, List<Item>>(60)

    var client: String
        get() = sp.getString("client", "").orEmpty()
        set(v) = sp.edit().putString("client", v).apply()
    val connected get() = sp.getString("refresh", null) != null

    /** Those who connected before the music widget did have not let it see what plays. */
    val hears get() = connected && PLAYING in sp.getString("scope", "").orEmpty()

    fun forget() {
        sp.edit().remove("refresh").remove("scope").remove("read").apply()
        token = null
        recent.evictAll()
        file.delete()
    }

    // ---- Signing in -----------------------------------------------------------------------

    /** The page where the user signs in, on Spotify's own site. */
    fun login(): Uri {
        val verifier = random(64)
        val state = random(16)
        sp.edit().putString("verifier", verifier).putString("state", state).apply()
        return Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", client).appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT).appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("code_challenge", challenge(verifier)).build()
    }

    /** Ends what [login] started. Only accepts the answer to our own request. */
    fun finish(back: Uri): Boolean {
        val state = sp.getString("state", null)
        val verifier = sp.getString("verifier", null)
        val code = back.getQueryParameter("code")
        if (state == null || verifier == null || code == null || back.getQueryParameter("state") != state) return false
        sp.edit().remove("state").remove("verifier").apply()
        return ask(mapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to REDIRECT, "client_id" to client, "code_verifier" to verifier))
    }

    // One at a time for the whole app: Spotify only takes each refresh token once
    private fun ask(form: Map<String, String>): Boolean = synchronized(lock) {
        val r = web.call(TOKEN, null, form)
        if (r.code != 200) {
            // Signing in lasts six months, or the user took the access back
            if (r.code == 400 && "invalid_grant" in r.text) sp.edit().remove("refresh").apply()
            return@synchronized false
        }
        val j = JSONObject(r.text)
        token = j.getString("access_token")
        tokenEnds = System.currentTimeMillis() + (j.optLong("expires_in", 3600) - 60) * 1000
        j.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { sp.edit().putString("refresh", it).apply() }
        if (j.has("scope")) sp.edit().putString("scope", j.optString("scope")).apply()
        connected
    }

    private fun token(): String? = synchronized(lock) {
        val refresh = sp.getString("refresh", null) ?: return@synchronized null
        if (token == null || System.currentTimeMillis() > tokenEnds) {
            token = null
            ask(mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to client))
        }
        token
    }

    private fun get(path: String): JSONObject? = reply(path)?.takeIf { it.code == 200 }?.let { JSONObject(it.text) }

    private fun reply(path: String, again: Boolean = true): Web.Reply? {
        if (System.currentTimeMillis() < pauseUntil) return null
        val r = web.call(if (path.startsWith("http")) path else API + path, token() ?: return null, null)
        if (r.code == 401 && again) { token = null; return reply(path, false) }
        if (r.code == 429) pauseUntil = System.currentTimeMillis() + r.retryAfter.coerceIn(5, 3600) * 1000L
        return r
    }

    // ---- Music ----------------------------------------------------------------------------

    /** Playlists, liked songs and followed artists as last read. */
    fun library(): List<Item> = if (!connected || !file.exists()) emptyList() else JSONArray(file.readText()).all { j ->
        Item(Type.valueOf(j.getString("t")), j.getString("n"), j.getString("b"), j.getString("u"), j.optString("i").ifEmpty { null })
    }

    /** Reads the library again when it is more than half a day old. */
    fun sync(force: Boolean = false): Boolean {
        if (!connected || !force && System.currentTimeMillis() - sp.getLong("read", 0) < 12 * 3_600_000L) return false
        val out = LinkedHashMap<String, Item>()
        fun pages(first: String, most: Int, read: (JSONObject) -> Item?, inside: String? = null): Boolean {
            var next: String? = first
            var n = 0
            while (next != null && n++ < most) {
                var page = get(next) ?: return false
                if (inside != null) page = page.getJSONObject(inside)
                page.getJSONArray("items").all { it }.mapNotNull(read).forEach { out.putIfAbsent(it.uri, it) }
                // Never follow a link that leaves Spotify with our token
                next = page.optString("next").takeIf { it.startsWith(API) }
            }
            return true
        }
        // All or nothing: a half read library would hide things
        val ok = pages("/me/playlists?limit=50", 10, { item(Type.PLAYLIST, it) }) &&
            pages("/me/following?type=artist&limit=50", 10, { item(Type.ARTIST, it) }, "artists") &&
            pages("/me/tracks?limit=50", 30, { j -> j.optJSONObject("track")?.let { item(Type.TRACK, it) } })
        if (!ok) return false
        file.writeText(JSONArray(out.values.map { JSONObject().put("t", it.type.name).put("n", it.name).put("b", it.by).put("u", it.uri).put("i", it.image ?: "") }).toString())
        sp.edit().putLong("read", System.currentTimeMillis()).apply()
        return true
    }

    /** What plays, on this phone or elsewhere. No [track] when nothing does. */
    class Now(val track: Music.Track?, val playing: Boolean = false, val at: Long = 0, val device: String = "")

    /** Null when it could not be read. The cover is taken from [known] when it is still the same song. */
    fun now(known: Music.Track?): Now? {
        val r = reply("/me/player?additional_types=track,episode") ?: return null
        if (r.code == 403 && "scope" in r.text) sp.edit().remove("scope").apply()
        if (r.code == 204) return Now(null)
        if (r.code != 200) return null
        val j = JSONObject(r.text)
        val t = j.optJSONObject("item") ?: return Now(null)
        val album = t.optJSONObject("album") ?: t.optJSONObject("show") ?: JSONObject()
        val uri = t.optString("uri")
        val pictures = (album.optJSONArray("images") ?: t.optJSONArray("images"))?.all { it }.orEmpty().sortedBy { it.optInt("width") }
        val picture = (pictures.firstOrNull { it.optInt("width") >= 300 } ?: pictures.lastOrNull())?.optString("url")?.takeIf { it.startsWith("https://") }
        val art = known?.takeIf { it.id == uri }?.art ?: picture?.let { runCatching { cover(it) }.getOrNull() }
        return Now(
            Music.Track(
                t.optString("name"), by(t).ifEmpty { album.optString("name") }, album.optString("name"), t.optLong("duration_ms"), t.optLong("track_number"), album.optLong("total_tracks"),
                album.optString("release_date").take(4).toLongOrNull() ?: 0, "", art, uri, PACKAGE,
            ),
            j.optBoolean("is_playing"), j.optLong("progress_ms"), j.optJSONObject("device")?.optString("name").orEmpty(),
        )
    }

    fun queue(): List<Music.Next> = get("/me/player/queue")?.optJSONArray("queue")?.all { Music.Next(it.optString("name"), by(it)) }.orEmpty().take(12)

    private fun by(j: JSONObject) = j.optJSONArray("artists")?.all { it.optString("name") }.orEmpty().joinToString(", ")

    /** What Spotify knows about a song and does not say in the notification. All of it may be missing. */
    class About(val year: String, val number: Int, val count: Int, val genre: String, val artistGenres: String)

    fun about(id: String): About? {
        val j = get("/tracks/" + Uri.encode(id)) ?: return null
        val album = j.optJSONObject("album")
        val artist = j.optJSONArray("artists")?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotEmpty() }
        val genres = artist?.let { get("/artists/" + Uri.encode(it)) }?.optJSONArray("genres")?.let { g -> (0 until g.length()).map { g.optString(it) } }.orEmpty()
        return About(album?.optString("release_date").orEmpty().take(4), j.optInt("track_number"), album?.optInt("total_tracks") ?: 0, genres.firstOrNull().orEmpty(), genres.take(3).joinToString(" · "))
    }

    /** Everything on Spotify, best first. */
    fun search(text: String): List<Item> {
        val q = text.trim().lowercase()
        recent.get(q)?.let { return it }
        val j = get("/search?limit=5&type=track,artist,album&q=" + Uri.encode(q)) ?: return emptyList()
        fun of(key: String, t: Type) = j.optJSONObject(key)?.optJSONArray("items")?.all { it }.orEmpty().mapNotNull { item(t, it) }
        val artists = of("artists", Type.ARTIST)
        val n = Search.normalize(q)
        // The artist comes first when that is who was typed, else songs do
        val (named, other) = artists.partition { it.search == n }
        return (named.take(1) + of("tracks", Type.TRACK) + named.drop(1).take(1) + other.take(1) + of("albums", Type.ALBUM).take(2)).also { recent.put(q, it) }
    }

    private fun item(t: Type, j: JSONObject): Item? {
        val uri = j.optString("uri")
        // Local files and removed songs cannot be opened
        if (!uri.startsWith("spotify:") || uri.startsWith("spotify:local") || j.isNull("name")) return null
        val images = (if (t == Type.TRACK) j.optJSONObject("album") else j)?.optJSONArray("images")
        val by = when (t) {
            Type.ARTIST -> ""
            Type.PLAYLIST -> j.optJSONObject("owner")?.takeIf { !it.isNull("display_name") }?.optString("display_name").orEmpty()
            else -> j.optJSONArray("artists")?.all { it.optString("name") }.orEmpty().joinToString(", ")
        }
        return Item(t, j.getString("name"), by, uri, images?.takeIf { it.length() > 0 }?.optJSONObject(images.length() - 1)?.optString("url")?.takeIf { it.startsWith("https://") })
    }

    private fun <T> JSONArray.all(f: (JSONObject) -> T): List<T> = (0 until length()).mapNotNull { optJSONObject(it) }.map(f)

    companion object {
        /** Replaced in tests. */
        internal var web = Web.real
        internal var cover: (String) -> android.graphics.Bitmap? = { u ->
            val c = URL(u).openConnection().apply { connectTimeout = 6000; readTimeout = 8000 }
            Music.small(c.getInputStream().use { it.readBytes() }, 480)
        }
        private val lock = Any()
        @Volatile private var token: String? = null
        @Volatile private var tokenEnds = 0L
        @Volatile private var pauseUntil = 0L
        private const val PLAYING = "user-read-playback-state"
        /** Told when the account or the library changes, by the page that signs in. */
        @Volatile var onChange = {}
        var owner: Any? = null

        const val FILE = "spotify"
        const val PACKAGE = "com.spotify.music"
        const val REDIRECT = "rawos-login://callback"
        private const val API = "https://api.spotify.com/v1"
        private const val TOKEN = "https://accounts.spotify.com/api/token"
        private const val SCOPES = "playlist-read-private playlist-read-collaborative user-library-read user-follow-read $PLAYING"

        fun isClient(s: String) = Regex("[0-9a-fA-F]{32}").matches(s)
        private fun encode(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        private fun random(n: Int) = encode(ByteArray(n).also { SecureRandom().nextBytes(it) })
        fun challenge(verifier: String) = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    }
}
