package com.rawos.launcher

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private val here get() = Locale.getDefault()
private fun Date.say(p: String) = SimpleDateFormat(p, here).format(this).uppercase().trimEnd('.')
private fun Context.hour(ms: Long) = DateFormat.getTimeFormat(this).format(Date(ms))

/** Hours over minutes, or side by side; the sixty squares of the outline count the seconds. */
class ClockWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    override fun tap() = desk.memento(this)

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val now = Calendar.getInstance()
        val hour = "%02d".format(Locale.ROOT, if (DateFormat.is24HourFormat(context)) now[Calendar.HOUR_OF_DAY] else now[Calendar.HOUR].let { if (it == 0) 12 else it })
        val minute = "%02d".format(Locale.ROOT, now[Calendar.MINUTE])
        val ring = min(w, h) > dp(90f)
        val alarm = if (w > h * 1.5f && h > dp(110f)) context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime?.takeIf { it - System.currentTimeMillis() < DateUtils.DAY_IN_MILLIS } else null
        if (w > h * 1.5f) {
            val y = if (alarm != null) h * 0.45f else h / 2
            number(canvas, "$hour:$minute", w / 2, y, h * if (ring) 0.62f else 0.78f, align = Paint.Align.CENTER, room = w - (if (ring) dp(48f) else dp(20f)))
            if (alarm != null) say(canvas, str(R.string.w_alarm, context.hour(alarm)), w / 2, h - dp(24f), sp(10f), Skin.dim, Skin.monoBold, Paint.Align.CENTER)
        } else {
            val size = min(h * 0.40f, w * 0.5f)
            number(canvas, hour, w / 2, h / 2 - size * 0.39f, size, align = Paint.Align.CENTER)
            number(canvas, minute, w / 2, h / 2 + size * 0.39f, size, align = Paint.Align.CENTER)
        }
        if (!ring) return
        val s = now[Calendar.SECOND]
        val q = dp(3f); val pad = dp(10f)
        val a = w - 2 * pad - q; val b = h - 2 * pad - q
        ink.shader = null
        for (i in 0 until 60) {
            val k = i % 15 / 15f
            val (x, y) = when (i / 15) { 0 -> k * a to 0f; 1 -> a to k * b; 2 -> a - k * a to b; else -> 0f to b - k * b }
            ink.color = if (i == s) Skin.accent else if (i < s) Skin.fg else Skin.line
            canvas.drawRect(pad + x, pad + y, pad + x + q, pad + y + q, ink)
        }
    }
}

/** The day, and the whole month as soon as there is room for it. */
class DateWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    override fun tap() = desk.start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR))

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val now = Date()
        if (h > dp(120f) && w > dp(110f)) {
            val side = w > h * 1.7f
            month(canvas, if (side) w * 0.42f else 0f, w, h)
            if (side) {
                number(canvas, now.say("dd"), pad, h * 0.42f, h * 0.62f)
                say(canvas, now.say("EEEE"), pad + dp(2f), h - pad - dp(15f), sp(11f), Skin.mark, Skin.monoBold, room = w * 0.4f - pad)
                say(canvas, now.say("MMMM"), pad + dp(2f), h - pad - dp(1f), sp(10f), Skin.dim, Skin.monoBold, room = w * 0.4f - pad)
            }
        } else if (w < dp(90f)) {
            number(canvas, now.say("dd"), w / 2, h * 0.42f, h * 0.62f, align = Paint.Align.CENTER)
            say(canvas, now.say("EEE"), w / 2, h - dp(9f), sp(9f), Skin.mark, Skin.monoBold, Paint.Align.CENTER)
        } else {
            val size = min(h * 0.78f, dp(74f))
            number(canvas, now.say("dd"), pad, h / 2, size)
            val long = w > dp(230f)
            say(canvas, now.say(if (long) "EEEE" else "EEE"), w - pad, h / 2 - dp(3f), sp(11f), Skin.mark, Skin.monoBold, Paint.Align.RIGHT)
            say(canvas, now.say(if (long) "MMMM" else "MMM"), w - pad, h / 2 + dp(13f), sp(11f), Skin.dim, Skin.monoBold, Paint.Align.RIGHT)
        }
    }

    private fun month(canvas: Canvas, left: Float, w: Float, h: Float) {
        val today = LocalDate.now()
        val m = YearMonth.from(today)
        val x = left + pad; val cell = (w - pad - x) / 7
        say(canvas, m.month.getDisplayName(TextStyle.FULL_STANDALONE, here).uppercase(), x + dp(2f), pad + dp(9f), sp(10f), Skin.mark, Skin.monoBold, room = w - pad - x)
        val start = m.atDay(1).dayOfWeek.value - 1
        val lines = (start + m.lengthOfMonth() + 6) / 7
        val top = pad + dp(18f)
        val row = (h - pad - top) / lines
        val size = min(sp(10f), min(cell * 0.6f, row * 0.7f))
        for (d in 1..m.lengthOfMonth()) {
            val n = start + d - 1
            val cx = x + (n % 7 + 0.5f) * cell; val cy = top + (n / 7 + 0.5f) * row
            if (d == today.dayOfMonth) {
                val q = min(cell, row) * 0.46f
                ink.color = Skin.accent
                canvas.drawRoundRect(cx - q, cy - q, cx + q, cy + q, dp(2.5f), dp(2.5f), ink)
            }
            say(canvas, "$d", cx, cy + size * 0.36f, size, if (d == today.dayOfMonth) Skin.on(Skin.accent) else if (d < today.dayOfMonth) Skin.dim else Skin.fg, if (d == today.dayOfMonth) Skin.monoBold else Skin.mono, Paint.Align.CENTER)
        }
    }
}

