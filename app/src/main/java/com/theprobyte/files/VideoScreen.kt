package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.File
import kotlin.math.min

/**
 * A video played in Crate, grown out of its row: its picture shows until the first frame is there, then it
 * plays on its own. Tap the video to hide everything but it (and to bring it all back). The dock: back,
 * play and pause, the slider to drag through it with its times, and More (details, share, open with, its
 * folder, Move to trash held). Android's own player; one that can't be played here says so, and More opens it elsewhere.
 */
@SuppressLint("ViewConstructor")
class VideoScreen(host: MainActivity, start: Item, from: RectF?) : GrowScreen(host, start.path, from, bottomAlign = false) {
    private var item = start
    private val main = Handler(Looper.getMainLooper())
    private val stage = Stage(context)
    private val texture = TextureView(context)
    private val poster = Poster(context)
    private val trail = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }
    private val title = Ui.title(context, "", 20f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val head = Ui.vbox(context)
    private val playButton = RoundButton(context, Glyphs.G.PLAY, filled = true) { toggle() }.apply { size = 60 }
    private val moreButton = RoundButton(context, Glyphs.G.MORE) { more() }.apply { contentDescription = "More" }
    private val scrub = Scrub(context)
    private val now = Ui.text(context, "0:00", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val total = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum"; gravity = Gravity.END }
    private var menu: MenuPop? = null

    // The player: made at once, playing once it's ready and the page has grown (whichever is later).
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var ready = false
    private var grown = false
    private var wanted = true
    private var broken = false
    private var rendering = false
    private var lengthMs = 0
    private var vw = 0
    private var vh = 0
    // Where it is, read from the player now and then and carried on by the clock between (one read a frame is a lot to ask).
    private var readPos = 0
    private var readAt = 0L
    private var shownSec = -1
    private var ticking = false
    private var dragging = false

    // Tapping the video hides the words and the dock; while it plays they go by themselves after a while.
    private val chromeK = Motion.text(1f)
    private var chromeRun: Motion.Runner? = null
    private val hideSoon = Runnable { if (player?.isPlaying == true && !dragging && menu == null) chrome(false) }

    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener { c -> if (c == AudioManager.AUDIOFOCUS_LOSS || c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post { pause() } }
        .build()
    // Headphones pulled out: it stops rather than playing out loud.
    private var noisyOn = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { pause() }
    }

    init {
        page.scroll.visibility = View.GONE
        stage.setBackgroundColor(Retro.BG)
        // The video's picture sits over it until its first frame is there (clear until then, not black).
        texture.isOpaque = false
        stage.addView(texture)
        stage.addView(poster)
        page.addView(stage, 1, LayoutParams(Ui.MATCH, Ui.MATCH))
        stage.setOnClickListener { chrome(chromeK.target < 0.5f) }

        head.addView(trail, Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        head.setPadding((24 * d).toInt(), 0, (24 * d).toInt(), (28 * d).toInt())
        head.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Retro.withAlpha(Retro.BG, 0.82f), Retro.withAlpha(Retro.BG, 0.5f), Color.TRANSPARENT))
        page.addView(head, 2, LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP))
        page.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val top = (page.scroll.layoutParams as MarginLayoutParams).topMargin + (16 * d).toInt()
            if (head.paddingTop != top) head.setPadding(head.paddingLeft, top, head.paddingRight, head.paddingBottom)
        }

        // The dock: the slider with its times over back, play and More.
        val dock = Ui.vbox(context)
        val times = Ui.hbox(context)
        times.gravity = Gravity.CENTER_VERTICAL
        times.addView(now, LinearLayout.LayoutParams((44 * d).toInt(), Ui.WRAP))
        times.addView(scrub, LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f))
        times.addView(total, LinearLayout.LayoutParams((44 * d).toInt(), Ui.WRAP))
        dock.addView(times, Ui.lp(top = (2 * d).toInt()))
        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(playButton)
        row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(moreButton)
        Hold.attach(moreButton) { _, _ -> Buzz.buzz(moreButton, Buzz.Kind.LONG); more() }
        dock.addView(row, Ui.lp(top = (2 * d).toInt()))
        page.dock.addView(dock, Ui.lp())

        scrub.onSeek = { k, final -> seek(k, final) }
        said()

        // Its picture first (Android usually has it ready), so the page grows with it.
        val f = item.file
        Thread {
            val b = Thumbs.frame(f, (resources.displayMetrics.widthPixels / 2).coerceAtLeast(360))
            main.post { if (b != null && isAttachedToWindow && (!rendering || broken)) poster.show(b) }
        }.start()

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { surface = Surface(st); make() }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { release(); return true }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
    }

    /** The name, where it is, and what it is ("0:42 · 48.2 MB · yesterday"). */
    private fun said() {
        trail.text = Folders.nameOf(item.file.parentFile ?: item.file)
        title.text = item.name
        meta.text = listOfNotNull(if (lengthMs > 0) Playtime.say(lengthMs) else null, Sizes.words(item.size), Ago.say(item.modified)).joinToString(" · ")
    }

    private fun make() {
        val s = surface ?: return
        if (player != null || broken) return
        val mp = MediaPlayer()
        player = mp
        mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        mp.setSurface(s)
        mp.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) { vw = w; vh = h; stage.requestLayout() } }
        mp.setOnPreparedListener { p ->
            ready = true
            lengthMs = p.duration.coerceAtLeast(0)
            total.text = Playtime.say(lengthMs)
            said()
            if (p.videoWidth > 0) { vw = p.videoWidth; vh = p.videoHeight; stage.requestLayout() }
            if (wanted && grown) play() else showAt(0)
        }
        mp.setOnInfoListener { _, what, _ ->
            // The first frame is drawn: the picture gives way to it.
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) { rendering = true; poster.animate().cancel(); poster.animate().setStartDelay(0).alpha(0f).setDuration(140L).withEndAction { poster.visibility = View.INVISIBLE }.start() }
            false
        }
        mp.setOnCompletionListener {
            playButton.glyph = Glyphs.G.PLAY; playButton.invalidate()
            ticking = false
            showAt(lengthMs)
            letGo()
            chrome(true)
        }
        mp.setOnErrorListener { _, _, _ -> cant(); true }
        try {
            mp.setDataSource(item.path)
            mp.prepareAsync()
        } catch (e: Exception) { cant() }
    }

    /** Android's player can't play this one: it says so, and its picture stays. */
    private fun cant() {
        if (broken) return
        broken = true
        release()
        poster.animate().cancel()
        poster.visibility = View.VISIBLE
        poster.alpha = 1f
        playButton.glyph = Glyphs.G.OPEN; playButton.invalidate()
        playButton.contentDescription = "Open with"
        meta.text = "This one plays in another app: tap the button below"
    }

    override fun landed() {
        grown = true
        if (ready && wanted) play()
    }

    private fun toggle() {
        if (broken) { Outside.openWith(host, item.file); return }
        val mp = player
        if (mp == null || !ready) { wanted = !wanted; playButton.glyph = if (wanted) Glyphs.G.PAUSE else Glyphs.G.PLAY; playButton.invalidate(); return }
        if (mp.isPlaying) pause() else play()
    }

    private fun play() {
        val mp = player ?: return
        if (!ready) return
        if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) return
        if (!noisyOn) { context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED); noisyOn = true }
        mp.start()
        wanted = true
        playButton.glyph = Glyphs.G.PAUSE; playButton.invalidate()
        playButton.contentDescription = "Pause"
        stage.keepScreenOn = true
        read()
        if (!ticking) { ticking = true; postOnAnimation(tick) }
        main.removeCallbacks(hideSoon)
        main.postDelayed(hideSoon, 2600L)
    }

    private fun pause() {
        wanted = false
        val mp = player
        if (mp != null && ready && mp.isPlaying) mp.pause()
        playButton.glyph = Glyphs.G.PLAY; playButton.invalidate()
        playButton.contentDescription = "Play"
        ticking = false
        if (mp != null && ready) { read(); showAt(readPos) }
        letGo()
        main.removeCallbacks(hideSoon)
        if (chromeK.target < 0.5f) chrome(true)
    }

    /** Stops holding on to the sound and the screen while nothing plays. */
    private fun letGo() {
        stage.keepScreenOn = false
        audio.abandonAudioFocusRequest(focus)
        if (noisyOn) { try { context.unregisterReceiver(noisy) } catch (e: Exception) {}; noisyOn = false }
    }

    private fun read() {
        val mp = player ?: return
        readPos = try { mp.currentPosition } catch (e: Exception) { readPos }
        readAt = SystemClock.uptimeMillis()
    }

    // While it plays: the slider and the time follow, the player asked where it is a few times a second.
    private val tick = object : Runnable {
        override fun run() {
            if (!ticking || !isAttachedToWindow) return
            val t = SystemClock.uptimeMillis()
            if (t - readAt > 250) read()
            if (!dragging) showAt(min(lengthMs, readPos + (t - readAt).toInt()))
            postOnAnimation(this)
        }
    }

    private fun showAt(ms: Int) {
        if (lengthMs > 0 && !dragging) scrub.at = ms / lengthMs.toFloat()
        val s = ms / 1000
        if (s != shownSec) { shownSec = s; now.text = Playtime.say(ms) }
    }

    /** Dragging the slider: the picture follows (quickly, to the nearest key frame) and lands exactly when let go. */
    private fun seek(k: Float, final: Boolean) {
        val mp = player ?: return
        if (!ready || lengthMs <= 0) return
        dragging = !final
        val ms = (k * lengthMs).toInt().coerceIn(0, lengthMs)
        val s = ms / 1000
        if (s != shownSec) { shownSec = s; now.text = Playtime.say(ms) }
        try { mp.seekTo(ms.toLong(), if (final) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_PREVIOUS_SYNC) } catch (e: Exception) {}
        readPos = ms; readAt = SystemClock.uptimeMillis()
        main.removeCallbacks(hideSoon)
        if (final && mp.isPlaying) main.postDelayed(hideSoon, 2600L)
    }

    private fun chrome(on: Boolean) {
        chromeRun?.cancel()
        chromeK.to(if (on) 1f else 0f)
        if (on) page.dock.visibility = View.VISIBLE
        chromeRun = Motion.run(this, chromeK, { k ->
            val a = k.coerceIn(0f, 1f)
            head.alpha = a
            page.dock.alpha = a
            page.invalidate()
        }, { if (chromeK.target < 0.5f) page.dock.visibility = View.INVISIBLE })
        main.removeCallbacks(hideSoon)
        if (on && player?.isPlaying == true) main.postDelayed(hideSoon, 3200L)
    }

    /** More: details, share, open with another app, its folder, and Move to trash, held. */
    private fun more(): MenuPop? {
        if (menu != null) return null
        main.removeCallbacks(hideSoon)
        val f = item.file
        val rows = listOfNotNull(
            MenuPop.Row("Details", Glyphs.G.FILE) {
                val s = DetailsSheet(host, item) { nf -> item = Item.of(nf); said(); rekey(nf.path) }
                addView(s, LayoutParams(Ui.MATCH, Ui.MATCH)); s.open()
            },
            MenuPop.Row("Share", Glyphs.G.SHARE) { pause(); Outside.share(host, listOf(item.file)) },
            MenuPop.Row("Open with", Glyphs.G.OPEN) { pause(); Outside.openWith(host, item.file) },
            f.parentFile?.let { p -> MenuPop.Row("Show in ${Folders.nameOf(p)}", Glyphs.G.FOLDER) { pause(); host.push(FolderScreen(host, p, null).apply { focus = item.path }) } },
            MenuPop.Row("Move to trash", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L) { pause(); Jobs.trash(host, listOf(item.file)) {}; host.pop() },
        )
        lateinit var m: MenuPop
        m = MenuPop(context, moreButton, rows, { host.note(it) }, { if (menu === m) menu = null })
        menu = m
        m.open(this)
        return m
    }

    override fun onLeaving() {
        // Going back: the sound stops at once, the last frame shrinks back into its row.
        pause()
    }

    override fun onAway() = pause()

    private fun release() {
        ticking = false
        main.removeCallbacks(hideSoon)
        letGo()
        player?.let { p -> player = null; ready = false; try { p.release() } catch (e: Exception) {} }
        surface?.release(); surface = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        release()
    }

    // For screenshots (debug builds only).
    fun demoPaused(atMs: Int) {
        wanted = false
        val mp = player ?: return
        if (ready) { try { mp.seekTo(atMs.toLong(), MediaPlayer.SEEK_CLOSEST) } catch (e: Exception) {}; mp.pause(); read(); readPos = atMs; showAt(atMs) }
        pause()
    }

    /** Where the video sits: as big as fits the screen, in the middle (and its picture just the same until it plays). */
    private inner class Stage(ctx: Context) : FrameLayout(ctx) {
        private val fit = RectF()
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = (r - l).toFloat()
            val h = (b - t).toFloat()
            val aw = if (vw > 0) vw.toFloat() else poster.bw.toFloat()
            val ah = if (vh > 0) vh.toFloat() else poster.bh.toFloat()
            if (aw <= 0f || ah <= 0f) fit.set(0f, 0f, w, h)
            else {
                val s = min(w / aw, h / ah)
                val fw = aw * s
                val fh = ah * s
                fit.set((w - fw) / 2, (h - fh) / 2, (w + fw) / 2, (h + fh) / 2)
            }
            for (v in listOf(texture, poster)) {
                v.measure(MeasureSpec.makeMeasureSpec(fit.width().toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(fit.height().toInt(), MeasureSpec.EXACTLY))
                v.layout(fit.left.toInt(), fit.top.toInt(), fit.left.toInt() + fit.width().toInt(), fit.top.toInt() + fit.height().toInt())
            }
        }
    }

    /** The video's picture, until its first frame is drawn. */
    private inner class Poster(ctx: Context) : View(ctx) {
        private var bmp: Bitmap? = null
        private val p = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        val bw get() = bmp?.width ?: 0
        val bh get() = bmp?.height ?: 0
        fun show(b: Bitmap) {
            bmp = b
            if (vw == 0) stage.requestLayout()
            alpha = 0f
            animate().setStartDelay(0).alpha(1f).setDuration(160L).start()
            invalidate()
        }
        override fun onDraw(c: Canvas) {
            val b = bmp ?: return
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            c.drawBitmap(b, null, dst, p)
        }
    }
}

