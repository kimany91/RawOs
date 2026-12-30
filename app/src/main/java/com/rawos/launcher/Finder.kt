package com.rawos.launcher

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import android.provider.Settings
import android.telephony.PhoneNumberUtils
import android.text.format.DateUtils
import android.text.format.Formatter
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.Executors

/** What stands in the square at the start of a result. */
sealed class Face {
    class Letter(val name: String) : Face()
    class Sign(val glyph: Glyph) : Face()
    /** A picture, with a sign until it is loaded. */
    class Picture(val uri: Uri, val glyph: Glyph, val thumbnail: Boolean) : Face()
    class Logo(val icon: () -> Icon?) : Face()
}

class Tool(val glyph: Glyph, val label: Int, val go: () -> Unit)

/** One result. A lower [rank] is a better match. */
class Hit(val title: String, val sub: String, val rank: Int, val face: Face?, val tools: List<Tool> = emptyList(), val go: () -> Unit) {
    /** Rank once habits are taken into account. */
    var order = rank.toFloat()
}

/** Results of one source, under the name and icon of the app they belong to. */
class Section(val kind: Kind, val title: String, val hits: List<Hit>, val home: List<Intent> = emptyList()) {
    enum class Kind { CALC, LINKS, SETTINGS, CONTACTS, CALLS, AGENDA, INSTAGRAM, SPOTIFY, FILES, GALLERY }

    val best get() = hits.minOfOrNull { it.order } ?: 9f
}

/**
 * Searches everything on the phone, off the main thread. Settings, contacts, calls and
 * events are kept in memory while search is open; files are asked to the media index, and
 * songs to Spotify when the user has connected it.
 */
