package com.rawos.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSensor
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.lang.reflect.Proxy
import java.time.Duration

class SearchTest : OnPhone() {
    // ---- Search everywhere ----------------------------------------------------------------

    /** Answers any query from a list of rows, by column name. SQL conditions are ignored: the app must check rows itself. */
    class FakeProvider : android.content.ContentProvider() {
        var rows: (android.net.Uri) -> List<Map<String, Any?>> = { emptyList() }
        override fun onCreate() = true
        override fun query(u: android.net.Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): android.database.Cursor =
            android.database.MatrixCursor(p!!).apply { for (r in rows(u)) addRow(p.map { r[it] }) }
        override fun query(u: android.net.Uri, p: Array<out String>?, b: android.os.Bundle?, c: android.os.CancellationSignal?) = query(u, p, null, null, null)
        override fun getType(u: android.net.Uri): String? = null
        override fun insert(u: android.net.Uri, v: android.content.ContentValues?): android.net.Uri? = null
        override fun delete(u: android.net.Uri, s: String?, a: Array<out String>?) = 0
        override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    private fun provide(authority: String, vararg rows: Map<String, Any?>) {
        Robolectric.buildContentProvider(FakeProvider::class.java).create(authority).get().rows = { rows.toList() }
    }

    private fun fillPhone(allowed: Boolean) {
        val now = System.currentTimeMillis()
        fun data(id: Int, name: String, type: String, value: String) = mapOf("contact_id" to id, "lookup" to "k$id", "display_name" to name, "mimetype" to "vnd.android.cursor.item/$type", "data1" to value)
        provide(
            "com.android.contacts", data(1, "Alex", "phone_v2", "06 12 34 56 78"), data(1, "Alex", "phone_v2", "+33612345678"),
            data(2, "Éloïse Martin", "phone_v2", "0711223344"), data(2, "Éloïse Martin", "email_v2", "elo@example.com"),
        )
        provide("call_log", mapOf("name" to null, "number" to "+33612345678", "date" to now - 86_400_000, "type" to 2), mapOf("name" to "Garage", "number" to "0144556677", "date" to now, "type" to 3))
        provide("com.android.calendar", mapOf("event_id" to 5, "title" to "Dîner avec Alex", "eventLocation" to "Lyon", "begin" to now + 3_600_000, "end" to now + 7_200_000, "allDay" to 0))
        fun file(id: Int, name: String, mime: String?, media: Int, album: String = "Download") = mapOf(
            "_id" to id, "_display_name" to name, "title" to name.substringBeforeLast('.'), "mime_type" to mime, "_size" to 2_360_000, "date_modified" to now / 1000,
            "media_type" to media, "_data" to "/storage/emulated/0/$album/$name", "bucket_display_name" to album,
        )
        provide(
            "media", file(1, "4lexf - Shiloh.mp3", "audio/mpeg", 2), file(2, "Facture d'électricité.pdf", "application/pdf", 6), file(3, "alex-vacances.jpg", "image/jpeg", 1, "Été"),
            file(4, "alex-plage.mp4", "video/mp4", 3, "Été"),
        )
        if (!allowed) return
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(*Finder.Source.entries.flatMap { it.permissions.toList() }.toTypedArray())
        finder.allFiles = { true }
    }

    private val finder get() = ReflectionHelpers.getField<Finder>(activity, "finder")

    /** Waits for the search thread, then for the main one. */
    private fun results() {
        ReflectionHelpers.getField<java.util.concurrent.ExecutorService>(finder, "worker").submit { }.get(20, java.util.concurrent.TimeUnit.SECONDS)
        run(64)
    }

    private fun type(q: String) {
        search.findViewsOfType<android.widget.EditText>().first().setText(q)
        results()
    }

    private fun texts() = search.results.findViewsOfType<android.widget.TextView>().map { it.text.toString() }
    private fun tapResult(s: String) { search.results.findViewsOfType<android.widget.TextView>().first { it.text.toString() == s }.let { v -> generateSequence(v as View) { it.parent as? View }.first { it.isClickable }.performClick() } }
    private fun intent() = shadowOf(activity).nextStartedActivity