/** Ten squares, or a hundred when it is big: one for each percent. */
class BatteryWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    override fun tap() = desk.start(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = (i?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0) * 100 / (i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val charging = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        contentDescription = str(R.string.cd_battery, level)
        val low = level <= 20 && !charging
        val on = if (low) Skin.RED else Skin.fg
        val last = if (low) Skin.RED else if (charging) Skin.accent else Skin.fg
        if (w < dp(90f)) {
            number(canvas, "$level", w / 2, h * 0.42f, h * 0.55f, align = Paint.Align.CENTER, room = w - dp(12f))
            cells(canvas, dp(9f), h - dp(14f), w - dp(18f), dp(5f), 5, level / 20f, on, last)
            return
        }
        val top = min(h * 0.45f, dp(46f))
        val left = if (charging && Build.VERSION.SDK_INT >= 28) context.getSystemService(BatteryManager::class.java).computeChargeTimeRemaining() / 60_000 else -1
        val what = if (left > 0) str(R.string.w_full_in, if (left >= 60) "${left / 60} H ${left % 60}" else "$left MIN") else str(if (charging) R.string.charging else R.string.battery)
        val number = number(canvas, "$level", w - pad + dp(1f), top * 0.68f, dp(33f), align = Paint.Align.RIGHT)
        say(canvas, what, pad, top * 0.68f + dp(3f), sp(9f), Skin.dim, Skin.monoBold, room = w - 2 * pad - number - dp(6f))
        if (h < dp(100f)) {
            val side = min((w - 2 * pad - 9 * dp(3f)) / 10, h * 0.26f)
            cells(canvas, pad, h - pad - side, w - 2 * pad, side, 10, (level + 9) / 10f, on, last)
            return
        }
        // One square for each percent
        val room = h - pad - top
        val columns = listOf(10, 20, 25).minByOrNull { kotlin.math.abs((w - 2 * pad) / it - room / (100 / it)) }!!
        val rows = 100 / columns
        val cw = (w - 2 * pad) / columns; val ch = room / rows
        val q = min(cw, ch) * 0.36f
        ink.shader = null
        for (n in 0 until 100) {
            val lit = n < level
            ink.color = if (!lit) Skin.line else if (n == level - 1) last else on
            // It fills from the bottom
            val cx = pad + (n % columns + 0.5f) * cw; val cy = h - pad - (n / columns + 0.5f) * ch
            canvas.drawRect(cx - q, cy - q, cx + q, cy + q, ink)
        }
    }
}

/** Every day of the year, or the share of it that has gone. */
class YearWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    override fun tap() = desk.memento(this)

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val day = LocalDate.now().dayOfYear; val all = LocalDate.now().lengthOfYear()
        val share = day * 100 / all
        if (w < dp(90f)) {
            number(canvas, "$share", w / 2, h * 0.42f, h * 0.55f, align = Paint.Align.CENTER)
            say(canvas, "%", w / 2, h - dp(9f), sp(9f), Skin.mark, Skin.monoBold, Paint.Align.CENTER)
            return
        }
        val head = if (h > dp(90f)) dp(30f) else 0f
        if (head > 0) {
            say(canvas, "${LocalDate.now().year}", pad, pad + dp(10f), sp(12f), Skin.fg, Skin.monoBold)
            say(canvas, resources.getQuantityString(R.plurals.w_days_left, all - day, all - day), w - pad, pad + dp(10f), sp(10f), Skin.mark, Skin.monoBold, Paint.Align.RIGHT, w - 2 * pad - dp(50f))
        }
        val iw = w - 2 * pad; val ih = h - 2 * pad - head
        // The size of square with which they all fit
        var columns = 10
        while ((all + columns - 1) / columns * (iw / columns) > ih) columns++
        val cell = iw / columns
        val q = cell * 0.32f
        ink.shader = null
        for (n in 0 until all) {
            ink.color = if (n == day - 1) Skin.accent else if (n < day) Skin.fg else Skin.line
            val x = pad + (n % columns + 0.5f) * cell; val y = pad + head + (n / columns + 0.5f) * cell
            canvas.drawRect(x - q, y - q, x + q, y + q, ink)
        }
    }
}

