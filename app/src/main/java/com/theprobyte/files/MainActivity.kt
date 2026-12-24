package com.theprobyte.files

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher

/** How a screen comes in: from the right, up from the bottom over the frosted screen below, or fading in place. */
enum class Way { SLIDE, RISE, FADE }

/** A full-screen page in Crate's stack (home, a folder, settings…). */
abstract class Screen(val host: MainActivity) : FrameLayout(host) {
    init {
        // Solid, so a screen never shows the one under it through itself (while sliding, or mid back-swipe).
        background = Backdrop()
    }

    /** Rounded corners while it's being swiped back, like the system's own back gesture. */
    var corner = 0f
        set(v) {
            field = v
            if (v > 0f && !clipToOutline) {
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, corner)
                }
                clipToOutline = true
            }
            if (v <= 0f) clipToOutline = false else invalidateOutline()
        }

    // ---- Frosted, while a glass screen is open over it ----
    // The blur is made once at two strengths and kept; frosting fades from the sharp screen through
    // the soft blur to the deep one, so no frame of an opening has to blur the whole screen afresh.
    private var frostK = 0f
    private var sharpNode: android.graphics.RenderNode? = null
    private var plainNode: android.graphics.RenderNode? = null
    private var softNode: android.graphics.RenderNode? = null
    private var deepNode: android.graphics.RenderNode? = null
    private var dimNode: android.graphics.RenderNode? = null
    private val dimPaint = android.graphics.Paint()

    /** How frosted it is, 0 (sharp) to 1, dimmed with it. The step back that goes with it is [Motion.frost]'s. */
    var frost: Float
        get() = frostK
        set(v) {
            val k = v.coerceIn(0f, 1f)
            if (k == frostK) return
            val was = frostK
            frostK = k
            if ((was == 0f) != (k == 0f)) {
                if (k == 0f) for (n in listOfNotNull(plainNode, softNode, deepNode, dimNode, sharpNode)) n.discardDisplayList()
                invalidate()
            } else {
                mixFrost()
                // Only the fade changed: the frame is put together again, nothing redrawn or blurred.
                (parent as? View)?.invalidate()
            }
        }

    private fun mixFrost() {
        val k = frostK
        plainNode?.alpha = if (k <= 0.5f) 1f else 0f
        softNode?.alpha = if (k >= 1f) 0f else (k * 2f).coerceAtMost(1f)
        deepNode?.alpha = ((k - 0.5f) * 2f).coerceIn(0f, 1f)
        // Dimmed toward the background, as if seen through smoked glass.
        dimNode?.alpha = 0.42f * k
    }

    private fun blurNode(name: String, r: Float) = android.graphics.RenderNode(name).apply {
        if (r > 0f) setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP))
    }

    override fun onMeasure(w: Int, h: Int) = Perf.time({ "measure " + javaClass.simpleName }) { super.onMeasure(w, h) }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = Perf.time({ "layout " + javaClass.simpleName }) { super.onLayout(changed, l, t, r, b) }

    override fun draw(c: android.graphics.Canvas) = Perf.time({ "draw " + javaClass.simpleName + if (frostK > 0f) " (frosted)" else "" }) { drawFrosted(c) }

    private fun drawFrosted(c: android.graphics.Canvas) {
        if (frostK == 0f || !c.isHardwareAccelerated || width == 0 || height == 0) { super.draw(c); return }
        val d = resources.displayMetrics.density
        val sharp = sharpNode ?: android.graphics.RenderNode("sharp").also { sharpNode = it }
        sharp.setPosition(0, 0, width, height)
        val rc = sharp.beginRecording()
        super.draw(rc)
        sharp.endRecording()
        val plain = plainNode ?: blurNode("plain", 0f).also { plainNode = it }
        val soft = softNode ?: blurNode("soft", 9 * d).also { softNode = it }
        val deep = deepNode ?: blurNode("deep", 24 * d).also { deepNode = it }
        for (n in arrayOf(plain, soft, deep)) {
            n.setPosition(0, 0, width, height)
            n.beginRecording().drawRenderNode(sharp)
            n.endRecording()
            c.drawRenderNode(n)
        }
        val dim = dimNode ?: android.graphics.RenderNode("dim").also { dimNode = it; it.setHasOverlappingRendering(false) }
        dim.setPosition(0, 0, width, height)
        dimPaint.color = Retro.BG
        dim.beginRecording().drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
        dim.endRecording()
        c.drawRenderNode(dim)
        mixFrost()
    }

    /** True if the screen handled back itself (closing a sheet, say). */
    open fun onBack(): Boolean = false

    /** Whether back would close something over this screen (or end something in it) rather than leave it. */
    fun keepsBack(): Boolean {
        for (i in 0 until childCount) when (val v = getChildAt(i)) { is MenuPop -> if (!v.closing) return true; is Sheet -> if (!v.closing) return true }
        return lowered() != null || busyWithBack()
    }

    /** Back ends something here first (picking files, say), so the screen shouldn't pull away. */
    open fun busyWithBack(): Boolean = false

    /** Its page, pulled down to sit lower (nearer the thumb), if it is. */
    private fun lowered(): SpringScroll? {
        for (i in 0 until childCount) (getChildAt(i) as? Page)?.let { p -> return p.scroll.takeIf { it.rest > 0f } }
        return null
    }

    /** Back raises a lowered page first. True if it was lowered. */
    fun raise(): Boolean = lowered()?.let { it.unrest(); true } ?: false

    /** Back closes a sheet or menu open over this screen first. True if there was one. */
    fun closeOverlay(): Boolean {
        for (i in childCount - 1 downTo 0) {
            when (val v = getChildAt(i)) {
                is MenuPop -> if (!v.closing) { v.close(); return true }
                is Sheet -> if (!v.closing) { if (!v.back()) v.close(); return true }
            }
        }
        return false
    }
    /** How tall this screen's dock is (its [Page]'s), so the undo pill floats above it. */
    open fun dockHeight(): Int {
        for (i in 0 until childCount) (getChildAt(i) as? Page)?.let { return if (it.dock.isShown) it.dock.height - it.barBottom else 0 }
        return 0
    }

    /**
     * The system bars (and the keyboard, in [b]). A screen with a [Page] reaches under them, so its colour
     * and light run to the screen's edges; any other keeps clear of them.
     */
    open fun bars(l: Int, t: Int, r: Int, b: Int) {
        var page: Page? = null
        for (i in 0 until childCount) (getChildAt(i) as? Page)?.let { page = it }
        val p = page
        if (p == null) { setPadding(l, t, r, b); return }
        if (paddingLeft != 0 || paddingTop != 0 || paddingRight != 0 || paddingBottom != 0) setPadding(0, 0, 0, 0)
        p.bars(l, t, r, b)
        for (i in 0 until childCount) (getChildAt(i) as? Sheet)?.bars(b)
    }

    /** The screen is on top again, maybe after something changed underneath. */
    open fun onShown() {}
    /** The screen is leaving the stack (back, Cancel, or a jump back to the list). */
    open fun onLeaving() {}
    /** Crate went out of sight (home, another app, the screen off) with this screen on top. */
    open fun onAway() {}

    /** How it comes in when nothing else says: from the side, or (the editor) up from the bottom. */
    open val way: Way get() = Way.SLIDE
    /** How it actually came in, so it goes back out the same way. */
    var cameIn = Way.SLIDE

    /** Opens as glass over the screen below (the item page, from its row): that one blurs and stays in view. */
    open val glass: Boolean get() = false
    /** The screen a glass screen opened over. */
    var under: Screen? = null
    /** A glass screen's way out, back to where it came from; [done] once it has gone. */
    open fun leave(done: () -> Unit) = done()
    /** A back gesture pulling a glass screen ([p] 0 to 1), from the left edge or the right. */
    open fun backPull(p: Float, fromLeft: Boolean) {}
    /** The back gesture let go without going back: a glass screen settles into place again. */
    open fun backSettle() {}
}

