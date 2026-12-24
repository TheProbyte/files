package com.theprobyte.files

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.LinearLayout
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * What's playing: a song from the list it was tapped in, then the next ones, with Android's own player. It keeps
 * going when you leave its page or Crate (the shade has its buttons), and stops for other sound, headphones
 * pulled out, or when you stop it. Everything here is called on the main thread; the player itself is made,
 * given its file and let go on its own thread, as videos are.
 */
@SuppressLint("StaticFieldLeak") // the app's own context, which lives as long as Crate does
object Music {
    var items: List<Item> = emptyList()
        private set
    var at = 0
        private set
    val now: Item? get() = items.getOrNull(at)
    var playing = false
        private set
    /** Android's player can't play this one. */
    var broken = false
        private set
    var lengthMs = 0
        private set

    /** What the song says about itself, read in the background (its file's name until then). */
    class Tags(val title: String?, val artist: String?, val album: String?, val cover: Bitmap?)
    var tags: Tags? = null
        private set

    /** Told when something above changes (not as time goes by: ask [position]). */
    val changed = LinkedHashSet<() -> Unit>()
    private fun tell() { for (f in ArrayList(changed)) f() }

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val players = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null
    private var ready = false
    private var wanted = false
    private var makes = 0
    private var readPos = 0
    private var readAt = 0L
    private var ducked = false