/** What comes next in the calendar. */
class AgendaWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    class Event(val id: Long, val title: String, val place: String, val from: Long, val to: Long, val allDay: Boolean, val color: Int)

    var events = emptyList<Event>()
    private var read = 0L
    private fun allowed() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    override fun wake() { read = 0 }
    override fun tick() {
        if (!sample && allowed() && System.currentTimeMillis() - read > 60_000) { read = System.currentTimeMillis(); fetch(::next) { events = it } }
        super.tick()
    }

    override fun tap() = desk.start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR))

    private fun next(): List<Event> {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uri, now); ContentUris.appendId(uri, now + 14 * DateUtils.DAY_IN_MILLIS)
        val out = ArrayList<Event>()
        val what = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR)
        context.contentResolver.query(uri.build(), what, "${CalendarContract.Instances.VISIBLE} = 1", null, CalendarContract.Instances.BEGIN)?.use {
            while (it.moveToNext() && out.size < 12) {
                val e = Event(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getLong(3), it.getLong(4), it.getInt(5) == 1, it.getInt(6))
                if (e.title.isNotBlank() && e.to > now) out += e
            }
        }
        return out
    }

    private fun day(e: Event) = Instant.ofEpochMilli(e.from).atZone(if (e.allDay) ZoneId.of("UTC") else ZoneId.systemDefault()).toLocalDate().let { if (it < LocalDate.now()) LocalDate.now() else it }

    override fun content(canvas: Canvas, w: Float, h: Float) {
        if (sample) events = listOf(0 to str(R.string.w_demo_event), 3 to str(R.string.w_demo_event2)).mapIndexed { i, (add, t) -> val f = System.currentTimeMillis() + (add + 1) * DateUtils.HOUR_IN_MILLIS; Event(i.toLong(), t, "", f, f + DateUtils.HOUR_IN_MILLIS, false, Skin.accent) }
        else if (!allowed()) { invite(canvas, w, h, Glyph.CALENDAR, str(R.string.w_agenda), str(R.string.w_allow)) { desk.allow(Manifest.permission.READ_CALENDAR) }; return }
        if (events.isEmpty()) {
            val y = h / 2
            say(canvas, str(R.string.w_free), pad, y + dp(4f), sp(13f), Skin.fg, room = w - 2 * pad)
            say(canvas, str(R.string.w_free_note), pad, y + dp(19f), sp(9.5f), Skin.dim, room = w - 2 * pad)
            return
        }
        val row = dp(38f)
        var y = if (h < dp(90f)) (h - row) / 2 else pad
        var last: LocalDate? = null
        for (e in events) {
            val d = day(e)
            val head = d != last && h > dp(90f)
            if (y + row + (if (head) dp(18f) else 0f) > h - dp(4f)) break
            if (head) {
                val n = ChronoUnit.DAYS.between(LocalDate.now(), d)
                val name = if (n == 0L) str(R.string.w_today) else if (n == 1L) str(R.string.w_tomorrow) else d.dayOfWeek.getDisplayName(TextStyle.FULL, here) + " " + d.dayOfMonth
                say(canvas, name.uppercase(), pad, y + dp(8f), sp(9f), Skin.mark, Skin.monoBold)
                y += dp(16f); last = d
            }
            ink.shader = null; ink.color = if (e.color == 0) Skin.accent else e.color or 0xFF000000.toInt()
            canvas.drawRect(pad, y + dp(4f), pad + dp(3f), y + row - dp(6f), ink)
            say(canvas, e.title, pad + dp(11f), y + dp(14f), sp(12f), room = w - 2 * pad - dp(11f))
            val time = if (e.allDay) str(R.string.w_all_day) else "${context.hour(e.from)} – ${context.hour(e.to)}"
            say(canvas, listOf(time, e.place).filter { it.isNotBlank() }.joinToString(" · "), pad + dp(11f), y + dp(28f), sp(9.5f), Skin.dim, room = w - 2 * pad - dp(11f))
            zone(0f, y, w, y + row) {
                desk.start(Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.from).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.to))
            }
            y += row
        }
    }
}