    @Test fun `one search finds people, calls, events, files, pictures and settings`() {
        fillPhone(allowed = true)
        shadowOf(activity.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_SET_WALLPAPER), android.content.pm.ResolveInfo().apply { activityInfo = ActivityInfo().apply { packageName = "w"; name = "W"; exported = true; applicationInfo = ApplicationInfo() } },
        )
        activity.openSearch(); settle()

        type("4lex"); shot("search_alex")
        var t = texts()
        for (s in listOf("CONTACTS ›", "Alex", "06 12 34 56 78", "TÉLÉPHONE ›", "Dîner avec Alex", "4lexf - Shiloh.mp3")) assertTrue("$s in $t", s in t)
        type("alex"); settle(); real("search_all")
        t = texts()
        assertTrue("$t", "GALERIE ›" in t && "FICHIERS ›" in t)
        assertFalse("$t", "Éloïse Martin" in t || "Garage" in t)
        tapResult("Alex")
        assertEquals(Intent.ACTION_VIEW, intent().action)
        search.results.findViewsOfType<View>().first { it.contentDescription == "Appeler" }.performClick()
        intent().let { assertEquals(Intent.ACTION_CALL, it.action); assertEquals("06 12 34 56 78", it.data!!.schemeSpecificPart) }
        search.results.findViewsOfType<View>().first { it.contentDescription == "Message" }.performClick()
        assertEquals("smsto", intent().data!!.scheme)
        search.results.findViewsOfType<View>().first { it.contentDescription == "alex-vacances.jpg" }.performClick()
        assertEquals("content://media/external/images/media/3", intent().dataString)

        type("eloise"); assertTrue("${texts()}", "Éloïse Martin" in texts())
        type("0711"); assertTrue("${texts()}", "Éloïse Martin" in texts())
        type("electricite"); assertTrue("${texts()}", "Facture d'électricité.pdf" in texts())
        type("fond d'ecran"); shot("search_settings")
        assertTrue("${texts()}", "PARAMÈTRES ›" in texts() && "Fond d’écran" in texts())
        tapResult("Fond d’écran")
        assertEquals(Intent.ACTION_SET_WALLPAPER, intent().action)
        type("12*3"); shot("search_calc"); assertTrue("${texts()}", "= 36" in texts())
        type("0699887766"); assertTrue("${texts()}", "Appeler" in texts())
        type("zzqxw"); shot("search_none"); assertEquals(listOf("WEB ↗", "STORE ↗"), texts())
    }

    @Test fun `search asks for access only from its own card, and works without it`() {
        fillPhone(allowed = false)
        activity.openSearch(); settle()
        type("alex"); shot("search_ask")
        assertTrue("${texts()}", "Contacts" in texts() && "Tout" in texts() && "Alex" !in texts())
        tapResult("Contacts")
        val ask = shadowOf(activity).lastRequestedPermission
        assertEquals(listOf(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.CALL_PHONE), ask.requestedPermissions.toList())
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(*ask.requestedPermissions)
        activity.onRequestPermissionsResult(2, ask.requestedPermissions, intArrayOf(0, 0))
        results()
        assertTrue("${texts()}", "Alex" in texts())
    }

    // ---- Smooth ---------------------------------------------------------------------------

    @Test fun `results are kept from one letter to the next and move smoothly`() {
        fillPhone(allowed = true)
        activity.openSearch(); settle()
        type("al"); settle()
        fun label(s: String) = search.results.findViewsOfType<android.widget.TextView>().first { it.text.toString() == s }
        val row = label("Alex")
        type("ale")
        assertTrue("same view", row === label("Alex"))
        assertEquals("steady", 1f, generateSequence(row as View) { it.parent as? View }.takeWhile { it !== search }.minOf { it.alpha }, 0f)
        for (i in 0..5) { shot("smooth_$i"); run(32) }
        search.findViewsOfType<EditText>().first().setText("facture"); results()
        for (i in 0..5) { shot("swap_$i"); run(32) }
        settle()
        assertTrue("${texts()}", "Alex" !in texts() && "Facture d'électricité.pdf" in texts())
        assertTrue(search.results.findViewsOfType<View>().all { it.alpha == 1f && it.translationY == 0f })
    }
}

