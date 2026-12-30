package com.rawos.launcher

import android.animation.ValueAnimator
import android.animation.ArgbEvaluator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import android.window.SplashScreen
import java.time.LocalDate
import java.time.LocalDateTime
import android.Manifest
import kotlin.math.ceil
import kotlin.math.max

class MainActivity : Activity(), HomeView.Listener, SensorEventListener {
    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var home: HomeView
    private lateinit var search: SearchPanel
    private lateinit var sheet: Sheet
    private lateinit var drawer: Drawer
    private lateinit var tasks: Tasks
    private lateinit var boot: BootView
    private lateinit var apps: Apps
    private lateinit var finder: Finder
    private lateinit var spotify: Spotify
    private lateinit var instagram: Instagram
    /** Search stays open while the user is away to allow a source. */
    private var allowing = false
    private val chime = Chime()
    private var all = emptyList<App>()
    private var tile = 0

    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val gyro by lazy { sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) }
    private val flick = FlickDetector()

    private val clock = Handler(Looper.getMainLooper())
    private var minute = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (!search.isOpen) home.widgets.forEach { it.tick() }
            // Midnight may pass while the screen is on
            val now = System.currentTimeMillis()
            if (now / 60000 != minute) { minute = now / 60000; waits() }
            clock.postDelayed(this, 1000 - System.currentTimeMillis() % 1000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        Skin.load(this)

        home = HomeView(this).also { it.listener = this }
        search = SearchPanel(this).apply {
            onOpen = ::open
            onMenu = ::menu
            onPick = { place(it, !isPlaced(it)) }
            onWeb = { start(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, it), Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(it)))) }
            onStore = { start(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(it))), Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?c=apps&q=" + Uri.encode(it)))) }
            onMusic = { q ->
                val u = Uri.parse("spotify:search:" + Uri.encode(q))
                start(Intent(Intent.ACTION_VIEW, u).setPackage(Spotify.PACKAGE), Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/search/" + Uri.encode(q))))
            }
            onProgress = ::blur
        }
        spotify = Spotify(this)
        instagram = Instagram(this)
        Spotify.owner = this
        Spotify.onChange = { runOnUiThread { finder.musicChanged(); search.sourcesChanged() } }
        finder = Finder(this, spotify, instagram, { start(*it.toTypedArray()) }, ::settings)
        search.finder = finder
        search.logo = ::logo
        search.results.onHome = { start(*it.home.toTypedArray()) }
        search.results.onAllow = ::allow
        drawer = Drawer(this).apply {
            onOpen = ::open
            onMenu = ::menu
            onProgress = ::blur
            onName = { f, s -> edit(f) { it.name = s } }
            onOrder = { f, apps -> edit(f) { b -> val gone = b.keys.filter { k -> k !in apps.map { it.key } }; b.keys.clear(); b.keys += apps.map { it.key } + gone } }
            onTake = { f, a, x, y -> 
                edit(f) { it.keys -= a.key }
                // Has a place already, should anything stop the finger
                if (!isPlaced(a)) prefs.placed = prefs.placed.orEmpty() + a.key
                home.take(a, x, y)
            }
            onHide = { home.opened = it }
            onHaul = home::haul
            onLand = home::land
        }
        tasks = Tasks(this, Torches(this)).apply {
            onProgress = { p ->
                home.translationX = p * home.width
                home.visibility = if (p >= 1f) View.INVISIBLE else View.VISIBLE
            }
            onChange = ::flames
            onMenu = ::menu
        }
        sheet = Sheet(this)
        boot = BootView(this)
        root = FrameLayout(this)
        for (v in listOf(home, search, drawer, tasks, sheet, boot)) root.addView(v, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        applySkin()

        @Suppress("DEPRECATION")
        root.setOnApplyWindowInsetsListener { _, i ->
            // Stable insets ignore the keyboard: only search makes room for it
            home.setInsets(i.stableInsetTop, i.stableInsetBottom)
            sheet.setInsets(i.stableInsetTop, i.stableInsetBottom)
            drawer.setInsets(i.stableInsetTop, i.stableInsetBottom)
            tasks.setInsets(i.stableInsetTop, i.stableInsetBottom, max(0, i.systemWindowInsetBottom - i.stableInsetBottom))
            search.setInsets(i.stableInsetTop, i.stableInsetBottom, max(0, i.systemWindowInsetBottom - i.stableInsetBottom))
            i
        }

        // The search bar rides on the keyboard, step by step
        if (Build.VERSION.SDK_INT >= 30) root.setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
            private fun WindowInsetsAnimation.keyboard() = typeMask and WindowInsets.Type.ime() != 0
            override fun onPrepare(a: WindowInsetsAnimation) { if (a.keyboard()) search.keyboardMoves(true) }
            override fun onEnd(a: WindowInsetsAnimation) { if (a.keyboard()) search.keyboardMoves(false) }
            override fun onProgress(i: WindowInsets, running: List<WindowInsetsAnimation>): WindowInsets {
                if (running.any { it.keyboard() }) search.keyboardAt(max(0, i.getInsets(WindowInsets.Type.ime()).bottom - i.getInsets(WindowInsets.Type.navigationBars()).bottom))
                return i
            }
        })

        home.widgets[0].setOnClickListener { memento(it) }
        home.widgets.forEach { w -> w.setOnLongClickListener { settings(); true } }
        home.widgets[1].setOnClickListener { start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)) }
        home.widgets[2].setOnClickListener { start(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }

        apps = Apps(this, ::appsLoaded) { home.iconReady(it); search.iconReady(it); drawer.iconReady(it) }
        apps.first = { prefs.dock.orEmpty() + prefs.placed.orEmpty() + boxes().flatMap { it.keys } }
        apps.onRemoved = { pkg, user ->
            val end = "#" + apps.serial(user)
            fun List<String>?.without() = this?.filterNot { it.startsWith("$pkg/") && it.endsWith(end) }
            prefs.placed = prefs.placed.without(); prefs.dock = prefs.dock.without()
            save(boxes().onEach { b -> b.keys.retainAll(b.keys.without().orEmpty().toSet()) })
        }
        apps.start()
        reach(intent)
    }

    override fun onDestroy() {
        if (Spotify.owner === this) { Spotify.onChange = {}; Spotify.owner = null }
        apps.stop()
        finder.stop()
        search.results.stop()
        chime.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (allowing) { allowing = false; search.sourcesChanged() }
        boot.hide()
        clock.post(tick)
        listen()
        flames()
    }

    override fun onPause() {
        super.onPause()
        clock.removeCallbacks(tick)
        sensors.unregisterListener(this)
        if (boot.isRunning) boot.hide()
    }

    override fun onStop() {
        super.onStop()
        boot.hide()
        if (!allowing) { search.close(animated = false); drawer.close(animated = false) }
    }

    /** Home button while already at home. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Back from signing in, rather than the home button
        if (reach(intent) || intent.action != Intent.ACTION_MAIN) return
        boot.hide()
        sheet.close()
        if (search.isOpen) search.close() else if (tasks.isOpen) tasks.close() else if (drawer.isOpen) drawer.close() else home.toFirstPage()
    }

    @Deprecated("Still the only callback available on every supported version")
    override fun onBackPressed() {
        when {
            boot.isRunning -> boot.hide()
            sheet.isOpen -> sheet.close()
            search.isOpen -> search.close()
            tasks.form.isOpen -> tasks.form.close()
            tasks.isOpen -> tasks.close()
            drawer.isOpen -> drawer.close()
            else -> home.toFirstPage()
        }
    }

    // ---- Look -----------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun applySkin() {
        Skin.dark = prefs.dark
        if (recoloring?.isRunning != true) Skin.chosen = prefs.accent
        Skin.wallpaper = prefs.wallpaper
        // The window always lets the wallpaper through, as the manifest says: the system does not
        // follow a window that changes its mind. The raw background is painted over it.
        root.setBackgroundColor(if (prefs.wallpaper) Skin.scrim else Skin.bg)
        var ui = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (!Skin.dark) ui = ui or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = ui
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        search.applySkin()
        tasks.applySkin()
        repaint()
    }

    private fun repaint() {
        for (i in 0 until home.childCount) home.getChildAt(i).invalidate()
        home.invalidate()
    }

    private var recoloring: ValueAnimator? = null

    /** The home screen slides from one accent to the other. */
    private fun recolor(to: Int, step: () -> Unit) {
        prefs.accent = to
        val from = Skin.chosen
        val mix = ArgbEvaluator()
        recoloring?.cancel()
        recoloring = animate(0f, 1f, 260, { Skin.chosen = mix.evaluate(it, from, to) as Int; repaint(); step() }) {
            Skin.chosen = to
            search.applySkin()
            tasks.applySkin()
            apps.recolor()
            step()
        }
    }

    private fun palette() {
        lateinit var view: Palette
        view = Palette(this, prefs.accent) { recolor(it, view::repaint) }
        sheet.show(getString(R.string.set_accent), emptyList(), content = view)
    }

    /** Blurs what is behind search. Before Android 12 there is only the veil. */
    private fun blur(p: Float) {
        home.scaleX = 1 - 0.05f * p
        home.scaleY = home.scaleX
        if (Build.VERSION.SDK_INT < 31) return
        val r = dp(26f) * p
        home.setRenderEffect(if (r < 1f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
        // The wallpaper is not ours: ask the system, in a few steps because each one costs a layout
        val whole = !prefs.wallpaper || windowManager.isCrossWindowBlurEnabled
        if (search.blurred != whole) search.blurred = whole
        if (!prefs.wallpaper) return
        val behind = if (whole) dp(60) * ceil(p * 5).toInt() / 5 else 0
        val a = window.attributes
        if (a.blurBehindRadius == behind) return
        a.blurBehindRadius = behind
        a.flags = if (behind > 0) a.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND else a.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
        window.attributes = a
    }

    // ---- Apps -----------------------------------------------------------------------------

    override fun sized(tile: Int, gap: Int) {
        if (this.tile == tile) return
        this.tile = tile
        // Called during layout: leave it before touching other views
        root.post { search.setTile(tile, home.columns, gap, home.margin); apps.load(tile, prefs.color, prefs.dark) }
    }

    private fun appsLoaded(list: List<App>) {
        all = list
        finder.installed = list.mapTo(HashSet()) { it.component.packageName }
        if (prefs.dock == null) prefs.dock = defaultDock(list)
        if (prefs.placed == null) prefs.placed = essentials(list)
        show()
    }

    private fun show() {
        val byKey = all.associateBy { it.key }
        val drawers = boxes().mapNotNull { b ->
            val inside = b.keys.mapNotNull(byKey::get)
            if (inside.isEmpty()) null else App(b.key, b.name.ifEmpty { usual(inside) }, ComponentName(packageName, "drawer"), Process.myUserHandle(), true).apply { folder = Folder(inside) }
        }
        val items = byKey + drawers.associateBy { it.key }
        val dock = prefs.dock.orEmpty().filter { it in items }
        val pages = Layout.pages(prefs.placed.orEmpty(), items.keys, dock)
        home.setContent(pages.map { p -> p.mapNotNull(items::get) }, dock.mapNotNull(items::get))
        drawer.refresh(items[drawer.folder?.key])
        search.setApps(all)
    }

    private fun isPlaced(app: App) = app.key in prefs.placed.orEmpty() || app.key in prefs.dock.orEmpty() || boxes().any { app.key in it.keys }

    // Drawers

    private fun boxes() = prefs.boxes.orEmpty().mapNotNull(Box::parse)

    /** Saves the drawers. One that has a single app left gives its place back to it. */
    private fun save(boxes: List<Box>) {
        for (b in boxes) if (b.keys.size < 2) {
            fun List<String>.swap() = flatMap { if (it == b.key) b.keys else listOf(it) }
            prefs.placed = prefs.placed?.swap(); prefs.dock = prefs.dock?.swap()
        }
        prefs.boxes = boxes.filter { it.keys.size > 1 }.map { it.toString() }
    }

    /** Name of a drawer until it gets one: what its apps have in common, if the system knows. */
    @SuppressLint("WrongConstant") // The kind is the category the system gave
    private fun usual(apps: List<App>): String {
        val kind = apps.first().kind
        val name = if (kind >= 0 && apps.all { it.kind == kind }) ApplicationInfo.getCategoryTitle(this, kind)?.toString().orEmpty() else ""
        return name.takeIf { it.length in 1..14 } ?: getString(R.string.drawer)
    }

    private fun edit(drawer: App, change: (Box) -> Unit) {
        save(boxes().onEach { if (it.key == drawer.key) change(it) })
        show()
    }

    override fun merged(app: App, target: App, pages: List<List<App>>, dock: List<App>) {
        arranged(pages, dock)
        val all = boxes()
        val old = all.firstOrNull { it.key == target.key }
        if (old != null) { old.keys += app.key; save(all) } else {
            val b = Box(Box.fresh(all), "", mutableListOf(target.key, app.key))
            fun List<String>?.swap() = this?.map { if (it == target.key) b.key else it }
            prefs.placed = prefs.placed.swap(); prefs.dock = prefs.dock.swap()
            save(all + b)
        }
        show()
        home.pop(old?.key ?: boxes().first { app.key in it.keys }.key)
    }

    /** Adds an app after the last one, or takes it off the home screen. It always stays in search. */
    private fun place(app: App, on: Boolean) {
        if (on) prefs.placed = prefs.placed.orEmpty() + app.key else {
            prefs.placed = prefs.placed.orEmpty() - app.key
            prefs.dock = prefs.dock.orEmpty() - app.key
            save(boxes().onEach { it.keys -= app.key })
        }
        show()
    }

    private fun defaultDock(list: List<App>) = find(
        list,
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
    )

    /** A short first home screen: the user picks the rest. */
    private fun essentials(list: List<App>): List<String> {
        fun category(c: String) = Intent(Intent.ACTION_MAIN).addCategory(c)
        val found = find(
            list,
            category(Intent.CATEGORY_APP_CALENDAR), category(Intent.CATEGORY_APP_GALLERY),
            category(Intent.CATEGORY_APP_EMAIL), category(Intent.CATEGORY_APP_MAPS),
            category(Intent.CATEGORY_APP_MUSIC), category(Intent.CATEGORY_APP_MARKET),
            Intent(Settings.ACTION_SETTINGS),
        )
        return (found + list.filter { it.component.packageName == packageName }.map { it.key }) - prefs.dock.orEmpty().toSet()
    }

    /** The app that answers each intent. */
    private fun find(list: List<App>, vararg intents: Intent): List<String> = intents.mapNotNull { i ->
        val pkg = packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        // When no default is set the system answers with its chooser: take the first real app
        list.firstOrNull { it.component.packageName == pkg }
            ?: packageManager.queryIntentActivities(i, 0).firstNotNullOfOrNull { r -> list.firstOrNull { it.component.packageName == r.activityInfo.packageName } }
    }.map { it.key }.distinct()

    override fun arranged(pages: List<List<App>>, dock: List<App>) {
        val here = all.map { it.key }.toSet() + boxes().map { it.key }
        prefs.placed = Layout.save(pages.map { p -> p.map { it.key } }, Layout.missing(prefs.placed.orEmpty(), here))
        prefs.dock = dock.map { it.key }
    }

    override fun open(app: App, tile: View) {
        if (boot.isRunning) return
        if (app.folder != null) { drawer.open(app, tile as TileView, home.columns, home.gap, home.margin); return }
        if (app.component.packageName == packageName) {
            if (app.component.className == MementoActivity::class.java.name) memento(tile) else settings()
            return
        }
        if (search.isOpen) { search.keyboard(false); finder.used(app.key) }
        if (!prefs.boot || !ValueAnimator.areAnimatorsEnabled()) { launch(app, tile); return }
        boot.play(app, onLand = { if (prefs.sound && audible()) chime.play() }) { launch(app, tile) }
    }

    private fun launch(app: App, from: View) {
        val o = ActivityOptions.makeCustomAnimation(this, R.anim.boot_in, R.anim.boot_hold)
        // Our boot screen already showed the icon
        if (Build.VERSION.SDK_INT >= 33 && prefs.boot) o.setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR)
        try {
            getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, null, o.toBundle())
            // Safety net in case the app never covers us
            from.postDelayed({ if (!boot.isRunning) boot.hide() }, 2500)
        } catch (e: RuntimeException) {
            boot.hide()
            Toast.makeText(this, R.string.cant_open, Toast.LENGTH_SHORT).show()
        }
    }

    /** Grows out of the frame [from] was drawn in, without any animation of the system. */
    private fun memento(from: View) {
        val at = IntArray(2).also(from::getLocationInWindow)
        val side = if (from is TileView) from.size else 0
        val inset = if (side > 0) (from.width - side) / 2 else 0
        val bounds = Rect(at[0] + inset, at[1], at[0] + from.width - inset, at[1] + if (side > 0) side else from.height)
        startActivity(Intent(this, MementoActivity::class.java).apply { sourceBounds = bounds }, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())
    }

    private fun audible() = getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL

    /** Tries each intent in turn. */
    private fun start(vararg intents: Intent) {
        for (i in intents) {
            try { startActivity(i); return } catch (e: ActivityNotFoundException) { continue } catch (e: SecurityException) { continue }
        }
        Toast.makeText(this, R.string.cant_open, Toast.LENGTH_SHORT).show()
    }

    // ---- Search and panels ----------------------------------------------------------------

    private fun logo(s: Section): App? {
        if (s.kind == Section.Kind.LINKS) return all.firstOrNull { it.label == s.title }
        return s.home.firstNotNullOfOrNull { i ->
            val pkg = packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            all.firstOrNull { it.component.packageName == pkg }
        }
    }

    /** Asks for one source, or for everything that is missing. */
    private fun allow(only: Finder.Source?) {
        if (only == Finder.Source.SPOTIFY) { linkSpotify(); return }
        if (only == Finder.Source.INSTAGRAM) { linkInstagram(); return }
        val wanted = finder.missing().filter { !it.linked && (only == null || it == only) }
        val screen = Finder.Source.FILES in wanted && Build.VERSION.SDK_INT >= 30
        val ask = wanted.filterNot { screen && it == Finder.Source.FILES }.flatMap { it.permissions.toList() }
        if (ask.isNotEmpty()) { filesNext = screen; requestPermissions(ask.toTypedArray(), 2) } else if (screen) allFiles()
    }

    /** Leaves for a page the user comes back from. */
    private fun visit(vararg intents: Intent) { allowing = true; start(*intents) }

    private fun linkInstagram() {
        search.keyboard(false)
        val rows = mutableListOf(
            Sheet.Row(getString(R.string.ig_ask), { getString(R.string.open) }) { visit(Intent(Intent.ACTION_VIEW, Uri.parse(Instagram.EXPORT))) },
            Sheet.Row(getString(R.string.ig_choose), { getString(R.string.choose) }, closes = true) {
                allowing = true
                @Suppress("DEPRECATION")
                try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 3) } catch (e: ActivityNotFoundException) { allowing = false }
            },
        )
        if (instagram.people.isNotEmpty()) rows += Sheet.Row(getString(R.string.ig_count, instagram.people.size), { getString(R.string.leave) }, closes = true) { instagram.forget(); search.sourcesChanged() }
        sheet.show(getString(R.string.src_instagram), rows, getString(R.string.ig_note))
    }

    private fun linkSpotify() {
        search.keyboard(false)
        val clip = getSystemService(ClipboardManager::class.java)
        fun signIn() = visit(Intent(Intent.ACTION_VIEW, spotify.login()))
        val rows = mutableListOf(
            Sheet.Row(getString(R.string.sp_copy), { getString(R.string.do_copy) }) {
                clip.setPrimaryClip(ClipData.newPlainText("RawOs", Spotify.REDIRECT))
                Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
            },
            Sheet.Row(getString(R.string.sp_create), { getString(R.string.open) }) { visit(Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard/create"))) },
            Sheet.Row(getString(R.string.sp_paste), { getString(R.string.paste) }) {
                val id = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
                if (Spotify.isClient(id)) { spotify.client = id; sheet.close(); signIn() } else Toast.makeText(this, R.string.sp_bad, Toast.LENGTH_LONG).show()
            },
        )
        if (spotify.client.isNotEmpty()) rows += Sheet.Row(getString(R.string.sp_sign), { getString(R.string.connect) }, closes = true) { signIn() }
        if (spotify.connected) rows += Sheet.Row(getString(R.string.sp_leave), { getString(R.string.leave) }, closes = true) { spotify.forget(); finder.musicChanged(); search.sourcesChanged() }
        sheet.show(getString(R.string.src_spotify), rows, getString(R.string.sp_note))
    }

    @Deprecated("Still the only callback available without a library")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val file = data?.data
        if (code != 3 || result != RESULT_OK || file == null) return
        Thread {
            val ok = try { contentResolver.openInputStream(file)?.use(instagram::import) == true } catch (e: Exception) { android.util.Log.w("RawOs", "export", e); false }
            runOnUiThread {
                Toast.makeText(this, if (ok) getString(R.string.ig_done, instagram.people.size) else getString(R.string.ig_failed), Toast.LENGTH_LONG).show()
                if (ok) search.sourcesChanged()
            }
        }.start()
    }

    private var filesNext = false

    private fun allFiles() {
        if (Build.VERSION.SDK_INT < 30) return
        allowing = true
        start(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
        )
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        if (code != 2) return
        search.sourcesChanged()
        val refused = names.filterIndexed { i, _ -> results.getOrNull(i) != PackageManager.PERMISSION_GRANTED }
        if (filesNext) { filesNext = false; allFiles() }
        // Refused for good: Android no longer asks, only its own screen can change that
        else if (names.isNotEmpty() && refused.contains(names[0]) && names.none(::shouldShowRequestPermissionRationale) && prefs.asked) {
            allowing = true
            start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        prefs.asked = true
    }

    override fun searchDrag(distance: Float) = search.drag(distance)
    override fun searchRelease(distance: Float, velocity: Float) = search.release(distance, velocity)
    override fun openSearch() = search.open()

    // ---- Torches --------------------------------------------------------------------------

    override fun taskDrag(distance: Float) = tasks.drag(distance)
    override fun taskRelease(distance: Float, velocity: Float) = tasks.release(distance, velocity)
    override fun openTasks() = tasks.open()

    /** From a warning: straight to the flame that is dying. */
    private fun reach(i: Intent?): Boolean {
        if (i?.action != TaskAlarm.OPEN) return false
        i.action = null
        sheet.close(); search.close(animated = false); drawer.close(animated = false)
        root.post { tasks.open(i.getIntExtra(TaskAlarm.ID, 0)) }
        return true
    }

    /** Plans the warnings again, and tells the home screen whether a flame waits. */
    private fun flames() {
        TaskAlarm.check(this)
        waits()
        if (Build.VERSION.SDK_INT >= 33 && tasks.torches.all.isNotEmpty() && !prefs.warned && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            prefs.warned = true
            // Not over the first flame catching fire
            root.postDelayed({ requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3) }, 3600)
        }
    }

    private fun waits() {
        val now = LocalDateTime.now()
        home.calls = tasks.torches.all.any { it.fire(now).canSwear }
    }

    private fun menu(task: Task) {
        val rows = mutableListOf(
            Sheet.Row(getString(if (task.pinned) R.string.tk_unpin else R.string.tk_pin)) { tasks.pin(task) },
            Sheet.Row(getString(R.string.tk_change)) { tasks.edit(task) },
        )
        if (LocalDate.now() in task.done) rows += Sheet.Row(getString(R.string.tk_undo)) { tasks.unswear(task) }
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) rows += Sheet.Row(getString(R.string.tk_warnings)) {
            start(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        rows += Sheet.Row(getString(R.string.tk_delete), closes = false) {
            sheet.show(task.title, listOf(Sheet.Row(getString(R.string.tk_delete)) { tasks.remove(task) }, Sheet.Row(getString(R.string.tk_keep)) {}), getString(R.string.tk_delete_note))
        }
        sheet.show(task.title, rows)
    }

    override fun menu(app: App) {
        if (app.folder != null) {
            sheet.show(app.label, listOf(Sheet.Row(getString(R.string.drawer_empty)) {
                // Its apps take its place, in order
                val b = boxes().firstOrNull { it.key == app.key } ?: return@Row
                fun List<String>?.swap() = this?.flatMap { if (it == b.key) b.keys else listOf(it) }
                if (b.key in prefs.dock.orEmpty() && prefs.dock.orEmpty().size - 1 + b.keys.size > home.columns) {
                    prefs.dock = prefs.dock.orEmpty() - b.key
                    prefs.placed = prefs.placed.orEmpty() + b.keys
                } else { prefs.placed = prefs.placed.swap(); prefs.dock = prefs.dock.swap() }
                save(boxes().filter { it.key != b.key })
                show()
            }))
            return
        }
        val placed = isPlaced(app)
        val rows = mutableListOf(
            Sheet.Row(getString(if (placed) R.string.menu_remove else R.string.menu_add)) { place(app, !placed) },
            Sheet.Row(getString(R.string.menu_info)) {
                getSystemService(LauncherApps::class.java).startAppDetailsActivity(app.component, app.user, null, null)
            },
        )
        if (!app.system) rows += Sheet.Row(getString(R.string.menu_uninstall)) {
            start(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.component.packageName)).putExtra(Intent.EXTRA_USER, app.user))
        }
        sheet.show(app.label, rows)
    }

    override fun settings() {
        fun toggle(label: Int, on: Int, off: Int, get: () -> Boolean, set: (Boolean) -> Unit) =
            Sheet.Row(getString(label), { getString(if (get()) on else off) }) { set(!get()) }

        val rows = mutableListOf<Sheet.Row>()
        if (!isDefault()) rows += Sheet.Row(getString(R.string.set_default), { getString(R.string.choose) }, closes = true) { askDefault() }
        rows += Sheet.Row(getString(R.string.set_apps), { getString(R.string.choose) }, closes = true) { search.pick(::isPlaced) }
        val asked = finder.sources().filterNot { it.linked }
        val open = asked.count(finder::has)
        rows += Sheet.Row(getString(R.string.src_ok), { "$open/${asked.size}" }, closes = true) {
            if (open == asked.size) start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) else allow(null)
        }
        for (s in finder.sources().filter { it.linked }) {
            rows += Sheet.Row(getString(s.label), { getString(if (finder.has(s)) R.string.connected else R.string.connect) }, closes = false) { allow(s) }
        }
        rows += toggle(R.string.set_theme, R.string.dark, R.string.light, { prefs.dark }) { prefs.dark = it; applySkin(); if (prefs.color) apps.load(tile, true, it) }
        rows += Sheet.Row(getString(R.string.set_accent), { Shades.name(this, prefs.accent).uppercase() }, closes = false, tone = { Skin.accent }) { palette() }
        rows += toggle(R.string.set_icons, R.string.color, R.string.mono, { prefs.color }) { prefs.color = it; apps.load(tile, it, prefs.dark) }
        rows += toggle(R.string.set_background, R.string.wallpaper, R.string.raw, { prefs.wallpaper }) { prefs.wallpaper = it; applySkin() }
        rows += toggle(R.string.set_boot, R.string.on, R.string.off, { prefs.boot }) { prefs.boot = it }
        rows += toggle(R.string.set_sound, R.string.on, R.string.off, { prefs.sound }) { prefs.sound = it; if (it) chime.play() }
        if (gyro != null) rows += toggle(R.string.set_tilt, R.string.on, R.string.off, { prefs.tilt }) { prefs.tilt = it; listen() }
        sheet.show(getString(R.string.app_name), rows)
    }

    private fun isDefault() = packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
    )?.activityInfo?.packageName == packageName

    private fun askDefault() {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
                @Suppress("DEPRECATION")
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
                return
            }
        }
        start(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS))
    }

    // ---- Turning the phone ----------------------------------------------------------------

    private fun listen() {
        sensors.unregisterListener(this)
        flick.reset()
        if (prefs.tilt) gyro?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val dir = flick.feed(e.values[1], e.timestamp)
        if (dir != 0 && !search.isOpen && !drawer.isOpen && !sheet.isOpen && !boot.isRunning && focused) { if (!tasks.isOpen) home.turn(dir) else if (dir > 0 && !tasks.form.isOpen) tasks.close() }
    }

    /** False while the notification shade or a dialog is on top. */
    private var focused = false

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        focused = has
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
