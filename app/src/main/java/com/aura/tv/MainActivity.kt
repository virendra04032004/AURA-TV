package com.aura.tv

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import com.aura.tv.discover.DiscoverActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : Activity() {

    companion object {
        private const val WALLPAPER_HOLD_MS = 500L
        private const val GAMING_KEY = "gamingcenter_bg"

        // Tile sizing. Two rows of five: 2 * (TILE_H + 2 * TILE_MARGIN) + 2 * BOX_PADDING = 212dp.
        private const val TILE_H = 76
        private const val TILE_MARGIN = 4
        private const val BOX_PADDING = 10

        private const val WEATHER_REFRESH_MS = 30 * 60 * 1000L
        private const val WEATHER_RETRY_MS = 5 * 60 * 1000L

        private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    // ---------------------------------------------------------------------------------
    // Models
    // ---------------------------------------------------------------------------------

    private enum class Screen { HOME, GAMES, APPS }

    // Stable preference keys make a future wallpaper catalogue easy to extend.
    private enum class Wallpaper(val key: String, val label: String, val resource: Int, val thumbnail: Int) {
        DAY("aura_mountain", "Mountain sunset", R.drawable.aura_mountain, R.drawable.aura_wallpaper_day_thumb),
        NIGHT("aura_mountain_night", "Northern lights", R.drawable.aura_mountain_night, R.drawable.aura_wallpaper_night_thumb)
    }

    private val wallpaperPrefs by lazy { getSharedPreferences("aura_wallpaper", Context.MODE_PRIVATE) }
    private var wallpaper = Wallpaper.DAY
    private var wallpaperKeyDown = false
    private var wallpaperDialog: Dialog? = null

    // An empty packageName means "find the Xiaomi media player at runtime".
    private data class FeaturedApp(val label: String, val packageName: String)

    private data class AppEntry(
        val label: String,
        val packageName: String,
        val activityName: String,
        val banner: Drawable?,
        val icon: Drawable
    )

    private data class InstalledApps(val apps: List<AppEntry>, val games: List<AppEntry>)

    private val featuredApps = listOf(
        FeaturedApp("JioHotstar", "in.startv.hotstar"),
        FeaturedApp("YouTube", "com.google.android.youtube.tv"),
        FeaturedApp("Spotify", "com.spotify.tv.android"),
        FeaturedApp("Prime Video", "com.amazon.amazonvideo.livingroom"),
        FeaturedApp("Netflix", "com.netflix.ninja"),
        FeaturedApp("SonyLIV", "com.sonyliv"),
        FeaturedApp("Crunchyroll", "com.crunchyroll.crunchyroid"),
        FeaturedApp("YouTube Music", "com.google.android.youtube.tvmusic"),
        FeaturedApp("Media Player", ""),
        FeaturedApp("Play Store", "com.android.vending")
    )

    private val knownGamePackages = setOf(
        "com.FDGEntertainment.redball4.gp",
        "com.vectorunit.red",
        "com.nosixfive.nemesis",
        "com.pirinel.chess"
    )

    private val knownMediaPlayerPackages = listOf(
        "com.xiaomi.mitv.mediaplayer",
        "com.xiaomi.tv.mediaplayer",
        "com.mitv.mediaplayer",
        "com.xiaomi.mitv.videoplayer"
    )

    // ---------------------------------------------------------------------------------
    // State
    // ---------------------------------------------------------------------------------

    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val packageWorker = Executors.newSingleThreadExecutor()
    private val weatherWorker = Executors.newSingleThreadExecutor()
    private val motionAnimators = mutableListOf<ObjectAnimator>()
    private var tileGeneration = 0
    private var tilesReady = false
    private var wallpaperReady = false
    private var homeBuilt = false
    private var resumed = false
    private var weatherInFlight = false
    private var nextWeatherAt = 0L
    private val regularFont by lazy { resources.getFont(R.font.aura_manrope_regular) }
    private val mediumFont by lazy { resources.getFont(R.font.aura_manrope_medium) }
    private val boldFont by lazy { resources.getFont(R.font.aura_manrope_bold) }

    private val artwork = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6).coerceAtMost(48L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pendingBitmaps = mutableMapOf<String, MutableList<(Bitmap?) -> Unit>>()
    private val missingBitmaps = mutableSetOf<String>()

    private var installedCache: InstalledApps? = null
    private var cacheGeneration = 0
    private var screenToken = 0
    private var currentScreen = Screen.HOME
    private var focusedApp: FeaturedApp? = null
    private var insetProgress = 0f
    private var insetAnimator: ValueAnimator? = null
    private var cornerPx = 0f
    private var initialFocusDone = false
    private var returnTopAction: String? = null

    private val tileViews = mutableListOf<View>()

    private val white = Color.WHITE
    private val muted = Color.rgb(205, 214, 228)
    private val cardColor = Color.rgb(28, 33, 43)

    private fun showHomeWallpaper(layer: ArtLayer) {
        val selected = wallpaper
        layer.show(selected.key, { decodeResourceScaled(selected.resource) }, onMissing = {
            if (selected != Wallpaper.DAY) {
                layer.show(Wallpaper.DAY.key, { decodeResourceScaled(Wallpaper.DAY.resource) })
            }
        })
    }

    private lateinit var root: FrameLayout
    private lateinit var backdropLayer: FrameLayout
    private lateinit var base: ImageView
    private lateinit var baseArt: ArtLayer
    private lateinit var holder: FrameLayout
    private lateinit var holderBg: GradientDrawable
    private lateinit var backdrop: FrameLayout
    private lateinit var backdropImage: ImageView
    private lateinit var backdropArt: ArtLayer
    private lateinit var homeLayer: RelativeLayout
    private lateinit var topBar: LinearLayout
    private var startupCover: View? = null
    private lateinit var homeAnchor: View
    private lateinit var clockBlock: LinearLayout
    private lateinit var appInfoBlock: LinearLayout
    private lateinit var appName: TextView
    private lateinit var appSubtitle: TextView
    private lateinit var clock: TextClock
    private lateinit var date: TextClock
    private lateinit var weather: TextView
    private lateinit var tileBox: LinearLayout
    private lateinit var gamesLayer: FrameLayout
    private lateinit var appsLayer: FrameLayout

    private val weatherRefresh = Runnable { fetchWeather() }
    private val packagesChangedRunnable = Runnable { onPackagesChanged() }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // An install or update fires several broadcasts; let them settle first.
            ui.removeCallbacks(packagesChangedRunnable)
            ui.postDelayed(packagesChangedRunnable, 600)
        }
    }

    // A wallpaper layer that crossfades when its image changes.
    private inner class ArtLayer(private val view: ImageView) {
        private var key: String? = null

        fun show(newKey: String, decode: () -> Bitmap?, onMissing: (() -> Unit)? = null) {
            if (key == newKey) return
            key = newKey
            view.animate().cancel()
            view.alpha = 1f
            fetchBitmap(newKey, decode) { bitmap ->
                if (key != newKey) return@fetchBitmap
                if (bitmap != null) crossfade(newKey, bitmap) else onMissing?.invoke()
            }
        }

        private fun crossfade(expectedKey: String, bitmap: Bitmap) {
            view.animate().cancel()
            if (view.drawable == null) {
                view.setImageBitmap(bitmap)
                view.alpha = 1f
                return
            }
            view.animate().alpha(0f).setDuration(160).withEndAction {
                if (key == expectedKey) {
                    view.setImageBitmap(bitmap)
                    view.animate().alpha(1f).setDuration(280).start()
                } else view.alpha = 1f
            }.start()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun matchParent() = FrameLayout.LayoutParams(MATCH, MATCH)

    private fun roundedBg(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            setCornerRadius(radius)
        }

    // "AURA" in bold, "TV" in regular weight, with optional plain text around it.
    private fun auraBrand(prefix: String = "", suffix: String = ""): CharSequence {
        val start = prefix.length
        return SpannableStringBuilder(prefix + "AURA TV" + suffix).apply {
            setSpan(StyleSpan(Typeface.BOLD), start, start + 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    // ---------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )

        returnTopAction = savedInstanceState?.getString("aura:returnTopAction")
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        startupCover = AuraStartup.show(root, R.drawable.aura_startup_tv)
        // Let the branded first frame draw before constructing the launcher.
        root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(this)
                root.post {
                    if (isDestroyed || homeBuilt) return@post
                    val savedWallpaper = wallpaperPrefs.getString("selected", Wallpaper.DAY.key)
                    wallpaper = Wallpaper.values().firstOrNull { it.key == savedWallpaper } ?: Wallpaper.DAY
                    buildRoot()
                    buildHome()
                    homeBuilt = true
                    registerPackageReceiver()
                    showHome()
                    val selected = wallpaper
                    fetchBitmap(selected.key, { decodeResourceScaled(selected.resource) }) {
                        wallpaperReady = true
                        maybeFinishStartup()
                    }
                    ui.postDelayed({ finishStartup() }, 2500L)
                    if (resumed) fetchWeather()
                }
                return true
            }
        })
    }

    private fun maybeFinishStartup() {
        if (homeBuilt && tilesReady && wallpaperReady) finishStartup()
    }

    private fun finishStartup() {
        val cover = startupCover ?: return
        AuraStartup.reveal(cover) { if (startupCover === cover) startupCover = null }
    }

    // Start on a neutral home position: no app tile or top-bar action is selected.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && currentScreen == Screen.HOME && ::homeAnchor.isInitialized) {
            if (!initialFocusDone) {
                initialFocusDone = true
                restoreHomeFocus(true)
            } else if (returnTopAction != null) {
                restoreHomeFocus(false)
            }
        }
    }

    // Return to the icon that opened an external screen; other launches keep the old neutral behavior.
    override fun onResume() {
        super.onResume()
        resumed = true
        updateMotion()
        if (homeBuilt) {
            val delay = (nextWeatherAt - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            ui.removeCallbacks(weatherRefresh)
            ui.postDelayed(weatherRefresh, delay)
        }
        if (::homeAnchor.isInitialized && initialFocusDone && currentScreen == Screen.HOME) {
            val hadTopAction = returnTopAction != null || currentFocus?.parent === topBar
            homeAnchor.post {
                if (currentScreen == Screen.HOME) restoreHomeFocus(!hadTopAction)
            }
        }
    }

    override fun onPause() {
        resumed = false
        wallpaperKeyDown = false
        wallpaperDialog?.dismiss()
        updateMotion()
        ui.removeCallbacks(weatherRefresh)
        super.onPause()
    }

    private fun updateMotion() {
        val visible = resumed && currentScreen != Screen.APPS
        motionAnimators.forEach {
            val shouldRun = visible && (it.target !== backdropImage || insetProgress > 0.001f)
            if (shouldRun && it.isPaused) it.resume()
            else if (!shouldRun && it.isStarted && !it.isPaused) it.pause()
        }
    }

    private fun restoreHomeFocus(defaultToNeutral: Boolean) {
        if (currentScreen != Screen.HOME || !::topBar.isInitialized) return
        val label = returnTopAction
        if (label != null) {
            val target = (0 until topBar.childCount).map { topBar.getChildAt(it) }
                .firstOrNull { it.isFocusable && it.contentDescription?.toString() == label }
            if (target?.requestFocus() == true) {
                returnTopAction = null
                return
            }
            // The window may not be focused yet; keep the pending target for the next focus event.
            return
        }
        if (defaultToNeutral) homeAnchor.requestFocus()
    }

    // Home button pressed while the launcher is running (launchMode="singleTask").
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            wallpaperKeyDown = false
            wallpaperDialog?.dismiss()
            returnTopAction = null
            if (homeBuilt) showHome()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("aura:returnTopAction", returnTopAction)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        wallpaperDialog?.dismiss()
        ui.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(packageReceiver)
        } catch (_: IllegalArgumentException) {
        }
        motionAnimators.forEach { it.cancel() }
        motionAnimators.clear()
        insetAnimator?.cancel()
        worker.shutdownNow()
        packageWorker.shutdownNow()
        weatherWorker.shutdownNow()
        pendingBitmaps.clear()
        artwork.evictAll()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            artwork.trimToSize(artwork.maxSize() / 2)
        }
    }

    // Back from a subpage returns home; Back from any home control clears focus.
    // At the neutral home position, Back never exits the launcher.
    override fun onBackPressed() {
        if (!homeBuilt || startupCover != null) return
        if (currentScreen != Screen.HOME) {
            showHome()
            return
        }
        if (currentFocus !== homeAnchor) {
            returnTopAction = null
            wallpaperKeyDown = false
            homeAnchor.requestFocus()
        }
    }

    // The neutral home position is the entry point for home-level navigation.
    // Left opens Gaming Centre only from this position, never from an app tile.
    // Down from the home position or top bar always enters at the first featured app.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((!homeBuilt || startupCover != null) && AuraStartup.isNavigationKey(event.keyCode)) return true
        // Open on key release, not repeat: a held OK cannot also click a picker card.
        val isConfirm = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            event.keyCode == KeyEvent.KEYCODE_ENTER ||
            event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            event.keyCode == KeyEvent.KEYCODE_BUTTON_A
        if (isConfirm) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                wallpaperKeyDown = currentScreen == Screen.HOME && currentFocus === homeAnchor
            }
            if (wallpaperKeyDown) {
                if (event.action == KeyEvent.ACTION_UP) {
                    wallpaperKeyDown = false
                    if (!event.isCanceled && currentScreen == Screen.HOME &&
                        currentFocus === homeAnchor && event.eventTime - event.downTime >= WALLPAPER_HOLD_MS) {
                        showWallpaperPicker()
                    }
                }
                return true
            }
        }
        if (event.action != KeyEvent.ACTION_DOWN || currentScreen != Screen.HOME) return super.dispatchKeyEvent(event)
        val direction = event.keyCode
        if (direction != KeyEvent.KEYCODE_DPAD_UP && direction != KeyEvent.KEYCODE_DPAD_DOWN &&
            direction != KeyEvent.KEYCODE_DPAD_LEFT && direction != KeyEvent.KEYCODE_DPAD_RIGHT) return super.dispatchKeyEvent(event)
        returnTopAction = null
        val focus = currentFocus
        val index = tileViews.indexOfFirst { it === focus }
        if (index >= 0) {
            val next = HomeNavigation.target(index, tileViews.size, direction)
            val target = if (next == HomeNavigation.NEUTRAL) homeAnchor else tileViews.getOrNull(next)
            moveFocus(target, direction)
            return true
        }
        val firstAction = (0 until topBar.childCount).map { topBar.getChildAt(it) }.firstOrNull { it.isFocusable }
        if (focus === homeAnchor) {
            when (direction) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { playNavigation(direction); showGames(animate = true) }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (BuildConfig.AURA_DISCOVER_ENABLED) {
                    playNavigation(direction); openDiscover()
                } else moveFocus(firstAction, direction)
                KeyEvent.KEYCODE_DPAD_UP -> moveFocus(firstAction, direction)
                KeyEvent.KEYCODE_DPAD_DOWN -> moveFocus(tileViews.firstOrNull(), direction)
            }
            return true
        }
        if (focus?.parent === topBar && (direction == KeyEvent.KEYCODE_DPAD_UP ||
                direction == KeyEvent.KEYCODE_DPAD_DOWN || (direction == KeyEvent.KEYCODE_DPAD_LEFT && focus === firstAction))) {
            moveFocus(homeAnchor, direction)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun showWallpaperPicker() {
        if (wallpaperDialog?.isShowing == true || !homeBuilt || isFinishing || isDestroyed) return

        val dialog = Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        wallpaperDialog = dialog
        dialog.setCanceledOnTouchOutside(false)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Color.rgb(16, 24, 37), dp(24).toFloat())
            setPadding(dp(24), dp(20), dp(24), dp(18))
        }
        panel.addView(TextView(this).apply {
            text = "Home wallpaper"
            textSize = 24f
            typeface = boldFont
            setTextColor(white)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        panel.addView(TextView(this).apply {
            text = "Choose the atmosphere for your homescreen."
            textSize = 14f
            typeface = regularFont
            setTextColor(muted)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val cards = mutableListOf<Pair<Wallpaper, View>>()
        for (option in Wallpaper.values()) {
            val card = FrameLayout(this).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                id = View.generateViewId()
                contentDescription = option.label + (if (wallpaper == option) ", currently selected" else "")
                background = roundedBg(cardColor, dp(14).toFloat())
                clipToOutline = true
                foreground = focusBorder(false)
                // Keep the whole preview inside the dialog when focused.
                // The bright in-bounds outline replaces the tile enlargement.
                setOnFocusChangeListener { view, focused ->
                    view.foreground = focusBorder(focused)
                }
                setOnClickListener {
                    wallpaper = option
                    wallpaperPrefs.edit().putString("selected", option.key).apply()
                    focusHome()
                    dialog.dismiss()
                }
            }
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            column.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageResource(option.thumbnail)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(MATCH, 0, 1f))
            column.addView(TextView(this).apply {
                text = if (wallpaper == option) "✓  ${option.label}" else option.label
                textSize = 15f
                typeface = mediumFont
                gravity = Gravity.CENTER
                setTextColor(white)
                setPadding(dp(4), dp(9), dp(4), dp(9))
                maxLines = 2
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            card.addView(column, matchParent())
            row.addView(card, LinearLayout.LayoutParams(0, dp(158), 1f).apply {
                setMargins(dp(6), dp(6), dp(6), dp(6))
            })
            cards.add(option to card)
        }
        // The remote can move left/right between the two preview cards.
        cards.zipWithNext().forEach { (left, right) ->
            left.second.nextFocusRightId = right.second.id
            right.second.nextFocusLeftId = left.second.id
        }
        panel.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        panel.addView(TextView(this).apply {
            text = "OK  Select     •     BACK  Cancel"
            textSize = 12f
            typeface = mediumFont
            setTextColor(muted)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })

        dialog.setContentView(panel)
        dialog.setOnDismissListener {
            wallpaperDialog = null
            if (resumed && currentScreen == Screen.HOME && homeBuilt) homeAnchor.requestFocus()
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(dp(560), resources.displayMetrics.widthPixels - dp(32)), WRAP)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.6f)
            decorView.systemUiVisibility = this@MainActivity.window.decorView.systemUiVisibility
        }
        cards.firstOrNull { it.first == wallpaper }?.second?.requestFocus()
    }

    private fun moveFocus(target: View?, direction: Int) {
        if (target != null && currentFocus !== target && target.requestFocus()) playNavigation(direction)
    }

    private fun playNavigation(direction: Int) {
        AuraNavigationSound.play(this, direction)
    }

    // ---------------------------------------------------------------------------------
    // Root, backdrop and motion
    // ---------------------------------------------------------------------------------

    private fun buildRoot() {
        // The root and branded startup overlay are already attached.
        // Full-screen wallpaper: always visible, including through the translucent border.
        backdropLayer = FrameLayout(this)
        root.addView(backdropLayer, matchParent())

        base = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "AURA wallpaper"
        }
        backdropLayer.addView(base, matchParent())
        baseArt = ArtLayer(base)
        startWallpaperMotion()

        backdropLayer.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(55, 3, 8, 20),
                    Color.argb(12, 3, 8, 20),
                    Color.argb(105, 3, 8, 20),
                    Color.argb(200, 3, 8, 20)
                )
            )
        }, matchParent())

        // Soft drifting light so the backdrop is never static.
        addAmbientBlob(Color.argb(70, 90, 140, 255), Gravity.START or Gravity.TOP, 420, dp(60).toFloat(), dp(30).toFloat(), 16000)
        addAmbientBlob(Color.argb(55, 255, 120, 160), Gravity.END or Gravity.BOTTOM, 380, dp(50).toFloat(), dp(40).toFloat(), 21000)
        addAmbientBlob(Color.argb(50, 80, 220, 200), Gravity.CENTER, 300, dp(90).toFloat(), dp(20).toFloat(), 26000)

        // Inset panel: a translucent border (the wallpaper shows through it) around the app artwork.
        holderBg = roundedBg(Color.BLACK, 0f)
        holder = FrameLayout(this).apply { background = holderBg }
        backdropLayer.addView(holder, matchParent())

        backdrop = FrameLayout(this).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                }
            }
            clipToOutline = true
            setBackgroundColor(Color.argb(110, 0, 0, 0))
        }
        holder.addView(backdrop, matchParent())

        backdropImage = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        backdrop.addView(backdropImage, matchParent())
        backdropArt = ArtLayer(backdropImage)
        startBackdropMotion()

        backdrop.addView(View(this).apply { setBackgroundColor(Color.argb(70, 0, 0, 0)) }, matchParent())

        homeLayer = RelativeLayout(this).apply {
            setPadding(dp(48), dp(10), dp(48), dp(24))
        }
        root.addView(homeLayer, matchParent())

        gamesLayer = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(gamesLayer, matchParent())

        appsLayer = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(appsLayer, matchParent())

        applyInset(0f)
    }

    private fun trackMotion(animator: ObjectAnimator) {
        motionAnimators.add(animator)
        animator.start()
        if (!resumed) animator.pause()
    }

    private fun startWallpaperMotion() {
        trackMotion(ObjectAnimator.ofPropertyValuesHolder(base,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1.02f, 1.06f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.02f, 1.06f)).apply {
            duration = 24000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        })
        trackMotion(ObjectAnimator.ofFloat(base, View.TRANSLATION_X, -dp(10).toFloat(), dp(10).toFloat()).apply {
            duration = 30000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        })
    }

    private fun startBackdropMotion() {
        trackMotion(ObjectAnimator.ofPropertyValuesHolder(backdropImage,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.05f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.05f)).apply {
            duration = 14000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        })
        trackMotion(ObjectAnimator.ofFloat(backdropImage, View.TRANSLATION_X, -dp(8).toFloat(), dp(8).toFloat()).apply {
            duration = 16000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        })
    }

    private fun addAmbientBlob(color: Int, gravity: Int, sizeDp: Int, dx: Float, dy: Float, periodMs: Long) {
        val blob = View(this).apply {
            background = GradientDrawable().apply {
                setShape(GradientDrawable.OVAL)
                setGradientType(GradientDrawable.RADIAL_GRADIENT)
                setGradientRadius(dp(sizeDp) / 2f)
                setColors(intArrayOf(color, Color.TRANSPARENT))
            }
        }
        backdropLayer.addView(blob, FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), gravity))

        ObjectAnimator.ofFloat(blob, View.TRANSLATION_X, -dx, dx).apply {
            duration = periodMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            motionAnimators.add(this)
            start()
            if (!resumed) pause()
        }
        ObjectAnimator.ofFloat(blob, View.TRANSLATION_Y, -dy, dy).apply {
            duration = periodMs + 3000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            motionAnimators.add(this)
            start()
            if (!resumed) pause()
        }
        ObjectAnimator.ofFloat(blob, View.ALPHA, 0.55f, 1f).apply {
            duration = periodMs / 2
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            motionAnimators.add(this)
            start()
            if (!resumed) pause()
        }
    }

    // Progress 0 = panel hidden, 1 = panel shown inset with a translucent border.
    private fun applyInset(p: Float) {
        insetProgress = p
        val wasVisible = holder.visibility == View.VISIBLE
        holder.visibility = if (p <= 0.001f) View.GONE else View.VISIBLE
        if (wasVisible != (holder.visibility == View.VISIBLE)) updateMotion()

        val lp = holder.layoutParams as FrameLayout.LayoutParams
        // The translucent panel deliberately extends beyond the tile box and behind the top bar.
        val side = (dp(24) * p).toInt()
        val top = (dp(4) * p).toInt()
        val bottom = (dp(16) * p).toInt()
        lp.setMargins(side, top, side, bottom)
        holder.layoutParams = lp

        val pad = (dp(12) * p).toInt()
        holder.setPadding(pad, pad, pad, pad)
        holderBg.setCornerRadius(dp(30) * p)
        holderBg.alpha = (140 * p).toInt()
        cornerPx = dp(22) * p
        backdrop.invalidateOutline()
    }

    private fun animateInset(target: Float) {
        if (insetAnimator?.isRunning != true && insetProgress == target) return
        insetAnimator?.cancel()
        insetAnimator = ValueAnimator.ofFloat(insetProgress, target).apply {
            duration = 320
            interpolator = DecelerateInterpolator()
            addUpdateListener { applyInset(it.animatedValue as Float) }
            start()
        }
    }

    // ---------------------------------------------------------------------------------
    // Artwork: decoded off the main thread, scaled to the screen, cached
    // ---------------------------------------------------------------------------------

    private fun sampleSizeFor(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        if (srcW <= 0 || srcH <= 0) return sample
        while (srcW / (sample * 2) >= reqW && srcH / (sample * 2) >= reqH) sample *= 2
        return sample
    }

    // Runs on the worker thread.
    private fun decodeResourceScaled(resId: Int): Bitmap? = try {
        val screen = resources.displayMetrics
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, resId, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, screen.widthPixels, screen.heightPixels)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeResource(resources, resId, options)
    } catch (_: Throwable) {
        null
    }

    // Runs on the worker thread. Returns null if the asset does not exist.
    private fun decodeAssetScaled(path: String): Bitmap? = try {
        val screen = resources.displayMetrics
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, screen.widthPixels, screen.heightPixels)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        assets.open(path).use { BitmapFactory.decodeStream(it, null, options) }
    } catch (_: Throwable) {
        null
    }

    // Tries artwork/<base>.jpg, .png, .webp in that order.
    private fun decodeAssetFirst(base: String): Bitmap? {
        for (extension in listOf("jpg", "png", "webp")) {
            decodeAssetScaled("artwork/$base.$extension")?.let { return it }
        }
        return null
    }

    private fun fetchBitmap(key: String, decode: () -> Bitmap?, onDone: (Bitmap?) -> Unit) {
        artwork.get(key)?.let {
            onDone(it)
            return
        }
        if (key in missingBitmaps) {
            onDone(null)
            return
        }
        val waiting = pendingBitmaps.getOrPut(key) { mutableListOf() }
        waiting.add(onDone)
        if (waiting.size > 1) return // already decoding
        worker.execute {
            val bitmap = decode()
            ui.post {
                if (isDestroyed) return@post
                if (bitmap != null) artwork.put(key, bitmap) else missingBitmaps.add(key)
                pendingBitmaps.remove(key)?.forEach { it(bitmap) }
            }
        }
    }

    // Add optional app backdrops under app/src/main/assets/artwork/ using these names:
    // jiohotstar_bg, youtube_bg, spotify_bg, prime_video_bg, netflix_bg,
    // sonyliv_bg, crunchyroll_bg, youtube_music_bg, media_player_bg, play_store_bg.
    // Each may be .jpg, .png or .webp. Missing files safely fall back to the home wallpaper.
    private fun artworkKey(label: String): String = when (label) {
        "JioHotstar" -> "jiohotstar"
        "YouTube" -> "youtube"
        "Spotify" -> "spotify"
        "Prime Video" -> "prime_video"
        "Netflix" -> "netflix"
        "SonyLIV" -> "sonyliv"
        "Crunchyroll" -> "crunchyroll"
        "YouTube Music" -> "youtube_music"
        "Media Player" -> "media_player"
        "Play Store" -> "play_store"
        "Gaming Centre" -> "gamingcenter"
        else -> label.lowercase().replace(" ", "_")
    }

    private fun bgKey(app: FeaturedApp): String = "${artworkKey(app.label)}_bg"

    // ---------------------------------------------------------------------------------
    // Weather (Pune, via Open-Meteo, no API key)
    // ---------------------------------------------------------------------------------

    private fun fetchWeather() {
        if (!resumed || !homeBuilt || weatherInFlight) return
        if (!BuildConfig.AURA_WEATHER_ENABLED) {
            weather.visibility = View.GONE
            return
        }
        weatherInFlight = true
        weatherWorker.execute {
            val result = try {
                val url = URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=${BuildConfig.AURA_WEATHER_LAT}&longitude=${BuildConfig.AURA_WEATHER_LON}" +
                        "&current=temperature_2m,weather_code&timezone=auto"
                )
                val connection = url.openConnection() as HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                val body = try {
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
                val current = JSONObject(body).getJSONObject("current")
                val temp = current.getDouble("temperature_2m").roundToInt()
                "${BuildConfig.AURA_WEATHER_CITY}  \u2022  $temp\u00B0C  \u2022  ${describeWeather(current.getInt("weather_code"))}"
            } catch (_: Exception) {
                null
            }
            ui.post {
                if (isDestroyed) return@post
                weatherInFlight = false
                if (result != null) {
                    weather.text = result
                } else if (weather.text.toString().startsWith("Loading")) {
                    weather.text = "Weather unavailable"
                }
                val delay = if (result != null) WEATHER_REFRESH_MS else WEATHER_RETRY_MS
                nextWeatherAt = android.os.SystemClock.elapsedRealtime() + delay
                ui.removeCallbacks(weatherRefresh)
                if (resumed) ui.postDelayed(weatherRefresh, delay)
            }
        }
    }

    private fun describeWeather(code: Int): String = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        in 51..67, in 80..82 -> "Rain"
        in 71..77, 85, 86 -> "Snow"
        in 95..99 -> "Thunderstorm"
        else -> "Cloudy"
    }

    // ---------------------------------------------------------------------------------
    // Installed / removed apps
    // ---------------------------------------------------------------------------------

    private fun registerPackageReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        registerReceiver(packageReceiver, filter)
    }

    private fun onPackagesChanged() {
        if (isDestroyed) return
        cacheGeneration++
        installedCache = null
        when (currentScreen) {
            Screen.HOME -> buildTiles()
            Screen.GAMES -> showGames(animate = false)
            Screen.APPS -> showApps()
        }
    }

    private fun withInstalledApps(onReady: (InstalledApps) -> Unit) {
        installedCache?.let {
            onReady(it)
            return
        }
        val generation = cacheGeneration
        packageWorker.execute {
            val result = loadInstalledApps()
            ui.post {
                if (isDestroyed || generation != cacheGeneration) return@post
                installedCache = result
                onReady(result)
            }
        }
    }

    // Runs on the worker thread.
    private fun loadInstalledApps(): InstalledApps {
        val pm = packageManager
        val leanback = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0
        )
        val launcher = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )

        val apps = (leanback + launcher)
            .filter { it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { toEntry(it) }
            .sortedBy { it.label.lowercase() }

        val games = linkedMapOf<String, AppEntry>()
        (leanback + launcher).forEach { info ->
            val pkg = info.activityInfo.packageName
            if (pkg == packageName) return@forEach
            val key = "$pkg/${info.activityInfo.name}"
            if (key in games) return@forEach
            if (pkg in knownGamePackages || isGamePackage(pkg)) {
                games[key] = toEntry(info)
            }
        }

        return InstalledApps(apps, games.values.sortedBy { it.label.lowercase() })
    }

    private fun toEntry(info: ResolveInfo): AppEntry = AppEntry(
        label = info.loadLabel(packageManager).toString(),
        packageName = info.activityInfo.packageName,
        activityName = info.activityInfo.name,
        banner = info.activityInfo.loadBanner(packageManager),
        icon = info.loadIcon(packageManager)
    )

    private fun isGamePackage(pkg: String): Boolean = try {
        packageManager.getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_GAME
    } catch (_: Exception) {
        false
    }

    // Finds Xiaomi's media player the same way the stock TV launcher lists it:
    // by its leanback launcher entry. Falls back to any Xiaomi app that handles video files.
    private fun findMediaPlayerIntent(): Intent? {
        val pm = packageManager
        val leanback = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0
        ).filter { it.activityInfo.packageName != packageName }

        fun labelOf(info: ResolveInfo) = info.loadLabel(pm).toString()
        fun isXiaomi(pkg: String) = listOf("xiaomi", "mitv", "miui").any { pkg.contains(it) }

        val match = leanback.firstOrNull { it.activityInfo.packageName in knownMediaPlayerPackages }
            ?: leanback.firstOrNull { labelOf(it).trim().equals("Media Player", ignoreCase = true) }
            ?: leanback.firstOrNull { isXiaomi(it.activityInfo.packageName) && labelOf(it).contains("player", ignoreCase = true) }

        if (match != null) {
            return Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setClassName(match.activityInfo.packageName, match.activityInfo.name)
        }

        val probe = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("content://media/external/video/media"), "video/*")
        val pkg = pm.queryIntentActivities(probe, 0)
            .map { it.activityInfo.packageName }
            .firstOrNull { it != packageName && isXiaomi(it) }
        return pkg?.let { pm.getLeanbackLaunchIntentForPackage(it) ?: pm.getLaunchIntentForPackage(it) }
    }

    // ---------------------------------------------------------------------------------
    // Shared building blocks
    // ---------------------------------------------------------------------------------

    // Equal-sized icon-only actions keep the existing top-bar focus semantics.
    private fun actionIcon(label: String, resource: Int, onClick: () -> Unit): ImageView =
        ImageView(this).apply {
            setImageResource(resource)
            contentDescription = label
            tooltipText = label
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setColorFilter(white)
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            background = roundedBg(Color.argb(100, 10, 22, 37), dp(14).toFloat())
            setOnClickListener {
                returnTopAction = label
                onClick()
            }
            setOnFocusChangeListener { view, focused ->
                background = roundedBg(
                    if (focused) Color.rgb(142, 233, 223) else Color.argb(100, 10, 22, 37),
                    dp(14).toFloat()
                )
                setColorFilter(if (focused) Color.rgb(8, 28, 35) else white)
                animateTile(view, focused)
                if (focused && homeBuilt && currentScreen == Screen.HOME) focusHome()
            }
        }

    // Plain tile, like the stock Android TV launcher: the banner fills the card.
    // Apps without a banner show their icon centred with the name underneath.
    private fun createTile(
        label: String,
        banner: Drawable?,
        icon: Drawable?,
        unavailable: Boolean,
        onClick: () -> Unit
    ): FrameLayout {
        val tile = FrameLayout(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            contentDescription = label
            elevation = dp(4).toFloat()
            background = roundedBg(cardColor, dp(14).toFloat())
            clipToOutline = true
            // Foreground draws above the full-bleed banner, not behind it.
            foreground = focusBorder(false)
            alpha = if (unavailable) 0.4f else 1f
            setOnClickListener { onClick() }
            setOnFocusChangeListener { view, focused -> animateTile(view, focused) }
        }

        if (banner != null) {
            tile.addView(
                ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageDrawable(banner.fresh())
                },
                matchParent()
            )
        } else {
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            if (icon != null) {
                column.addView(
                    ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(icon.fresh())
                    },
                    LinearLayout.LayoutParams(dp(40), dp(40))
                )
            }
            column.addView(
                TextView(this).apply {
                    text = label
                    textSize = 12f
                    setTextColor(white)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    typeface = mediumFont
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    topMargin = if (icon != null) dp(6) else 0
                }
            )
            tile.addView(column, matchParent())
        }
        return tile
    }

    // A private copy so one cached drawable can be shown in several views.
    private fun Drawable.fresh(): Drawable = constantState?.newDrawable(resources) ?: this

    private fun focusBorder(focused: Boolean) = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        cornerRadius = dp(14).toFloat()
        if (focused) setStroke(dp(2), Color.rgb(142, 233, 223))
    }

    private fun animateTile(view: View, focused: Boolean) {
        if (view is FrameLayout) view.foreground = focusBorder(focused)
        view.animate().cancel()
        val scale = if (focused) 1.06f else 1f
        view.animate()
            .scaleX(scale)
            .scaleY(scale)
            .translationZ(if (focused) dp(10).toFloat() else 0f)
            .setDuration(160)
            .start()
    }

    private fun resolveBanner(intent: Intent, pkg: String): Drawable? = try {
        packageManager.getActivityBanner(intent) ?: packageManager.getApplicationBanner(pkg)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun resolveIcon(intent: Intent, pkg: String): Drawable? = try {
        packageManager.getActivityIcon(intent)
    } catch (_: PackageManager.NameNotFoundException) {
        try {
            packageManager.getApplicationIcon(pkg)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    private fun tileSlot(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, dp(TILE_H), 1f).apply {
            setMargins(dp(TILE_MARGIN), dp(TILE_MARGIN), dp(TILE_MARGIN), dp(TILE_MARGIN))
        }

    private fun makeTileBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        background = roundedBg(Color.argb(115, 0, 0, 0), dp(22).toFloat())
        setPadding(dp(BOX_PADDING), dp(BOX_PADDING), dp(BOX_PADDING), dp(BOX_PADDING))
    }

    // ---------------------------------------------------------------------------------
    // Home screen
    // ---------------------------------------------------------------------------------

    private fun buildHome() {
        homeLayer.removeAllViews()

        // Top bar: anchored to the top edge of the screen.
        topBar = LinearLayout(this).apply {
            id = View.generateViewId()
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, 0, dp(8), 0)
        }
        topBar.addView(TextView(this).apply {
            text = auraBrand()
            typeface = Typeface.DEFAULT
            textSize = 22f
            letterSpacing = 0.12f
            setTextColor(white)
        })
        topBar.addView(View(this), LinearLayout.LayoutParams(0, WRAP, 1f))
        if (BuildConfig.AURA_DISCOVER_ENABLED) topBar.addView(actionIcon("Discover", R.drawable.aura_nav_discover) { openDiscover() }, iconParams())
        topBar.addView(actionIcon("Inputs", R.drawable.aura_nav_inputs) { openInputs() }, iconParams())
        topBar.addView(actionIcon("Apps", R.drawable.aura_nav_apps) { showApps() }, iconParams())
        topBar.addView(actionIcon("Network", R.drawable.aura_nav_network) { openNetworkSettings() }, iconParams())
        topBar.addView(actionIcon("Settings", R.drawable.aura_nav_settings) { openSettings() }, iconParams())
        homeLayer.addView(topBar, RelativeLayout.LayoutParams(MATCH, dp(56)).apply {
            addRule(RelativeLayout.ALIGN_PARENT_TOP)
            topMargin = dp(14)
        })

        // Invisible, focusable home position. It keeps startup focus off both the
        // app tiles and the top-bar buttons while still accepting D-pad navigation.
        homeAnchor = View(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0f
        }
        homeAnchor.setOnFocusChangeListener { _, focused ->
            if (focused && homeBuilt && currentScreen == Screen.HOME) focusHome()
        }
        homeLayer.addView(homeAnchor, RelativeLayout.LayoutParams(1, 1).apply {
            addRule(RelativeLayout.CENTER_IN_PARENT)
        })

        // App box: anchored to the bottom edge of the screen.
        tileBox = makeTileBox().apply { id = View.generateViewId() }
        homeLayer.addView(tileBox, RelativeLayout.LayoutParams(MATCH, WRAP).apply {
            addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
        })
        buildTiles()

        // Clean, modern monospaced clock. AM/PM is intentionally omitted.
        clock = TextClock(this).apply {
            typeface = regularFont
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = if (resources.displayMetrics.heightPixels / resources.displayMetrics.density < 470f) 54f else 72f
            typeface = boldFont
            setTextColor(white)
            letterSpacing = 0f
            includeFontPadding = false
            isSingleLine = true
            gravity = Gravity.CENTER
        }
        date = TextClock(this).apply {
            typeface = regularFont
            format12Hour = "EEEE, d MMMM"
            format24Hour = "EEEE, d MMMM"
            textSize = 20f
            setTextColor(muted)
        }
        weather = TextView(this).apply {
            typeface = regularFont
            text = "Loading weather..."
            visibility = if (BuildConfig.AURA_WEATHER_ENABLED) View.VISIBLE else View.GONE
            textSize = 16f
            setTextColor(muted)
        }

        clockBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        clockBlock.addView(clock, LinearLayout.LayoutParams(WRAP, WRAP))
        clockBlock.addView(date, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) })
        clockBlock.addView(weather, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(0) })
        clockBlock.addView(TextView(this).apply {
            text = if (BuildConfig.AURA_DISCOVER_ENABLED) "← Gaming Centre   •   Hold OK: Wallpaper   •   Discover →" else "← Gaming Centre   •   Hold OK: Wallpaper   •   ↓ Apps"
            textSize = 14f
            typeface = mediumFont
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(0, dp(8), 0, 0)
        }, LinearLayout.LayoutParams(WRAP, WRAP))

        // Hero: the clock is shown only on the neutral home wallpaper.
        val hero = FrameLayout(this).apply { clipChildren = false }
        hero.addView(clockBlock, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        appName = TextView(this).apply {
            typeface = regularFont
            textSize = 34f; typeface = boldFont; setTextColor(white)
            gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        appSubtitle = TextView(this).apply {
            typeface = regularFont
            textSize = 16f; typeface = mediumFont; setTextColor(muted); gravity = Gravity.CENTER
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        appInfoBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            visibility = View.GONE
            addView(appName, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(appSubtitle, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        }
        hero.addView(appInfoBlock, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        homeLayer.addView(hero, RelativeLayout.LayoutParams(MATCH, WRAP).apply {
            addRule(RelativeLayout.ALIGN_PARENT_TOP)
            topMargin = dp(90)
        })
    }

    private fun iconParams() = LinearLayout.LayoutParams(dp(41), dp(41)).apply { marginStart = dp(10) }

    // Rebuilds the app tiles, keeping the focused position when possible.
    private data class FeaturedTile(val app: FeaturedApp, val intent: Intent?, val banner: Drawable?, val icon: Drawable?)
    private fun buildTiles() {
        val generation = ++tileGeneration
        packageWorker.execute {
            val mediaIntent = try { findMediaPlayerIntent() } catch (_: Exception) { null }
            val entries = featuredApps.map { app ->
                try {
                    val intent = if (app.packageName.isEmpty()) mediaIntent else resolveFeaturedIntent(app)
                    val pkg = intent?.component?.packageName
                    FeaturedTile(app, intent, if (intent != null && pkg != null) resolveBanner(intent, pkg) else null,
                        if (intent != null && pkg != null) resolveIcon(intent, pkg) else null)
                } catch (_: Exception) { FeaturedTile(app, null, null, null) }
            }
            ui.post {
                if (isDestroyed || generation != tileGeneration) return@post
                val focusIndex = tileViews.indexOfFirst { it.hasFocus() }
                tileBox.removeAllViews()
                tileViews.clear()
                entries.chunked(HomeNavigation.COLUMNS).forEach { chunk ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        clipChildren = false; clipToPadding = false
                    }
                    chunk.forEach { entry ->
                        val tile = buildAppTile(entry)
                        tileViews.add(tile)
                        row.addView(tile, tileSlot())
                    }
                    tileBox.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
                }
                if (currentScreen == Screen.HOME && focusIndex >= 0) tileViews.getOrNull(focusIndex)?.requestFocus()
                tilesReady = true
                maybeFinishStartup()
            }
        }
    }

    private fun resolveFeaturedIntent(app: FeaturedApp): Intent? {
        val aliases = when (app.label) {
            "JioHotstar" -> listOf(app.packageName, "in.startv.hotstar.dplus")
            "SonyLIV" -> listOf(app.packageName, "com.sonyliv.tv")
            "Netflix" -> listOf(app.packageName, "com.netflix.mediaclient")
            else -> listOf(app.packageName)
        }
        for (pkg in aliases) {
            val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg)
                ?: packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) return intent
        }
        return null
    }

    private fun buildAppTile(entry: FeaturedTile): View {
        val app = entry.app
        val intent = entry.intent
        val banner = entry.banner
        val icon = entry.icon
        val tile = createTile(
            label = app.label,
            banner = banner,
            icon = icon,
            unavailable = intent == null
        ) {
            if (intent != null) launchApp(intent) else showToast("${app.label} is not installed")
        }

        tile.setOnFocusChangeListener { view, focused ->
            animateTile(view, focused)
            if (focused) focusApp(app)
        }
        return tile
    }

    private fun focusApp(app: FeaturedApp) {
        if (focusedApp == app) return
        focusedApp = app
        clockBlock.visibility = View.GONE
        appName.text = app.label
        appSubtitle.text = when (app.label) {
            "JioHotstar" -> "Movies, shows and live sports"
            "YouTube" -> "Videos, creators and live streams"
            "Spotify" -> "Music and podcasts"
            "Prime Video" -> "Movies and original series"
            "Netflix" -> "Films, series and documentaries"
            "SonyLIV" -> "Entertainment and live sports"
            "Crunchyroll" -> "Anime and more"
            "YouTube Music" -> "Songs, albums and playlists"
            "Media Player" -> "Play your local media"
            "Play Store" -> "Find apps and games"
            else -> ""
        }
        appInfoBlock.visibility = View.VISIBLE
        val key = bgKey(app)
        backdropArt.show(key, { decodeAssetFirst(key) }, onMissing = {
            showHomeWallpaper(backdropArt)
        })
        animateInset(1f)
    }

    private fun focusHome() {
        focusedApp = null
        clockBlock.visibility = View.VISIBLE
        appInfoBlock.visibility = View.GONE
        // Restore the chosen neutral wallpaper whenever focus leaves an app tile.
        // Reset both art layers so a stale app backdrop cannot reappear on home.
        showHomeWallpaper(baseArt)
        showHomeWallpaper(backdropArt)
        animateInset(0f)
    }

    private fun showHome() {
        currentScreen = Screen.HOME
        updateMotion()
        screenToken++

        appsLayer.visibility = View.GONE
        backdropLayer.visibility = View.VISIBLE
        homeLayer.visibility = View.VISIBLE

        if (gamesLayer.visibility == View.VISIBLE) {
            val width = resources.displayMetrics.widthPixels.toFloat()
            gamesLayer.animate().translationX(-width).setDuration(280).withEndAction {
                if (currentScreen == Screen.HOME) {
                    gamesLayer.visibility = View.GONE
                    gamesLayer.removeAllViews()
                }
            }.start()
        }

        focusedApp = null
        clockBlock.visibility = View.VISIBLE
        appInfoBlock.visibility = View.GONE
        showHomeWallpaper(baseArt)
        animateInset(0f)

        val hadTopAction = returnTopAction != null
        root.post {
            if (currentScreen == Screen.HOME) restoreHomeFocus(!hadTopAction)
        }
    }

    // ---------------------------------------------------------------------------------
    // Gaming Centre (reached by pressing Left from the home screen)
    // ---------------------------------------------------------------------------------

    private fun showGames(animate: Boolean) {
        currentScreen = Screen.GAMES
        updateMotion()
        val token = ++screenToken

        homeLayer.visibility = View.GONE
        appsLayer.visibility = View.GONE
        backdropLayer.visibility = View.VISIBLE
        focusedApp = null
        animateInset(0f)
        baseArt.show(GAMING_KEY, { decodeAssetFirst(GAMING_KEY) }, onMissing = {
            showHomeWallpaper(baseArt)
        })

        val width = resources.displayMetrics.widthPixels.toFloat()
        gamesLayer.removeAllViews()
        gamesLayer.visibility = View.VISIBLE
        if (animate) {
            gamesLayer.translationX = -width
            gamesLayer.animate().translationX(0f).setDuration(320).start()
        } else {
            gamesLayer.translationX = 0f
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(28), dp(48), dp(28))
        }

        page.isFocusableInTouchMode = true
        page.clipChildren = false
        page.clipToPadding = false

        page.addView(TextView(this).apply {
            text = "Gaming Centre"
            textSize = 40f
            typeface = boldFont
            setTextColor(white)
            setPadding(0, dp(24), 0, 0)
        })
        page.addView(TextView(this).apply {
            typeface = mediumFont
            text = "Installed games and game streaming apps"
            textSize = 17f
            setTextColor(white)
            setPadding(0, dp(4), 0, dp(4))
            setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(5) })

        val box = makeTileBox()
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        scroll.addView(box, FrameLayout.LayoutParams(MATCH, WRAP))
        page.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(24) })

        page.addView(TextView(this).apply {
            typeface = regularFont
            text = auraBrand("Press BACK to return to ")
            textSize = 11f
            setTextColor(Color.rgb(160, 160, 185))
            setPadding(0, dp(12), 0, 0)
        })

        gamesLayer.addView(page, matchParent())
        page.requestFocus()

        withInstalledApps { installed ->
            if (token != screenToken) return@withInstalledApps
            box.removeAllViews()

            if (installed.games.isEmpty()) {
                box.addView(TextView(this).apply {
            typeface = regularFont
                    text = "No installed games were detected."
                    textSize = 16f
                    setTextColor(muted)
                    setPadding(dp(6), dp(6), 0, dp(6))
                })
                return@withInstalledApps
            }

            var firstTile: View? = null
            installed.games.chunked(5).forEach { chunk ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
                chunk.forEach { game ->
                    val intent = Intent().setClassName(game.packageName, game.activityName)
                    val tile = createTile(game.label, game.banner, game.icon, false) { launchApp(intent) }
                    if (firstTile == null) firstTile = tile
                    row.addView(tile, tileSlot())
                }
                repeat(5 - chunk.size) { row.addView(View(this), tileSlot()) }
                box.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            }

            if (page.isFocused) firstTile?.requestFocus()
        }
    }

    // ---------------------------------------------------------------------------------
    // All apps
    // ---------------------------------------------------------------------------------

    private fun showApps() {
        currentScreen = Screen.APPS
        updateMotion()
        val token = ++screenToken

        homeLayer.visibility = View.GONE
        gamesLayer.visibility = View.GONE
        backdropLayer.visibility = View.GONE

        appsLayer.removeAllViews()
        appsLayer.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(18, 22, 38), Color.rgb(6, 9, 18))
        )
        appsLayer.visibility = View.VISIBLE

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(28), dp(48), dp(28))
        }
        page.isFocusableInTouchMode = true
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "All Apps"
            textSize = 32f
            typeface = boldFont
            setTextColor(white)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        header.addView(TextView(this).apply {
            typeface = mediumFont
            text = auraBrand("Press BACK to return to ")
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 2
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) })
        page.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        // Clip the scroll viewport, not the individual scaled/focused tiles.
        // The header is outside the viewport and never scrolls with the grid.
        page.clipChildren = true
        page.clipToPadding = true
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(10), dp(8), dp(10), dp(14))
        }
        val scroll = object : ScrollView(this) {
            override fun arrowScroll(direction: Int): Boolean {
                val moved = super.arrowScroll(direction)
                // ScrollView handles UP/DOWN itself, unlike the normal horizontal focus path.
                // Play only when it actually handled the move; otherwise let Android handle it.
                if (moved) {
                    when (direction) {
                        View.FOCUS_UP -> playNavigation(KeyEvent.KEYCODE_DPAD_UP)
                        View.FOCUS_DOWN -> playNavigation(KeyEvent.KEYCODE_DPAD_DOWN)
                    }
                }
                return moved
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        scroll.addView(grid, FrameLayout.LayoutParams(MATCH, WRAP))
        page.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(16) })
        appsLayer.addView(page, matchParent())
        page.requestFocus()

        withInstalledApps { installed ->
            if (token != screenToken) return@withInstalledApps
            grid.removeAllViews()
            val tiles = installed.apps.map { app ->
                val appIntent = Intent(Intent.ACTION_MAIN)
                    .setClassName(app.packageName, app.activityName)
                createTile(app.label, app.banner, app.icon, false) { launchApp(appIntent) }
            }.toMutableList()
            if (BuildConfig.AURA_DISCOVER_ENABLED) tiles.add(createTile(
                "AURA Discover", getDrawable(R.drawable.aura_brand_discover_banner),
                getDrawable(R.drawable.aura_brand_discover_icon), false
            ) { openDiscover() })
            tiles.chunked(HomeNavigation.COLUMNS).forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    clipChildren = false; clipToPadding = false
                }
                fun slot() = LinearLayout.LayoutParams(0, dp(84), 1f).apply {
                    setMargins(dp(6), dp(6), dp(6), dp(6))
                }
                chunk.forEach { row.addView(it, slot()) }
                repeat(HomeNavigation.COLUMNS - chunk.size) { row.addView(View(this), slot()) }
                grid.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            }
            tiles.firstOrNull()?.requestFocus()
        }
    }

    // ---------------------------------------------------------------------------------
    // System actions
    // ---------------------------------------------------------------------------------

    // Inputs lives under Settings > Device Preferences > Inputs.
    // Tries the inputs screen directly, then falls back to the main Settings screen.
    private fun openDiscover() {
        if (!BuildConfig.AURA_DISCOVER_ENABLED) {
            showToast("Discover is not configured in this build")
            return
        }
        try {
            startActivity(Intent(this, DiscoverActivity::class.java))
        } catch (_: Exception) {
            showToast("AURA Discover could not be opened")
        }
    }

    private fun openInputs() {
        val candidates = listOf(
            Intent().setComponent(
                ComponentName("com.mitv.livetv", "com.android.tv.input.SelectInputActivity")
            ),
            Intent().setComponent(
                ComponentName("com.android.tv.settings", "com.android.tv.settings.device.inputs.InputsActivity")
            ),
            Intent().setComponent(
                ComponentName("com.android.tv.settings", "com.android.tv.settings.device.InputsActivity")
            ),
            Intent(android.provider.Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        showToast("Inputs could not be opened")
    }

    private fun openNetworkSettings() {
        val candidates = listOf(
            Intent(android.provider.Settings.ACTION_WIFI_SETTINGS),
            Intent("android.settings.NETWORK_OPERATOR_SETTINGS"),
            Intent(android.provider.Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        showToast("Network settings are not available")
    }

    private fun openSettings() {
        val candidates = listOf(
            Intent("android.settings.SETTINGS"),
            Intent("android.settings.TV_SETTINGS"),
            Intent("com.android.tv.settings.action.SETTINGS")
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        showToast("TV Settings could not be opened")
    }

    private fun launchApp(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            showToast("Application could not be opened")
        } catch (_: SecurityException) {
            showToast("Application launch not permitted")
        }
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