    private val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(sound)
        .setOnAudioFocusChangeListener({ c ->
            when (c) {
                AudioManager.AUDIOFOCUS_LOSS -> pause()
                // A call, or directions being read out: it waits, and carries on after.
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playing) { pause(); ducked = true }
                AudioManager.AUDIOFOCUS_GAIN -> if (ducked) { ducked = false; resume() }
            }
        }, main).build()
    private var noisyOn = false
    private val noisy = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = pause() }
    private fun audio() = app.getSystemService(AudioManager::class.java)

    /** Plays song [i] of [list]; the one already playing just carries on (its list may be a new one). */
    fun play(ctx: Context, list: List<Item>, i: Int) {
        app = ctx.applicationContext
        val same = now?.path == list[i].path && player != null && !broken
        items = list
        at = i
        if (same) { tell(); return }
        load(start = true)
    }

    private fun load(start: Boolean) {
        val me = now ?: return
        letGo()
        broken = false; lengthMs = 0; readPos = 0; tags = null
        wanted = start
        playing = start
        val gen = ++makes
        players.execute {
            val t = read(me)
            main.post { if (gen == makes) { tags = t; tell() } }
        }
        players.execute {
            val mp = try { MediaPlayer().apply { setAudioAttributes(sound); setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK) } } catch (e: Exception) { null }
            main.post {
                if (gen != makes) { mp?.let { drop(it) }; return@post }
                if (mp == null) { cant(); return@post }
                player = mp
                mp.setOnPreparedListener { if (player === mp) { ready = true; lengthMs = mp.duration.coerceAtLeast(0); if (wanted) begin() else tell() } }
                mp.setOnCompletionListener { if (player === mp) ended() }
                mp.setOnErrorListener { _, _, _ -> if (player === mp) cant(); true }
                players.execute { try { mp.setDataSource(me.path); mp.prepareAsync() } catch (e: Exception) { main.post { if (player === mp) cant() } } }
            }
        }
        if (start) MusicService.start(app)
        tell()
    }

    private fun read(it: Item): Tags = try {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(it.path)
            val art = r.embeddedPicture?.let { b ->
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
                o.inSampleSize = Integer.highestOneBit((maxOf(o.outWidth, o.outHeight) / 900).coerceAtLeast(1))
                o.inJustDecodeBounds = false
                android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
            }
            fun tag(k: Int) = r.extractMetadata(k)?.trim()?.ifEmpty { null }
            Tags(tag(MediaMetadataRetriever.METADATA_KEY_TITLE), tag(MediaMetadataRetriever.METADATA_KEY_ARTIST), tag(MediaMetadataRetriever.METADATA_KEY_ALBUM), art)
        } finally { r.release() }
    } catch (e: Throwable) { Tags(null, null, null, null) }

    private fun begin() {
        val mp = player ?: return
        if (audio().requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) { wanted = false; playing = false; tell(); return }
        if (!noisyOn) { app.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED); noisyOn = true }
        mp.start()
        playing = true
        mark()
        MusicService.start(app)
        tell()
    }

    private fun mark() { player?.takeIf { ready }?.let { p -> readPos = try { p.currentPosition } catch (e: Exception) { readPos } }; readAt = SystemClock.uptimeMillis() }

    /** Where it is, in ms: read from the player a few times a second, carried on by the clock between. */
    fun position(): Int {
        if (!ready || !playing) return readPos
        val t = SystemClock.uptimeMillis()
        if (t - readAt > 400) mark()
        return (readPos + (t - readAt).toInt()).coerceIn(0, lengthMs.coerceAtLeast(0))
    }

    fun toggle() { if (playing) pause() else resume() }

    fun resume() {
        if (now == null || broken) return
        wanted = true
        if (player == null) { load(start = true); return }
        if (ready) begin() else { playing = true; tell() }
    }

    fun pause() {
        ducked = false
        wanted = false
        if (ready && playing) { try { player?.pause() } catch (e: Exception) {}; mark() }
        playing = false
        quiet()
        tell()
    }

    fun seek(ms: Int) {
        if (!ready) return
        readPos = ms.coerceIn(0, lengthMs); readAt = SystemClock.uptimeMillis()
        try { player?.seekTo(readPos.toLong(), MediaPlayer.SEEK_CLOSEST) } catch (e: Exception) {}
        tell()
    }

    /** The next song; or, a few seconds in, back to the start of this one before going to the one before. */
    fun next() { if (at < items.size - 1) { at++; load(start = true) } }
    fun previous() { if (position() > 4000 || at == 0) seek(0) else { at--; load(start = true) } }
    fun jump(i: Int) { if (i in items.indices && i != at) { at = i; load(start = true) } }

    private fun ended() {
        if (at < items.size - 1) { next(); return }
        // The last one: it stops, back at its start.
        playing = false; wanted = false
        try { player?.seekTo(0) } catch (e: Exception) {}
        readPos = 0
        quiet()
        tell()
    }

    private fun cant() {
        letGo()
        broken = true; playing = false; wanted = false
        tell()
    }

    /** Stopped for good: nothing's playing any more, and its line in the shade goes. */
    fun stop() {
        if (items.isEmpty()) return
        makes++
        letGo()
        items = emptyList(); at = 0
        playing = false; wanted = false; broken = false; tags = null; lengthMs = 0; readPos = 0; ducked = false
        MusicService.stop(app)
        tell()
    }

    /** A file renamed or moved while it plays: it carries on under its new name. */
    fun moved(from: java.io.File, to: java.io.File) {
        if (items.none { it.path == from.path || it.path.startsWith(from.path + "/") }) return
        items = items.map { if (it.path == from.path || it.path.startsWith(from.path + "/")) Item.of(java.io.File(to.path + it.path.removePrefix(from.path))) else it }
        tell()
    }

    private fun quiet() {
        audio().abandonAudioFocusRequest(focus)
        if (noisyOn) { try { app.unregisterReceiver(noisy) } catch (e: Exception) {}; noisyOn = false }
    }

    private fun letGo() {
        ready = false
        player?.let { p -> player = null; drop(p) }
        if (::app.isInitialized) quiet()
    }
    private fun drop(p: MediaPlayer) {
        p.setOnPreparedListener(null); p.setOnCompletionListener(null); p.setOnErrorListener(null)
        players.execute { try { p.release() } catch (e: Exception) {} }
    }

    /** What it's called: the song's own title, or its file's name without the ending. */
    val title: String get() = tags?.title ?: now?.name?.substringBeforeLast('.') ?: ""
    val by: String? get() = tags?.let { t -> listOfNotNull(t.artist, t.album).joinToString(" · ").ifEmpty { null } }

    // For screenshots (debug builds only): as if a song with a cover were playing, silent.
    fun demo(ctx: Context, list: List<Item>, i: Int, t: Tags) {
        app = ctx.applicationContext
        makes++; letGo()
        items = list; at = i; tags = t; lengthMs = 214_000; readPos = 83_000; broken = false; playing = false
        tell()
    }
}