/** Instagram and Spotify, with their apps installed. */
class LinkedTest : OnPhone() {
    override val extra = mapOf("Instagram" to Instagram.PACKAGE, "Spotify" to Spotify.PACKAGE)
    private val asked = java.util.Collections.synchronizedList(ArrayList<Pair<String, Map<String, String>?>>())
    private val finder get() = ReflectionHelpers.getField<Finder>(activity, "finder")

    private fun pause() {
        repeat(3) {
            for (f in listOf("worker", "online")) ReflectionHelpers.getField<java.util.concurrent.ExecutorService>(finder, f).submit { }.get(20, java.util.concurrent.TimeUnit.SECONDS)
            run(320)
        }
    }
    private fun type(q: String) { search.findViewsOfType<EditText>().first().setText(q); pause() }
    private fun views() = search.results.findViewsOfType<View>()
    private fun texts() = search.results.findViewsOfType<android.widget.TextView>().map { it.text.toString() }
    private fun row(s: String) = generateSequence(search.results.findViewsOfType<android.widget.TextView>().first { it.text.toString() == s } as View) { it.parent as? View }.first { it.isClickable }
    private fun intent() = shadowOf(activity).nextStartedActivity

    @Test fun `people on Instagram open on their profile or on a message, never a call`() {
        val zip = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zip).use { z ->
            fun put(n: String, s: String) { z.putNextEntry(java.util.zip.ZipEntry("connections/followers_and_following/$n")); z.write(s.toByteArray()); z.closeEntry() }
            put("following.json", """{"relationships_following":[{"title":"aymeric.o_","string_list_data":[{"href":"https://www.instagram.com/_u/aymeric.o_","timestamp":1}]},{"title":"zoe","string_list_data":[{"href":"https://www.instagram.com/_u/zoe"}]}]}""")
            put("followers_1.json", """[{"title":"","string_list_data":[{"href":"https://www.instagram.com/aymericovski","value":"aymericovski","timestamp":1}]},{"title":"","string_list_data":[{"value":"zoe"}]}]""")
            put("blocked_profiles.json", """{"relationships_blocked_users":[{"title":"aymericobad"}]}""")
        }
        val insta = ReflectionHelpers.getField<Instagram>(activity, "instagram")
        assertFalse(insta.import("{}".byteInputStream()))
        assertTrue(insta.import(zip.toByteArray().inputStream()))
        assertEquals(listOf("aymeric.o_" to true, "zoe" to true, "aymericovski" to false), insta.people.map { it.name to it.followed })

        activity.openSearch(); settle()
        type("Aymerico"); settle(); real("instagram")
        assertTrue("${texts()}", "INSTAGRAM ›" in texts() && "aymericovski" in texts() && "aymericobad" !in texts())
        row("aymeric.o_").performClick()
        intent().let { assertEquals("https://www.instagram.com/aymeric.o_/", it.dataString); assertEquals(Instagram.PACKAGE, it.`package`) }
        assertTrue(views().none { it.contentDescription == "Appeler" })
        views().first { it.contentDescription == "Message" }.performClick()
        settle(); assertTrue(ask.isOpen); real("insta_write")
        say("Tu viens ce soir ?")
        // The words are ready to paste in the right conversation
        assertEquals("Tu viens ce soir ?", activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        assertEquals("https://ig.me/m/aymeric.o_", intent().dataString)

        // Not in the list: opened by exact name
        type("@quelquun"); row("quelquun").performClick()
        assertEquals("https://www.instagram.com/quelquun/", intent().dataString)
    }