/** Time spent on the phone today, on which apps and at what hours. */
class ScreenWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    class Day(val total: Long, val apps: List<Pair<String, Long>>, val hours: LongArray)

    var day: Day? = null
    private var read = 0L
    override fun wake() { read = 0 }
    override fun tick() {
        if (!sample && allowed() && System.currentTimeMillis() - read > 120_000) { read = System.currentTimeMillis(); fetch(::today) { day = it } }
    }

    override fun tap() = desk.start(Intent("com.samsung.android.forest.launch").setPackage("com.samsung.android.forest"), Intent("android.settings.action.DIGITAL_WELLBEING"), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))

    @Suppress("DEPRECATION")
    private fun allowed() = context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED

    private fun today(): Day {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        val seen = ArrayList<Triple<String, Long, Long>>()
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(start, now)
        val e = UsageEvents.Event()
        while (events != null && events.hasNextEvent()) { events.getNextEvent(e); seen += Triple(e.packageName ?: continue, e.timeStamp, e.eventType.toLong()) }
        return count(seen, start, now, context.packageName, zone).let { d ->
            Day(d.total, d.apps.map { (p, t) -> runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(p, 0)).toString() } }.getOrDefault(p.substringAfterLast('.')) to t }, d.hours)
        }
    }

    override fun content(canvas: Canvas, w: Float, h: Float) {
        if (sample) day = Day(8_040_000, listOf("Instagram" to 3_000_000, "YouTube" to 2_400_000, "Chrome" to 1_200_000), LongArray(24) { if (it in 7..22) (it * 37 % 11) * 200_000L else 0 })
        else if (!allowed()) { invite(canvas, w, h, Glyph.CLOCK, str(R.string.w_screen), str(R.string.w_allow)) { desk.start(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }; return }
        val d = day ?: Day(0, emptyList(), LongArray(24))
        val text = "${d.total / 3_600_000}:${"%02d".format(Locale.ROOT, d.total / 60_000 % 60)}"
        if (w < dp(90f)) {
            number(canvas, text, w / 2, h * 0.44f, h * 0.42f, align = Paint.Align.CENTER, room = w - dp(12f))
            say(canvas, str(R.string.w_screen_short), w / 2, h - dp(10f), sp(8f), Skin.dim, Skin.monoBold, Paint.Align.CENTER, w - dp(8f))
            return
        }
        if (h < dp(90f)) {
            number(canvas, text, pad, h / 2, min(h * 0.62f, dp(46f)))
            say(canvas, str(R.string.w_screen_short), w - pad, h / 2 - dp(2f), sp(9f), Skin.dim, Skin.monoBold, Paint.Align.RIGHT, w * 0.4f)
            d.apps.firstOrNull()?.let { say(canvas, it.first, w - pad, h / 2 + dp(12f), sp(9f), Skin.mark, Skin.mono, Paint.Align.RIGHT, w * 0.4f) }
            return
        }
        say(canvas, str(R.string.w_screen).uppercase(), pad, pad + dp(9f), sp(9f), Skin.dim, Skin.monoBold, room = w - 2 * pad)
        number(canvas, text, pad, pad + dp(37f), dp(48f), room = w - 2 * pad)
        var y = pad + dp(64f)
        val row = dp(23f)
        // Wide enough: hours on the right of the total
        val side = w > dp(260f)
        val strip = if (side) dp(52f) else dp(40f)
        val apps = min(d.apps.size, ((h - y - (if (side) dp(6f) else 0f)) / row).toInt())
        val most = max(1, d.apps.firstOrNull()?.second ?: 1)
        for (i in 0 until apps) {
            val (name, t) = d.apps[i]
            val time = if (t >= 3_600_000) "${t / 3_600_000} h ${t / 60_000 % 60}" else "${t / 60_000} min"
            val tw = wide(time, sp(9f))
            say(canvas, name, pad, y + dp(9f), sp(9.5f), room = w - 2 * pad - tw - dp(8f))
            say(canvas, time, w - pad, y + dp(9f), sp(9f), Skin.dim, align = Paint.Align.RIGHT)
            ink.shader = null; ink.color = Skin.line
            canvas.drawRect(pad, y + dp(13f), w - pad, y + dp(15.5f), ink)
            ink.color = if (i == 0) Skin.accent else Skin.fg
            canvas.drawRect(pad, y + dp(13f), pad + (w - 2 * pad) * t / most, y + dp(15.5f), ink)
            y += row
        }
        val x0: Float; val base: Float
        if (side) { x0 = w * 0.48f; base = pad + dp(56f) } else { x0 = pad; base = h - pad; if (h - y < strip + dp(12f)) return }
        val top = max(1L, d.hours.max())
        val cw = (w - pad - x0) / 24
        ink.shader = null
        for (n in 0 until 24) {
            val bars = Math.round(d.hours[n] * 6f / top)
            ink.color = if (d.hours[n] == top && d.total > 0) Skin.accent else Skin.fg
            for (k in 0 until max(1, bars)) {
                if (bars == 0) ink.color = Skin.line
                canvas.drawRect(x0 + n * cw, base - (k + 1) * strip / 7, x0 + (n + 0.7f) * cw, base - (k + 0.3f) * strip / 7, ink)
            }
        }
    }

    companion object {
        /** Adds up the moments each app was in front, from (app, time, event). */
        fun count(events: List<Triple<String, Long, Long>>, start: Long, now: Long, self: String, zone: ZoneId): Day {
            val by = HashMap<String, Long>(); val hours = LongArray(24)
            var app: String? = null
            var since = start
            fun close(at: Long) {
                val a = app ?: return
                app = null
                if (a == self || at <= since) return
                by.merge(a, at - since, Long::plus)
                var t = since
                while (t < at) {
                    val z = Instant.ofEpochMilli(t).atZone(zone)
                    val end = min(at, z.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli())
                    hours[z.hour] += end - t; t = end
                }
            }
            for ((p, t, type) in events) when (type.toInt()) {
                UsageEvents.Event.ACTIVITY_RESUMED -> { close(t); app = p; since = t }
                UsageEvents.Event.ACTIVITY_PAUSED -> if (p == app) close(t)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> close(t)
            }
            close(now)
            return Day(by.values.sum(), by.entries.sortedByDescending { it.value }.take(8).map { it.key to it.value }, hours)
        }
    }
}

