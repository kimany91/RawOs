package com.rawos.launcher

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** A conversation that waits in the notifications. Kept in memory only. */
class Letter(val key: String, val pkg: String, val app: String, val who: String, val text: String, val time: Long, val open: PendingIntent?, val reply: Notification.Action?, val field: RemoteInput?)

/** Hears the notifications, once the user has let it: messages to answer, and the music that plays. */
class Ears : NotificationListenerService() {
    override fun onListenerConnected() {
        on = this
        letters.clear()
        runCatching { activeNotifications }.getOrNull()?.sortedBy { it.postTime }?.forEach(::add)
        runCatching {
            val m = getSystemService(MediaSessionManager::class.java); val me = ComponentName(this, Ears::class.java)
            m.addOnActiveSessionsChangedListener({ Music.sessions(it.orEmpty()) }, me, Handler(Looper.getMainLooper()))
            Music.sessions(m.getActiveSessions(me))
        }
        changed()
    }

    override fun onListenerDisconnected() { on = null; letters.clear(); Music.sessions(emptyList()); changed() }
    override fun onNotificationPosted(n: StatusBarNotification) { add(n); changed() }
    override fun onNotificationRemoved(n: StatusBarNotification) { if (letters.remove(n.key) != null) changed() }

    private fun add(s: StatusBarNotification) {
        val l = read(this, s) ?: run { letters.remove(s.key); return }
        letters.remove(s.key)
        letters[s.key] = l
        while (letters.size > 20) letters.remove(letters.keys.first())
    }

    companion object {
        private var on: Ears? = null
        private val letters = LinkedHashMap<String, Letter>()
        /** Latest first. */
        val all get() = letters.values.sortedByDescending { it.time }
        var onChange: () -> Unit = {}
        private fun changed() { onChange() }

        private var here: Boolean? = null
        /** Not every build has it, see the manifest in src/debug. */
        fun here(c: Context) = here ?: runCatching { c.packageManager.getServiceInfo(ComponentName(c, Ears::class.java), 0) }.isSuccess.also { here = it }
        /** For tests. */
        internal fun pretend(it: Boolean?) { here = it }

        fun allowed(c: Context) = here(c) && Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }

        /** Null when it is not someone writing. */
        fun read(c: Context, s: StatusBarNotification): Letter? {
            val n = s.notification
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || s.isOngoing || s.packageName == c.packageName) return null
            val x = n.extras
            val talk = x.getString(Notification.EXTRA_TEMPLATE).orEmpty().endsWith("MessagingStyle")
            if (!talk && n.category != Notification.CATEGORY_MESSAGE) return null
            val last = (x.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle)
            val text = (last?.getCharSequence("text") ?: x.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
            val who = (x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: x.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim().orEmpty()
            if (text.isEmpty() || who.isEmpty()) return null
            val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
            val app = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(s.packageName, 0)).toString() } }.getOrDefault("")
            return Letter(s.key, s.packageName, app, who, text, s.postTime, n.contentIntent, reply, reply?.remoteInputs?.first { it.allowFreeFormInput })
        }

        /** Hands [text] to the app, just as the notification would. False when it is no longer there. */
        fun answer(c: Context, l: Letter, text: String): Boolean {
            val a = l.reply ?: return false
            val i = Intent()
            RemoteInput.addResultsToIntent(a.remoteInputs, i, Bundle().apply { putCharSequence(l.field!!.resultKey, text) })
            return try { a.actionIntent.send(c, 0, i); true } catch (e: PendingIntent.CanceledException) { false }
        }

        fun away(l: Letter) { letters.remove(l.key); runCatching { on?.cancelNotification(l.key) }; changed() }
        internal fun put(l: Letter) { letters[l.key] = l; changed() }
        internal fun clear() = letters.clear()
    }
}

/** What plays now: from any app with [Ears], the one that plays wins; else what Spotify itself says. */
object Music {
    class Track(
        val title: String, val artist: String, val album: String, val length: Long, val number: Long, val count: Long, val year: Long, val genre: String,
        val art: Bitmap?, val id: String, val pkg: String,
    ) { fun same(o: Track?) = o != null && o.title == title && o.artist == artist && o.album == album && (o.art == null) == (art == null) && o.length == length }

    var controller: MediaController? = null; private set
    var track: Track? = null; private set
    var state: PlaybackState? = null; private set
    class Next(val title: String, val by: String, val item: MediaSession.QueueItem? = null)
    var queue: List<Next> = emptyList(); private set
    /** Where Spotify says it plays. */
    private var device = ""
    var onChange: () -> Unit = {}