    @Test fun `songs, playlists and artists come from Spotify once connected`() {
        fun track(n: String, by: String, id: String) = """{"name":"$n","uri":"spotify:track:$id","artists":[{"name":"$by"}],"album":{"images":[]}}"""
        Spotify.web = Web { url, token, form ->
            asked += url to form
            when {
                url.endsWith("/api/token") -> Web.Reply(200, """{"access_token":"t${asked.size}","expires_in":3600,"refresh_token":"r1"}""")
                token == null -> Web.Reply(401, "")
                "/me/playlists" in url -> Web.Reply(200, """{"items":[{"name":"Été à fond","uri":"spotify:playlist:p1","images":null,"owner":{"display_name":"Moi"}},null],"next":null}""")
                "/me/following" in url -> Web.Reply(200, """{"artists":{"items":[{"name":"Ninho","uri":"spotify:artist:a1","images":[]}],"next":null}}""")
                "/me/tracks" in url -> Web.Reply(200, """{"items":[{"track":${track("Lettre à une femme", "Ninho", "t1")}}],"next":"https://evil.example/steal"}""")
                "/search" in url -> Web.Reply(200, """{"artists":{"items":[{"name":"Shiloh Dynasty","uri":"spotify:artist:a2"}]},"tracks":{"items":[${track("Shiloh", "Quelqu'un", "t2")}]},"albums":{"items":[]}}""")
                else -> Web.Reply(404, "")
            }
        }
        activity.openSearch(); settle()
        type("shiloh")
        assertTrue("nothing is sent before connecting", asked.isEmpty())
        assertTrue("${texts()}", "Spotify" in texts() && "SPOTIFY ↗" in texts())
        row("Spotify").performClick(); settle(); shot("spotify_link")
        assertTrue(sheet.isOpen)
        val clip = activity.getSystemService(android.content.ClipboardManager::class.java)
        fun tap(s: String) { sheet.findViewsOfType<android.widget.TextView>().first { it.text.toString() == s }.let { (it.parent as View).performClick() } }
        clip.setPrimaryClip(android.content.ClipData.newPlainText("", "pas un identifiant")); tap("3. Coller le Client ID")
        assertEquals(null, intent())
        clip.setPrimaryClip(android.content.ClipData.newPlainText("", " 0123456789abcdef0123456789abcdef ")); tap("3. Coller le Client ID")
        val page = intent().data!!
        assertEquals("accounts.spotify.com", page.host); assertEquals("S256", page.getQueryParameter("code_challenge_method"))

        val mine = ReflectionHelpers.getField<Spotify>(activity, "spotify")
        assertFalse("someone else's answer", mine.finish(android.net.Uri.parse("${Spotify.REDIRECT}?code=c&state=wrong")))
        Robolectric.buildActivity(LoginActivity::class.java, Intent(Intent.ACTION_VIEW, android.net.Uri.parse("${Spotify.REDIRECT}?code=c&state=" + page.getQueryParameter("state")))).create()
        val end = System.nanoTime() + 20_000_000_000L
        while (mine.library().size < 3 && System.nanoTime() < end) { Thread.sleep(10); run(16) }
        assertEquals(page.getQueryParameter("code_challenge"), Spotify.challenge(asked[0].second!!["code_verifier"]!!))
        assertTrue("token stays with Spotify", asked.none { "evil" in it.first })
        pause()

        type("ete a"); settle()
        row("Été à fond").performClick(); intent().let { assertEquals("spotify:playlist:p1", it.dataString); assertEquals(Spotify.PACKAGE, it.`package`) }
        type("ninho"); settle(); real("spotify_artist")
        assertTrue("${texts()}", "Ninho" in texts() && "Lettre à une femme" in texts() && "Titre · Ninho" in texts())
        type("shiloh"); settle(); shot("spotify")
        assertTrue("${texts()}", texts().indexOf("Shiloh") < texts().indexOf("Shiloh Dynasty"))
        row("Shiloh").performClick(); assertEquals("spotify:track:t2", intent().dataString)
        val sent = asked.size
        type("0612345678"); type("12*3")
        assertEquals("numbers are not sent", sent, asked.size)
        // Six months later, or once the user takes the access back
        val works = Spotify.web
        Spotify.web = Web { url, _, _ -> if (url.endsWith("/api/token")) Web.Reply(400, """{"error":"invalid_grant"}""") else Web.Reply(401, "") }
        type("autre chose"); settle()
        assertFalse("asks to sign in again", mine.connected)
        assertTrue("${texts()}", "Spotify" in texts())
        Spotify.web = works
        mine.forget(); assertFalse(mine.connected)
        assertTrue(mine.library().isEmpty())
    }
}