/** The song's line in the shade and on the lock screen (Android's own media controls), which keeps it playing with Crate out of sight. */
class MusicService : Service() {
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())
    private val heard: () -> Unit = { show() }
    // Paused and forgotten: after 10 minutes its line goes.
    private val idle = Runnable { if (!Music.playing) Music.stop() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        on = true
        session = MediaSession(this, "crate").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Music.resume()
                override fun onPause() = Music.pause()
                override fun onSkipToNext() = Music.next()
                override fun onSkipToPrevious() = Music.previous()
                override fun onSeekTo(pos: Long) = Music.seek(pos.toInt())
                override fun onStop() = Music.stop()
            }, main)
            setSessionActivity(PendingIntent.getActivity(this@MusicService, 2, open(), PendingIntent.FLAG_IMMUTABLE))
            isActive = true
        }
        Music.changed.add(heard)
    }

    private fun open() = Intent(this, MainActivity::class.java).setAction(MainActivity.PLAYING)

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        when (i?.action) {
            TOGGLE -> Music.toggle(); NEXT -> Music.next(); PREVIOUS -> Music.previous()
            STOP -> { Music.stop(); stopSelf(); return START_NOT_STICKY }
        }
        if (Music.now == null) { stopSelf(); return START_NOT_STICKY }
        try { startForeground(ID, line(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) } catch (e: Exception) { stopSelf() }
        show()
        return START_NOT_STICKY
    }

    private fun show() {
        val s = session ?: return
        if (Music.now == null) { stopSelf(); return }
        s.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, Music.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, Music.tags?.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, Music.tags?.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, Music.lengthMs.toLong())
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, Music.tags?.cover).build())
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_PREVIOUS or (if (Music.at < Music.items.size - 1) PlaybackState.ACTION_SKIP_TO_NEXT else 0L))
            .setState(if (Music.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, Music.position().toLong(), if (Music.playing) 1f else 0f).build())
        getSystemService(NotificationManager::class.java)?.notify(ID, line())
        main.removeCallbacks(idle)
        if (!Music.playing) main.postDelayed(idle, 600_000L)
    }

    private fun line(): Notification {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(CHANNEL, "Music playing", NotificationManager.IMPORTANCE_LOW))
        fun act(name: String, icon: Int, a: String, n: Int) = Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), name,
            PendingIntent.getService(this, n, Intent(this, MusicService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)).build()
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_shade).setColor(Retro.MUSTARD)
            .setContentTitle(Music.title).setContentText(Music.by ?: "").setLargeIcon(Music.tags?.cover)
            .setContentIntent(PendingIntent.getActivity(this, 2, open(), PendingIntent.FLAG_IMMUTABLE))
            .setDeleteIntent(PendingIntent.getService(this, 14, Intent(this, MusicService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(Music.playing).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(act("Previous", android.R.drawable.ic_media_previous, PREVIOUS, 11))
            .addAction(if (Music.playing) act("Pause", android.R.drawable.ic_media_pause, TOGGLE, 12) else act("Play", android.R.drawable.ic_media_play, TOGGLE, 12))
            .addAction(act("Next", android.R.drawable.ic_media_next, NEXT, 13))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    override fun onDestroy() {
        on = false
        main.removeCallbacks(idle)
        Music.changed.remove(heard)
        session?.release(); session = null
        super.onDestroy()
    }

    companion object {
        private const val ID = 3
        private const val CHANNEL = "music"
        private const val TOGGLE = "com.theprobyte.files.TOGGLE"
        private const val NEXT = "com.theprobyte.files.NEXT"
        private const val PREVIOUS = "com.theprobyte.files.PREVIOUS"
        private const val STOP = "com.theprobyte.files.MUSIC_STOP"
        private var on = false
        fun start(ctx: Context) { if (!on) try { ctx.startService(Intent(ctx, MusicService::class.java)) } catch (e: Exception) {} }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, MusicService::class.java)) }
    }
}