    private var all = emptyList<MediaController>()
    private val watch = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = pick()
        override fun onPlaybackStateChanged(s: PlaybackState?) = pick()
        override fun onQueueChanged(q: MutableList<MediaSession.QueueItem>?) = pick()
        override fun onSessionDestroyed() = pick()
    }

    fun sessions(list: List<MediaController>) {
        other = false
        all.forEach { runCatching { it.unregisterCallback(watch) } }
        all = list
        all.forEach { runCatching { it.registerCallback(watch, Handler(Looper.getMainLooper())) } }
        pick()
    }

    private fun pick() {
        val c = all.maxByOrNull { (if (it.playbackState?.state == PlaybackState.STATE_PLAYING) 4 else 0) + (if (it.packageName == Spotify.PACKAGE) 2 else 0) + (if (it === controller) 1 else 0) }?.takeIf { it.metadata != null }
        controller = c
        state = c?.playbackState
        val t = c?.metadata?.let { read(it, c.packageName) }
        if (t == null || !t.same(track)) track = t
        queue = c?.queue.orEmpty().let { q -> val at = q.indexOfFirst { it.queueId == state?.activeQueueItemId }; if (at >= 0) q.drop(at + 1) else q.dropWhile { it.description.title?.toString() == t?.title } }.take(12).map { Next(it.description.title?.toString().orEmpty(), it.description.subtitle?.toString().orEmpty(), it) }
        onChange()
    }

    /** How long to believe a button rather than the site. */
    private const val PATIENCE = 8000L

    // ---- Without the notifications --------------------------------------------------------

    private var last = 0L
    private var failed = false
    private var sounds = false
    private var busy = false
    private val soon = ArrayList<Long>()

    /** Something is about to change, or may have. */
    fun soon(vararg ms: Long) { val now = SystemClock.elapsedRealtime(); ms.forEach { soon += now + it } }

    /** Whether to ask Spotify again: rarely, unless there is a reason to. [sound] when the phone plays something. */
    fun due(sound: Boolean): Boolean {
        if (busy || controller != null) return false
        val now = SystemClock.elapsedRealtime()
        val since = if (last == 0L) Long.MAX_VALUE else now - last
        val wanted = soon.removeAll { it <= now }
        val turned = sound != sounds
        sounds = sound
        // Of another app, only this is known
        if (other && sound != playing && now - pressed > 1500) { show(sound, 0); onChange() }
        val over = playing && (track?.length ?: 0) > 0 && position() >= track!!.length && since > 3000
        if (!(wanted || turned || over || since > if (failed) 30_000 else if (playing || sound) 15_000 else 60_000)) return false
        busy = true; last = now
        return true
    }

    // Spotify's site learns late of what the phone does. What was just asked for here is shown
    // meanwhile, and only a later answer that agrees, or a few seconds, puts an end to it.
    private var pressed = 0L
    private var wish: Boolean? = null
    private var skipped: String? = null

    private fun show(on: Boolean, at: Long) {
        state = PlaybackState.Builder().setState(if (on) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, at, 1f, SystemClock.elapsedRealtime()).build()
    }

    /** The phone plays something and Spotify says that it is not its doing. Android does not tell whose. */
    var other = false; private set
    private var doubt = 0L

    /** Said twice: Spotify can be late to know that it plays. */
    private fun stranger(sound: Boolean): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!sound) { doubt = 0; return other }
        if (other) return true
        // After a button it is given more time
        if (pressed > 0 && now - pressed < 4500) { doubt = 0; soon(4600 - (now - pressed)); return false }
        if (doubt == 0L) { doubt = now; soon(2500); return false }
        if (now - doubt < 2000) return false
        other = true; doubt = 0; wish = null; skipped = null
        track = Track("", "", "", 0, 0, 0, 0, "", null, "", "")
        queue = emptyList(); device = ""
        show(true, 0)
        soon(4000)
        return true
    }

    /** The answer. Null when there was none: what was known stays. [sound] when the phone plays something. */
    fun heard(n: Spotify.Now?, next: List<Next>?, sound: Boolean = false) {
        busy = false; failed = n == null
        if (n == null || controller != null) return
        if (n.playing) { other = false; doubt = 0 } else if (stranger(sound)) { onChange(); return }
        // Asked before the button was touched: it cannot know
        if (pressed > 0 && last <= pressed) return
        // When it was asked counts, not when it came: it can be long on the way
        val fresh = pressed > 0 && last - pressed < PATIENCE
        // A song left paused is forgotten there, not here
        if (n.track == null) { if (track == null) queue = emptyList() else if (!fresh) show(false, position()); onChange(); return }
        // Still the song that was left, or its old time
        if (skipped != null) {
            if (fresh && n.track.id == skipped && n.at > SystemClock.elapsedRealtime() - pressed + 2000) { soon(1000); return }
            skipped = null
        }
        val on = if (wish == null || n.playing == wish || !fresh) { wish = null; n.playing } else { soon(1000); wish!! }
        // A second of difference is only the way it took: no need to jump
        val same = track?.id == n.track.id && state != null
        val mine = position()
        val at = if (same && (wish != null || on == playing && kotlin.math.abs(n.at - mine) < 3000 || !on && fresh)) mine else n.at
        track = n.track
        show(on, at)
        device = n.device
        if (next != null) queue = next
        onChange()
    }

    /** As the buttons of a headset would. */
    private fun key(c: Context, code: Int) {
        val a = c.getSystemService(android.media.AudioManager::class.java)
        for (e in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) { val t = SystemClock.uptimeMillis(); a.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, e, code, 0)) }
        pressed = SystemClock.elapsedRealtime()
        soon.clear(); soon(700, 1700, 3500)
    }

    private fun read(m: MediaMetadata, pkg: String): Track {
        fun s(vararg k: String) = k.firstNotNullOfOrNull { m.getText(it)?.toString()?.takeIf(String::isNotBlank) }.orEmpty()
        val art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        return Track(
            s(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE), s(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE), s(MediaMetadata.METADATA_KEY_ALBUM),
            m.getLong(MediaMetadata.METADATA_KEY_DURATION), m.getLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER), m.getLong(MediaMetadata.METADATA_KEY_NUM_TRACKS), m.getLong(MediaMetadata.METADATA_KEY_YEAR), s(MediaMetadata.METADATA_KEY_GENRE),
            art, s(MediaMetadata.METADATA_KEY_MEDIA_ID, MediaMetadata.METADATA_KEY_MEDIA_URI), pkg,
        )
    }

    val playing get() = state?.state == PlaybackState.STATE_PLAYING
    fun position(): Long {
        val s = state ?: return 0
        val p = if (s.state == PlaybackState.STATE_PLAYING) s.position + ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else s.position
        return p.coerceIn(0, track?.length?.takeIf { it > 0 } ?: Long.MAX_VALUE)
    }
    fun toggle(c: Context) {
        controller?.transportControls?.run { if (playing) pause() else play(); return }
        // Not "the other one": whatever the phone was doing, it ends up as the button says
        val on = !playing
        key(c, if (on) android.view.KeyEvent.KEYCODE_MEDIA_PLAY else android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)
        wish = on
        if (state != null) show(on, position())
        if (other) wish = null
    }
    fun next(c: Context) { controller?.transportControls?.run { skipToNext(); return }; skip(c, android.view.KeyEvent.KEYCODE_MEDIA_NEXT) }
    fun back(c: Context) { controller?.transportControls?.run { skipToPrevious(); return }; skip(c, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
    private fun skip(c: Context, code: Int) { key(c, code); wish = null; skipped = track?.id; if (state != null) show(playing, 0) }
    fun seek(ms: Long) { controller?.transportControls?.seekTo(ms) }
    fun jump(q: MediaSession.QueueItem) { controller?.transportControls?.skipToQueueItem(q.queueId) }

    /** What the app adds to the usual buttons, such as liking a song. */
    val extras get() = state?.customActions.orEmpty().take(2)
    fun does(a: PlaybackState.CustomAction) { controller?.transportControls?.sendCustomAction(a, a.extras) }

    /** Where the sound comes out. */
    fun output(c: Context): Pair<Int, String> {
        if (controller == null && device.isNotEmpty()) return 0 to device
        val all = c.getSystemService(android.media.AudioManager::class.java).getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
        val d = all.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == 26 || it.type == 27 }
            ?: all.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET }
        return if (d == null) R.string.mu_phone to "" else if (d.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || d.type >= 26) R.string.mu_blue to d.productName.toString() else R.string.mu_wired to ""
    }

    /** For tests and for the shop. */
    internal fun pretend(t: Track?, s: PlaybackState?) { track = t; state = s; queue = emptyList(); device = ""; last = 0; pressed = 0; wish = null; skipped = null; soon.clear(); busy = false; failed = false; sounds = false; other = false; doubt = 0; onChange() }

    fun small(b: ByteArray, side: Int): Bitmap? = BitmapFactory.Options().run {
        inJustDecodeBounds = true; BitmapFactory.decodeByteArray(b, 0, b.size, this)
        inSampleSize = max(1, min(outWidth, outHeight) / side); inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(b, 0, b.size, this)
    }
    private fun max(a: Int, b: Int) = if (a > b) a else b
    private fun min(a: Int, b: Int) = if (a < b) a else b
}
