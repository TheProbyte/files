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
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.File
import kotlin.math.abs
import kotlin.math.min

/**
 * A video played in Crate, grown out of its row: its first frame shows until the video is there, then it
 * plays on its own, the frame giving way to it. Swipe to the next or last video in the list (each grows back
 * into its own row), drag down to put it back, tap to hide everything but the video (and to bring it all
 * back). The dock: back, play and pause, the slider to drag through it with its times, and More (details,
 * share, open with, its folder, Move to trash held). Android's own player; one that can't be played here says
 * so, and its button opens it elsewhere.
 */
@SuppressLint("ViewConstructor")
class VideoScreen(host: MainActivity, list: List<Item>, start: Int, from: RectF?) : GrowScreen(host, list[start].path, from, bottomAlign = false) {
    private val items = list.toMutableList()
    private var at = start
    private var item = items[at]
    private val main = Handler(Looper.getMainLooper())
    private val stage = Stage(context)
    private val texture = TextureView(context)
    /** Frames drawn since this video started showing, and whether it has faded in over its first frame. */
    private var framesIn = 0
    private var revealed = false
    private val poster = Poster(context)
    // The videos either side, as their first frames, waiting beside it for a swipe.
    private val before = Poster(context)
    private val after = Poster(context)
    private val frames = HashMap<Int, Bitmap>()
    // How long each one near is, read with its first frame, so its words are whole before it plays.
    private val lengths = HashMap<Int, Int>()
    private val framer = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val framing = HashSet<Int>()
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

