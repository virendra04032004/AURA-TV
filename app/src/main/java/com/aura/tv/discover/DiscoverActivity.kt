package com.aura.tv.discover

import android.app.Activity
import com.aura.tv.AuraStartup
import com.aura.tv.AuraNavigationSound
import com.aura.tv.BuildConfig
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import com.aura.tv.R
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.Future
import android.graphics.drawable.Drawable
import java.net.HttpURLConnection
import java.net.URL
import android.util.LruCache
import kotlin.math.max

/** Native, DPAD-first AURA Discover experience. No third-party UI libraries required. */
class DiscoverActivity : Activity() {
    private enum class Page { WELCOME, SUBSCRIPTIONS, PREFERENCES, LOADING, CANDIDATES, TOURNAMENT, PAUSED, WINNER, ERROR }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val artworkExecutor = Executors.newFixedThreadPool(2)
    private val artworkCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val api = DiscoverApiClient()

    private var page = Page.WELCOME
    private var startupCover: View? = null
    private var preferences = DiscoveryPreferences()
    private var selectedSubscriptions = mutableSetOf<String>()
    private var selectedTypes = mutableSetOf("MOVIE", "SERIES")
    private var selectedLanguages = mutableSetOf("en", "hi", "ja", "ko")
    private var selectedMoods = mutableSetOf<String>()
    private var preferenceStep = 0
    private var lastScene = ""
    private lateinit var scene: FrameLayout
    private lateinit var sceneContent: FrameLayout
    private lateinit var sceneImage: ImageView
    private var spaceMotion: ValueAnimator? = null
    private var resumed = false
    private val regularFont by lazy { resources.getFont(R.font.aura_manrope_regular) }
    private val mediumFont by lazy { resources.getFont(R.font.aura_manrope_medium) }
    private val boldFont by lazy { resources.getFont(R.font.aura_manrope_bold) }
    private val genreAtlas by lazy { BitmapFactory.decodeResource(resources, com.aura.tv.R.drawable.discover_genre_atlas) }
    private val genreTiles = mutableMapOf<Int, Bitmap>()


    private var result: DiscoveryResult? = null
    // Strong references for the eight staged cards, so an LRU eviction cannot cause a late loading flash.
    private var shortlistPosters: Map<String, Bitmap> = emptyMap()
    private val shortlistJobs = mutableListOf<Future<*>>()
    private var shortlistTimeout: Runnable? = null
    private var tournament: TournamentSession? = null
    private var lastError: String = ""
    private var requestGeneration: Int = 0

    private lateinit var pageRoot: LinearLayout
    private lateinit var pageBody: LinearLayout
    private val focusTargets = linkedMapOf<String, View>()