/**
 * The song playing, grown out of its row: its cover (or a music note on glass) with its light behind it, what it's
 * called and who by; swipe the cover for the next song in the list, drag it down to put it back (it keeps
 * playing). The dock: the slider with its times, back, the song before, play, the next, and More.
 */
@SuppressLint("ViewConstructor")
class MusicScreen(host: MainActivity, from: RectF?) : GrowScreen(host, Music.now?.path ?: "", from, bottomAlign = false) {
    private val sky = SongSky(context, this)
    private val cover = Cover(context)
    private val title = Ui.title(context, "", 26f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER }
    private val by = Ui.text(context, "", 15f, Fonts.body, Retro.DIM).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER }
    private val meta = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum"; gravity = Gravity.CENTER }
    private val scrub = Scrub(context)
    private val nowAt = Ui.text(context, "0:00", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val total = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum"; gravity = Gravity.END }
    private val playButton = RoundButton(context, Glyphs.G.PAUSE, filled = true) {
        if (Music.broken) Music.now?.let { Outside.openWith(host, it.file) } else Music.toggle()
    }.apply { size = 64 }
    private val before = RoundButton(context, Glyphs.G.PREVIOUS) { Music.previous() }
    private val after = RoundButton(context, Glyphs.G.NEXT) { Music.next() }
    private val moreButton = RoundButton(context, Glyphs.G.MORE) { more() }.apply { contentDescription = "More" }
    private var menu: MenuPop? = null
    private var dragging = false
    private var shownSec = -1
    private var ticking = false
    private var told: String? = null
    private val heard: () -> Unit = { said() }
    // The slider follows while it plays and the page is on screen; nothing's redrawn otherwise. (Above init, which starts it.)
    private val tick = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || !Music.playing || !Jobs.showing || host.top() !== this@MusicScreen) { ticking = false; return }
            if (!dragging) time(Music.position())
            // The knob moves less than a pixel in this long.
            postDelayed(this, 200L)
        }
    }

    init {
        addView(sky, 0, LayoutParams(Ui.MATCH, Ui.MATCH))
        page.dock.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> sky.foot = v.height.toFloat() }
        page.scroll.visibility = View.GONE
        val col = Ui.vbox(context)
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding((28 * d).toInt(), 0, (28 * d).toInt(), 0)
        val px = (minOf(resources.displayMetrics.widthPixels, (resources.displayMetrics.heightPixels * 0.62f).toInt()) - 88 * d).toInt()
        // Room for its shadow and for it to lean as it's swiped.
        col.addView(cover, LinearLayout.LayoutParams(px, px))
        col.addView(title, Ui.lp(top = (28 * d).toInt()))
        col.addView(by, Ui.lp(top = (6 * d).toInt()))
        col.addView(meta, Ui.lp(top = (8 * d).toInt()))
        page.addView(col, 1, LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.CENTER))
        page.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> col.translationY = -page.dock.height * 0.4f }

        val times = Ui.hbox(context)
        times.gravity = Gravity.CENTER_VERTICAL
        times.addView(nowAt, LinearLayout.LayoutParams((44 * d).toInt(), Ui.WRAP))
        times.addView(scrub, LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f))
        times.addView(total, LinearLayout.LayoutParams((44 * d).toInt(), Ui.WRAP))
        page.dock.addView(times, Ui.lp(top = (2 * d).toInt()))
        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (70 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        for (b in listOf(before, playButton, after, moreButton)) { row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)); row.addView(b) }
        Hold.attach(moreButton) { _, _ -> Buzz.buzz(moreButton, Buzz.Kind.LONG); more() }
        page.dock.addView(row, Ui.lp(top = (2 * d).toInt()))

        scrub.onSeek = { k, final ->
            dragging = !final
            val ms = (k * Music.lengthMs).toInt()
            time(ms)
            if (final) Music.seek(ms)
        }
        cover.onHold = { Buzz.buzz(cover, Buzz.Kind.LONG); details() }
        cover.onNext = { by -> Music.jump(Music.at + by) }
        cover.onClose = { host.pop() }
        said()
    }

    private fun said() {
        val it = Music.now
        if (it == null) { if (isAttachedToWindow && host.top() === this) host.pop(); return }
        if (told != it.path) {
            // Another song: the words change over gently, and back shrinks it into that song's row.
            val first = told == null
            told = it.path
            rekey(it.path)
            shownSec = -1
            if (first) words() else Motion.retell(listOf(title, by, meta)) { words() }
        } else words()
        cover.show(Music.tags?.cover, it.path)
        sky.set(Music.tags?.cover)
        val n = Music.items.size
        before.alpha = 1f
        after.alpha = if (Music.at < n - 1) 1f else 0.4f
        playButton.glyph = when { Music.broken -> Glyphs.G.OPEN; Music.playing -> Glyphs.G.PAUSE; else -> Glyphs.G.PLAY }
        playButton.contentDescription = when { Music.broken -> "Open with"; Music.playing -> "Pause"; else -> "Play" }
        playButton.invalidate()
        total.text = if (Music.lengthMs > 0) Playtime.say(Music.lengthMs) else ""
        if (!dragging) time(Music.position())
        run()
    }

    private fun words() {
        val it = Music.now ?: return
        title.text = Music.title
        by.text = if (Music.broken) "This one plays in another app: tap the button below" else Music.by ?: ""
        by.visibility = if (by.text.isEmpty()) View.GONE else View.VISIBLE
        val n = Music.items.size
        meta.text = listOfNotNull(if (n > 1) "${Music.at + 1} of $n" else null, Kind.ext(it.name).uppercase(), Sizes.words(it.size)).joinToString(" · ")
    }

    private fun time(ms: Int) {
        if (!dragging) scrub.at = if (Music.lengthMs > 0) ms / Music.lengthMs.toFloat() else 0f
        val s = ms / 1000
        if (s != shownSec) { shownSec = s; nowAt.text = Playtime.say(ms) }
    }

    private fun run() { if (!ticking && Music.playing) { ticking = true; post(tick) } }

    override fun shownAgain() { said(); sky.go() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Music.changed.add(heard) }
    override fun onDetachedFromWindow() { Music.changed.remove(heard); super.onDetachedFromWindow() }

    override fun onLeaving() {
        // A copy only shown here (from another app, Drive or a zip) goes when its page does.
        if (Music.now?.let { Outside.copyOnly(it.file) } == true) Music.stop()
    }

    /** For CI's check (debug builds only): what the page says. */
    fun demoSaid() = "${nowAt.text} at ${scrub.at}"

    private fun details() {
        val it = Music.now ?: return
        if (menu != null) return
        val s = DetailsSheet(host, it) { nf -> Music.moved(it.file, nf) }
        addView(s, LayoutParams(Ui.MATCH, Ui.MATCH)); s.open()
    }

    private fun more(): MenuPop? {
        val f = Music.now?.file ?: return null
        if (menu != null) return null
        val yours = !Outside.copyOnly(f)
        val rows = listOfNotNull(
            MenuPop.Row("Details", Glyphs.G.FILE) { details() },
            MenuPop.Row("Share", Glyphs.G.SHARE) { Outside.share(host, listOf(f)) },
            MenuPop.Row("Open with", Glyphs.G.OPEN) { Music.pause(); Outside.openWith(host, f) },
            f.parentFile?.takeIf { yours }?.let { p -> MenuPop.Row("Show in ${Folders.nameOf(p)}", Glyphs.G.FOLDER) { host.push(FolderScreen(host, p, null).apply { focus = f.path }) } },
            if (yours) Pins.row(host, f) else null,
            if (yours) MenuPop.Row("Copy to…", Glyphs.G.COPY) { PlaceSheet.ask(host, listOf(f), move = false) {} } else null,
            if (yours) MenuPop.Row("Move to…", Glyphs.G.CUT) { PlaceSheet.ask(host, listOf(f), move = true) {} } else null,
            MenuPop.Row("Stop the music", Glyphs.G.STOP, gap = true) { Music.stop() },
            if (yours) MenuPop.Row("Move to trash", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L) { Music.stop(); Jobs.trash(host, listOf(f)) {} } else null,
        )
        lateinit var m: MenuPop
        m = MenuPop(context, moreButton, rows, { host.note(it) }, { if (menu === m) menu = null })
        menu = m
        m.open(this)
        return m
    }

    /** The cover: swiped sideways for the next song (it leans a little as it goes), dragged down to close. */
    private inner class Cover(ctx: Context) : View(ctx) {
        var onNext: (Int) -> Unit = {}
        var onHold: () -> Unit = {}
        var onClose: () -> Unit = {}
        private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glass = Glass(28 * d, d, null, Glass.Depth.FLOAT).apply { glow = Retro.AVOCADO }
        private var art: Bitmap? = null
        private var last: Bitmap? = null
        private var key: String? = null
        private val fade = Motion.text(1f)
        private var fadeRun: Motion.Runner? = null
        private val box = RectF()
        private val src = android.graphics.Rect()
        private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var mode = 0 // 0 nothing yet, 1 sideways, 2 down, 3 done with
        private var run: Motion.Runner? = null
        private var tracker: VelocityTracker? = null
        private val hold = Runnable { if (mode == 0) { mode = 3; onHold() } }

        init {
            clipToOutline = true
            elevation = 18 * d
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 28 * d) }
            }
            contentDescription = "Cover"
        }

        fun show(b: Bitmap?, path: String) {
            if (b === art && path == key) return
            // Until the new song's cover has been read, the old one stays; then one fades into the other.
            if (path != key && b == null && Music.tags == null && key != null) return
            key = path
            last = art; art = b
            fadeRun?.cancel()
            if (!isLaidOut || !Motion.on) { fade.snap(1f); last = null; invalidate(); return }
            fade.snap(0f); fade.to(1f)
            fadeRun = Motion.run(this, fade, { invalidate() }, { last = null })
        }

        override fun onDraw(c: Canvas) {
            val k = fade.value.coerceIn(0f, 1f)
            if (k < 1f) one(c, last, 1f)
            one(c, art, k)
        }

        private fun one(c: Canvas, b: Bitmap?, a: Float) {
            box.set(0f, 0f, width.toFloat(), height.toFloat())
            if (a < 1f) c.saveLayerAlpha(box, (255 * a).toInt())
            if (b != null) {
                val s = minOf(b.width, b.height)
                src.set((b.width - s) / 2, (b.height - s) / 2, (b.width + s) / 2, (b.height + s) / 2)
                c.drawBitmap(b, src, box, pic)
            } else {
                ink.color = Retro.SHEET
                c.drawRect(box, ink)
                glass.setBounds(0, 0, width, height)
                glass.glowX = width / 2f; glass.glowY = height / 2f
                glass.draw(c)
                ink.color = Retro.AVOCADO
                ink.strokeWidth = 5 * d
                Glyphs.draw(c, Glyphs.G.MUSIC, width / 2f, height / 2f, width * 0.36f, ink)
                ink.style = Paint.Style.FILL
            }
            if (a < 1f) c.restore()
        }

        private fun put(x: Float) {
            translationX = x
            rotation = x / width.coerceAtLeast(1) * 7f
            alpha = 1f - 0.7f * (abs(x) / (width * 1.1f)).coerceIn(0f, 1f)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val v = tracker ?: VelocityTracker.obtain().also { tracker = it }
            // In the screen's own terms: the cover moves under the finger.
            val m = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
            v.addMovement(m); m.recycle()
            val dx = e.rawX - downX
            val dy = e.rawY - downY
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { run?.cancel(); downX = e.rawX - translationX; downY = e.rawY; mode = 0; postDelayed(hold, 420L) }
                MotionEvent.ACTION_MOVE -> {
                    if (mode == 0) {
                        if (abs(dx) > slop && abs(dx) > abs(dy)) mode = 1 else if (dy > slop) mode = 2
                        if (mode != 0) removeCallbacks(hold)
                    }
                    if (mode == 1) {
                        val there = Music.at - (if (dx > 0) 1 else -1) in Music.items.indices
                        put(if (there) dx else dx * 0.25f)
                    } else if (mode == 2) { translationY = dy.coerceAtLeast(0f) * 0.6f; val s = 1f - (dy / height).coerceIn(0f, 1f) * 0.15f; scaleX = s; scaleY = s }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    v.computeCurrentVelocity(1000)
                    val up = e.actionMasked == MotionEvent.ACTION_UP
                    if (mode == 1) settle(v.xVelocity, up)
                    else if (mode == 2) { if (up && (dy > height * 0.3f || v.yVelocity > 1200)) onClose() else home() }
                    tracker?.recycle(); tracker = null
                }
            }
            return true
        }

        private fun settle(vx: Float, up: Boolean) {
            val x = translationX
            val by = when { !up -> 0; x < -width * 0.25f || vx < -900 -> 1; x > width * 0.25f || vx > 900 -> -1; else -> 0 }
            if (by == 0 || Music.at + by !in Music.items.indices) { home(); return }
            // Off to its side, then the next one in from the other.
            val out = Motion.leave(0f)
            out.to(1f)
            val far = -by * width * 1.15f
            run = Motion.run(this, out, { k -> put(x + (far - x) * k) }, {
                onNext(by)
                put(-far)
                val s = Motion.settle(0f)
                s.to(1f)
                run = Motion.run(this, s, { k -> put(-far * (1f - k)) })
            })
        }

        private fun home() {
            val x = translationX; val y = translationY; val s0 = scaleX
            val s = Motion.settle(0f)
            s.to(1f)
            run = Motion.run(this, s, { k -> put(x * (1f - k)); translationY = y * (1f - k); scaleX = s0 + (1f - s0) * k; scaleY = scaleX })
        }
    }
}