/**
 * One activity owns everything, as in Bloom, Vault and Notes: screens stacked in a FrameLayout, moving on
 * the house springs. The first screen is home once Crate may see your files, and a kind welcome until then.
 */
open class MainActivity : Activity() {

    companion object {
        /** The shade's line for the song playing was tapped. */
        const val PLAYING = "com.theprobyte.files.PLAYING"
        /** The Settings page to show again once Crate has redrawn itself in new colours. */
        private var reopenSettings: SettingsPage? = null
    }

    private lateinit var root: FrameLayout
    private lateinit var stage: FrameLayout
    lateinit var undo: UndoPill
        private set
    private val stack = ArrayList<Screen>()
    private val pickers = HashMap<Int, (Uri?) -> Unit>()
    private var nextRequest = 100

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Jobs.trouble = sayTrouble
        // Colours are set again on every start (a redraw after picking new ones included).
        val prefs = CrateApp.prefs(this)
        Retro.pureBlack(prefs.pureBlack)
        Retro.applyRing(if (prefs.wallColors) WallPalette.read(this) else null)
        Fonts.init(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Retro.BG))
        window.setDecorFitsSystemWindows(false)
        // No dark band of Android's own behind the status bar or the navigation buttons: the screen shows through.
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false
        root = FrameLayout(this)
        root.background = Backdrop()
        stage = FrameLayout(this)
        root.addView(stage, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        undo = UndoPill(this)
        undo.lift = { stack.lastOrNull()?.dockHeight() ?: 0 }
        root.addView(undo, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        Smoothness.attach(this, root)
        root.setOnApplyWindowInsetsListener { _, insets ->
            // While the keyboard slides, the frames below move everything with it instead.
            if (!imeMoving) applyInsets(insets)
            insets
        }
        // The dock rides up and down with the keyboard, frame by frame, instead of jumping ahead of it.
        root.setWindowInsetsAnimationCallback(object : android.view.WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
            override fun onPrepare(a: android.view.WindowInsetsAnimation) {
                if (a.typeMask and WindowInsets.Type.ime() != 0) imeMoving = true
            }
            override fun onProgress(insets: WindowInsets, running: MutableList<android.view.WindowInsetsAnimation>): WindowInsets {
                if (imeMoving) applyInsets(insets)
                return insets
            }
            override fun onEnd(a: android.view.WindowInsetsAnimation) {
                if (a.typeMask and WindowInsets.Type.ime() != 0) {
                    imeMoving = false
                    root.rootWindowInsets?.let { applyInsets(it) }
                }
            }
        })
        setContentView(root)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
        start()
    }

    /** What shows first: home (or the welcome), Settings again after new colours, or what Android asked for. */
    protected open fun start() {
        replaceAll(if (Access.granted()) HomeScreen(this) else WelcomeScreen(this))
        reopenSettings?.let { p ->
            reopenSettings = null
            push(SettingsScreen(this), slide = false)
            push(SettingsPageScreen(this, p), slide = false)
        }
        DebugHooks.handle(this, intent)
        driveReturn(intent)
        downloadsAsked(intent)
        playingAsked(intent)
    }

    /** Android's "View downloads" (its Downloads notification, say): Crate's Download folder, over home. */
    private fun downloadsAsked(i: Intent?) {
        if (i?.action != android.app.DownloadManager.ACTION_VIEW_DOWNLOADS || !Access.granted()) return
        // Read once: a later restart mustn't open it again.
        setIntent(Intent(Intent.ACTION_MAIN))
        val dl = java.io.File(Folders.root, Places.DOWNLOADS)
        val now = top() as? FolderScreen
        if (now != null && now.kind == null && now.dir.path == dl.path) return
        if (stack.firstOrNull() !is HomeScreen) replaceAll(HomeScreen(this)) else popTo { it is HomeScreen }
        push(FolderScreen(this, dl, null))
    }

    private var imeMoving = false
    /** The system bars and keyboard as they are now (bottom: whichever is taller). */
    val barsNow = android.graphics.Rect()

    private fun fit(s: Screen) = s.bars(barsNow.left, barsNow.top, barsNow.right, barsNow.bottom)

    private fun applyInsets(insets: WindowInsets) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val ime = insets.getInsets(WindowInsets.Type.ime())
        val bottom = maxOf(bars.bottom, ime.bottom)
        barsNow.set(bars.left, bars.top, bars.right, bottom)
        for (i in 0 until stage.childCount) (stage.getChildAt(i) as? Screen)?.let { fit(it) }
        undo.bottomInset = bottom
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DebugHooks.handle(this, intent)
        driveReturn(intent)
        downloadsAsked(intent)
        playingAsked(intent)
    }

    /** Google's sign-in coming back (Settings › Google Drive started it). */
    private fun driveReturn(i: Intent?) {
        if (!Drive.isReturn(this, i)) return
        val u = i?.data ?: return
        // Read once: a later restart mustn't hand the same answer in again.
        setIntent(Intent(Intent.ACTION_MAIN))
        Drive.finish(this, u)
    }

    private val sayTrouble: (String) -> Unit = { msg -> undo.note(msg, 4000L) }

    override fun onDestroy() {
        // A closed window can't say anything (and mustn't be held on to).
        if (Jobs.trouble === sayTrouble) Jobs.trouble = null
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        Jobs.went(this)
        top()?.onAway()
    }

    override fun onResume() {
        super.onResume()
        Jobs.came(this)
        // More found on a drive a moment later: home's counts, or the kind's (or Recent's) page showing, catch up.
        Library.found = { when (val t = top()) { is HomeScreen -> t.found(); is FolderScreen -> if (t.everywhere) t.reload() } }
        resumed()
    }

    protected open fun resumed() {
        // Back from Android's "All files access" page: in to home once it's allowed (and back to the welcome if it was taken away).
        val first = stack.firstOrNull()
        if (first is WelcomeScreen && Access.granted()) first.allowed()
        else if (first != null && first !is WelcomeScreen && !Access.granted()) replaceAll(WelcomeScreen(this))
        else top()?.onShown()
        // Every few hours, a quiet look for a newer version: if there is one, the pill offers it.
        if (Access.granted()) Updater.check(this, force = false, onFound = { f ->
            undo.show("Version 0.1.${f.build} is ready", "Update", forMs = 9000L) { push(SettingsPageScreen(this, SettingsPage.UPDATES)) }
        })
    }

    // ---- The stack ----

    fun replaceAll(s: Screen) {
        stage.removeAllViews()
        stack.clear()
        stack.add(s)
        stage.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)); fit(s)
        s.alpha = 0f
        s.animate().alpha(1f).setDuration(220).setStartDelay(0).withLayer().start()
        s.onShown()
    }

    private val w get() = resources.displayMetrics.widthPixels.toFloat()

    // ---- Screens moving: every one on a house spring, from wherever it is now ----

    /** Where a screen sits and how it looks: moved between two of these on a spring. [f] is how frosted it is. */
    private class Pose(val x: Float = 0f, val y: Float = 0f, val a: Float = 1f, val s: Float = 1f,
                       val r: Float = 0f, val f: Float = 0f, val py: Float = 0.5f)

    private val moving = java.util.WeakHashMap<Screen, Motion.Runner>()

    private fun poseOf(v: Screen): Pose {
        val f = Motion.frostOf(v)
        return Pose(v.translationX, v.translationY, v.alpha, v.scaleX / (1f - 0.04f * f), v.corner, f,
            if (v.height > 0) v.pivotY / v.height else 0.5f)
    }

    private fun put(v: Screen, p: Pose) {
        v.translationX = p.x
        v.translationY = p.y
        v.corner = p.r
        if (v.height > 0) { v.pivotX = v.width / 2f; v.pivotY = v.height * p.py }
        Motion.frost(v, p.f)
        v.alpha = p.a.coerceIn(0f, 1f)
        v.scaleX *= p.s
        v.scaleY *= p.s
    }

    /** Stops whatever is moving [v], leaving it where it is. */
    private fun still(v: Screen) {
        moving.remove(v)?.cancel()
        v.animate().cancel()
    }

    /** Moves [v] from where it is now to [to] on [spring], then [done]. */
    private fun glide(v: Screen, spring: Spring, to: Pose, done: () -> Unit = {}) {
        still(v)
        val from = poseOf(v)
        fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
        spring.snap(0f)
        spring.to(1f)
        moving[v] = Motion.run(v, spring, { k ->
            put(v, Pose(mix(from.x, to.x, k), mix(from.y, to.y, k), mix(from.a, to.a, k).coerceIn(0f, 1f),
                mix(from.s, to.s, k), mix(from.r, to.r, k).coerceAtLeast(0f), mix(from.f, to.f, k).coerceIn(0f, 1f), mix(from.py, to.py, k)))
        }, { moving.remove(v); done() })
    }

    /** Where a screen waits before it comes in [way]. */
    private fun offstage(way: Way): Pose {
        val d = resources.displayMetrics.density
        return when (way) {
            Way.SLIDE -> Pose(x = w * 0.22f, a = 0f)
            // Up from the bottom, a little smaller, its corners rounded like a sheet: it fades in as it rises.
            Way.RISE -> Pose(y = resources.displayMetrics.heightPixels * 0.14f, a = 0f, s = 0.94f, r = 28f * d, py = 1f)
            Way.FADE -> Pose(a = 0f)
        }
    }

    /** Where the screen underneath goes while one comes in [way]. */
    private fun behind(way: Way): Pose = when (way) {
        // Like glass: the screen behind frosts and steps back a little while the new one fades in over it.
        Way.SLIDE -> Pose(x = -w * 0.05f, f = 1f)
        Way.FADE -> Pose(a = 0f)
        // It stays in view, frosted, until the new one has risen over it.
        Way.RISE -> Pose(f = 1f)
    }

    /**
     * A new screen comes in its own [Screen.way] (from the side, or the editor up from the bottom).
     * [slide] false: it fades in where it is (something on it is already moving into place).
     */
    fun push(s: Screen, slide: Boolean = true) {
        val below = stack.lastOrNull()
        if (s.glass && below != null) {
            // Glass: the new screen plays its own way in, and the one below stays in view behind it.
            s.under = below
            stack.add(s)
            stage.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)); fit(s)
            // Folders in folders: only the one just behind stays drawn (frosted); the rest wait out of sight.
            for (i in 0 until stack.size - 2) stack[i].visibility = View.INVISIBLE
            hideKeyboard()
            Perf.time({ "shown " + s.javaClass.simpleName }) { s.onShown() }
            return
        }
        val way = if (slide) s.way else Way.FADE
        s.cameIn = way
        stack.add(s)
        stage.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)); fit(s)
        put(s, offstage(way))
        // Quick and firm (the follow spring): in place in about a quarter of a second, with no wobble to wait out.
        glide(s, Motion.follow(), Pose())
        below?.let { b ->
            glide(b, Motion.follow(), behind(way)) {
                // Once covered, it stops being drawn.
                if (stack.contains(b) && stack.lastOrNull() !== b) b.visibility = View.INVISIBLE
            }
        }
        hideKeyboard()
        s.onShown()
    }

    /**
     * Back one screen: it goes out the way it came in, and the one below comes back from wherever it
     * is (mid back-swipe, say). It's taken out of the stack straight away and removed once it's gone,
     * or after a moment regardless, so it can never be left stuck on top.
     */
    /** How many screens are stacked. */
    protected val depth get() = stack.size

    open fun pop() {
        if (stack.size <= 1) { moveTaskToBack(true); return }
        val top = stack.removeAt(stack.size - 1)
        val below = stack.last()
        hideKeyboard()
        top.isEnabled = false
        if (top.glass) {
            // It flows back to where it came from as the screen behind sharpens; taken away once it's
            // there (or after a moment regardless, so it can never be left stuck on top).
            still(below)
            below.visibility = View.VISIBLE
            // A glass screen under it again has its own screen behind it in view.
            if (below.glass && stack.size >= 2) stack[stack.size - 2].visibility = View.VISIBLE
            var gone = false
            // The screen behind catches up (reads its folder again…) only once the glass is gone, so
            // nothing under it moves while it shrinks back into its row.
            val remove = { if (!gone) { gone = true
                Perf.time({ "remove " + top.javaClass.simpleName }) { stage.removeView(top) }
                Perf.time({ "unfrost " + below.javaClass.simpleName }) { Motion.frost(below, 0f) }
                // Its catching up waits for the frame that lands, so the last step of the way back is never held up.
                stage.post { if (stack.lastOrNull() === below) Perf.time({ "shown again " + below.javaClass.simpleName }) { below.onShown() } } } }
            top.leave(remove)
            stage.postDelayed({ Perf.time({ "removed late " + top.javaClass.simpleName }) { remove() } }, (1500 * Motion.scale.coerceAtLeast(1f)).toLong())
            top.onLeaving()
            return
        }
        var gone = false
        val remove = { if (!gone) { gone = true; still(top); stage.removeView(top) } }
        glide(top, Motion.leave(), offstage(top.cameIn).let { if (top.cameIn == Way.RISE) Pose(y = it.y * 0.7f, a = 0f, s = 0.96f, r = it.r, py = 1f) else it }, remove)
        stage.postDelayed(remove, (600 * Motion.scale.coerceAtLeast(1f)).toLong())
        still(below)
        below.visibility = View.VISIBLE
        glide(below, Motion.follow(), Pose())
        top.onLeaving()
        below.onShown()
    }

    /** For CI's tour (debug builds): Back, exactly as the gesture's end does it. */
    fun demoBack() = backCallback.onBackInvoked()

    /** Back down the stack to the first screen that passes [test]. */
    fun popTo(test: (Screen) -> Boolean) {
        while (stack.size > 1 && !test(stack.last())) {
            val top = stack.removeAt(stack.size - 1)
            still(top)
            stage.removeView(top)
            // Gone at once, not shrunk back: the row it grew out of shows again.
            if (top.glass) (top.under as? Opener)?.lift(null)
            top.onLeaving()
        }
        stack.last().let { still(it); it.visibility = View.VISIBLE; it.scaleX = 1f; it.scaleY = 1f; put(it, Pose()); it.onShown() }
        if (stack.last().glass && stack.size >= 2) stack[stack.size - 2].visibility = View.VISIBLE
    }

    /** Whether a screen that passes [test] is open somewhere in the stack. */
    fun has(test: (Screen) -> Boolean) = stack.any(test)

    fun top(): Screen? = stack.lastOrNull()

    /** The song playing, from its line in the shade. */
    private fun playingAsked(i: Intent?) {
        if (i?.action != PLAYING) return
        setIntent(Intent(Intent.ACTION_MAIN))
        if (Music.now == null || !Access.granted()) return
        if (has { it is MusicScreen }) popTo { it is MusicScreen } else push(MusicScreen(this, null))
    }

    /** [s] over whatever screen is on top. */
    fun showSheet(s: Sheet) {
        val on = top() ?: return
        hideKeyboard()
        on.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        s.open()
    }

    /** Opens [dir] landed on [path] in it (the pill's Show). */
    fun showIn(dir: java.io.File, path: String) {
        // Already open under this one: back to it rather than a second copy of it.
        val there = { s: Screen -> s is FolderScreen && s.isFolder(dir) }
        if (has(there)) { popTo(there); (top() as? FolderScreen)?.land(path) }
        else push(FolderScreen(this, dir).apply { focus = path })
    }

    // Back that follows your finger: the top screen slides with the gesture, and lets go or settles back.
    private val backCallback = object : OnBackAnimationCallback {
        override fun onBackStarted(e: BackEvent) {}
        override fun onBackProgressed(e: BackEvent) {
            if (stack.size <= 1) return
            val top = stack.last()
            val p = e.progress
            // Back will only close a menu or end picking: the screen stays where it is.
            if (top.keepsBack()) return
            if (top.glass) { top.backPull(p, e.swipeEdge == BackEvent.EDGE_LEFT); return }
            val d = resources.displayMetrics.density
            still(top)
            // Like Android's own back: the screen shrinks a little, rounds its corners and leans away from your thumb.
            top.pivotX = w / 2f; top.pivotY = top.height / 2f
            top.scaleX = 1f - 0.1f * p; top.scaleY = 1f - 0.1f * p
            top.translationX = (if (e.swipeEdge == BackEvent.EDGE_LEFT) 1f else -1f) * p * w * 0.06f
            top.corner = 30f * d * p
            stack[stack.size - 2].let {
                still(it)
                it.visibility = View.VISIBLE
                it.alpha = 1f
                it.translationX = 0f
                // It clears as you pull: frosted glass sharpening behind the screen you're pushing away.
                it.scaleX = 1f; it.scaleY = 1f
                Motion.frost(it, 1f - p)
            }
        }
        override fun onBackCancelled() {
            if (stack.size <= 1) return
            settleTop()
        }
        override fun onBackInvoked() {
            if (undo.showing && stack.size <= 1) undo.dismiss()
            val top = stack.lastOrNull() ?: return
            // The screen dealt with back itself (closed a sheet or a ring): it stays, so it settles back.
            if (top.closeOverlay() || top.raise() || top.onBack()) {
                if (stack.lastOrNull() === top) settleTop()
                return
            }
            if (stack.lastOrNull() === top) pop()
        }
    }

    /** The top screen slides back into place and the one below fades away again. */
    private fun settleTop() {
        val top = stack.lastOrNull() ?: return
        if (top.glass) { top.backSettle(); return }
        glide(top, Motion.settle(), Pose())
        if (stack.size >= 2) {
            val b = stack[stack.size - 2]
            glide(b, Motion.leave(), behind(top.cameIn)) {
                if (stack.contains(b) && stack.lastOrNull() !== b) b.visibility = View.INVISIBLE
            }
        }
    }

    fun hideKeyboard() {
        currentFocus?.let { v ->
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
            v.clearFocus()
        }
    }

    fun showKeyboard(v: View) {
        v.requestFocus()
        v.post { getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(v, 0) }
    }

    /** Redraws everything in new colours (a new font or palette), coming back to Settings. */
    fun recreateToSettings(page: SettingsPage) {
        reopenSettings = page
        root.postDelayed({ recreate() }, 220)
    }

    /** A short note in the undo pill's spot. */
    fun note(msg: String) = undo.note(msg)

    // ---- The system's own pickers ----

    /** One photo, through Android's photo picker (or the file picker, if there's no photo picker). */
    fun pickPhoto(onPicked: (Uri?) -> Unit) {
        val i = Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        val code = nextRequest++
        pickers[code] = onPicked
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, code)
        } catch (e: Exception) {
            pickers.remove(code)
            launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), onPicked)
        }
    }

    /** A folder on a USB drive or SD card (or anywhere the system's picker reaches), kept for later. */
    fun openFolder(onPicked: (Uri?) -> Unit) {
        launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION), onPicked)
    }

    fun launchOutside(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { note("Nothing on the phone opens that") }
    }

    private fun launch(i: Intent, cb: (Uri?) -> Unit) {
        val code = nextRequest++
        pickers[code] = cb
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, code)
        } catch (e: Exception) {
            pickers.remove(code)
            note("Couldn't open the picker")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val cb = pickers.remove(requestCode) ?: return
        cb(if (resultCode == RESULT_OK) (data?.data ?: Uri.EMPTY) else null)
    }
}