/** The torches: which burn, and which have to be fed. */
class TasksWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    private val flame = Flame(17, 26)
    override fun tap() = desk.openTasks()

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val now = LocalDateTime.now()
        val all = if (sample) listOf(Triple(str(R.string.w_demo_task), true, 12), Triple(str(R.string.w_demo_task2), true, 5)) else desk.torches.all.map { t -> t.fire(now).let { Triple(t.title, it.alive, it.streak) } }
        val waits = if (sample) 1 else desk.torches.all.count { it.fire(now).canSwear }
        if (all.isEmpty()) { invite(canvas, w, h, Glyph.FLAME, "TASK", str(R.string.cs_no_torch)) { desk.openTasks() }; return }
        val lit = all.count { it.second }
        val t = seconds()
        fun burn(x: Float, base: Float, tall: Float, power: Float) {
            val cell = tall / 24
            if (power > 0) flame.draw(canvas, x, base, cell, t, power, 19f, 13f) else glyph(canvas, Glyph.FLAME, x, base - tall * 0.3f, tall * 0.42f, Skin.line)
        }
        if (w < dp(90f)) burn(w / 2, h - dp(9f), h * 0.86f, if (lit > 0) 0.9f else 0f)
        else if (h < dp(90f)) {
            burn(pad + dp(14f), h - dp(10f), h * 0.86f, if (lit > 0) 0.9f else 0f)
            number(canvas, "$lit/${all.size}", pad + dp(38f), h / 2, dp(34f))
            if (w > dp(130f)) say(canvas, if (waits > 0) str(R.string.w_waits, waits) else str(R.string.w_all_lit), w - pad, h / 2 + dp(3f), sp(9.5f), if (waits > 0) Skin.mark else Skin.dim, Skin.monoBold, Paint.Align.RIGHT, w - pad - dp(120f))
        } else {
            val list = w > dp(230f)
            val fx = if (list) w * 0.2f else w / 2
            val rows = if (list) ((h - 2 * pad) / dp(30f)).toInt() else ((h - dp(140f)) / dp(30f)).toInt().coerceIn(0, all.size)
            val floor = if (list) h - pad - dp(24f) else h - pad - rows * dp(30f) - dp(24f)
            burn(fx, floor, min(floor - dp(2f), dp(150f)), if (lit > 0) 0.6f + 0.4f * lit / all.size else 0f)
            say(canvas, "$lit/${all.size}" + if (waits > 0) " · " + str(R.string.w_waits, waits) else "", fx, floor + dp(18f), sp(10f), if (waits > 0) Skin.mark else Skin.fg, Skin.monoBold, Paint.Align.CENTER, if (list) w * 0.36f else w - 2 * pad)
            val x = if (list) w * 0.42f else pad
            for ((i, a) in all.take(rows).withIndex()) {
                val y = (if (list) pad + (h - 2 * pad - min(rows, all.size) * dp(30f)) / 2 else floor + dp(24f)) + i * dp(30f)
                glyph(canvas, Glyph.FLAME, x + dp(6f), y + dp(14f), dp(12f), if (a.second) Skin.accent else Skin.line)
                say(canvas, a.first, x + dp(19f), y + dp(18f), sp(12f), if (a.second) Skin.fg else Skin.dim, room = w - pad - x - dp(50f))
                say(canvas, "${a.third}", w - pad, y + dp(18f), sp(11f), Skin.mark, Skin.monoBold, Paint.Align.RIGHT)
            }
        }
        if (lit > 0) beat(66)
    }
}

