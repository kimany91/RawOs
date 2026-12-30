package com.rawos.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import android.window.SplashScreen

class MainActivity : Activity(), HomeView.Listener, SensorEventListener {
    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var home: HomeView
    private lateinit var search: SearchPanel
    private lateinit var sheet: Sheet
    private lateinit var boot: BootView
    private lateinit var apps: Apps
    private lateinit var finder: Finder
    /** Search stays open while the user is away to allow a source. */
    private var allowing = false
    private val chime = Chime()
    private var all = emptyList<App>()
    private var tile = 0

    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val gyro by lazy { sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) }
    private val flick = FlickDetector()

    private val clock = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (!search.isOpen) home.widgets.forEach { it.tick() }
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
            onProgress = { home.alpha = 1 - 0.7f * it.coerceIn(0f, 1f) }
        }
        finder = Finder(this, { start(*it.toTypedArray()) }, ::settings)
        search.finder = finder
        search.logo = ::logo
        search.results.onHome = { start(*it.home.toTypedArray()) }
        search.results.onAllow = ::allow
        sheet = Sheet(this)
        boot = BootView(this)
        root = FrameLayout(this)
        for (v in listOf(home, search, sheet, boot)) root.addView(v, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        applySkin()

        @Suppress("DEPRECATION")
        root.setOnApplyWindowInsetsListener { _, i ->
            // Stable insets ignore the keyboard: only search makes room for it
            home.setInsets(i.stableInsetTop, i.stableInsetBottom)
            sheet.setInsets(i.stableInsetTop, i.stableInsetBottom)
            search.setPadding(0, i.stableInsetTop, 0, i.systemWindowInsetBottom)
            i
        }

        home.widgets[0].setOnClickListener { start(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        home.widgets.forEach { w -> w.setOnLongClickListener { settings(); true } }
        home.widgets[1].setOnClickListener { start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)) }
        home.widgets[2].setOnClickListener { start(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }

        apps = Apps(this, ::appsLoaded) { home.iconReady(it); search.iconReady(it) }
        apps.first = { prefs.dock.orEmpty() + prefs.placed.orEmpty() }
        apps.onRemoved = { pkg, user ->
            val end = "#" + apps.serial(user)
            fun List<String>?.without() = this?.filterNot { it.startsWith("$pkg/") && it.endsWith(end) }
            prefs.placed = prefs.placed.without(); prefs.dock = prefs.dock.without()
        }
        apps.start()
    }

    override fun onDestroy() {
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
        if (!allowing) search.close(animated = false)
    }

    /** Home button while already at home. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        boot.hide()
        sheet.close()
        if (search.isOpen) search.close() else home.toFirstPage()
    }

    @Deprecated("Still the only callback available on every supported version")
    override fun onBackPressed() {
        when {
            boot.isRunning -> boot.hide()
            sheet.isOpen -> sheet.close()
            search.isOpen -> search.close()
            else -> home.toFirstPage()
        }
    }

    // ---- Look -----------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun applySkin() {
        Skin.dark = prefs.dark
        Skin.wallpaper = prefs.wallpaper
        if (prefs.wallpaper) {
            window.setFormat(PixelFormat.TRANSLUCENT)
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            root.setBackgroundColor(Skin.scrim)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(Skin.bg))
            root.setBackgroundColor(Skin.bg)
        }
        var ui = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (!Skin.dark) ui = ui or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = ui
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        search.applySkin()
        for (i in 0 until home.childCount) home.getChildAt(i).invalidate()
        home.invalidate()
    }

    // ---- Apps -----------------------------------------------------------------------------

    override fun sized(tile: Int, gap: Int) {
        if (this.tile == tile) return
        this.tile = tile
        // Called during layout: leave it before touching other views
        root.post { search.setTile(tile, home.columns, gap, home.margin); apps.load(tile, prefs.color) }
    }

    private fun appsLoaded(list: List<App>) {
        all = list
        if (prefs.dock == null) prefs.dock = defaultDock(list)
        if (prefs.placed == null) prefs.placed = essentials(list)
        show()
    }

    private fun show() {
        val byKey = all.associateBy { it.key }
        val dock = prefs.dock.orEmpty().filter { it in byKey }
        val pages = Layout.pages(prefs.placed.orEmpty(), byKey.keys, dock)
        home.setContent(pages.map { p -> p.mapNotNull(byKey::get) }, dock.mapNotNull(byKey::get))
        search.setApps(all)
    }

    private fun isPlaced(app: App) = app.key in prefs.placed.orEmpty() || app.key in prefs.dock.orEmpty()

    /** Adds an app after the last one, or takes it off the home screen. It always stays in search. */
    private fun place(app: App, on: Boolean) {
        if (on) prefs.placed = prefs.placed.orEmpty() + app.key else {
            prefs.placed = prefs.placed.orEmpty() - app.key
            prefs.dock = prefs.dock.orEmpty() - app.key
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
        val here = all.map { it.key }.toSet()
        prefs.placed = Layout.save(pages.map { p -> p.map { it.key } }, Layout.missing(prefs.placed.orEmpty(), here))
        prefs.dock = dock.map { it.key }
    }

    override fun open(app: App, tile: View) {
        if (boot.isRunning) return
        if (app.component.packageName == packageName) { settings(); return }
        if (search.isOpen) search.keyboard(false)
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
        val wanted = finder.missing().filter { only == null || it == only }
        val screen = Finder.Source.FILES in wanted && Build.VERSION.SDK_INT >= 30
        val ask = wanted.filterNot { screen && it == Finder.Source.FILES }.flatMap { it.permissions.toList() }
        if (ask.isNotEmpty()) { filesNext = screen; requestPermissions(ask.toTypedArray(), 2) } else if (screen) allFiles()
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

    override fun menu(app: App) {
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
        val open = Finder.Source.entries.size - finder.missing().size
        rows += Sheet.Row(getString(R.string.src_ok), { "$open/${Finder.Source.entries.size}" }, closes = true) {
            if (finder.missing().isEmpty()) start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) else allow(null)
        }
        rows += toggle(R.string.set_theme, R.string.dark, R.string.light, { prefs.dark }) { prefs.dark = it; applySkin() }
        rows += toggle(R.string.set_icons, R.string.color, R.string.mono, { prefs.color }) { prefs.color = it; apps.load(tile, it) }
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
        if (dir != 0 && !search.isOpen && !sheet.isOpen && !boot.isRunning && focused) home.turn(dir)
    }

    /** False while the notification shade or a dialog is on top. */
    private var focused = false

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        focused = has
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