class Finder(
    private val c: Activity,
    private val spotify: Spotify,
    private val instagram: Instagram,
    private val start: (List<Intent>) -> Unit,
    private val own: () -> Unit,
) {
    enum class Source(val label: Int, vararg val permissions: String) {
        CONTACTS(R.string.src_contacts, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE),
        CALLS(R.string.src_calls, Manifest.permission.READ_CALL_LOG),
        AGENDA(R.string.src_agenda, Manifest.permission.READ_CALENDAR),
        FILES(R.string.src_files, Manifest.permission.READ_EXTERNAL_STORAGE),
        INSTAGRAM(R.string.src_instagram),
        SPOTIFY(R.string.src_spotify);

        /** Set up by hand rather than with an Android permission. */
        val linked get() = permissions.isEmpty()
    }

    private class Person(val id: Long, val key: String, val name: String, val photo: String?) {
        val numbers = LinkedHashSet<String>()
        val others = LinkedHashSet<String>()
        val search = Search.normalize(name)
    }
    private class Call(val name: String?, val number: String, val at: Long, val type: Int)
    private class Event(val id: Long, val title: String, val place: String, val from: Long, val to: Long, val allDay: Boolean)
    private class Page(val name: String, val path: String, words: String, val intent: Intent) {
        val search = Search.normalize(name)
        val more = Search.normalize("$path $words")
    }

    private val worker = Executors.newSingleThreadExecutor()
    /** The network can be slow: it must not hold the rest back. */
    private val online = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(c)
    private val habits = Habits(prefs.habits)
    private val today get() = LocalDate.now().toEpochDay()
    private val resolver get() = c.contentResolver
    private val launcher = c.getSystemService(LauncherApps::class.java)
    @Volatile private var generation = 0
    @Volatile private var signal = CancellationSignal()

    // Only touched by the worker
    private var people = emptyList<Person>()
    private var calls = emptyList<Call>()
    private var events = emptyList<Event>()
    private var links = emptyList<ShortcutInfo>()
    private var pages = emptyList<Page>()
    private var pagesFor: Locale? = null
    @Volatile private var music = emptyList<Spotify.Item>()

    /** Replaced in tests: the simulator has no storage. */
    internal var allFiles = { Build.VERSION.SDK_INT >= 30 && runCatching { Environment.isExternalStorageManager() }.getOrDefault(false) }

    fun has(s: Source) = when {
        s == Source.SPOTIFY -> spotify.connected
        s == Source.INSTAGRAM -> instagram.people.isNotEmpty()
        s == Source.FILES && Build.VERSION.SDK_INT >= 30 -> allFiles()
        else -> c.checkSelfPermission(s.permissions[0]) == PackageManager.PERMISSION_GRANTED
    }

    /** Packages of the installed apps: a source without its app is not offered. */
    var installed = emptySet<String>()

    fun sources() = Source.entries.filter {
        (it != Source.SPOTIFY || Spotify.PACKAGE in installed) && (it != Source.INSTAGRAM || Instagram.PACKAGE in installed)
    }

    fun missing() = sources().filterNot(::has)

    /** Reads the lists that are searched in memory. Call it each time search opens. */
    fun prepare() {
        worker.execute(::readAll)
        online.execute {
            if (music.isEmpty()) music = quietly(spotify::library)
            if (quietly { listOf(spotify.sync()) }.firstOrNull() == true) music = quietly(spotify::library)
        }
    }

    /** The user connected or left Spotify. */
    fun musicChanged() { online.execute { music = quietly(spotify::library) } }

    private fun readAll() {
        people = if (has(Source.CONTACTS)) quietly(::readPeople) else emptyList()
        calls = if (has(Source.CALLS)) quietly(::readCalls) else emptyList()
        events = if (has(Source.AGENDA)) quietly(::readEvents) else emptyList()
        links = quietly(::readLinks)
        if (has(Source.FILES)) quietly { listOf(readExport()) }
        val locale = c.resources.configuration.locales[0]
        if (pagesFor != locale) { pages = quietly(::readPages); pagesFor = locale }
    }

    fun stop() { generation++; signal.cancel(); worker.shutdown(); online.shutdown() }

    // ---- Habits ---------------------------------------------------------------------------

    fun boost(key: String) = synchronized(habits) { habits.boost(key, today) }

    fun used(key: String) { synchronized(habits) { habits.used(key, today); prefs.habits = habits.save() } }

    private fun key(kind: Section.Kind, title: String) = "$kind:$title"

    // ---- Searching ------------------------------------------------------------------------

    /**
     * [found] is called on the main thread, first with everything that is in memory, then
     * again as files and songs come in. What comes later goes below, so that nothing moves
     * away from under a finger.
     */
    fun find(text: String, apps: List<App>, found: (sections: List<Section>, done: Boolean) -> Unit) {
        val gen = ++generation
        signal.cancel()
        val stop = CancellationSignal().also { signal = it }
        if (text.isBlank()) return
        val q = Search.normalize(text)

        // These three are only touched on the main thread
        var quick: List<Section>? = null
        var slow: List<Section>? = null
        var songs: List<Hit>? = null
        fun tell() {
            val first = quick ?: return
            if (gen != generation) return
            val late = songs.orEmpty()
            val known = first.firstOrNull { it.kind == Section.Kind.SPOTIFY }
            val all = if (late.isEmpty()) first else if (known == null) first + music(late) else {
                val more = late.filter { l -> known.hits.none { it.title == l.title && it.sub == l.sub } }
                first.map { if (it === known) music(it.hits + more) else it }
            }
            // A mere guess at an account name waits, and goes after what was really found
            val (guess, sure) = all.partition { it.kind == Section.Kind.INSTAGRAM && it.best >= GUESS }
            found(sure + (if (songs != null) guess else emptyList()) + slow.orEmpty(), slow != null && songs != null)
        }

        worker.execute {
            if (gen != generation) return@execute
            val list = listOfNotNull(calc(text)) + links(q, apps) +
                listOfNotNull(settings(q, apps), contacts(q), calls(q), agenda(q), insta(q), mine(q)).sortedBy { it.best }
            val files = has(Source.FILES)
            main.post { quick = list; if (!files) slow = emptyList(); tell() }
            if (!files) return@execute
            val more = quietly { listOfNotNull(files(q, stop)) } + quietly { listOfNotNull(gallery(q, stop)) }
            if (!stop.isCanceled) main.post { slow = more; tell() }
        }

        // Numbers and sums are nobody else's business; wait for a pause in typing for the rest
        if (!spotify.connected || q.length < 2 || q.none { it.isLetter() }) { songs = emptyList(); return }
        main.postDelayed({
            if (gen == generation && !online.isShutdown) online.execute {
                val hits = quietly { if (gen == generation) spotify.search(text) else emptyList() }
                    .mapIndexed { i, s -> hit(s, i) to Search.rank(s.more, q) }
                main.post {
                    // Spotify always answers something: keep what matches, or all of it if nothing else does
                    val good = hits.filter { it.second >= 0 }.ifEmpty { if (quick.orEmpty().isEmpty() && slow.orEmpty().isEmpty() && q.length >= 4) hits else emptyList() }
                    songs = good.map { it.first }
                    tell()
                }
            }
        }, 300)
    }

    private fun <T> quietly(read: () -> List<T>): List<T> = try { read() } catch (e: Exception) {
        // One source that fails must not hide the others
        if (e !is android.os.OperationCanceledException) android.util.Log.w("RawOs", "search", e)
        emptyList()
    }

    private fun section(kind: Section.Kind, title: Int, hits: List<Hit>, vararg home: Intent) =
        if (hits.isEmpty()) null else {
            for (h in hits) h.order = h.rank - boost(key(kind, h.title))
            Section(kind, c.getString(title), hits.sortedBy { it.order }.take(MOST).map { remember(kind, it) }, home.toList())
        }

    /** Opening a result makes it come first next time. */
    private fun remember(kind: Section.Kind, h: Hit) = Hit(h.title, h.sub, h.rank, h.face, h.tools) { used(key(kind, h.title)); h.go() }.also { it.order = h.order }

    private fun app(category: String) = Intent(Intent.ACTION_MAIN).addCategory(category)

    // ---- Calculator -----------------------------------------------------------------------

    private fun calc(text: String): Section? {
        val v = Calc.eval(text) ?: return null
        val copy = {
            c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(v, v))
            if (Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(c, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
        }
        return section(Section.Kind.CALC, R.string.s_calc, listOf(Hit("= $v", c.getString(R.string.copy), 0, null, go = copy)))
    }

    // ---- Shortcuts inside apps ------------------------------------------------------------

    private fun readLinks(): List<ShortcutInfo> {
        // Only the default launcher may see them
        if (!launcher.hasShortcutHostPermission()) return emptyList()
        val query = LauncherApps.ShortcutQuery().setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
        )
        return launcher.profiles.flatMap { u -> quietly { launcher.getShortcuts(query, u).orEmpty() } }
            .filter { it.isEnabled }.distinctBy { it.`package` + it.id + it.userHandle }
    }

    private fun links(q: String, apps: List<App>): List<Section> {
        fun of(s: ShortcutInfo) = apps.firstOrNull { it.component.packageName == s.`package` && it.user == s.userHandle }
        fun hit(s: ShortcutInfo, sub: String, rank: Int): Hit {
            val icon by lazy {
                runCatching { launcher.getShortcutIconDrawable(s, android.util.DisplayMetrics.DENSITY_XXHIGH) }.getOrNull()
                    ?.let { Icons.render(it, c.dp(44), of(s)?.icon?.mask == false) }
            }
            return Hit((s.longLabel ?: s.shortLabel ?: s.id).toString(), sub, rank, Face.Logo { icon ?: of(s)?.icon }) {
                try { launcher.startShortcut(s, null, null) } catch (e: Exception) { of(s)?.let { start(listOf(Intent(Intent.ACTION_MAIN).setComponent(it.component))) } }
            }
        }
        val best = Search.filter(apps.filter { Search.rank(it.search, q) in 0..1 }, q) { it.search }.firstOrNull()
        val inside = links.filter { best != null && it.`package` == best.component.packageName && it.userHandle == best.user }.sortedBy { it.rank }
        val named = links.filter { it !in inside }.mapNotNull { s ->
            val r = Search.rank(Search.normalize((s.longLabel ?: s.shortLabel ?: "").toString()), q)
            if (r < 0) null else hit(s, of(s)?.label ?: return@mapNotNull null, r)
        }
        return listOfNotNull(
            if (inside.isEmpty()) null else Section(Section.Kind.LINKS, best!!.label, inside.map { hit(it, "", 0) }),
            section(Section.Kind.LINKS, R.string.s_links, named),
        )
    }

    // ---- Settings -------------------------------------------------------------------------

    /** Known pages, pages other apps add to settings, and every page the settings app itself opens to others. */
    private fun readPages(): List<Page> {
        val pm = c.packageManager
        fun usable(a: ActivityInfo?) = a != null && a.exported && (a.permission == null || c.checkSelfPermission(a.permission) == PackageManager.PERMISSION_GRANTED)
        val root = c.getString(R.string.s_settings)
        val out = ArrayList<Page>()

        for (line in c.resources.getStringArray(R.array.pages)) {
            val (id, name, path, words) = line.split('|')
            val action = when {
                id.startsWith("intent.") -> "android.intent.action." + id.removePrefix("intent.")
                else -> "android.settings.$id"
            }
            val intent = Intent(action)
            if (usable(pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo)) out += Page(name, path, words, intent)
        }

        for (action in listOf("EXTRA_SETTINGS", "IA_SETTINGS", "SETTINGS")) {
            for (r in pm.queryIntentActivities(Intent("com.android.settings.action.$action"), PackageManager.GET_META_DATA)) {
                val a = r.activityInfo
                if (!usable(a)) continue
                val name = title(a, pm) ?: a.loadLabel(pm).toString()
                out += Page(name, root, "", Intent(Intent.ACTION_MAIN).setComponent(ComponentName(a.packageName, a.name)))
            }
        }

        val home = pm.resolveActivity(Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName ?: "com.android.settings"
        val info = quietly { listOf(pm.getPackageInfo(home, PackageManager.GET_ACTIVITIES)) }.firstOrNull()
        val self = info?.applicationInfo?.loadLabel(pm).toString()
        for (a in info?.activities.orEmpty()) {
            if (!usable(a) || !a.isEnabled || a.labelRes == 0 && a.nonLocalizedLabel == null || Regex("Dialog|Shortcut|Test|Confirm|Setup|Wizard|Picker").containsMatchIn(a.name)) continue
            val name = a.loadLabel(pm).toString()
            if (name.isBlank() || name == self || '.' in name) continue
            out += Page(name, root, "", Intent(Intent.ACTION_MAIN).setComponent(ComponentName(a.packageName, a.name)))
        }
        return out.distinctBy { it.search }
    }

    private fun title(a: ActivityInfo, pm: PackageManager): String? {
        val meta: Bundle = a.metaData ?: return null
        val id = meta.getInt("com.android.settings.title", 0)
        if (id == 0) return meta.getString("com.android.settings.title")
        return runCatching { pm.getResourcesForApplication(a.applicationInfo).getString(id) }.getOrNull()
    }

    private fun settings(q: String, apps: List<App>): Section? {
        val gear = Face.Sign(Glyph.GEAR)
        val hits = pages.mapNotNull { p ->
            var r = Search.rank(p.search, q)
            // Synonyms count, but only from their first letters
            if (r < 0 && q.length >= 3) r = Search.rank(p.more, q).let { if (it in 0..2) 3 else -1 }
            if (r < 0) null else Hit(p.name, p.path, r, gear) { start(listOf(p.intent)) }
        }.toMutableList()
        val name = c.getString(R.string.own)
        val r = Search.rank(Search.normalize(name), q).let { if (it < 0 && q.length >= 3 && Search.rank(Search.normalize(c.getString(R.string.own_words)), q) in 0..1) 3 else it }
        if (r >= 0) hits += Hit(name, c.getString(R.string.app_name), r, gear, go = own)
        if (q.length >= 3) for (a in apps.filter { Search.rank(it.search, q) in 0..1 }.take(3)) {
            hits += Hit(a.label, c.getString(R.string.menu_info), 4, Face.Logo { a.icon }) {
                quietly { launcher.startAppDetailsActivity(a.component, a.user, null, null); emptyList<Unit>() }
            }
        }
        return section(Section.Kind.SETTINGS, R.string.s_settings, hits, Intent(Settings.ACTION_SETTINGS))
    }

    // ---- People ---------------------------------------------------------------------------

    private fun <T> Cursor?.all(read: (Cursor) -> T): List<T> = this?.use { cur -> buildList { while (cur.moveToNext()) add(read(cur)) } }.orEmpty()

    private fun readPeople(): List<Person> {
        val found = LinkedHashMap<Long, Person>()
        val kinds = listOf(
            CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE, CommonDataKinds.Phone.CONTENT_ITEM_TYPE, CommonDataKinds.Email.CONTENT_ITEM_TYPE,
            CommonDataKinds.Nickname.CONTENT_ITEM_TYPE, CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
        )
        val d = ContactsContract.Data.CONTENT_URI
        val columns = arrayOf(
            ContactsContract.Data.CONTACT_ID, ContactsContract.Data.LOOKUP_KEY, ContactsContract.Data.DISPLAY_NAME,
            ContactsContract.Data.PHOTO_THUMBNAIL_URI, ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1,
        )
        resolver.query(d, columns, "${ContactsContract.Data.MIMETYPE} IN (${kinds.joinToString { "?" }})", kinds.toTypedArray(), ContactsContract.Data.DISPLAY_NAME).all { r ->
            val name = r.getString(2) ?: return@all
            val p = found.getOrPut(r.getLong(0)) { Person(r.getLong(0), r.getString(1).orEmpty(), name, r.getString(3)) }
            val value = r.getString(5) ?: return@all
            when (r.getString(4)) {
                CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> if (p.numbers.none { digits(it) == digits(value) }) p.numbers += value
                CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> {}
                else -> p.others += value
            }
        }
        return found.values.toList()
    }

    /** 06 12…, +33 6 12… and 0033 6 12… are the same number: compare the last nine digits. */
    private fun digits(s: String) = s.filter { it.isDigit() }.takeLast(9)

    private fun pretty(number: String) = PhoneNumberUtils.formatNumber(number, c.resources.configuration.locales[0].country.ifEmpty { "FR" }) ?: number

    private fun call(number: String) {
        val to = Uri.fromParts("tel", number, null)
        start(listOf(Intent(if (c.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) Intent.ACTION_CALL else Intent.ACTION_DIAL, to), Intent(Intent.ACTION_DIAL, to)))
    }

    private fun reach(number: String) = listOf(
        Tool(Glyph.PHONE, R.string.call) { call(number) },
        Tool(Glyph.MESSAGE, R.string.write) { start(listOf(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))) },
    )

    /** The digits of a query that looks like a phone number. */
    private fun dialled(q: String) = if (q.all { it.isDigit() || it in " +.-()" }) q.filter { it.isDigit() } else ""

    private fun contacts(q: String): Section? {
        val typed = dialled(q).removePrefix("0")
        val hits = people.mapNotNull { p ->
            var r = Search.rank(p.search, q)
            if (r < 0) r = p.others.minOfOrNull { o -> Search.rank(Search.normalize(o), q).let { if (it in 0..2) 3 else 9 } }?.takeIf { it < 9 } ?: -1
            val byNumber = if (typed.length >= 3) p.numbers.firstOrNull { typed in digits(it) } else null
            if (r < 0 && byNumber != null) r = 2
            if (r < 0) return@mapNotNull null
            val number = byNumber ?: p.numbers.firstOrNull()
            val sub = number?.let { pretty(it) + if (p.numbers.size > 1) "  +${p.numbers.size - 1}" else "" } ?: p.others.firstOrNull().orEmpty()
            val face = p.photo?.let { Face.Picture(Uri.parse(it), Glyph.PERSON, false) } ?: Face.Letter(p.name)
            Hit(p.name, sub, r, face, number?.let(::reach).orEmpty()) {
                start(listOf(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(p.id, p.key))))
            }
        }.toMutableList()
        // An unknown number can be called right away
        val raw = dialled(q)
        if (hits.isEmpty() && raw.length >= 6) hits += q.replace(" ", "").let { n -> Hit(pretty(n), c.getString(R.string.call), 1, Face.Sign(Glyph.PHONE), reach(n)) { call(n) } }
        return section(Section.Kind.CONTACTS, R.string.s_contacts, hits, app(Intent.CATEGORY_APP_CONTACTS), Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI))
    }

    private fun readCalls(): List<Call> {
        val columns = arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE)
        val since = System.currentTimeMillis() - 365 * DateUtils.DAY_IN_MILLIS
        return resolver.query(CallLog.Calls.CONTENT_URI, columns, "${CallLog.Calls.DATE} > ?", arrayOf("$since"), "${CallLog.Calls.DATE} DESC")
            .all { Call(it.getString(0), it.getString(1).orEmpty(), it.getLong(2), it.getInt(3)) }
            .filter { it.number.isNotEmpty() }.distinctBy { digits(it.number).ifEmpty { it.number } }
    }

    private fun calls(q: String): Section? {
        val typed = dialled(q).removePrefix("0")
        val hits = calls.mapNotNull { k ->
            // The name kept in the log can be old or missing
            val name = people.firstOrNull { p -> digits(k.number).length > 5 && p.numbers.any { digits(it) == digits(k.number) } }?.name ?: k.name?.takeIf { it.isNotBlank() }
            var r = if (name == null) -1 else Search.rank(Search.normalize(name), q)
            if (r < 0 && typed.length >= 3 && typed in digits(k.number)) r = 2
            if (r < 0) return@mapNotNull null
            val sign = when (k.type) {
                CallLog.Calls.OUTGOING_TYPE -> Glyph.OUT
                CallLog.Calls.INCOMING_TYPE -> Glyph.IN
                else -> Glyph.MISSED
            }
            Hit(name ?: pretty(k.number), day(k.at, true), r, Face.Sign(sign)) { call(k.number) }
        }
        return section(Section.Kind.CALLS, R.string.s_calls, hits, Intent(Intent.ACTION_DIAL))
    }

    private fun day(at: Long, time: Boolean): String {
        var f = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        if (time) f = f or DateUtils.FORMAT_SHOW_TIME
        return DateUtils.formatDateTime(c, at, f)
    }

    // ---- Calendar -------------------------------------------------------------------------

    private fun readEvents(): List<Event> {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uri, now - 365 * DateUtils.DAY_IN_MILLIS)
        ContentUris.appendId(uri, now + 365 * DateUtils.DAY_IN_MILLIS)
        val i = CalendarContract.Instances.EVENT_ID
        val columns = arrayOf(
            i, CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
        )
        return resolver.query(uri.build(), columns, null, null, CalendarContract.Instances.BEGIN)
            .all { Event(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getLong(3), it.getLong(4), it.getInt(5) == 1) }
            .filter { it.title.isNotBlank() }
            // Coming events first, then the latest past ones; a repeated event shows once
            .sortedBy { if (it.to >= now) it.from - now else Long.MAX_VALUE / 2 + now - it.from }.distinctBy { it.id }
    }

    private fun agenda(q: String): Section? {
        val days = Days.range(q, LocalDate.now())
        val zone = ZoneId.systemDefault()
        val hits = events.mapNotNull { e ->
            var r = Search.rank(Search.normalize(e.title), q)
            if (r < 0 && Search.rank(Search.normalize(e.place), q) in 0..2) r = 3
            if (r < 0 && days != null) {
                val d = java.time.Instant.ofEpochMilli(e.from).atZone(if (e.allDay) ZoneId.of("UTC") else zone).toLocalDate()
                if (d in days.first..days.second) r = 2
            }
            if (r < 0) return@mapNotNull null
            val sub = listOf(day(e.from, !e.allDay), e.place).filter { it.isNotBlank() }.joinToString(" · ")
            Hit(e.title, sub, r, Face.Sign(Glyph.CALENDAR)) {
                start(listOf(Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.from).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.to)))
            }
        }
        return section(Section.Kind.AGENDA, R.string.s_agenda, hits, app(Intent.CATEGORY_APP_CALENDAR))
    }

    // ---- Instagram ------------------------------------------------------------------------

    /** Picks up a new export as soon as it is on the phone. */
    private fun readExport() {
        val where = "${FileColumns.DISPLAY_NAME} LIKE 'instagram-%.zip'"
        val (id, at) = media(where, emptyList(), CancellationSignal()).all { it.getLong(0) to it.getLong(5) }.firstOrNull() ?: return
        if (at <= prefs.export) return
        resolver.openInputStream(ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id))?.use(instagram::import)
        prefs.export = at
    }

    /** Asks what to say to that account. The launcher sets it. */
    var write: (String) -> Unit = { start(Instagram.message(it)) }

    private fun account(name: String, sub: Int, rank: Int) = Hit(
        name, c.getString(sub), rank, Face.Letter(name.trimStart('_', '.', '@')),
        listOf(Tool(Glyph.MESSAGE, R.string.write) { instagram.meet(name); write(name) }),
    ) { instagram.meet(name); start(Instagram.profile(name)) }

    private fun insta(q: String): Section? {
        if (Instagram.PACKAGE !in installed) return null
        val typed = q.removePrefix("@")
        val hits = instagram.find(q).map { (p, r) -> account(p.name, if (p.name.lowercase() in instagram.recent) R.string.ig_met else if (p.followed) R.string.ig_followed else R.string.ig_follower, r) }.toMutableList()
        // Any account can be opened by its exact name, even when it is not in the list
        if (hits.none { it.title.equals(typed, true) } && Instagram.isName(q) && (q.startsWith("@") || hits.isEmpty() && typed.length >= 4))
            hits += account(typed, R.string.ig_exact, if (q.startsWith("@")) 1 else GUESS.toInt() + 2)
        return section(Section.Kind.INSTAGRAM, R.string.src_instagram, hits, home(Instagram.PACKAGE))
    }

    private fun home(pkg: String) = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)

    // ---- Spotify --------------------------------------------------------------------------

    private fun hit(s: Spotify.Item, rank: Int): Hit {
        val type = when (s.type) {
            Spotify.Type.PLAYLIST -> R.string.sp_playlist
            Spotify.Type.ARTIST -> R.string.sp_artist
            Spotify.Type.TRACK -> R.string.sp_track
            Spotify.Type.ALBUM -> R.string.sp_album
        }
        val face = s.image?.let { Face.Picture(Uri.parse(it), Glyph.MUSIC, false) } ?: Face.Sign(Glyph.MUSIC)
        return Hit(s.name, listOf(c.getString(type), s.by).filter { it.isNotEmpty() }.joinToString(" · "), rank, face) {
            used(key(Section.Kind.SPOTIFY, s.name))
            val u = Uri.parse(s.uri)
            start(listOf(Intent(Intent.ACTION_VIEW, u).setPackage(Spotify.PACKAGE), Intent(Intent.ACTION_VIEW, u)))
        }
    }

    private fun music(hits: List<Hit>) = Section(Section.Kind.SPOTIFY, c.getString(R.string.src_spotify), hits.take(MOST), listOf(home(Spotify.PACKAGE)))

    /** Playlists, liked songs and followed artists. */
    private fun mine(q: String): Section? {
        val hits = music.mapNotNull { s ->
            var r = Search.rank(s.search, q)
            // By artist, or title and artist together
            if (r < 0) r = Search.rank(s.more, q).let { if (it in 0..2) 3 else -1 }
            if (r < 0) null else hit(s, r).also { it.order = r + s.type.ordinal * 0.1f - boost(key(Section.Kind.SPOTIFY, s.name)) }
        }.sortedBy { it.order }
        return if (hits.isEmpty()) null else music(hits.take(8))
    }

    // ---- Files and pictures ---------------------------------------------------------------

    /**
     * SQL ignores neither accents nor 4lex: letters that can carry an accent and digits
     * become wildcards here, and [Search.rank] checks every row afterwards.
     */
    private fun like(part: String) = "%" + part.map { if (it in "aceinosuyz%_\\" || it.isDigit() || it.code > 127) '_' else it }.joinToString("") + "%"

    private fun media(where: String, args: List<String>, stop: CancellationSignal): Cursor? {
        val columns = arrayOf(
            FileColumns._ID, FileColumns.DISPLAY_NAME, FileColumns.TITLE, FileColumns.MIME_TYPE, FileColumns.SIZE,
            FileColumns.DATE_MODIFIED, FileColumns.MEDIA_TYPE, FileColumns.DATA, MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME,
        )
        val b = Bundle()
        b.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where)
        b.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args.toTypedArray())
        b.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${FileColumns.DATE_MODIFIED} DESC")
        return resolver.query(MediaStore.Files.getContentUri("external"), columns, b, stop)
    }

    private fun files(q: String, stop: CancellationSignal): Section? {
        if (q.length < 2) return null
        val parts = q.split(' ').filter { it.isNotEmpty() }.take(5)
        val where = parts.joinToString(" AND ") { "(${FileColumns.DISPLAY_NAME} LIKE ? OR ${FileColumns.TITLE} LIKE ?)" }
        val hits = ArrayList<Hit>()
        media("$where AND (${FileColumns.MEDIA_TYPE} IS NULL OR ${FileColumns.MEDIA_TYPE} NOT IN (1, 3))", parts.flatMap { listOf(like(it), like(it)) }, stop)?.use { r ->
            while (r.moveToNext() && hits.size < 60 && !stop.isCanceled) {
                val path = r.getString(7).orEmpty()
                val name = r.getString(1) ?: path.substringAfterLast('/')
                val title = r.getString(2).orEmpty()
                val rank = listOf(name, title).map { Search.rank(Search.normalize(it), q) }.filter { it in 0..4 }.minOrNull() ?: continue
                val id = r.getLong(0)
                val type = r.getString(3)
                val at = day(r.getLong(5) * 1000, false)
                val folder = type == null && java.io.File(path).isDirectory
                val music = type?.startsWith("audio/") == true
                val sub = if (folder) "${c.getString(R.string.folder)} · $at" else "$at · ${Formatter.formatShortFileSize(c, r.getLong(4))}"
                hits += Hit(name, sub, rank, Face.Sign(if (folder) Glyph.FOLDER else if (music) Glyph.MUSIC else Glyph.FILE)) {
                    start(if (folder) folder(path) else view(ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id), type) + folder(path.substringBeforeLast('/')))
                }
            }
        }
        return section(Section.Kind.FILES, R.string.s_files, hits, *folder(Environment.getExternalStorageDirectory().path).toTypedArray())
    }

    private fun view(uri: Uri, type: String?) = listOf(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

    /** Opens a folder in the phone's file manager. */
    private fun folder(path: String): List<Intent> {
        val inside = path.removePrefix(Environment.getExternalStorageDirectory().path).trim('/')
        val uri = Uri.parse("content://com.android.externalstorage.documents/document/" + Uri.encode("primary:$inside"))
        return listOf(
            Intent("samsung.myfiles.intent.action.LAUNCH_MY_FILES").putExtra("samsung.myfiles.intent.extra.START_PATH", path),
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "vnd.android.document/directory"),
            app("android.intent.category.APP_FILES"),
        )
    }

    /** Pictures and videos by name, album, kind or date. */
    private fun gallery(q: String, stop: CancellationSignal): Section? {
        if (q.length < 2) return null
        val days = Days.range(q, LocalDate.now())
        val zone = ZoneId.systemDefault()
        fun word(vararg w: String) = q.length >= 4 && w.any { it.startsWith(q) || it == q.removeSuffix("s") }
        val kind = when {
            word("photo", "image", "picture") -> "${FileColumns.MEDIA_TYPE} = 1"
            word("video", "film") -> "${FileColumns.MEDIA_TYPE} = 3"
            word("capture", "screenshot") || q == "capture d'ecran" -> "${FileColumns.DATA} LIKE '%/Screenshots/%'"
            else -> null
        }
        val media = "${FileColumns.MEDIA_TYPE} IN (1, 3)"
        val cursor = when {
            days != null -> {
                val from = days.first.atStartOfDay(zone).toEpochSecond()
                val to = days.second.plusDays(1).atStartOfDay(zone).toEpochSecond()
                media("$media AND ${FileColumns.DATE_MODIFIED} >= ? AND ${FileColumns.DATE_MODIFIED} < ?", listOf("$from", "$to"), stop)
            }
            kind != null -> media("$media AND $kind", emptyList(), stop)
            else -> {
                val parts = q.split(' ').filter { it.isNotEmpty() }.take(5)
                val where = parts.joinToString(" AND ") { "${FileColumns.DATA} LIKE ?" }
                media("$media AND $where", parts.map(::like), stop)
            }
        }
        val hits = ArrayList<Hit>()
        cursor?.use { r ->
            while (r.moveToNext() && hits.size < MOST && !stop.isCanceled) {
                val name = r.getString(1).orEmpty()
                val album = r.getString(8).orEmpty()
                if (days == null && kind == null && Search.rank(Search.normalize("$album $name"), q) !in 0..4) continue
                val video = r.getInt(6) == 3
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val uri = ContentUris.withAppendedId(base, r.getLong(0))
                val type = r.getString(3)
                hits += Hit(name, album, 0, Face.Picture(uri, if (video) Glyph.PLAY else Glyph.IMAGE, true)) { start(view(uri, type)) }
            }
        }
        return section(Section.Kind.GALLERY, R.string.s_gallery, hits, app(Intent.CATEGORY_APP_GALLERY))
    }

    private companion object {
        const val MOST = 30
        /** Rank from which a result is only a guess, whatever the habits. */
        const val GUESS = 7f
    }
}