/** A few words, or a list: a line that starts with a dash can be ticked. */
class NoteWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    var text: String
        get() = spot.data.optString("text")
        set(v) { spot.data.put("text", v); desk.saved(); invalidate() }

    /** Lines as they show, cut where the widget ends. */
    private fun wrap(s: String, room: Float, size: Float): List<String> {
        val out = ArrayList<String>()
        var line = ""
        for (word in s.split(' ')) {
            val more = if (line.isEmpty()) word else "$line $word"
            if (wide(more, size) <= room || line.isEmpty()) line = more else { out += line; line = word }
        }
        return out + line
    }

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val all = if (sample) str(R.string.w_demo_note) else text
        if (all.isBlank()) { invite(canvas, w, h, Glyph.FILE, str(R.string.w_note), str(R.string.w_note_short)) { desk.setup(this) }; return }
        val size = sp(if (w < dp(90f)) 9f else 12f)
        val row = size * 1.55f
        val p = if (w < dp(90f)) dp(7f) else pad
        val lines = all.lines().filter { it.isNotBlank() }
        var y = if (h < dp(90f) && lines.size == 1 && wide(all, size) < w - 2 * p) (h - row) / 2 else p
        for ((n, raw) in lines.withIndex()) {
            val item = raw.startsWith("- ") || raw.startsWith("+ ")
            val done = raw.startsWith("+ ")
            val s = if (item) raw.drop(2) else raw
            val x = if (item) p + size * 1.5f else p
            for ((i, l) in wrap(s, w - p - x, size).withIndex()) {
                if (y + row > h - p * 0.5f) return
                val base = y + row * 0.72f
                if (item && i == 0) {
                    val q = size * 0.4f; val cy = y + row * 0.5f; val cx = p + q
                    ink.shader = null; ink.color = if (done) Skin.accent else Skin.line
                    canvas.drawRoundRect(cx - q, cy - q, cx + q, cy + q, dp(2f), dp(2f), ink)
                    if (done) glyph(canvas, Glyph.CHECK, cx, cy, q * 1.5f, Skin.on(Skin.accent))
                    if (!sample) zone(0f, y, w, y + row) { text = lines.toMutableList().also { it[n] = (if (done) "- " else "+ ") + s }.joinToString("\n"); performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
                }
                val tw = say(canvas, l, x, base, size, if (done) Skin.dim else Skin.fg, room = w - p - x)
                if (done) { ink.color = Skin.dim; canvas.drawRect(x, base - size * 0.36f, x + tw, base - size * 0.36f + dp(1f), ink) }
                y += row
            }
        }
    }

    override fun tick() {}
}

/** Starts the timer of the phone, which rings even when it sleeps, and shows what is left. */
class TimerWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    private var ends: Long
        get() = spot.data.optLong("ends")
        set(v) { spot.data.put("ends", v); desk.saved(); invalidate() }

    fun begin(minutes: Int) {
        spot.data.put("long", minutes)
        ends = System.currentTimeMillis() + minutes * 60_000L
        desk.start(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60).putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, "RawOs"))
    }

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val left = ends - System.currentTimeMillis()
        if (left > 0) {
            val long = spot.data.optInt("long", 1) * 60_000L
            val text = "%d:%02d".format(Locale.ROOT, left / 60_000, left / 1000 % 60)
            number(canvas, text, w / 2, h / 2 - if (h > dp(110f)) dp(6f) else 0f, min(h * 0.5f, dp(64f)), align = Paint.Align.CENTER, room = w - 3 * pad)
            if (h > dp(110f)) say(canvas, str(R.string.w_timer_stop), w / 2, h - pad - dp(9f), sp(9f), Skin.dim, Skin.monoBold, Paint.Align.CENTER, w - 3 * pad)
            // The border empties
            val n = 60; val q = dp(3f); val m = dp(8f); val a = w - 2 * m - q; val b = h - 2 * m - q
            val on = Math.ceil(left * n.toDouble() / long).toInt()
            ink.shader = null
            for (i in 0 until n) {
                val at = i / n.toFloat() * 2 * (a + b)
                val (x, y) = if (at < a) at to 0f else if (at < a + b) a to at - a else if (at < 2 * a + b) a - (at - a - b) to b else 0f to b - (at - 2 * a - b)
                ink.color = if (i == on - 1) Skin.accent else if (i < on) Skin.fg else Skin.line
                canvas.drawRect(m + x, m + y, m + x + q, m + y + q, ink)
            }
            // Only the clock of the phone can stop its own timer
            zone(0f, 0f, w, h) { ends = 0; desk.start(Intent(AlarmClock.ACTION_SHOW_TIMERS), Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
            return
        }
        val times = listOf(5, 10, 25, 45, 3, 15, 60, 90)
        val columns = max(1, (w / dp(68f)).toInt()).coerceAtMost(4)
        val lines = max(1, (h / dp(62f)).toInt()).coerceAtMost(max(1, times.size / columns))
        val cw = w / columns; val ch = h / lines
        for (i in 0 until min(times.size, columns * lines)) {
            val x = i % columns * cw; val y = i / columns * ch
            number(canvas, "${times[i]}", x + cw / 2, y + ch / 2 - dp(5f), min(ch * 0.5f, dp(32f)), align = Paint.Align.CENTER)
            say(canvas, "MIN", x + cw / 2, y + ch / 2 + dp(18f), sp(8f), Skin.dim, Skin.monoBold, Paint.Align.CENTER)
            ink.shader = null; ink.color = Skin.line
            if (i % columns > 0) canvas.drawRect(x, y + dp(14f), x + dp(1f), y + ch - dp(14f), ink)
            if (i / columns > 0) canvas.drawRect(x + dp(14f), y, x + cw - dp(14f), y + dp(1f), ink)
            if (!sample) zone(x, y, x + cw, y + ch) { begin(times[i]) }
        }
    }
}