    // Swiping to the next video (a part of the width) and dragging down to put it back.
    private var sw = 0f
    private var drop = 0f
    private var swiping: Motion.Runner? = null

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
        // The video's first frame sits under it; the video fades in over it once its own first frame is
        // there (clear until then, not black), so the picture never goes away and nothing pops.
        texture.isOpaque = false
        texture.alpha = 0f
        stage.addView(before)
        stage.addView(after)
        stage.addView(poster)
        stage.addView(texture)
        Thumbs.firstKept(item.file)?.let { poster.set(it); frames[at] = it } ?: poster.set(Thumbs.any(item))
        // The ones either side are ready to slide in with whatever picture of them there is already.
        before.set(pictureOf(at - 1))
        after.set(pictureOf(at + 1))
        page.addView(stage, 1, LayoutParams(Ui.MATCH, Ui.MATCH))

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
        // Its first frame, made in the background; those of the videos either side once it plays (sidesLater).
        frameNear(sides = false)
        post { sidesLater() }

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { surface = Surface(st); make() }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { release(); return true }
            // Only frames after the video says it's drawing count (a player let go leaves a black one behind).
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) { if (rendering) { framesIn++; reveal() } }
        }
    }

    /**
     * The video has drawn two frames of its own on the screen: it fades in over its first picture, which then
     * goes. (Two, so a black picture left by the last player can't be the one that fades in.)
     */
    /**
     * The videos either side are read (their first frames, their lengths) only once this one has been playing a
     * moment: read at the same time, they took the phone's video decoder from it, and it stuttered as it started.
     * Until then their pictures from the list stand in. If this one never draws (it can't play), they're read anyway.
     */
    private val sides = Runnable { if (isAttachedToWindow) frameNear() }
    private fun sidesLater(ms: Long = 2500L) { main.removeCallbacks(sides); main.postDelayed(sides, ms) }

    private fun reveal() {
        if (revealed || !rendering || framesIn < 2) return
        revealed = true
        sidesLater(900L)
        poster.animate().cancel()
        poster.alpha = 1f
        texture.animate().cancel()
        if (Motion.on) {
            texture.alpha = 0f
            texture.animate().setStartDelay(0).alpha(1f).setDuration(340L).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        } else texture.alpha = 1f
        // The first picture stays under the video: a frame the video's surface misses (one went by empty, just
        // as the picture was put away) shows it, nearly the same, rather than nothing.
    }

    /** The name, where it is, and what it is ("2 of 5 · 0:42 · 48.2 MB · yesterday"), for [i] (the one showing unless said). */
    private fun said(i: Int = at) {
        val it = items[i]
        told = i
        trail.text = Folders.nameOf(it.file.parentFile ?: it.file)
        title.text = it.name
        val n = items.size
        val len = if (i == at && lengthMs > 0) lengthMs else lengths[i] ?: 0
        meta.text = listOfNotNull(if (n > 1) "${i + 1} of $n" else null, if (len > 0) Playtime.say(len) else null,
            Sizes.words(it.size), Ago.say(it.modified)).joinToString(" · ")
        // Its times: where this one is, or the start of the one coming.
        total.text = if (len > 0) Playtime.say(len) else ""
        if (i == at) {
            now.text = Playtime.say(if (shownSec >= 0) shownSec * 1000 else 0)
            scrub.at = if (lengthMs > 0) (readPos / lengthMs.toFloat()).coerceIn(0f, 1f) else 0f
        } else { now.text = Playtime.say(0); scrub.at = 0f }
    }
    private var told = -1

    /**
     * The words and times follow a swipe as it goes: fading out as the video leaves, the next one's fading in
     * as it arrives (they change halfway, when neither shows), so nothing jumps.
     */
    private fun follow() {
        val u = kotlin.math.abs(sw).coerceAtMost(1f)
        val i = if (u >= 0.5f) at - (if (sw > 0f) 1 else -1) else at
        if (i != told && i in items.indices) said(i)
        val a = Swipes.fade(u)
        // The words and the times fade; the bar itself stays, its played part sliding back to the start.
        for (v in listOf(trail, title, meta, now, total)) v.alpha = a
        if (told == at && !dragging) scrub.at = if (lengthMs > 0) atMs / lengthMs.toFloat() * back() else 0f
    }
    /** Where it's shown to be, in ms (for the bar to slide back from). */
    private var atMs = 0
    /** How much of the played part shows mid-swipe: all of it still, none by halfway. */
    private fun back() = (1f - kotlin.math.abs(sw) * 2f).coerceIn(0f, 1f)

    /** The best picture of video [j] there is right now: its first frame, or one already made (the list's). */
    private fun pictureOf(j: Int): Bitmap? = frames[j] ?: items.getOrNull(j)?.let { Thumbs.firstKept(it.file) ?: Thumbs.any(it) }

    /** First frames for this video and the ones either side; the rest let go. */
    private fun frameNear(sides: Boolean = true) {
        frames.keys.retainAll((at - 1..at + 1).toSet())
        framing.retainAll((at - 1..at + 1).toSet())
        val px = (resources.displayMetrics.widthPixels * 0.75f).toInt().coerceIn(360, 1080)
        for (j in if (sides) listOf(at, at + 1, at - 1) else listOf(at)) {
            if (j !in items.indices || frames.containsKey(j) || j in framing || framer.isShutdown) continue
            framing.add(j)
            val f = items[j].file
            val now = j == at
            framer.execute {
                // Android's own picture first (quick), so there's something to see while the exact frame is read.
                if (now && Thumbs.firstKept(f) == null) Thumbs.frame(f, px)?.let { q ->
                    main.post { if (j == at && frames[j] == null && (!rendering || broken)) poster.show(q, fade = true) }
                }
                val b = Thumbs.firstKept(f) ?: Thumbs.first(f, px)?.also { Thumbs.keepFirst(f, it) }
                val len = Playtime.lengthOf(f)
                main.post {
                    framing.remove(j)
                    if (len > 0) { lengths[j] = len; if (j == told && j != at) said(j) }
                    if (b == null || !isAttachedToWindow && grown || kotlin.math.abs(j - at) > 1) return@post
                    frames[j] = b
                    when (j) {
                        at -> if (!rendering || broken) poster.show(b, fade = true)
                        at - 1 -> before.show(b, fade = false)
                        at + 1 -> after.show(b, fade = false)
                    }
                }
            }
        }
    }

    /** Each player asked for is numbered: one that arrives after a newer one was asked for (or the screen moved on) is let go. */
    private var makes = 0

    /**
     * A player for this video. Made on the players' own thread: making one, and giving it the screen and the
     * file, each ask the phone's video service and can take a while, and this is asked for while the screen
     * is first drawn (its picture's surface arriving) or a swipe lands. It's listened to from the main thread.
     */
    private fun make() {
        val s = surface ?: return
        if (player != null || broken) return
        val gen = ++makes
        val me = item
        players.execute {
            val mp = try {
                MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    setSurface(s)
                }
            } catch (e: Exception) { null }
            main.post {
                if (mp == null) { if (gen == makes) cant(); return@post }
                if (gen != makes || player != null || broken || surface !== s || !isAttachedToWindow || item !== me) { letGoOf(mp); return@post }
                player = mp
                listen(mp)
                players.execute {
                    try {
                        mp.setDataSource(me.path)
                        mp.prepareAsync()
                    } catch (e: Exception) { main.post { if (player === mp) cant() } }
                }
            }
        }
    }

    private fun listen(mp: MediaPlayer) {
        mp.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0 && player === mp) { vw = w; vh = h; stage.requestLayout() } }
        mp.setOnPreparedListener { p ->
            if (player !== mp) return@setOnPreparedListener
            ready = true
            lengthMs = p.duration.coerceAtLeast(0)
            said()
            if (p.videoWidth > 0) { vw = p.videoWidth; vh = p.videoHeight; stage.requestLayout() }
            if (wanted && grown) play() else showAt(0)
        }
        mp.setOnInfoListener { _, what, _ ->
            // The video is there: its first frame (the same picture) gives way to it, gently.
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && player === mp) {
                rendering = true
                framesIn = 0
            }
            false
        }
        mp.setOnCompletionListener {
            if (player !== mp) return@setOnCompletionListener
            playButton.glyph = Glyphs.G.PLAY; playButton.invalidate()
            ticking = false
            showAt(lengthMs)
            letGo()
            chrome(true)
        }
        mp.setOnErrorListener { _, _, _ -> if (player === mp) cant(); true }
    }

    /** Android's player can't play this one: it says so, and its picture stays. */
    private fun cant() {
        if (broken) return
        broken = true
        stopPlayer()
        poster.animate().cancel()
        poster.visibility = View.VISIBLE
        poster.alpha = 1f
        texture.alpha = 0f
        playButton.glyph = Glyphs.G.OPEN; playButton.invalidate()
        playButton.contentDescription = "Open with"
        meta.text = "This one plays in another app: tap the button below"
    }

    override fun landed() {
        grown = true
        if (ready && wanted) play()
    }

    /** Swiped to video [i]: this one stops, its first frame (already beside) takes the screen, and it plays. */
    private fun switchTo(i: Int) {
        if (i !in items.indices || i == at) return
        stopPlayer()
        at = i
        item = items[i]
        rekey(item.path)
        vw = 0; vh = 0; lengthMs = 0
        ready = false; broken = false; rendering = false; wanted = true
        // The old video's last picture (black, once its player is let go) mustn't show: the new one's first
        // frame covers until the new video has drawn frames of its own.
        texture.animate().cancel()
        texture.alpha = 0f
        framesIn = 0; revealed = false
        poster.animate().cancel()
        poster.visibility = View.VISIBLE
        poster.alpha = 1f
        // Never nothing: swiping on before the next one's first frame is read (quick swipes, one after another)
        // showed an empty stage, the black pop. The list's own picture of it stands in, and the exact frame fades in over it.
        poster.set(pictureOf(i))
        before.set(pictureOf(i - 1))
        after.set(pictureOf(i + 1))
        lengths.keys.retainAll((i - 1..i + 1).toSet())
        sw = 0f
        shownSec = -1
        readPos = 0
        atMs = 0
        scrub.at = 0f
        playButton.glyph = Glyphs.G.PAUSE; playButton.contentDescription = "Pause"; playButton.invalidate()
        said()
        // Laid out and placed now, not next frame. layout() alone skipped onLayout (nothing was measured), so for a
        // frame the side picture stayed where the video now is: black when it had no picture yet, later the video
        // before or after it. Measured, laid out, and the side pictures moved back out of sight at once.
        stage.requestLayout()
        stage.measure(MeasureSpec.makeMeasureSpec(stage.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(stage.height, MeasureSpec.EXACTLY))
        stage.layout(stage.left, stage.top, stage.right, stage.bottom)
        place()
        make()
        frameNear(sides = false)
        sidesLater()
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
        // One sound at a time.
        if (Music.playing) Music.pause()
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
        if (!broken) { playButton.glyph = Glyphs.G.PLAY; playButton.invalidate(); playButton.contentDescription = "Play" }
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
        // Mid-swipe, the times are already the next one's.
        if (told != at) return
        atMs = ms
        if (lengthMs > 0 && !dragging) scrub.at = ms / lengthMs.toFloat() * back()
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

    /** Its details sheet (from More, or holding the video). */
    private fun details() {
        if (menu != null) return
        val i = at
        val s = DetailsSheet(host, item) { nf -> if (i in items.indices) { items[i] = Item.of(nf); if (i == at) { item = items[i]; said(); rekey(nf.path) } } }
        addView(s, LayoutParams(Ui.MATCH, Ui.MATCH)); s.open()
    }

    /** More: details, share, open with another app, its folder, and Move to trash, held. */
    private fun more(): MenuPop? {
        if (menu != null) return null
        main.removeCallbacks(hideSoon)
        val f = item.file
        // A copy only shown here (from another app, Drive or a zip) isn't one of your files: nothing to find or throw away.
        val yours = !Outside.copyOnly(f)
        val rows = listOfNotNull(
            MenuPop.Row("Details", Glyphs.G.FILE) { details() },
            MenuPop.Row("Share", Glyphs.G.SHARE) { pause(); Outside.share(host, listOf(item.file)) },
            MenuPop.Row("Open with", Glyphs.G.OPEN) { pause(); Outside.openWith(host, item.file) },
            f.parentFile?.takeIf { yours }?.let { p -> MenuPop.Row("Show in ${Folders.nameOf(p)}", Glyphs.G.FOLDER) { pause(); host.push(FolderScreen(host, p, null).apply { focus = item.path }) } },
            if (yours) Pins.row(host, item.file) else null,
            if (yours) MenuPop.Row("Copy to…", Glyphs.G.COPY) { pause(); PlaceSheet.ask(host, listOf(item.file), move = false) {} } else null,
            if (yours) MenuPop.Row("Move to…", Glyphs.G.CUT) { pause(); PlaceSheet.ask(host, listOf(item.file), move = true, chosen = { host.pop() }) { (host.top() as? FolderScreen)?.reload() } } else null,
            if (yours) MenuPop.Row("Move to trash", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L) { pause(); Jobs.trash(host, listOf(item.file)) {}; host.pop() } else null,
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

    /** This video's player goes (the picture it drew stays on the screen's surface until the next one draws). */
    private fun stopPlayer() {
        makes++
        ticking = false
        main.removeCallbacks(hideSoon)
        letGo()
        player?.let { p -> player = null; ready = false; letGoOf(p) }
    }

    /**
     * A player let go of away from the main thread: Android's release waits on the phone's video service, often
     * for a couple of hundred ms, and on the main thread that stopped the screen closing (and the next video
     * starting, swiped to) for as long. Nothing it says afterwards is listened to.
     */
    private fun letGoOf(p: MediaPlayer) {
        p.setOnPreparedListener(null); p.setOnInfoListener(null); p.setOnCompletionListener(null)
        p.setOnErrorListener(null); p.setOnVideoSizeChangedListener(null)
        players.execute { try { p.release() } catch (e: Exception) {} }
    }

    private fun release() {
        stopPlayer()
        surface?.release(); surface = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        release()
        framer.shutdownNow()
    }

    // ---- Swiping between videos, and dragging down to put it back ----

    private val gap get() = 16 * d

    /** Where the video and those either side are while swiping (and how far it's dragged down). */
    private fun place() {
        val w = stage.width + gap
        val off = sw * w
        val dk = (drop / (stage.height * 0.6f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val sc = 1f - 0.25f * dk
        for (v in listOf(texture, poster)) { v.translationX = off; v.translationY = drop; v.scaleX = sc; v.scaleY = sc }
        before.translationX = off - w
        after.translationX = off + w
        before.visibility = if (at > 0 && sw > 0f) View.VISIBLE else View.INVISIBLE
        after.visibility = if (at < items.size - 1 && sw < 0f) View.VISIBLE else View.INVISIBLE
        follow()
    }

    /** Let go of a swipe: on to the next video if it went far or fast enough (carrying the thumb's speed), back otherwise. */
    private fun settleSwipe(vx: Float) {
        val go = when {
            (sw < -0.22f || vx < -900) && at < items.size - 1 -> -1
            (sw > 0.22f || vx > 900) && at > 0 -> 1
            else -> 0
        }
        val s = Motion.settle(0f)
        s.snap(sw, vx / (stage.width + gap).coerceAtLeast(1f))
        s.to(go.toFloat())
        swiping?.cancel()
        swiping = Motion.run(this, s, { k -> sw = k; place() }, {
            swiping = null
            if (go != 0) switchTo(at - go) else { sw = 0f; place() }
        })
    }

    private fun settleDrop() {
        val d0 = drop
        val s = Motion.settle(0f)
        s.to(1f)
        swiping?.cancel()
        swiping = Motion.run(this, s, { k -> drop = d0 * (1f - k); place() }, { swiping = null })
    }

    /** Where the video sits: as big as fits the screen, in the middle; its first frame just the same, and those either side beside it. */
    private inner class Stage(ctx: Context) : FrameLayout(ctx) {
        private val fit = RectF()
        private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var mode = 0 // 0 nothing yet, 2 swiping, 3 dropping, 4 nothing to do
        private var tracker: VelocityTracker? = null
        // Held still on the video: its details.
        private val hold = Runnable { if (mode == 0) { mode = 4; Buzz.buzz(this, Buzz.Kind.LONG); details() } }

        private val shape = android.graphics.Matrix()
        private val shown = android.graphics.Matrix()

        private fun fitIn(w: Float, h: Float, aw: Float, ah: Float) {
            if (aw <= 0f || ah <= 0f) { fit.set(0f, 0f, w, h); return }
            val s = min(w / aw, h / ah)
            val fw = aw * s
            val fh = ah * s
            fit.set((w - fw) / 2, (h - fh) / 2, (w + fw) / 2, (h + fh) / 2)
        }

        private fun lay(v: View) {
            v.measure(MeasureSpec.makeMeasureSpec(fit.width().toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(fit.height().toInt(), MeasureSpec.EXACTLY))
            v.layout(fit.left.toInt(), fit.top.toInt(), fit.left.toInt() + fit.width().toInt(), fit.top.toInt() + fit.height().toInt())
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = (r - l).toFloat()
            val h = (b - t).toFloat()
            fitIn(w, h, if (vw > 0) vw.toFloat() else poster.bw.toFloat(), if (vh > 0) vh.toFloat() else poster.bh.toFloat())
            lay(poster)
            // The video's surface is always the whole stage and never changes size (a surface resized as the
            // video's shape becomes known misses a frame: the blink); the picture is placed inside it instead.
            texture.measure(MeasureSpec.makeMeasureSpec(w.toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h.toInt(), MeasureSpec.EXACTLY))
            texture.layout(0, 0, w.toInt(), h.toInt())
            if (w > 0f && h > 0f) {
                shape.setScale(fit.width() / w, fit.height() / h)
                shape.postTranslate(fit.left, fit.top)
                if (shape != shown) { shown.set(shape); texture.setTransform(shape) }
            }
            for (p in listOf(before, after)) { fitIn(w, h, p.bw.toFloat(), p.bh.toFloat()); lay(p) }
            place()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swiping?.cancel(); swiping = null
                    tracker?.recycle(); tracker = VelocityTracker.obtain(); tracker?.addMovement(e)
                    downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                    mode = 0
                    removeCallbacks(hold)
                    postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(e)
                    if (mode == 0 && (abs(e.x - downX) > slop || abs(e.y - downY) > slop)) {
                        mode = when {
                            abs(e.x - downX) > abs(e.y - downY) -> 2
                            e.y > downY -> 3
                            else -> 4
                        }
                        removeCallbacks(hold)
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    val dx = e.x - lastX
                    when (mode) {
                        2 -> {
                            var s = sw + dx / (width + gap)
                            // At the first or last video it gives like rubber.
                            if ((at == 0 && s > 0f) || (at == items.size - 1 && s < 0f)) s = sw + dx / (width + gap) * 0.35f
                            sw = s.coerceIn(-1f, 1f); place()
                        }
                        3 -> { drop = (drop + e.y - lastY).coerceAtLeast(0f); place() }
                    }
                    lastX = e.x; lastY = e.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    tracker?.addMovement(e)
                    tracker?.computeCurrentVelocity(1000)
                    val vx = tracker?.xVelocity ?: 0f
                    val vy = tracker?.yVelocity ?: 0f
                    tracker?.recycle(); tracker = null
                    when {
                        mode == 0 && e.actionMasked == MotionEvent.ACTION_UP -> chrome(chromeK.target < 0.5f)
                        mode == 2 -> settleSwipe(vx)
                        mode == 3 -> if (drop > 110 * d || vy > 1600) { Buzz.buzz(this, Buzz.Kind.SOFT); host.pop() } else settleDrop()
                        sw != 0f -> settleSwipe(0f)
                    }
                    mode = 0
                }
            }
            return true
        }
    }

    // For screenshots (debug builds only).
    fun demoPaused(atMs: Int) {
        wanted = false
        val mp = player ?: return
        if (ready) { try { mp.seekTo(atMs.toLong(), MediaPlayer.SEEK_CLOSEST) } catch (e: Exception) {}; mp.pause(); read(); readPos = atMs; showAt(atMs) }
        pause()
    }
    fun demoSwipe(back: Boolean) {
        if (back && at > 0) { sw = 0.01f; settleSwipe(2000f) } else if (!back && at < items.size - 1) { sw = -0.01f; settleSwipe(-2000f) }
    }

    /** A video's first frame: over it until it plays, or beside it, waiting for a swipe. */
    private inner class Poster(ctx: Context) : View(ctx) {
        private var bmp: Bitmap? = null
        private val p = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        val bw get() = bmp?.width ?: 0
        val bh get() = bmp?.height ?: 0
        // A sharper picture of the same video crossfades over the one before (Android's quick one).
        private var old: Bitmap? = null
        private val mix = Motion.text(1f)
        private var mixing: Motion.Runner? = null
        fun show(b: Bitmap, fade: Boolean) {
            val was = bmp
            bmp = b
            stage.requestLayout()
            if (fade && was == null && Motion.on) {
                alpha = 0f
                animate().setStartDelay(0).alpha(1f).setDuration(200L).start()
            } else if (fade && was != null && was !== b && Motion.on) {
                old = was
                mixing?.cancel()
                mix.snap(0f); mix.to(1f)
                mixing = Motion.run(this, mix, { invalidate() }, { old = null; mixing = null; invalidate() })
            }
            invalidate()
        }
        /** Shown at once (or nothing, if it isn't made yet). */
        fun set(b: Bitmap?) { mixing?.cancel(); mixing = null; old = null; bmp = b; invalidate() }
        override fun onDraw(c: Canvas) {
            val b = bmp ?: return
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            val o = old
            if (o != null) {
                p.alpha = 255
                c.drawBitmap(o, null, dst, p)
                p.alpha = (255 * mix.value.coerceIn(0f, 1f)).toInt()
            } else p.alpha = 255
            c.drawBitmap(b, null, dst, p)
            p.alpha = 255
        }
    }

    companion object {
        /** Players opened and let go of, one thing at a time, away from the main thread. */
        private val players = java.util.concurrent.Executors.newSingleThreadExecutor()
    }
}

/** Lengths and places in a video the way a player says them: "0:42", "12:05", "1:02:09". */
object Playtime {
    /** How long [f] plays, read from the file (0 if it won't say). Off the main thread. */
    fun lengthOf(f: java.io.File): Int {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
        } catch (e: Exception) { 0 } finally { try { r.release() } catch (e: Exception) {} }
    }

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
