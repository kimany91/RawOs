package com.rawos.launcher

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File

/** Widgets: adding, moving, resizing, removing, and what each one shows at every size. */
class WidgetTest : OnPhone() {
    private val dp get() = activity.resources.displayMetrics.density

    @After fun after() { Weather.source = Source.real; Weather.clock = System::currentTimeMillis; Weather.reset(); Music.pretend(null, null); Ears.clear(); Ears.pretend(null) }

    private fun weather() {
        Weather.reset(); Weather.source = Paris.source; Weather.clock = { Paris.NOW }
        activity.getSharedPreferences("weather", 0).edit().putString("chosen", Place("Paris", 48.85, 2.35).json().toString()).commit()
        val w = Weather.of(activity); w.refresh(true)
        val end = System.currentTimeMillis() + 20_000
        while ((w.report == null || w.busy) && System.currentTimeMillis() < end) { Thread.sleep(10); run(1) }
        assertNotNull(w.report)
    }

    private fun with(vararg s: Spot) { Prefs(activity).widgets = Spot.save(s.toList()); launch() }
    private fun cover() = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).run { drawColor(0xFF20407A.toInt()); drawCircle(300f, 260f, 170f, android.graphics.Paint().apply { color = 0xFFE8A33D.toInt() }) } }
    private fun song() = Music.pretend(Music.Track("Rue de la pluie", "Les Carrés", "Dot Matrix (édition longue)", 214_000, 3, 11, 2026, "Électro", cover(), "", "com.spotify.music"), PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 84_000, 1f, 0).build())

    /** Each widget at every size it can take, on one sheet. */
    @Test fun `every widget at every size`() {
        weather(); song()
        val me = PendingIntent.getActivity(activity, 0, Intent("x"), PendingIntent.FLAG_IMMUTABLE)
        for ((i, p) in listOf("Alex" to "On se voit ce soir ?", "Week-end" to "Sam : je ramène à boire, quelqu’un prend le reste ?", "Lina" to "👍").withIndex()) Ears.put(Letter("$i", "x", listOf("Instagram", "WhatsApp", "Messages")[i], p.first, p.second, System.currentTimeMillis() - i * 700_000L, me, if (i < 2) Notification.Action.Builder(null as android.graphics.drawable.Icon?, "r", me).build() else null, null))
        for (dark in listOf(true, false)) {
            Skin.dark = dark
            fun sheet(name: String, all: List<Triple<Kind, Int, Int>>, data: Map<Kind, JSONObject> = emptyMap(), sample: Boolean = false) {
                val out = Bitmap.createBitmap(2160, 2000, Bitmap.Config.ARGB_8888); val c = Canvas(out); c.drawColor(if (dark) Color.BLACK else 0xFFE4E4E0.toInt())
                val u = home.size.toFloat(); val g = 30f; var x = g; var y = g; var tall = 0f
                for ((k, w, h) in all) {
                    val ww = u * w + (w - 1) * home.gap; val hh = home.rowStep * (h - 1) + u
                    if (x + ww > 2160 - g) { x = g; y += tall + g; tall = 0f }
                    val v = WidgetView.make(activity, Spot(90, k, 0, 0, 0, w, h, data[k] ?: JSONObject()), (home.widgets.first().desk)).apply { this.sample = sample; shape(ww, hh) }
                    val f = android.widget.FrameLayout(activity); f.addView(v); v.measure(View.MeasureSpec.makeMeasureSpec(ww.toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(hh.toInt(), View.MeasureSpec.EXACTLY)); v.layout(0, 0, ww.toInt(), hh.toInt())
                    v.tick()
                    c.save(); c.translate(x, y); v.draw(c); c.restore()
                    x += ww + g; tall = maxOf(tall, hh)
                }
                File("build/shots").mkdirs(); File("build/shots/w_${name}_${if (dark) "dark" else "light"}.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            fun k(k: Kind, vararg s: Pair<Int, Int>) = s.map { Triple(k, it.first, it.second) }
            sheet("weather", k(Kind.WEATHER, 1 to 1, 2 to 1, 4 to 1, 2 to 2, 4 to 2, 3 to 2, 4 to 3, 4 to 5))
            sheet("music", k(Kind.MUSIC, 2 to 1, 4 to 1, 2 to 2, 4 to 2, 4 to 3) + k(Kind.MESSAGES, 4 to 1, 2 to 2, 4 to 2, 4 to 3))
            if (dark) sheet("sample", Kind.entries.map { Triple(it, it.w, it.h) }, sample = true)
            sheet("small", k(Kind.CLOCK, 2 to 1, 2 to 2, 4 to 2) + k(Kind.DATE, 1 to 1, 2 to 1, 2 to 2) + k(Kind.BATTERY, 1 to 1, 2 to 1, 2 to 2, 4 to 1) + k(Kind.YEAR, 2 to 2, 4 to 2) + k(Kind.NOTE, 2 to 2, 4 to 1) + k(Kind.COUNT, 2 to 1, 2 to 2, 4 to 1) + k(Kind.TIMER, 2 to 1, 2 to 2, 4 to 2) + k(Kind.PERSON, 1 to 1, 2 to 1) + k(Kind.SWITCHES, 4 to 1, 2 to 2, 4 to 2),
                mapOf(Kind.NOTE to JSONObject().put("text", "+ Pain\n- Piles\n- Rappeler Alex\nCode du portail : 4 chiffres"), Kind.COUNT to JSONObject().put("title", "Vacances").put("day", java.time.LocalDate.now().plusDays(23).toString()).put("from", java.time.LocalDate.now().minusDays(10).toString()), Kind.PERSON to JSONObject().put("name", "Alex Martin").put("number", "0600000000")))
        }
    }

    private fun at(v: View): FloatArray { val p = IntArray(2); v.getLocationInWindow(p); return floatArrayOf((p[0] + v.width / 2) / dp, (p[1] + v.height / 2) / dp) }

    @Test fun `without notification access the music comes from Spotify`() {
        Ears.pretend(false)
        var asked = ArrayList<String>(); var song = "Un"; var playing = true; var reply = 200
        val art = cover(); val loads = ArrayList<String>()
        val real = Spotify.cover; Spotify.cover = { loads += it; art }
        Spotify.web = Web { url, token, form ->
            asked += url.substringAfter("/v1")
            fun t(n: String) = """{"name":"$n","uri":"spotify:track:$n","duration_ms":200000,"track_number":3,"artists":[{"name":"Les Carrés"},{"name":"Lina"}],"album":{"name":"Dot Matrix","release_date":"2026-02-01","total_tracks":11,"images":[{"url":"https://i.scdn.co/640","width":640},{"url":"https://i.scdn.co/300","width":300},{"url":"https://i.scdn.co/64","width":64}]}}"""
            when {
                form != null -> Web.Reply(200, """{"access_token":"t","expires_in":3600,"scope":"user-library-read user-read-playback-state"}""")
                token == null -> Web.Reply(401, "")
                "/queue" in url -> Web.Reply(200, """{"queue":[${t("Deux")},${t("Trois")},${t("Quatre")}]}""")
                "/me/player" in url -> if (reply == 200) Web.Reply(200, """{"is_playing":$playing,"progress_ms":84000,"device":{"name":"Enceinte du salon"},"item":${t(song)}}""") else Web.Reply(reply, """{"error":{"message":"Insufficient client scope"}}""")
                else -> Web.Reply(404, "")
            }
        }
        val sp = activity.getSharedPreferences(Spotify.FILE, 0); val id = "0123456789abcdef0123456789abcdef"
        fun until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 20_000_000_000L; while (!ok() && System.nanoTime() < end) { Thread.sleep(5); run(100) }; assertTrue(what, ok()) }
        // Connected before this version: Spotify has to be asked again
        sp.edit().putString("client", id).putString("refresh", "r").commit()
        with(Spot(1, Kind.MUSIC, 0, 0, 0, 4, 3)); run(1100)
        assertTrue(asked.toString(), asked.isEmpty()); shot("music_again")
        started.clear(); home.widgets.single().performClick(); run(300)
        assertTrue(shadowOf(activity).nextStartedActivity.data!!.getQueryParameter("scope")!!.contains("user-read-playback-state"))
        // Connected
        sp.edit().putString("scope", "user-read-playback-state").commit(); launch()
        until("heard") { Music.track?.title == "Un" && Music.queue.size == 3 }
        val t = Music.track!!
        assertEquals("Les Carrés, Lina", t.artist); assertEquals(2026L, t.year); assertEquals(listOf("https://i.scdn.co/300"), loads); assertTrue(Music.playing)
        assertEquals("Enceinte du salon", Music.output(activity).second); shot("music_spotify")
        // Left alone for a while, then asked again, without loading the cover once more
        fun calls() = asked.count { it.startsWith("/me/player?") }
        val n = calls(); run(9000); assertEquals(n, calls()); until("again") { calls() > n }; run(200); assertEquals(1, loads.size)
        assertTrue(Music.position() in 84_000..86_000)
        // The buttons answer at once, and what they did is checked
        Music.toggle(activity); assertFalse(Music.playing)
        song = "Deux"; playing = false; Music.next(activity); until("next") { Music.track?.title == "Deux" }; assertFalse(Music.playing)
        // Offline: what was known stays. Access taken back: asks to connect
        Spotify.web.let { w -> Spotify.web = Web { _, _, _ -> throw java.io.IOException("offline") }; Music.soon(0); run(3000); assertEquals("Deux", Music.track?.title); Spotify.web = w }
        reply = 403; Music.soon(0); until("scope gone") { !Spotify(activity).hears }
        Spotify.cover = real; Spotify(activity).forget()
        // Nothing left that would need the notifications
        shop.open(home.size, home.gap, home.margin, home.rowStep); settle()
        fun all(v: View): List<WidgetView> = if (v is WidgetView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        assertFalse(all(shop).any { it.spot.kind == Kind.MESSAGES }); assertEquals(Kind.entries.size - 1, all(shop).size)
        with(Spot(1, Kind.MESSAGES, 0, 0, 0), Spot(2, Kind.DATE, 0, 0, 3)); assertEquals(listOf(Kind.DATE), home.widgets.map { it.spot.kind })
    }

    /** A song on Spotify, then a file in another app: only the sound of the phone tells them apart. */
    @Test fun `what another app plays is not taken for the song of Spotify`() {
        Ears.pretend(false)
        val audio = activity.getSystemService(android.media.AudioManager::class.java)
        fun sound(on: Boolean) = shadowOf(audio).setIsMusicActive(on)
        var playing = true
        Spotify.web = Web { url, _, form ->
            if (form != null) Web.Reply(200, """{"access_token":"t","expires_in":3600,"scope":"user-read-playback-state"}""")
            else if ("/me/player?" !in url) Web.Reply(404, "")
            else Web.Reply(200, """{"is_playing":$playing,"progress_ms":186000,"device":{"name":"x"},"item":{"name":"Un","uri":"spotify:track:Un","duration_ms":188000,"track_number":2,"artists":[{"name":"Les Carrés"}],"album":{"name":"Dot Matrix","release_date":"2013-02-01","total_tracks":10}}}""")
        }
        activity.getSharedPreferences(Spotify.FILE, 0).edit().putString("client", "x").putString("refresh", "r").putString("scope", "user-read-playback-state").commit()
        sound(true)
        with(Spot(1, Kind.MUSIC, 0, 0, 0, 4, 2))
        fun wait(what: String, ms: Int, ok: () -> Boolean) { var t = 0; while (!ok() && t < ms) { Thread.sleep(3); run(100); t += 100 }; assertTrue(what, ok()) }
        wait("Spotify", 60_000) { Music.track?.title == "Un" && Music.playing }; run(3000); assertFalse(Music.other)
        // Away in the files, where a sound is played, and back
        control!!.pause(); run(2000); playing = false; control!!.resume()
        wait("another app", 9000) { Music.other }
        assertTrue(Music.playing); assertEquals("", Music.track!!.title); assertEquals(0L, Music.track!!.length)
        run(200); shot("music_other"); val w = home.widgets.single(); assertEquals("Autre son, Une autre app", w.contentDescription)
        // The buttons are for that one, and it stays so as long as Spotify is silent
        Music.toggle(activity); assertFalse(Music.playing); sound(false); for (i in 1..200) { Thread.sleep(1); run(100); assertFalse(Music.playing); assertTrue(Music.other) }
        Music.toggle(activity); assertTrue(Music.playing); sound(true); for (i in 1..100) { Thread.sleep(1); run(100); assertTrue(Music.playing); assertTrue(Music.other) }
        // It stops by itself
        sound(false); wait("silence", 3000) { !Music.playing }
        // Spotify again, with its song, its time and its album
        playing = true; sound(true); Music.soon(0); wait("Spotify again", 9000) { !Music.other && Music.track?.title == "Un" && Music.playing }
        // Paused both, and the button wakes the other one up: seen within a few seconds
        playing = false; sound(false); Music.soon(0); wait("paused", 9000) { !Music.playing }; run(9000)
        assertEquals("Un", Music.track!!.title); Music.toggle(activity); sound(true)
        wait("not Spotify", 12_000) { Music.other }
        for ((c, r) in listOf(2 to 2, 4 to 1, 4 to 4)) { with(Spot(1, Kind.MUSIC, 0, 0, 0, c, r)); wait("again", 20_000) { Music.other }; run(200); shot("music_other_$c$r") }
        Spotify(activity).forget()
    }

    /** Spotify's site only learns of what the phone does a moment later. */
    @Test fun `play and pause never jump back`() {
        Ears.pretend(false)
        fun now() = SystemClock.elapsedRealtime()
        // What the phone does, and since when; the site says what was true [late] ago
        val real = ArrayList<Triple<Long, Boolean, String>>(); var late = 2500L; var none = false
        real += Triple(now() - 84_000L, true, "Un")
        Spotify.web = Web { url, _, form ->
            if (form != null) Web.Reply(200, """{"access_token":"t","expires_in":3600,"scope":"user-read-playback-state"}""")
            else if ("/me/player?" !in url) Web.Reply(404, "") else if (none) Web.Reply(204, "") else synchronized(real) {
                val t = now() - late
                val (_, on, song) = real.last { it.first <= t }
                val at = real.withIndex().sumOf { (i, r) -> if (r.third == song && r.second && r.first <= t) minOf(t, real.getOrNull(i + 1)?.first ?: t) - r.first else 0L }
                Web.Reply(200, """{"is_playing":$on,"progress_ms":$at,"device":{"name":"x"},"item":{"name":"$song","uri":"spotify:track:$song","duration_ms":200000}}""")
            }
        }
        activity.getSharedPreferences(Spotify.FILE, 0).edit().putString("client", "x").putString("refresh", "r").putString("scope", "user-read-playback-state").commit()
        with(Spot(1, Kind.MUSIC, 0, 0, 0, 4, 2))
        val end = System.nanoTime() + 20_000_000_000L
        while (Music.track == null && System.nanoTime() < end) { Thread.sleep(5); run(100) }
        val w = home.widgets.single() as MusicWidget
        // On the button itself, in the middle under the bar
        fun tap(dx: Float) { val at = IntArray(2); w.getLocationInWindow(at); val wide = w.width / dp; val side = minOf(w.height / dp - 82, wide * 0.36f, 150f); val y = at[1] / dp + side + 54; val x = (at[0] + w.width / 2) / dp + dx; val d = now(); touch(MotionEvent.ACTION_DOWN, x, y, d); run(32); touch(MotionEvent.ACTION_UP, x, y, d); run(32) }
        fun holds(what: String, ms: Int, ok: () -> Boolean) { for (t in 0..ms step 100) { assertTrue("$what after $t ms", ok()); Thread.sleep(3); run(100) } }
        fun does(on: Boolean, song: String = "Un") = synchronized(real) { real += Triple(now(), on, song); Unit }
        assertTrue(Music.playing)
        shot("music_play")
        tap(0f); does(false); holds("paused", 12_000) { !Music.playing }
        val at = Music.position()
        tap(0f); does(true); holds("playing", 12_000) { Music.playing && Music.position() >= at - 50 }
        // Quickly, several times
        tap(0f); does(false); run(300); tap(0f); does(true); run(300); tap(0f); does(false); holds("paused again", 9000) { !Music.playing }
        // What the phone was asked for: the same whatever it was doing
        val keys = shadowOf(activity.getSystemService(android.media.AudioManager::class.java)).dispatchedMediaKeyEvents.filter { it.action == android.view.KeyEvent.ACTION_DOWN }.map { it.keyCode }
        val play = android.view.KeyEvent.KEYCODE_MEDIA_PLAY; val pause = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
        assertEquals(listOf(pause, play, pause, play, pause), keys)
        // The next one: from its start, and never the old one's time again
        tap(52f); does(true, "Deux"); holds("next", 6000) { Music.position() < 9000 }; assertEquals("Deux", Music.track!!.title); assertTrue(Music.playing)
        // Spotify forgets what is paused for long: it can still be played from here
        tap(0f); does(false, "Deux"); run(8000); none = true; holds("kept", 9000) { !Music.playing && Music.track?.title == "Deux" }; Music.soon(0); holds("kept", 3000) { Music.track?.title == "Deux" }
        // Refused by the phone: the truth comes back
        none = false; tap(0f); assertTrue(Music.playing); for (i in 1..30) if (Music.playing) { Thread.sleep(20); run(1000) }; assertFalse(Music.playing)
        Spotify(activity).forget()
    }

    @Test fun `a widget comes from the shop, grows, moves and goes`() {
        val y = home.height / dp - 5; var down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, 3f, y, down); run(700); touch(MotionEvent.ACTION_UP, 3f, y, down); settle()
        named(bubble, "Widgets").performClick(); settle(); shot("shop_1")
        assertTrue(shop.isOpen)
        val scroll = shop.getChildAt(0) as android.widget.ScrollView
        scroll.scrollBy(0, 1500); run(100); shot("shop_2")
        fun all(v: View): List<WidgetView> = if (v is WidgetView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        assertEquals(Kind.entries.size, all(shop).size)
        val before = home.widgets.size
        all(shop).first { it.spot.kind == Kind.SCREEN }.performClick(); settle()
        assertFalse(shop.isOpen); assertEquals(before + 1, home.widgets.size)
        val w = home.widgets.last()
        assertEquals(w, home.editing); assertEquals(View.VISIBLE, w.visibility); shot("widget_added")
        // The handle under it, one row down
        val p = IntArray(2); w.getLocationInWindow(p)
        val mx = (p[0] + w.width / 2) / dp; val by = (p[1] + w.height) / dp
        val was = w.spot.copy()
        swipe(mx, by, mx, by + home.rowStep / dp, ms = 500) { shot("widget_sizing") }
        settle(); shot("widget_sized")
        assertEquals("${w.spot.row} ${w.spot.w}x${w.spot.h}", if (was.row + was.h < home.rows) was.h + 1 else was.h, w.spot.h)
        // Kept, and nothing lies under it
        assertEquals(w.spot.h, Spot.parse(Prefs(activity).widgets!!).last().h)
        val f = android.graphics.RectF(w.translationX, w.translationY, w.translationX + w.width, w.translationY + w.height)
        for (t in tiles().filter { it.visibility == View.VISIBLE && !it.docked }) assertFalse(t.app!!.label, f.contains(t.translationX + t.width / 2, t.translationY + t.width / 2))
        assertTrue(activity.run { @Suppress("DEPRECATION") onBackPressed(); true }); settle(); assertNull(home.editing)
        // Held: a menu, then it follows the finger
        val c = at(w); val row = w.spot.row
        down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, c[0], c[1], down); run(700); assertTrue(bubble.isOpen); shot("widget_menu"); touch(MotionEvent.ACTION_UP, c[0], c[1], down); settle()
        named(bubble, "Retirer de l’accueil").performClick(); settle()
        assertEquals(before, home.widgets.size); assertFalse(Spot.parse(Prefs(activity).widgets!!).any { it.kind == Kind.SCREEN }); assertTrue(row >= 0)
    }

    @Test fun `held and pulled a widget moves and apps make room`() {
        with(Spot(1, Kind.NOTE, 0, 0, 0), Spot(2, Kind.CLOCK, 0, 2, 0))
        val w = home.widgets.first { it is NoteWidget }; val c = at(w)
        val names = visible().size
        swipe(c[0], c[1], c[0], c[1] + home.rowStep / dp * 2, hold = true, ms = 600) { shot("widget_moving") }
        settle(); shot("widget_moved")
        assertEquals(2, w.spot.row); assertEquals(0, w.spot.col); assertFalse(bubble.isOpen)
        assertEquals(names, visible().size)
        assertEquals(2, Spot.parse(Prefs(activity).widgets!!).first { it.kind == Kind.NOTE }.row)
    }

    @Test fun `the home screen with widgets`() {
        weather(); song()
        with(Spot(1, Kind.WEATHER, 0, 0, 0), Spot(2, Kind.MUSIC, 0, 0, 2), Spot(3, Kind.CLOCK, 0, 0, 4), Spot(4, Kind.DATE, 0, 2, 4), Spot(5, Kind.BATTERY, 0, 3, 4))
        weather(); song(); settle(); shot("home_widgets")
        home.widgets.first { it is WeatherWidget }.performClick()
        assertEquals(SkyActivity::class.java.name, shadowOf(activity).nextStartedActivity.component!!.className)
    }

    @Test fun `a note is written and its boxes are ticked`() {
        with(Spot(1, Kind.NOTE, 0, 0, 0))
        val w = home.widgets.single() as NoteWidget
        w.performClick(); settle(); assertTrue(ask.isOpen); shot("note_ask")
        say("- Pain\n- Lait"); assertFalse(ask.isOpen)
        assertEquals("- Pain\n- Lait", Spot.parse(Prefs(activity).widgets!!).single().data.getString("text"))
    }

    @Test fun `a message is read and answered`() {
        val c = RuntimeEnvironment.getApplication()
        val intent = PendingIntent.getBroadcast(c, 0, Intent("answered").setPackage(c.packageName), PendingIntent.FLAG_MUTABLE)
        val input = RemoteInput.Builder("words").build()
        fun note(b: Notification.Builder.() -> Unit) = Notification.Builder(c, "x").setSmallIcon(1).apply(b).build()
        fun sbn(n: Notification) = android.service.notification.StatusBarNotification("com.instagram.android", "com.instagram.android", 1, null, 0, 0, 0, n, android.os.Process.myUserHandle(), 5L)
        val who = android.app.Person.Builder().setName("Alex").build()
        val n = note { setStyle(Notification.MessagingStyle(android.app.Person.Builder().setName("Moi").build()).addMessage("Salut", 1, who).addMessage("Tu viens ?", 2, who)); setContentTitle("Alex"); addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Répondre", intent).addRemoteInput(input).build()) }
        val l = Ears.read(c, sbn(n))!!
        assertEquals("Tu viens ?", l.text); assertEquals("Alex", l.who); assertNotNull(l.reply)
        // Neither adverts nor the summary of a group
        assertNull(Ears.read(c, sbn(note { setContentTitle("Promo"); setContentText("-50 %") })))
        assertNull(Ears.read(c, sbn(note { setCategory(Notification.CATEGORY_MESSAGE); setContentTitle("x"); setContentText("y"); setGroup("g"); setGroupSummary(true) })))
        assertTrue(Ears.answer(c, l, "J’arrive")); run(16)
        val sent = shadowOf(c).broadcastIntents.last { it.action == "answered" }
        assertEquals("J’arrive", RemoteInput.getResultsFromIntent(sent).getCharSequence("words").toString())
        intent.cancel(); assertFalse(Ears.answer(c, l, "trop tard"))
    }

    @Test fun `accounts opened once are remembered`() {
        val i = Instagram(activity); i.meet("@Some.One"); i.meet("other"); i.meet("some.one")
        assertEquals(listOf("some.one", "other"), Instagram(activity).recent)
        i.forget(); assertTrue(Instagram(activity).recent.isEmpty())
    }

    @Test fun `photos turn and fill their frame`() {
        val f = File(activity.filesDir, "a.png").apply { outputStream().use { cover().compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val g = File(activity.filesDir, "b.png").apply { outputStream().use { Bitmap.createBitmap(900, 300, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(0xFF3A7A4A.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        with(Spot(1, Kind.PHOTO, 0, 0, 0, 4, 3, JSONObject().put("photos", org.json.JSONArray(listOf("file://$f", "file://$g", "file:///gone.png")))))
        val w = home.widgets.single() as PhotoWidget
        fun middle(): Int { val b = Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888); w.draw(Canvas(b)); return b.getPixel((w.width / 2).toInt(), (w.height / 2).toInt()) }
        fun until(c: Int) { val end = System.currentTimeMillis() + 10_000; while (middle() != c && System.currentTimeMillis() < end) { Thread.sleep(5); run(32) }; assertEquals(Integer.toHexString(c), Integer.toHexString(middle())) }
        until(0xFFE8A33D.toInt()); shot("photo")
        w.performClick(); run(300); until(0xFF3A7A4A.toInt())
        // The one that is gone is skipped
        w.performClick(); run(300); until(0xFFE8A33D.toInt())
    }
}