/** Days until a date, or since. */
class CountWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    override fun content(canvas: Canvas, w: Float, h: Float) {
        val day = if (sample) LocalDate.now().plusDays(42) else runCatching { LocalDate.parse(spot.data.optString("day")) }.getOrNull()
        if (day == null) { invite(canvas, w, h, Glyph.CHECK, str(R.string.w_count), str(R.string.w_count_hint)) { desk.setup(this) }; return }
        val n = ChronoUnit.DAYS.between(LocalDate.now(), day)
        val title = if (sample) str(R.string.w_demo_count) else spot.data.optString("title")
        val text = if (n == 0L) str(R.string.w_dday) else "${kotlin.math.abs(n)}"
        val under = if (n == 0L) "" else str(if (n > 0) R.string.w_days_to else R.string.w_days_since)
        if (w < dp(90f)) {
            number(canvas, text, w / 2, h * 0.42f, h * 0.52f, align = Paint.Align.CENTER, room = w - dp(10f))
            say(canvas, title.ifEmpty { under }, w / 2, h - dp(9f), sp(8.5f), Skin.mark, Skin.monoBold, Paint.Align.CENTER, w - dp(10f))
        } else if (h < dp(90f)) {
            val nw = number(canvas, text, pad, h / 2, min(h * 0.72f, dp(56f)), room = w * 0.6f)
            say(canvas, title, w - pad, h / 2 - dp(2f), sp(11f), Skin.fg, align = Paint.Align.RIGHT, room = w - 2 * pad - nw - dp(8f))
            say(canvas, under, w - pad, h / 2 + dp(13f), sp(9f), Skin.mark, Skin.monoBold, Paint.Align.RIGHT, w - 2 * pad - nw - dp(8f))
        } else {
            say(canvas, title, pad, pad + dp(11f), sp(13f), room = w - 2 * pad)
            number(canvas, text, pad, h * 0.52f, min(h * 0.55f, dp(110f)), room = w - 2 * pad)
            say(canvas, under, pad, h - pad - dp(12f), sp(10f), Skin.mark, Skin.monoBold, room = w - 2 * pad)
            // From the day it was asked for
            val from = runCatching { LocalDate.parse(spot.data.optString("from")) }.getOrNull() ?: LocalDate.now().minusDays(20)
            if (n > 0) cells(canvas, pad, h - pad - dp(4f), w - 2 * pad, dp(4f), 20, 20f * ChronoUnit.DAYS.between(from, LocalDate.now()) / max(1, ChronoUnit.DAYS.between(from, day)))
        }
    }
}

/** Someone who matters, one touch away. */
class PersonWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    private var face: Bitmap? = null
    private var read = false
    private val move = Matrix()
    private val name get() = spot.data.optString("name")
    private val number get() = spot.data.optString("number")
    fun again() { read = false; face = null; invalidate() }

    private fun call() = desk.start(Intent(if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
    private fun write() = desk.start(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val who = if (sample) str(R.string.w_demo_person) else name
        if (who.isEmpty()) { invite(canvas, w, h, Glyph.PERSON, str(R.string.w_person), str(R.string.w_person_hint)) { desk.setup(this) }; return }
        if (!read && !sample) { read = true; val f = file(context, spot.id); if (f.exists()) fetch({ BitmapFactory.decodeFile(f.path) }) { face = it } }
        val tall = h > dp(100f)
        val fw = if (w < dp(90f) || tall) w else h
        val fh = if (tall && w > dp(90f)) h - dp(54f) else h
        val b = face
        if (b != null) {
            val k = max(fw / b.width, fh / b.height)
            move.setScale(k, k); move.postTranslate((fw - b.width * k) / 2, (fh - b.height * k) / 2)
            ink.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(move) }
            ink.color = Skin.fg
            canvas.drawRect(0f, 0f, fw, fh, ink)
            ink.shader = null
        } else number(canvas, who.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }, fw / 2, fh / 2, min(fw, fh) * 0.5f, align = Paint.Align.CENTER, room = fw * 0.8f)
        if (w < dp(90f)) { if (!sample) zone(0f, 0f, w, h, ::call); return }
        val x = if (tall) pad else fw + dp(2f)
        val room = w - pad - x
        if (tall) say(canvas, who, x, fh + dp(16f), sp(12f), room = room) else say(canvas, who, x, h / 2 - dp(7f), sp(12f), room = room)
        val y = if (tall) h - dp(20f) else h / 2 + dp(13f)
        glyph(canvas, Glyph.PHONE, x + dp(9f), y, dp(15f), Skin.mark); glyph(canvas, Glyph.MESSAGE, x + dp(47f), y, dp(15f), Skin.fg)
        if (sample) return
        zone(0f, 0f, w, h, ::call); zone(x + dp(28f), y - dp(18f), x + dp(70f), y + dp(18f), ::write)
    }

    companion object { fun file(c: Context, id: Int) = File(c.noBackupFilesDir, "person$id") }
}