    private var services: List<StreamingService>? = null
    private var servicesLoading = false
    private var servicesError: String? = null
    private var singleRecommendation: DiscoverTitle? = null
    private val languages = listOf(
        "en" to "English",
        "hi" to "Hindi",
        "ja" to "Japanese",
        "ko" to "Korean"
    )
    private val moods = listOf("feel-good", "mind-bending", "emotional", "intense", "relaxing", "adventurous", "dark", "romantic")
    private val serviceCards = listOf(
        Triple("netflix", "Netflix", "N"), Triple("jiohotstar", "JioHotstar", "JH"),
        Triple("crunchyroll", "Crunchyroll", "CR"), Triple("prime-video", "Prime Video", "PV"),
        Triple("sony-liv", "Sony LIV", "SL"), Triple("zee5", "ZEE5", "Z5")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.AURA_DISCOVER_ENABLED) { finish(); return }
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )

        buildScene()
        val cover = AuraStartup.show(scene, R.drawable.aura_startup_discover)
        startupCover = cover
        // Paint the logo before initializing preferences / the first page.
        scene.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (scene.viewTreeObserver.isAlive) scene.viewTreeObserver.removeOnPreDrawListener(this)
                scene.post {
                    if (isFinishing || isDestroyed) return@post
                    preferences = DiscoverPreferencesStore.load(this@DiscoverActivity)
                    selectedSubscriptions = preferences.subscriptions.toMutableSet()
                    selectedTypes = preferences.contentTypes.toMutableSet()
                    selectedLanguages = preferences.languages.toMutableSet()
                    selectedMoods = preferences.moods.filter { it in moods }.toMutableSet()
                    tournament = DiscoverTournamentStore.load(this@DiscoverActivity)
                    renderWelcome()
                    AuraStartup.reveal(cover) { if (startupCover === cover) startupCover = null }
                }
                return true
            }
        })
    }

    private fun buildScene() {
        scene = FrameLayout(this).apply { setBackgroundColor(color("#080E13")) }
        val match = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        sceneImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleX = 1.055f; scaleY = 1.055f
        }
        scene.addView(sceneImage, match)
        scene.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(color("#B5091016"), color("#50091016"), color("#45091016")))
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        sceneContent = FrameLayout(this)
        scene.addView(sceneContent, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(scene)
        artworkExecutor.execute {
            val bitmap = try { BitmapFactory.decodeResource(resources, R.drawable.discover_space,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) } catch (_: Exception) { null }
            mainHandler.post {
                if (isDestroyed || isFinishing || bitmap == null) return@post
                sceneImage.setImageBitmap(bitmap)
                sceneImage.alpha = 0f
                sceneImage.animate().alpha(1f).setDuration(220).start()
                spaceMotion = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 14500L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { animator ->
                        val value = animator.animatedValue as Float
                        val scale = 1.055f + 0.065f * value
                        sceneImage.scaleX = scale
                        sceneImage.scaleY = scale
                        // Travel within the zoomed image so no black edges are exposed.
                        val x = minOf(dp(18).toFloat(), sceneImage.width * (scale - 1f) / 2f)
                        val y = minOf(dp(8).toFloat(), sceneImage.height * (scale - 1f) / 2f)
                        sceneImage.translationX = x * (2f * value - 1f)
                        sceneImage.translationY = y * (1f - 2f * value)
                    }
                    start()
                    if (!resumed) pause()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        spaceMotion?.let { if (it.isPaused) it.resume() }
    }

    override fun onPause() {
        resumed = false
        spaceMotion?.let { if (it.isStarted && !it.isPaused) it.pause() }
        super.onPause()
    }

    override fun onDestroy() {
        spaceMotion?.cancel()
        spaceMotion = null
        cancelShortlistJobs()
        shortlistPosters = emptyMap()
        artworkCache.evictAll()
        executor.shutdownNow()
        artworkExecutor.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated by Android, retained for compatibility with the existing Activity-based launcher")
    override fun onBackPressed() {
        when (page) {
            Page.TOURNAMENT -> renderPaused()
            Page.PAUSED -> renderWelcome()
            Page.WELCOME -> finish()
            Page.SUBSCRIPTIONS -> { requestGeneration++; renderWelcome() }
            Page.PREFERENCES -> {
                if (preferenceStep > 0) { preferenceStep--; renderPreferences() }
                else openSubscriptions()
            }
            Page.CANDIDATES -> renderPreferences()
            Page.WINNER -> finish()
            Page.LOADING -> { requestGeneration++; cancelShortlistJobs(); shortlistPosters = emptyMap(); renderPreferences() }
            Page.ERROR -> renderPreferences()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (startupCover != null && AuraStartup.isNavigationKey(event.keyCode)) return true
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_BACK) {
            onBackPressed()
            return true
        }
        // The horizontal shortlist uses explicit focus IDs. Play exactly one
        // sound on successful card-to-card movement; Android scrolls it into view.
        if (event.action == KeyEvent.ACTION_DOWN && page == Page.CANDIDATES &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            val key = focusTargets.entries.firstOrNull { it.value === currentFocus }?.key
            val index = key?.takeIf { it.startsWith("preview:") }?.substringAfter(":")?.toIntOrNull()
            if (index != null) {
                val next = index + if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                val target = focusTargets["preview:$next"]
                if (target != null && target.requestFocus()) {
                    AuraNavigationSound.play(this, event.keyCode)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun color(hex: String): Int = Color.parseColor(hex)
    private fun screenHeightDp(): Int = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt()
    private fun screenWidthDp(): Int = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
    private fun stageHeight(): Int = (screenHeightDp() - 258).coerceIn(190, 330)

    private fun label(value: String, size: Float, tint: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(tint)
            typeface = if (bold) boldFont else regularFont
            includeFontPadding = false
        }

    private fun fallbackFor(title: DiscoverTitle): Int = when {
        title.isAnime -> com.aura.tv.R.drawable.discover_fallback_anime
        title.contentType == "MOVIE" -> com.aura.tv.R.drawable.discover_fallback_movie
        else -> com.aura.tv.R.drawable.discover_fallback_series
    }

    private fun roundedBackground(fill: Int, stroke: Int = Color.TRANSPARENT, radius: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(2), stroke)
        }

    private fun beginPage(eyebrow: String, title: String, subtitle: String): LinearLayout {
        pageRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (screenWidthDp() < 850) 28 else 44), dp(15), dp(if (screenWidthDp() < 850) 28 else 44), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(color("#080E13"), color("#0B151A"), color("#102329"), color("#090F15"))
            )
        }
        // Keep the same animated backdrop across all pages; just replace content.
        pageRoot.background = null
        sceneContent.removeAllViews()
        sceneContent.addView(pageRoot, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val sceneKey = page.name + ":" + eyebrow
        val animatePage = lastScene != sceneKey || page == Page.TOURNAMENT
        lastScene = sceneKey
        if (animatePage) {
            pageRoot.alpha = 0.70f
            pageRoot.translationY = dp(5).toFloat()
            pageRoot.animate().alpha(1f).translationY(0f).setDuration(170).start()
        }
        focusTargets.clear()

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        top.addView(TextView(this).apply {
            typeface = regularFont
            text = "AURA  /  DISCOVER"
            textSize = 13f
            letterSpacing = 0.10f
            setTextColor(color("#8CE6D6"))
            typeface = boldFont
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(this).apply {
            typeface = regularFont
            text = eyebrow.substringAfter(" / ", eyebrow)
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(color("#88A8BF"))
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
        })
        pageRoot.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val accent = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(color("#8CE6D6"), color("#405B59"), Color.TRANSPARENT)
            )
        }
        pageRoot.addView(accent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { bottomMargin = dp(8) })

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(7))
        }
        header.addView(TextView(this).apply {
            typeface = regularFont
            text = title
            textSize = if (screenHeightDp() < 570) 27f else 34f
            setTextColor(Color.WHITE)
            typeface = boldFont
            letterSpacing = -0.015f
            setPadding(0, dp(2), 0, dp(5))
            maxLines = 2
        })
        header.addView(TextView(this).apply {
            typeface = regularFont
            text = subtitle
            textSize = 13f
            visibility = if (subtitle.isBlank()) View.GONE else View.VISIBLE
            setTextColor(color("#B9C9CC"))
            maxLines = 2
        })
        pageRoot.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        pageBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(3), dp(3), dp(3), dp(5))
        }
        scroll.addView(pageBody, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        pageRoot.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, 0)
        }
        if (page in setOf(Page.SUBSCRIPTIONS, Page.CANDIDATES, Page.TOURNAMENT, Page.WINNER)) {
            footer.addView(label("Watchmode · watchmode.com", 10f, color("#AFC3C6")).apply {
                isFocusable = true
                isClickable = true
                setPadding(dp(4), dp(3), dp(4), dp(3))
                setOnFocusChangeListener { v, focused ->
                    v.background = if (focused) roundedBackground(color("#20594F"), color("#E3FFF7"), 5) else null
                }
                setOnClickListener {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.watchmode.com/"))) }
                    catch (_: Exception) { Toast.makeText(this@DiscoverActivity, "Visit watchmode.com for source information.", Toast.LENGTH_SHORT).show() }
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            footer.addView(label("Streaming Availability API · Movie of the Night", 10f, color("#AFC3C6")).apply {
                isFocusable = true
                isClickable = true
                setPadding(dp(4), dp(3), dp(4), dp(3))
                setOnFocusChangeListener { v, focused ->
                    v.background = if (focused) roundedBackground(color("#20594F"), color("#E3FFF7"), 5) else null
                }
                setOnClickListener {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.movieofthenight.com/about/api"))) }
                    catch (_: Exception) { Toast.makeText(this@DiscoverActivity, "Movie of the Night · movieofthenight.com/about/api", Toast.LENGTH_SHORT).show() }
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f))
        } else {
            footer.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        }
        footer.addView(label("D-PAD  Navigate     OK  Select     BACK  Return", 10f, color("#9AB1B5")).apply {
            gravity = Gravity.END
            maxLines = 1
        })
        pageRoot.addView(footer)
        return pageBody
    }

    private fun section(parent: LinearLayout, title: String, helper: String? = null) {
        parent.addView(TextView(this).apply {
            typeface = regularFont
            text = title.uppercase()
            textSize = 12f
            letterSpacing = 0.12f
            typeface = boldFont
            setTextColor(color("#8CE6D6"))
            setPadding(0, dp(16), 0, dp(5))
        })
        if (!helper.isNullOrBlank()) {
            parent.addView(TextView(this).apply {
            typeface = regularFont
                text = helper
                textSize = 12f
                setTextColor(color("#ABC0C3"))
                setPadding(0, 0, 0, dp(7))
            })
        }
    }

    private fun action(
        parent: LinearLayout,
        key: String,
        label: String,
        detail: String? = null,
        primary: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        val view = TextView(this).apply {
            typeface = regularFont
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            gravity = Gravity.CENTER_VERTICAL
            textSize = 16f
            typeface = mediumFont
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            minHeight = dp(if (detail == null) 42 else 54)
            text = if (detail.isNullOrBlank()) label else "$label\n$detail"
            background = roundedBackground(
                if (primary) color("#194F49") else color("#17282D"),
                if (primary) color("#347E72") else color("#34484D"), 16
            )
            setOnClickListener { onClick() }
            setOnFocusChangeListener { focusedView, focused ->
                focusedView.background = roundedBackground(
                    if (focused) color("#285F55") else if (primary) color("#194F49") else color("#17282D"),
                    if (focused) color("#E3FFF7") else if (primary) color("#347E72") else color("#34484D"), 16
                )
                (focusedView as TextView).setTextColor(Color.WHITE)
            }
        }
        focusTargets[key] = view
        parent.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(7)
        })
        return view
    }

    private fun chip(
        parent: LinearLayout,
        key: String,
        label: String,
        selected: Boolean,
        onClick: () -> Unit
    ) {
        val view = TextView(this).apply {
            typeface = regularFont
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            gravity = Gravity.CENTER
            textSize = 13f
            typeface = mediumFont
            setPadding(dp(9), dp(11), dp(9), dp(11))
            minHeight = dp(46)
            text = (if (selected) "✓  " else "") + label
            setTextColor(if (selected) Color.WHITE else color("#D1DEDF"))
            background = roundedBackground(
                if (selected) color("#20594F") else color("#17282D"),
                if (selected) color("#4EA794") else color("#34484D"), 12
            )
            setOnClickListener { onClick() }
            setOnFocusChangeListener { focusedView, focused ->
                focusedView.background = roundedBackground(
                    if (focused) color("#285F55") else if (selected) color("#20594F") else color("#17282D"),
                    if (focused) color("#E3FFF7") else if (selected) color("#4EA794") else color("#34484D"), 12
                )
                (focusedView as TextView).setTextColor(if (focused || selected) Color.WHITE else color("#D1DEDF"))
            }
        }
        focusTargets[key] = view
        parent.addView(view, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
    }

    private fun toggleGroup(
        parent: LinearLayout,
        heading: String,
        options: List<Pair<String, String>>,
        selected: MutableSet<String>,
        groupKey: String,
        focusKey: String?,
        rerender: (String) -> Unit
    ) {
        section(parent, heading)
        options.chunked(4).forEachIndexed { rowIndex, rowItems ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            rowItems.forEach { (key, label) ->
                chip(line, "$groupKey:$key", label, key in selected) {
                    if (key in selected) selected.remove(key) else selected.add(key)
                    rerender("$groupKey:$key")
                }
            }
            repeat(max(0, 4 - rowItems.size)) {
                line.addView(View(this), LinearLayout.LayoutParams(0, dp(42), 1f))
            }
            parent.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        if (focusKey != null && focusKey.startsWith("$groupKey:")) {
            // The actual focus is restored after the page has been rebuilt.
        }
    }

    private fun focusAfterRender(key: String? = null) {
        val root = pageRoot
        root.post {
            if (pageRoot !== root || isFinishing || isDestroyed) return@post
            val target = key?.let { focusTargets[it] } ?: focusTargets.values.firstOrNull()
            target?.requestFocus()
        }
    }

    private fun titleArtworkCard(
        rawTitle: DiscoverTitle,
        kicker: String,
        heightDp: Int,
        key: String? = null,
        selectable: Boolean = false,
        onClick: (() -> Unit)? = null,
        score: String? = null,
        useBackdrop: Boolean = true,
        preparedShortlist: Boolean = false
    ): FrameLayout {
        val title = rawTitle.currentForDisplay()
        val canFocus = selectable || key != null
        val card = FrameLayout(this).apply {
            background = roundedBackground(color("#15262D"), color("#34484D"), 14)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            clipToOutline = true
            isFocusable = canFocus
            isFocusableInTouchMode = canFocus
            isClickable = selectable
            contentDescription = title.title + ", " + title.typeLabel() + ", " + title.ratingLabel()
            if (selectable && onClick != null) setOnClickListener { onClick() }
        }
        val split = selectable && screenWidthDp() >= 850
        val layout = LinearLayout(this).apply {
            orientation = if (split) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val art = FrameLayout(this).apply { setBackgroundColor(color("#0B171D")) }
        val backdrop = if (useBackdrop) title.backdropUrl else null
        val artworkUrl = backdrop ?: title.posterUrl ?: title.backdropUrl
        val image = ImageView(this).apply {
            scaleType = if (backdrop == null && !title.posterUrl.isNullOrBlank()) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        art.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (preparedShortlist) {
            val bitmap = shortlistPosters[title.id]
            if (bitmap != null) image.setImageBitmap(bitmap)
            else image.setImageResource(fallbackFor(title))
        } else {
            loadArtwork(artworkUrl, image, fallbackFor(title), if (artworkUrl == title.posterUrl) title.backdropUrl else title.posterUrl)
        }
        if (split) layout.addView(art, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.43f))
        else layout.addView(art, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (split) Gravity.CENTER_VERTICAL else Gravity.TOP
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        if (selectable) {
            details.addView(label(kicker, 10f, color("#8CE6D6"), true).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, dp(5))
            })
        }
        details.addView(label(title.title, if (selectable) 20f else 16f, bold = true).apply {
            maxLines = 2
            if (!selectable) minLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        details.addView(label("${title.typeLabel()}  ·  ${title.releaseYear}  ·  ${title.languageLabel()}", 11f, color("#B9C9CC")).apply {
            setPadding(0, dp(3), 0, 0)
            maxLines = if (selectable) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
        })
        details.addView(label(title.ratingLabel(), 11f, color("#F5DBA2"), true).apply {
            setPadding(0, dp(5), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (title.providers.isNotEmpty()) {
            details.addView(label(title.providers.map { it.providerName }.distinct().joinToString("  ·  "), 11f, color("#8CE6D6")).apply {
                setPadding(0, dp(5), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        if (selectable && title.synopsis.isNotBlank()) {
            details.addView(label(title.synopsis, 12f, color("#D3DFE0")).apply {
                setPadding(0, dp(7), 0, 0)
                maxLines = if (split && heightDp >= 275) 4 else 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        if (!score.isNullOrBlank()) {
            details.addView(label(score, 10f, color("#8CE6D6")).apply {
                setPadding(0, dp(6), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        if (split) layout.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.57f))
        else layout.addView(details, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(layout, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (canFocus) {
            card.setOnFocusChangeListener { view, focused ->
                view.background = roundedBackground(color("#15262D"), if (focused) color("#E3FFF7") else color("#34484D"), 14)
                details.setBackgroundColor(if (focused) color("#23443F") else color("#15262D"))
                details.alpha = if (focused) 0.86f else 1f
                details.animate().alpha(1f).setDuration(130).start()
            }
            key?.let { focusTargets[it] = card }
        }
        return card
    }

    private fun validArtworkUrl(url: String?): Boolean =
        !url.isNullOrBlank() && (url.startsWith("https://") || url.startsWith("http://"))

    private fun downloadArtwork(url: String, maxWidth: Int, maxHeight: Int,
                                connectMs: Int, readMs: Int): Bitmap? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectMs
                readTimeout = readMs
                instanceFollowRedirects = true
            }
            val bytes = connection.inputStream.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    if (Thread.currentThread().isInterrupted) return null
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (output.size() + n > 8 * 1024 * 1024) return null
                    output.write(buffer, 0, n)
                }
                output.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxWidth || bounds.outHeight / sample > maxHeight) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun artworkSources(primary: String?, alternate: String?): List<String> =
        listOfNotNull(primary, alternate).filter { validArtworkUrl(it) }.distinct()

    private fun loadArtwork(url: String?, target: ImageView, fallback: Int, alternate: String? = null) {
        target.tag = null
        target.setImageResource(fallback)
        val sources = artworkSources(url, alternate)
        if (sources.isEmpty()) return
        val marker = Any()
        target.tag = marker
        sources.firstNotNullOfOrNull { artworkCache.get(it) }?.let {
            target.setImageBitmap(it)
            return
        }
        artworkExecutor.execute {
            for (source in sources) {
                if (Thread.currentThread().isInterrupted) return@execute
                val bitmap = artworkCache.get(source) ?: downloadArtwork(source, 960, 720, 4000, 5000)
                if (bitmap != null) {
                    artworkCache.put(source, bitmap)
                    mainHandler.post {
                        if (target.tag === marker && !isFinishing && !isDestroyed && target.isAttachedToWindow) target.setImageBitmap(bitmap)
                    }
                    break
                }
            }
        }
    }

    private fun decodeShortlistFallback(resource: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, resource, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 480 || bounds.outHeight / sample > 720) sample *= 2
        BitmapFactory.decodeResource(resources, resource, BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
        })
    } catch (_: Exception) { null }

    private fun cancelShortlistJobs() {
        shortlistTimeout?.let { mainHandler.removeCallbacks(it) }
        shortlistTimeout = null
        shortlistJobs.forEach { if (!it.isDone) it.cancel(true) }
        shortlistJobs.clear()
    }

    // Keep the loading page visible until every candidate has real art or its local fallback.
    // The entire network phase is bounded; late responses never change a revealed card.
    private fun prepareShortlist(loaded: DiscoveryResult, generation: Int, status: TextView) {
        cancelShortlistJobs()
        val staged = mutableMapOf<String, Bitmap>()
        val defaults = mutableMapOf<Int, Bitmap?>()
        val waiting = linkedMapOf<List<String>, MutableList<String>>()
        for (recommended in loaded.titles) {
            val title = recommended.title
            val res = fallbackFor(title)
            if (!defaults.containsKey(res)) defaults[res] = decodeShortlistFallback(res)
            defaults[res]?.let { staged[title.id] = it }
            val sources = artworkSources(title.posterUrl, title.backdropUrl)
            if (sources.isNotEmpty()) {
                val cached = sources.firstNotNullOfOrNull { artworkCache.get(it) }
                if (cached != null) staged[title.id] = cached
                else waiting.getOrPut(sources) { mutableListOf() }.add(title.id)
            }
        }
        var outstanding = waiting.size
        var done = false
        fun finishStaging() {
            if (done || isFinishing || isDestroyed || generation != requestGeneration || page != Page.LOADING) return
            done = true
            cancelShortlistJobs()
            shortlistPosters = staged.toMap()
            result = loaded
            renderCandidates()
        }
        if (outstanding == 0) {
            finishStaging()
            return
        }
        val total = outstanding
        status.text = "Preparing artwork… (0/$total)"
        val timeout = Runnable { finishStaging() }
        shortlistTimeout = timeout
        mainHandler.postDelayed(timeout, 10000L)
        for ((sources, ids) in waiting) {
            shortlistJobs.add(artworkExecutor.submit {
                var bitmap: Bitmap? = null
                for (url in sources) {
                    if (Thread.currentThread().isInterrupted) break
                    val downloaded = artworkCache.get(url) ?: downloadArtwork(url, 480, 720, 3000, 3500)
                    if (downloaded != null) {
                        artworkCache.put(url, downloaded)
                        bitmap = downloaded
                        break
                    }
                }
                val ready = bitmap
                mainHandler.post {
                    if (done || isFinishing || isDestroyed || generation != requestGeneration || page != Page.LOADING) return@post
                    if (ready != null) ids.forEach { staged[it] = ready }
                    outstanding--
                    status.text = "Preparing artwork… (${total - outstanding}/$total)"
                    if (outstanding == 0) finishStaging()
                }
            })
        }
    }

    private fun addWelcomeVisual(parent: LinearLayout) {
        val copy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(10), dp(18), dp(10))
        }
        copy.addView(label("Movies · Series · Anime", 13f, color("#8CE6D6"), true))
        copy.addView(label("Let your taste decide.", if (screenHeightDp() < 570) 32f else 42f, bold = true).apply {
            setPadding(0, dp(12), 0, dp(9))
            maxLines = 2
        })
        copy.addView(label("Choose your favourites in head-to-head matchups until one title wins.", 15f, color("#D3DFE0")).apply {
            maxWidth = dp((screenWidthDp() * 0.52f).toInt())
            maxLines = 4
        })
        parent.addView(copy, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp((screenHeightDp() - 315).coerceIn(142, 260))))
    }

    private fun renderWelcome() {
        page = Page.WELCOME
        val body = beginPage(
            "HOME",
            "Find your next watch.",
            ""
        )
        addWelcomeVisual(body)
        val welcomeActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(welcomeActions, LinearLayout.LayoutParams(dp((screenWidthDp() * 0.53f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT))
        action(welcomeActions, "start", "Start discovering", null, true) {
            selectedSubscriptions = preferences.subscriptions.toMutableSet()
            singleRecommendation = null
            openSubscriptions()
        }

        val saved = tournament ?: DiscoverTournamentStore.load(this)
        if (saved != null) {
            tournament = saved
            action(
                welcomeActions,
                "resume",
                if (saved.champion != null) "View your champion" else "Resume tournament",
                if (saved.champion != null) saved.champion.title else "Your bracket is saved on this TV",
                false
            ) {
                singleRecommendation = null
                if (saved.champion != null) renderWinner() else renderTournament()
            }
        }
        body.addView(TextView(this).apply {
            typeface = regularFont
            text = "India catalogue  ·  Ratings and availability shown when sourced."
            textSize = 10f
            letterSpacing = 0.04f
            setTextColor(color("#9AB1B5"))
            setPadding(0, dp(16), 0, 0)
        })
        focusAfterRender("start")
    }

    private fun openSubscriptions() {
        services = null
        servicesError = null
        servicesLoading = true
        renderSubscriptions()
        val generation = ++requestGeneration
        executor.execute {
            try {
                val loaded = api.providers()
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != requestGeneration || page != Page.SUBSCRIPTIONS) return@post
                    servicesLoading = false
                    services = loaded
                    val supported = loaded.filter { it.availabilitySupported && serviceCards.any { card -> card.first == it.id } }.map { it.id }.toSet()
                    val removed = selectedSubscriptions.filter { it !in supported }
                    selectedSubscriptions.retainAll(supported)
                    if (removed.isNotEmpty()) Toast.makeText(this, "Some saved services have no current verified matches.", Toast.LENGTH_LONG).show()
                    renderSubscriptions()
                }
            } catch (_: Exception) {
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != requestGeneration || page != Page.SUBSCRIPTIONS) return@post
                    servicesLoading = false
                    servicesError = "Could not check streaming service coverage. Retry or explicitly continue without a service filter."
                    renderSubscriptions()
                }
            }
        }
    }

    private fun renderSubscriptions(focusKey: String? = null) {
        page = Page.SUBSCRIPTIONS
        val body = beginPage(
            "STEP 01 / STREAMING SERVICES",
            "What do you subscribe to?",
            "Choose supported services for verified India subscription matches."
        )
        val loaded = services
        if (servicesLoading) {
            section(body, "Checking services", "Fetching current provider coverage…")
        } else if (loaded == null) {
            section(body, "Service coverage unavailable", servicesError)
            action(body, "retry-services", "Retry service check", primary = true) { openSubscriptions() }
        } else {
            val supported = loaded.filter { it.availabilitySupported }.map { it.id }.toSet()
            val choices = serviceCards.map { (id, name, mark) ->
                VisualChoice(id, name, mark, enabled = id in supported, serviceIcon = serviceIcon(id))
            }
            visualChoices(body, choices, selectedSubscriptions, "service", 3,
                ((screenHeightDp() - 235) / 2).coerceIn(56, 132)) { key ->
                if (key !in supported) {
                    Toast.makeText(this, "No verified catalogue matches for this service yet.", Toast.LENGTH_SHORT).show()
                } else {
                    if (key in selectedSubscriptions) selectedSubscriptions.remove(key) else selectedSubscriptions.add(key)
                    renderSubscriptions("service:$key")
                }
            }
        }
        val nav = buttonRow(body)
        if (loaded != null) navButton(nav, "continue", "Continue ›", true) {
            if (selectedSubscriptions.isEmpty()) {
                Toast.makeText(this, "Select a service or choose All titles.", Toast.LENGTH_SHORT).show()
            } else {
                saveSubscriptionChoice()
                preferenceStep = 0
                renderPreferences()
            }
        }
        navButton(nav, "no-services", "All titles · no service filter") {
            requestGeneration++
            selectedSubscriptions.clear()
            saveSubscriptionChoice()
            preferenceStep = 0
            renderPreferences()
        }
        focusAfterRender(focusKey ?: if (loaded != null) (if (selectedSubscriptions.isNotEmpty()) "continue" else "service:netflix") else if (servicesError != null) "retry-services" else "no-services")
    }

    private fun saveSubscriptionChoice() {
        preferences = preferences.copy(subscriptions = selectedSubscriptions.toSet())
        DiscoverPreferencesStore.save(this, preferences)
    }

    private fun buttonRow(parent: LinearLayout): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        parent.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(7) })
    }

    private fun navButton(row: LinearLayout, key: String, title: String, primary: Boolean = false, onClick: () -> Unit) {
        val view = label(title, 14f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(6), dp(5), dp(6))
            minHeight = dp(42)
            maxLines = 2
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            background = roundedBackground(if (primary) color("#20594F") else color("#182B32"), color("#47636A"), 10)
            setOnFocusChangeListener { v, focused ->
                v.background = roundedBackground(if (focused) color("#285F55") else if (primary) color("#20594F") else color("#182B32"),
                    if (focused) color("#E3FFF7") else color("#47636A"), 10)
            }
            setOnClickListener { onClick() }
        }
        focusTargets[key] = view
        row.addView(view, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
    }

    private data class VisualChoice(val key: String, val name: String, val mark: String = "", val image: Int = 0,
                                    val tile: Int = -1, val enabled: Boolean = true, val serviceIcon: Drawable? = null)

    private fun streamingPackages(providerId: String): List<String> = when (providerId) {
        "netflix" -> listOf("com.netflix.ninja", "com.netflix.mediaclient")
        "jiohotstar" -> listOf("in.startv.hotstar", "in.startv.hotstar.dplus.tv")
        "crunchyroll" -> listOf("com.crunchyroll.crunchyroid")
        "prime-video" -> listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient")
        "sony-liv" -> listOf("com.sonyliv", "com.sonyliv.tv")
        "zee5" -> listOf("com.graymatrix.did", "com.zee5.tv")
        else -> emptyList()
    }

    private fun serviceIcon(providerId: String): Drawable? {
        for (pkg in streamingPackages(providerId)) {
            try { return packageManager.getApplicationIcon(pkg) } catch (_: Exception) { }
        }
        val fallback = when (providerId) {
            "netflix" -> R.drawable.aura_service_netflix
            "jiohotstar" -> R.drawable.aura_service_jiohotstar
            "crunchyroll" -> R.drawable.aura_service_crunchyroll
            "prime-video" -> R.drawable.aura_service_prime
            "sony-liv" -> R.drawable.aura_service_sony
            "zee5" -> R.drawable.aura_service_zee5
            else -> return null
        }
        return getDrawable(fallback)
    }

    private fun genreTile(index: Int): Bitmap = genreTiles.getOrPut(index.coerceIn(0, 15)) {
        val atlas = genreAtlas
        val w = atlas.width / 4
        val h = atlas.height / 4
        val inset = 2
        Bitmap.createBitmap(atlas, (index.coerceIn(0, 15) % 4) * w + inset,
            (index.coerceIn(0, 15) / 4) * h + inset, w - 2 * inset, h - 2 * inset)
    }

    private fun visualChoices(parent: LinearLayout, options: List<VisualChoice>, selected: Set<String>,
                              prefix: String, columns: Int, height: Int, onChoose: (String) -> Unit) {
        val tones = listOf("#20454C", "#283A57", "#45354D", "#3C4944")
        options.chunked(columns).forEachIndexed { rowIndex, choices ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            choices.forEachIndexed { index, item ->
                val checked = item.key in selected
                val tile = FrameLayout(this).apply {
                    background = roundedBackground(color("#12242C"), if (checked) color("#62B9A9") else color("#34484D"), 12)
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    clipToOutline = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                    isClickable = true
                    contentDescription = item.name + if (!item.enabled) ", no verified matches" else if (checked) ", selected" else ", not selected"
                    alpha = if (item.enabled) 1f else 0.55f
                }
                if (item.serviceIcon != null) {
                    val iconRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(9), dp(5), dp(if (checked) 29 else 9), dp(5))
                    }
                    val iconSize = (height - 16).coerceIn(32, 68)
                    iconRow.addView(ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(item.serviceIcon)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(iconSize), dp(iconSize)).apply { rightMargin = dp(9) })
                    iconRow.addView(label(item.name + if (!item.enabled) "\nPending" else "", 15f, Color.WHITE, true).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    tile.addView(iconRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                } else if (item.image != 0 || item.tile >= 0) {
                    tile.addView(ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        if (item.image != 0) setImageResource(item.image) else setImageBitmap(genreTile(item.tile))
                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    tile.addView(View(this).apply {
                        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(color("#11091016"), color("#33091016"), color("#F2091016")))
                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                } else {
                    tile.addView(View(this).apply {
                        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                            intArrayOf(color(tones[(index + rowIndex * columns) % tones.size]), color("#13242D")))
                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    tile.addView(label(item.mark, if (height < 120) 24f else 36f, color("#D6F3ED"), true).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER).apply { bottomMargin = dp(25) })
                }
                if (item.serviceIcon == null) tile.addView(label(item.name + if (!item.enabled) " · Pending" else "", 15f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    background = roundedBackground(color("#E6112229"), radius = 4)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
                if (checked) {
                    tile.addView(label("✓", 15f, color("#081C19"), true).apply {
                        gravity = Gravity.CENTER
                        background = roundedBackground(color("#BDF6E8"), radius = 12)
                    }, FrameLayout.LayoutParams(dp(25), dp(25), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(6); rightMargin = dp(6)
                    })
                }
                tile.setOnFocusChangeListener { v, focused ->
                    v.background = roundedBackground(color("#12242C"), if (focused) color("#F1FFF9") else if (checked) color("#62B9A9") else color("#34484D"), 12)
                    v.animate().alpha(if (focused || item.enabled) 1f else 0.55f).setDuration(110).start()
                }
                tile.setOnClickListener { onChoose(item.key) }
                focusTargets["$prefix:${item.key}"] = tile
                row.addView(tile, LinearLayout.LayoutParams(0, dp(height), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            repeat(columns - choices.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(height), 1f).apply { setMargins(dp(4),dp(4),dp(4),dp(4)) })
            }
            parent.addView(row)
        }
    }

    private fun renderPreferences(focusKey: String? = null) {
        page = Page.PREFERENCES
        val headings = listOf("What would you like to watch?", "Choose original languages", "What's your mood?")
        val descriptions = listOf("Select movies, series or both. Anime follows its own movie or series format.",
            "Select one or more languages.", "Pick any moods, or leave them empty for a surprise.")
        val body = beginPage("MIX / ${preferenceStep + 1} OF 3", headings[preferenceStep], descriptions[preferenceStep])
        val choices: List<VisualChoice>
        val selected: Set<String>
        val prefix: String
        when (preferenceStep) {
            0 -> {
                prefix = "type"; selected = selectedTypes
                choices = listOf(VisualChoice("MOVIE", "Movies", image = com.aura.tv.R.drawable.discover_fallback_movie),
                    VisualChoice("SERIES", "Series", image = com.aura.tv.R.drawable.discover_fallback_series))
            }
            1 -> {
                prefix = "language"; selected = selectedLanguages
                val scripts = mapOf("en" to "English", "hi" to "हिन्दी", "ja" to "日本語", "ko" to "한국어")
                choices = languages.map { VisualChoice(it.first, it.second, scripts[it.first].orEmpty()) }
            }
            else -> {
                prefix = "mood"; selected = selectedMoods
                val images = listOf(2, 14, 3, 0, 12, 1, 9, 10)
                choices = moods.mapIndexed { index, value -> VisualChoice(value, value.replaceFirstChar(Char::uppercase), tile = images[index]) }
            }
        }
        val columns = if (preferenceStep == 0) 2 else 4
        val height = if (preferenceStep == 2) ((screenHeightDp() - 235) / 2).coerceIn(56, 140)
                     else (screenHeightDp() - 225).coerceIn(120, 250)
        visualChoices(body, choices, selected, prefix, columns, height) { key ->
            val set = when(preferenceStep) { 0 -> selectedTypes; 1 -> selectedLanguages; else -> selectedMoods }
            if (key in set) set.remove(key) else set.add(key)
            renderPreferences("$prefix:$key")
        }
        val nav = buttonRow(body)
        navButton(nav, "back-step", "‹ Back") {
            if (preferenceStep > 0) { preferenceStep--; renderPreferences() } else openSubscriptions()
        }
        navButton(nav, "next-step", if (preferenceStep == 2) "Find my titles" else "Continue ›", true) {
            if (preferenceStep == 0 && selectedTypes.isEmpty()) {
                Toast.makeText(this, "Select Movies, Series or both.", Toast.LENGTH_SHORT).show()
            } else if (preferenceStep == 1 && selectedLanguages.isEmpty()) {
                Toast.makeText(this, "Select at least one original language.", Toast.LENGTH_SHORT).show()
            } else if (preferenceStep < 2) {
                preferenceStep++
                renderPreferences()
            } else {
                preferences = preferences.copy(
                    subscriptions = selectedSubscriptions.toSet(),
                    contentTypes = selectedTypes.toSet(),
                    languages = selectedLanguages.toSet(),
                    includedGenres = emptySet(),
                    moods = selectedMoods.toSet(),
                    preferredRating = 6.0,
                    runtimePreference = "NO_PREFERENCE",
                    candidateCount = 8,
                    discoveryMode = "BALANCED"
                )
                DiscoverPreferencesStore.save(this, preferences)
                requestRecommendations()
            }
        }
        focusAfterRender(focusKey ?: "next-step")
    }

    private fun requestRecommendations() {
        cancelShortlistJobs()
        shortlistPosters = emptyMap()
        page = Page.LOADING
        val body = beginPage("STEP 03 / CURATING", "Finding your next watch.", "AURA is matching your preferences against the catalogue.")
        val loadingStatus = TextView(this).apply {
            typeface = regularFont
            text = "Building your shortlist…"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(0, dp(24), 0, dp(16))
        }
        body.addView(loadingStatus)
        body.addView(android.widget.ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(color("#8CE6D6"))
        }, LinearLayout.LayoutParams(dp(36), dp(36)))

        val generation = ++requestGeneration
        val requested = preferences.copy(includedGenres = emptySet(), preferredRating = 6.0, runtimePreference = "NO_PREFERENCE", candidateCount = 8, discoveryMode = "BALANCED")
        executor.execute {
            try {
                val loaded = api.discover(requested)
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != requestGeneration) return@post
                    prepareShortlist(loaded, generation, loadingStatus)
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != requestGeneration) return@post
                    lastError = error.message ?: "Could not connect to AURA Discover API."
                    renderError()
                }
            }
        }
    }

    private fun renderError() {
        page = Page.ERROR
        val body = beginPage("CONNECTION ISSUE", "AURA could not reach the catalogue.", "Check your network connection and the AURA Discover API address.")
        body.addView(TextView(this).apply {
            typeface = regularFont
            text = lastError
            textSize = 15f
            setTextColor(color("#FFD0C8"))
            setPadding(0, dp(12), 0, dp(18))
        })
        action(body, "retry", "Try again", "Send the same preferences again", true) { requestRecommendations() }
        action(body, "back", "Back to preferences") { renderPreferences() }
        focusAfterRender("retry")
    }

    private fun renderCandidates(focusKey: String? = null) {
        page = Page.CANDIDATES
        val loaded = result ?: run { renderPreferences(); return }
        val body = beginPage("SHORTLIST", "Your shortlist",
            "${loaded.titles.size} of 8 titles found · Use Left/Right to browse")
        if (loaded.titles.isEmpty()) {
            body.addView(label("No eligible titles. Change your services or preferences.", 16f, color("#DCE6E7")))
        } else {
            val height = (screenHeightDp() - 218).coerceIn(170, 340)
            val width = ((screenWidthDp() - 104) / 4).coerceAtLeast(122)
            val scroller = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                isFocusable = false
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            var previous: View? = null
            loaded.titles.forEachIndexed { index, recommended ->
                val card = titleArtworkCard(recommended.title, "", height, key = "preview:$index",
                    useBackdrop = false, preparedShortlist = true)
                card.id = View.generateViewId()
                previous?.let { it.nextFocusRightId = card.id; card.nextFocusLeftId = it.id }
                previous = card
                row.addView(card, LinearLayout.LayoutParams(dp(width), dp(height)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            scroller.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            body.addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val nav = buttonRow(body)
        if (loaded.titles.isNotEmpty()) {
            if (loaded.titles.size >= 2) {
                navButton(nav, "start-tournament", "Start tournament", true) {
                    try {
                        singleRecommendation = null
                        tournament = TournamentEngine.create(loaded.titles.map { it.title })
                        tournament?.let { DiscoverTournamentStore.save(this, it) }
                        renderTournament()
                    } catch (error: Exception) {
                        lastError = error.message ?: "Could not create the tournament."
                        renderError()
                    }
                }
            } else navButton(nav, "single-title", "View match", true) {
                singleRecommendation = loaded.titles.single().title
                renderWinner()
            }
        }
        navButton(nav, "change-preferences", "Edit discovery mix") { preferenceStep = 0; renderPreferences() }
        navButton(nav, "change-services", "Change services") { openSubscriptions() }
        focusAfterRender(focusKey ?: when { loaded.titles.size >= 2 -> "start-tournament"; loaded.titles.size == 1 -> "single-title"; else -> "change-preferences" })
    }

    private fun renderTournament() {
        shortlistPosters = emptyMap()
        singleRecommendation = null
        val current = tournament ?: run { renderWelcome(); return }
        if (current.champion != null) {
            renderWinner()
            return
        }
        val match = TournamentEngine.pendingMatch(current)
        if (match == null) {
            renderPaused()
            return
        }

        page = Page.TOURNAMENT
        val round = current.currentRound
        val realMatches = round.matches.filter { !it.isBye }
        val completedMatches = realMatches.count { it.winner != null }
        val matchNumber = completedMatches + 1
        val label = roundLabel(current)
        val body = beginPage(
            "TOURNAMENT / ${label.uppercase()}",
            "Which would you rather watch?",
            "$label  ·  Match $matchNumber of ${realMatches.size}  ·  ${current.userPicks.size + 1} of ${current.candidates.size - 1} decisions"
        )
        val progress = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        repeat((current.candidates.size - 1).coerceAtLeast(1)) { index ->
            progress.addView(View(this).apply {
                background = roundedBackground(
                    when {
                        index < current.userPicks.size -> color("#8CE6D6")
                        index == current.userPicks.size -> color("#D4FFF3")
                        else -> color("#30464A")
                    }, radius = 2)
            }, LinearLayout.LayoutParams(0, dp(4), 1f).apply { rightMargin = dp(4) })
        }
        body.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { bottomMargin = dp(12) })
        val height = stageHeight()

        val faceOff = FrameLayout(this)
        val contenders = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val first = titleArtworkCard(
            match.titleA, "OPTION A", height, match.id + ":A", true,
            { selectTournamentWinner(match.titleA.id) }
        )
        first.id = View.generateViewId()
        contenders.addView(first, LinearLayout.LayoutParams(0, dp(height), 1f))
        match.titleB?.let { opponent ->
            val versus = TextView(this).apply {
            typeface = regularFont
                text = "VS"
                textSize = 13f
                letterSpacing = 0.10f
                typeface = boldFont
                setTextColor(color("#BDF6E8"))
                gravity = Gravity.CENTER
                background = roundedBackground(color("#203638"), color("#365355"), 24)
            }
            contenders.addView(versus, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                leftMargin = dp(6)
                rightMargin = dp(6)
            })
            val second = titleArtworkCard(
                opponent, "OPTION B", height, match.id + ":B", true,
                { selectTournamentWinner(opponent.id) }
            )
            second.id = View.generateViewId()
            first.nextFocusRightId = second.id
            second.nextFocusLeftId = first.id
            contenders.addView(second, LinearLayout.LayoutParams(0, dp(height), 1f))
        }
        faceOff.addView(contenders, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(faceOff, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height)).apply {
            bottomMargin = dp(10)
        })
        navButton(buttonRow(body), "pause", "Pause tournament") { renderPaused() }
        focusAfterRender(match.id + ":A")
    }

    private fun addMatchCard(parent: LinearLayout, title: DiscoverTitle, side: String, key: String, onClick: () -> Unit) {
        val card = titleArtworkCard(title, "CONTENDER $side", 360, key, true, onClick)
        parent.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)).apply {
            topMargin = dp(7)
            bottomMargin = dp(7)
        })
    }

    private fun selectTournamentWinner(titleId: String) {
        val current = tournament ?: return
        try {
            val updated = TournamentEngine.chooseWinner(current, titleId)
            tournament = updated
            DiscoverTournamentStore.save(this, updated)
            if (updated.champion != null) renderWinner() else renderTournament()
        } catch (error: Exception) {
            Toast.makeText(this, error.message ?: "Could not save that selection.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun roundLabel(session: TournamentSession): String {
        val initialBracketSize = session.candidates.size.let {
            var size = 1
            while (size < it) size *= 2
            size
        }
        val participantsThisRound = initialBracketSize shr (session.currentRound.number - 1)
        return when (participantsThisRound) {
            2 -> "Final"
            4 -> "Semi-final"
            8 -> "Quarter-final"
            else -> "Round of $participantsThisRound"
        }
    }

    private fun renderPaused() {
        page = Page.PAUSED
        val current = tournament
        val body = beginPage(
            "TOURNAMENT SAVED",
            "Take a break.",
            "Your completed choices are saved locally. Resume from the same matchup when you return."
        )
        if (current?.champion != null) {
            action(body, "view-winner", "View champion", current.champion.title, true) { renderWinner() }
        } else {
            action(body, "resume-tournament", "Resume tournament", "Continue the next pending matchup", true) { renderTournament() }
        }
        action(body, "leave-discover", "Return to AURA TV", "Your tournament remains saved", false) { finish() }
        action(body, "discard", "Discard this tournament", "This also clears its saved progress", false) {
            DiscoverTournamentStore.clear(this)
            tournament = null
            renderWelcome()
        }
        focusAfterRender(if (current?.champion != null) "view-winner" else "resume-tournament")
    }

    private fun watchProvider(title: DiscoverTitle): ProviderAvailability? {
        val current = title.currentForDisplay().providers.filter { provider -> serviceCards.any { it.first == provider.providerId } }
        val chosen = preferences.subscriptions
        val eligible = if (chosen.isEmpty()) current else current.filter { it.providerId in chosen }
        return eligible.firstOrNull { it.providerId == "netflix" && "netflix" in chosen } ?: eligible.firstOrNull()
    }

    private fun openStreamingApp(title: DiscoverTitle) {
        val provider = watchProvider(title)
        if (provider == null) {
            Toast.makeText(this, "No current verified service to open.", Toast.LENGTH_LONG).show()
            return
        }
        val packages = streamingPackages(provider.providerId)
        for (name in packages) {
            val intent = packageManager.getLeanbackLaunchIntentForPackage(name) ?: packageManager.getLaunchIntentForPackage(name)
            if (intent != null) {
                try { startActivity(intent); return } catch (_: Exception) { }
            }
        }
        Toast.makeText(this, "${provider.providerName} is not installed or could not be opened.", Toast.LENGTH_LONG).show()
    }

    private fun renderWinner(refresh: Boolean = true, refreshed: DiscoverTitle? = null, refreshFailed: Boolean = false) {
        val previousFocus = if (!refresh) focusTargets.entries.firstOrNull { it.value.hasFocus() }?.key else null
        val original = singleRecommendation ?: tournament?.champion ?: run { renderWelcome(); return }
        val champion = (refreshed ?: original).currentForDisplay()
        val isSingle = singleRecommendation != null
        page = Page.WINNER
        val body = beginPage(
            if (isSingle) "RESULT / YOUR MATCH" else "RESULT / CHAMPION",
            if (isSingle) "Your match" else "Your champion",
            ""
        )
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBackground(color("#15262D"), color("#34484D"), 16)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            clipToOutline = true
            gravity = Gravity.TOP
        }
        val poster = ImageView(this).apply {
            scaleType = if (!champion.posterUrl.isNullOrBlank()) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(color("#0A171D"))
            contentDescription = "Artwork for " + champion.title
        }
        loadArtwork(champion.posterUrl ?: champion.backdropUrl, poster, fallbackFor(champion), champion.backdropUrl)
        panel.addView(poster, LinearLayout.LayoutParams(0, dp(stageHeight()), 0.36f))
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(9), dp(14), dp(9))
        }
        info.addView(label(champion.title, 26f, bold = true).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        val runtime = champion.runtimeMinutes?.let { "  ·  ${it}m" }.orEmpty()
        info.addView(label("${champion.typeLabel()}  ·  ${champion.releaseYear}  ·  ${champion.languageLabel()}$runtime", 12f, color("#B9C9CC")).apply {
            setPadding(0, dp(7), 0, 0)
        })
        info.addView(label(champion.ratingLabel(), 14f, color("#F5DBA2"), true).apply { setPadding(0, dp(7), 0, 0) })
        info.addView(label(champion.synopsis.ifBlank { "Synopsis unavailable" }, 13f, color("#DCE6E7")).apply {
            setPadding(0, dp(9), 0, dp(8))
            maxLines = if (champion.providers.size > 1 || screenHeightDp() < 500) 3 else 4
            ellipsize = TextUtils.TruncateAt.END
        })
        section(info, "Where to watch", when {
            refresh -> "Checking current India streaming availability…"
            refreshFailed -> "Refresh unavailable. Confirm listed services in their streaming apps."
            else -> "Subscription availability in India"
        })
        if (champion.providers.isEmpty()) {
            info.addView(label(when {
                refresh -> "Checking services…"
                refreshFailed -> "Current availability could not be checked."
                else -> "No verified streaming availability for this title."
            }, 13f, color("#AFC3C6")))
        } else {
            champion.providers.forEach { provider ->
                info.addView(label("${provider.providerName}  ·  Subscription ✓", 14f, color("#BDF6E8"), true).apply {
                    background = roundedBackground(color("#20594F"), radius = 7)
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                })
            }
        }
        panel.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.64f))
        panel.isFocusable = true
        panel.isFocusableInTouchMode = true
        panel.setOnFocusChangeListener { v, focused ->
            v.background = roundedBackground(color("#15262D"), if (focused) color("#E3FFF7") else color("#34484D"), 16)
        }
        focusTargets["winner-details"] = panel
        body.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        val winnerNav = buttonRow(body)
        val watch = watchProvider(champion)
        if (!refresh && !refreshFailed && watch != null) navButton(winnerNav, "watch-now", "Watch now · ${watch.providerName}", true) {
            openStreamingApp(champion)
        }
        navButton(winnerNav, "new-discovery", "New discovery", watch == null || refreshFailed) {
            DiscoverTournamentStore.clear(this)
            tournament = null
            result = null
            selectedSubscriptions = preferences.subscriptions.toMutableSet()
            singleRecommendation = null
            openSubscriptions()
        }
        navButton(winnerNav, "finish", "Return to AURA TV") { finish() }
        focusAfterRender(previousFocus?.takeIf { it in focusTargets } ?: if (!refresh && !refreshFailed && watch != null) "watch-now" else "winner-details")
        if (refresh) {
            val generation = ++requestGeneration
            executor.execute {
                val fresh = try { api.title(original.id) } catch (_: Exception) { null }
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != requestGeneration || page != Page.WINNER) return@post
                    renderWinner(refresh = false, refreshed = fresh, refreshFailed = fresh == null)
                }
            }
        }
    }

}