/** Lengths and places in a video the way a player says them: "0:42", "12:05", "1:02:09". */
object Playtime {
    fun say(ms: Int): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = s / 60 % 60
        val ss = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, ss) else "%d:%02d".format(m, ss)
    }
}

/**
 * The slider to drag through a video: a thin track, the part played in mustard, a knob that swells under the
 * thumb. [onSeek] hears where (0 to 1) while dragging, and once more, final, when let go.
 */
class Scrub(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 4f * d }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pad get() = 12f * d
    private val press = Motion.pop(0f)
    private var pressRun: Motion.Runner? = null
    private var held = false
    var onSeek: (Float, Boolean) -> Unit = { _, _ -> }
    /** Where it is, 0 to 1. */
    var at = 0f
        set(v) { val c = v.coerceIn(0f, 1f); if (c != field) { field = c; invalidate() } }

    override fun onDraw(c: Canvas) {
        val cy = height / 2f
        val x0 = pad
        val x1 = width - pad
        val xv = x0 + (x1 - x0) * at
        track.color = Retro.withAlpha(Retro.INK, 0.18f)
        c.drawLine(x0, cy, x1, cy, track)
        track.color = Retro.MUSTARD
        if (xv > x0) c.drawLine(x0, cy, xv, cy, track)
        knob.color = Retro.INK
        c.drawCircle(xv, cy, (7f + 4f * press.value) * d, knob)
    }

    private fun swell(on: Boolean) {
        pressRun?.cancel()
        press.to(if (on) 1f else 0f)
        pressRun = Motion.run(this, press, { invalidate() })
    }

    private fun kAt(x: Float) = ((x - pad) / (width - 2 * pad)).coerceIn(0f, 1f)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = true
                parent?.requestDisallowInterceptTouchEvent(true)
                swell(true)
                Buzz.buzz(this, Buzz.Kind.TICK)
                at = kAt(e.x); onSeek(at, false)
            }
            MotionEvent.ACTION_MOVE -> if (held) { at = kAt(e.x); onSeek(at, false) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (held) {
                held = false
                at = kAt(e.x); onSeek(at, true)
                swell(false)
            }
        }
        return true
    }
}