/** The switches people look for all day. */
class SwitchesWidget(c: Context, s: Spot, d: Desk) : WidgetView(c, s, d) {
    private class Switch(val glyph: Glyph, val label: Int, val on: () -> Boolean, val flip: () -> Unit)

    private val cameras = c.getSystemService(CameraManager::class.java)
    private val lamp by lazy { runCatching { cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true } }.getOrNull() }
    private var lit = false
    private val watch = object : CameraManager.TorchCallback() { override fun onTorchModeChanged(id: String, on: Boolean) { if (id == lamp) { lit = on; invalidate() } } }
    private val audio = c.getSystemService(AudioManager::class.java)
    private fun page(a: String): () -> Unit = { desk.start(Intent(a), Intent(Settings.ACTION_SETTINGS)) }
    private fun set(name: String) = Settings.Global.getInt(context.contentResolver, name, 0) != 0

    private val all = listOf(
        Switch(Glyph.LAMP, R.string.w_lamp, { lit }) { runCatching { lamp?.let { cameras.setTorchMode(it, !lit) } } },
        Switch(Glyph.SOUND, R.string.w_ring, { audio.ringerMode == AudioManager.RINGER_MODE_NORMAL }) {
            // Turning the sound off entirely needs another leave: vibrate does the job
            runCatching { audio.ringerMode = if (audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL }.onFailure { page(Settings.ACTION_SOUND_SETTINGS)() }
        },
        Switch(Glyph.WIFI, R.string.w_wifi, { set(Settings.Global.WIFI_ON) }, page(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS)),
        Switch(Glyph.BLUE, R.string.w_blue, { set(Settings.Global.BLUETOOTH_ON) }, page(Settings.ACTION_BLUETOOTH_SETTINGS)),
        Switch(Glyph.HUSH, R.string.w_hush, { set("zen_mode") }, page("android.settings.ZEN_MODE_SETTINGS")),
        Switch(Glyph.PLACE, R.string.w_place, { context.getSystemService(android.location.LocationManager::class.java).run { if (Build.VERSION.SDK_INT >= 28) isLocationEnabled else true } }, page(Settings.ACTION_LOCATION_SOURCE_SETTINGS)),
        Switch(Glyph.SUN, R.string.w_light, { false }, page(Settings.ACTION_DISPLAY_SETTINGS)),
        Switch(Glyph.PLANE, R.string.w_plane, { set(Settings.Global.AIRPLANE_MODE_ON) }, page(Settings.ACTION_AIRPLANE_MODE_SETTINGS)),
    )

    override fun onAttachedToWindow() { super.onAttachedToWindow(); runCatching { cameras.registerTorchCallback(watch, main) } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); runCatching { cameras.unregisterTorchCallback(watch) } }

    override fun tap() {}

    override fun content(canvas: Canvas, w: Float, h: Float) {
        val columns = max(1, ((w + dp(20f)) / dp(80f)).toInt()).coerceAtMost(8)
        val lines = max(1, ((h + dp(16f)) / dp(80f)).toInt()).coerceAtMost((all.size + columns - 1) / columns)
        val g = dp(5f)
        val cw = (w - g) / columns; val ch = (h - g) / lines
        for (i in 0 until min(all.size, columns * lines)) {
            val s = all[i]
            val on = s.on()
            val l = g + i % columns * cw; val t = g + i / columns * ch; val r = l + cw - g; val b = t + ch - g
            ink.shader = null; ink.color = if (on) Skin.accent else Skin.line
            ink.alpha = if (on) 255 else 110
            canvas.drawRoundRect(l, t, r, b, dp(3.5f), dp(3.5f), ink)
            ink.alpha = 255
            val c = if (on) Skin.on(Skin.accent) else Skin.fg
            glyph(canvas, s.glyph, (l + r) / 2, (t + b) / 2 - dp(6f), dp(18f), c)
            say(canvas, str(s.label), (l + r) / 2, (t + b) / 2 + dp(17f), sp(8f), c, Skin.monoBold, Paint.Align.CENTER, r - l - dp(4f))
            if (!sample) zone(l, t, r, b) { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); s.flip(); invalidate() }
        }
    }
}