/** Behind the song: its cover's colour as a quiet light over the page, and a few stars above. */
@SuppressLint("ViewConstructor")
class SongSky(ctx: Context, screen: Screen) : Scene(ctx, screen) {
    private var from = Retro.AVOCADO
    private var to = Retro.AVOCADO
    private val k = Motion.gentle(1f)
    private var seen: Bitmap? = null

    fun set(cover: Bitmap?) {
        if (cover === seen && cover != null) return
        seen = cover
        val c = if (cover == null) Retro.AVOCADO else tone(cover)
        if (c == to) return
        from = Retro.blend(from, to, k.value.coerceIn(0f, 1f)); to = c
        k.snap(0f); k.to(1f)
        nudge()
    }

    /** The cover's main colour, lifted enough to glow on the dark. */
    private fun tone(b: Bitmap): Int {
        val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        var r = 0f; var g = 0f; var bl = 0f; var n = 0f
        val hsv = FloatArray(3)
        for (i in 0 until 12) for (j in 0 until 12) {
            val c = soft.getPixel((i * 2 + 1) * soft.width / 24, (j * 2 + 1) * soft.height / 24)
            android.graphics.Color.colorToHSV(c, hsv)
            // Vivid parts count for more than grey ones.
            val w = 0.05f + hsv[1] * hsv[2]
            r += android.graphics.Color.red(c) * w; g += android.graphics.Color.green(c) * w; bl += android.graphics.Color.blue(c) * w; n += w
        }
        android.graphics.Color.colorToHSV(android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt()), hsv)
        hsv[2] = hsv[2].coerceIn(0.55f, 0.9f)
        return android.graphics.Color.HSVToColor(hsv)
    }

    override fun step(dt: Float, nowMs: Long): Boolean = k.step(dt, nowMs)
    override fun land() { k.snap(1f) }

    override fun paint(c: Canvas, t: Float, a: Float) {
        if (a <= 0.004f) return
        val color = Retro.blend(from, to, k.value.coerceIn(0f, 1f))
        val w = sky.w
        val h = sky.h
        sky.stars(c, t, a * 0.5f, 16, h * 0.04f, h * 0.3f)
        sky.soft(c, w * (0.5f + 0.06f * sky.wave(0f, t, 0f)), h * 0.36f, w * 0.95f, color, a * 0.3f)
        sky.soft(c, w * (0.2f + 0.05f * sky.wave(0.4f, t, 1f)), h * 0.62f, w * 0.6f, color, a * 0.14f)
    }
}
