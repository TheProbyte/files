package com.theprobyte.files

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.FrameMetrics
import java.io.File

/**
 * Debug builds only: CI's tour. Opens and closes each kind of thing in turn (folders, kinds, photos, videos,
 * PDFs, text, zips, menus, sheets, Room, Tidy up, Trash, Search, Settings), at the phone's normal animation
 * speed, timing the main thread the whole way: every frame (what the main thread spent on it, and on what:
 * input, animation, layout, drawing; and how late it started because the thread was busy) and every
 * message that held the thread 4 ms or more. Written per step to the log (tag CrateTour) and tour.txt.
 * The emulator draws in software, so only the main thread's share is worth reading, not the GPU's.
 */
object Tour {
    private const val TAG = "CrateTour"
    @Volatile private var step = "-"
    private val lock = Any()
    private class Frame(val unknown: Float, val input: Float, val anim: Float, val layout: Float, val draw: Float) {
        val main get() = input + anim + layout + draw
    }
    private class Stat { val frames = ArrayList<Frame>(); val slow = ArrayList<String>() }
    private val stats = LinkedHashMap<String, Stat>()
    private var thread: HandlerThread? = null

    private fun stat(s: String) = synchronized(lock) { stats.getOrPut(s) { Stat() } }

    private fun listen(a: MainActivity) {
        var t0 = 0L
        var what = ""
        Looper.getMainLooper().setMessageLogging { s ->
            if (s.startsWith(">>>>>")) { t0 = System.nanoTime(); what = s }
            else if (s.startsWith("<<<<<") && t0 != 0L) {
                val ms = (System.nanoTime() - t0) / 1e6f
                if (ms >= 4f) {
                    // ">>>>> Dispatching to Handler (h) {id} callback: what" → the callback's name.
                    val name = what.substringAfter("} ", what).substringBefore('@').substringBefore(": ")
                    // Frames are timed by their parts (below); the emulator's software drawing makes their whole length meaningless.
                    if (!name.contains("Choreographer\$FrameDisplayEventReceiver"))
                        synchronized(lock) { stat(step).slow.add("%.1f ms  %s".format(ms, name.removePrefix("com.theprobyte.files."))) }
                }
            }
        }
        // What Crate's own parts took (Perf), each noted with the step it was in.
        Perf.heard = { label, ms -> synchronized(lock) { stat(step).slow.add("%.1f ms  · %s".format(ms, label)) } }
        Perf.on = true
        val t = HandlerThread("tour").also { it.start(); thread = it }
        a.window.addOnFrameMetricsAvailableListener({ _, m, _ ->
            fun ms(k: Int) = m.getMetric(k) / 1e6f
            val f = Frame(ms(FrameMetrics.UNKNOWN_DELAY_DURATION), ms(FrameMetrics.INPUT_HANDLING_DURATION),
                ms(FrameMetrics.ANIMATION_DURATION), ms(FrameMetrics.LAYOUT_MEASURE_DURATION), ms(FrameMetrics.DRAW_DURATION))
            synchronized(lock) { stat(step).frames.add(f) }
        }, Handler(t.looper))
    }

    private fun report(a: MainActivity) {
        Looper.getMainLooper().setMessageLogging(null)
        Perf.on = false
        val out = StringBuilder()
        out.append("step                      frames  >8ms  >16ms  worst main (in/anim/layout/draw)  worst late\n")
        synchronized(lock) {
            for ((name, s) in stats) {
                if (name == "-" || s.frames.isEmpty() && s.slow.isEmpty()) continue
                val worst = s.frames.maxByOrNull { it.main }
                val late = s.frames.maxOfOrNull { it.unknown } ?: 0f
                out.append("%-26s %6d %5d %6d  %6.1f (%.1f/%.1f/%.1f/%.1f)  %6.1f\n".format(name, s.frames.size,
                    s.frames.count { it.main > 8f }, s.frames.count { it.main > 16f },
                    worst?.main ?: 0f, worst?.input ?: 0f, worst?.anim ?: 0f, worst?.layout ?: 0f, worst?.draw ?: 0f, late))
                // Each slow frame in order (main ms: layout+draw), so a spike can be placed in the animation.
                val spikes = s.frames.withIndex().filter { it.value.main > 8f || it.value.unknown > 8f }
                if (spikes.isNotEmpty()) out.append("    frames: " + spikes.joinToString("  ") {
                    "#${it.index}:%.0f(a%.0f l%.0f d%.0f u%.0f)".format(it.value.main, it.value.anim, it.value.layout, it.value.draw, it.value.unknown)
                } + "\n")
                for (m in s.slow) out.append("    msg $m\n")
            }
        }
        val text = out.toString()
        for (line in text.lines()) Log.i(TAG, line)
        try { File(a.getExternalFilesDir(null), "tour.txt").writeText(text) } catch (e: Exception) {}
        Log.i(TAG, "tour done")
        thread?.quitSafely()
    }

    private var gcAt: Triple<String, Long, Long>? = null
    private fun gcCount() = android.os.Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull() ?: 0L
    private fun gcMs() = android.os.Debug.getRuntimeStat("art.gc.blocking-gc-time")?.toLongOrNull() ?: 0L

    /** One step: [name] while [act] runs and for [ms] after. */
    private class Step(val name: String, val ms: Long, val act: (MainActivity) -> Unit)

    /** With [trace], each step's methods are sampled every 1 ms into files/trace/NN.trace (CI's tour_trace). */
    private var traceDir: File? = null
    private var tracing = false
    private fun traceStop() { if (tracing) { tracing = false; try { android.os.Debug.stopMethodTracing() } catch (e: Exception) {} } }
    private fun traceStart(n: Int, name: String) {
        val dir = traceDir ?: return
        try {
            android.os.Debug.startMethodTracingSampling(File(dir, "%02d.trace".format(n)).path, 32 shl 20, 1000)
            File(dir, "steps.txt").appendText("%02d\t%s\n".format(n, name))
            tracing = true
        } catch (e: Exception) { Log.w(TAG, "trace: $e") }
    }

    fun run(a: MainActivity, trace: Boolean = false, home: () -> HomeScreen) {
        if (trace) traceDir = File(a.filesDir, "trace").also { it.deleteRecursively(); it.mkdirs() }
        listen(a)
        fun top() = a.top()
        fun folder() = top() as? FolderScreen
        val open = 1700L
        val shut = 1500L
        fun back(name: String) = Step("close $name", shut) { it.demoBack() }
        val steps = mutableListOf<Step>()
        fun both(name: String, act: (MainActivity) -> Unit) { steps += Step("open $name", open, act); steps += back(name) }
        steps += Step("-", 2500L) { home() }
        both("phone") { (top() as? HomeScreen)?.demoPhone() }
        both("kind photos") { (top() as? HomeScreen)?.demoKind(Kind.PHOTO) }
        both("kind documents") { (top() as? HomeScreen)?.demoKind(Kind.DOC) }
        both("recent") { (top() as? HomeScreen)?.demoRecent() }
        both("room") { (top() as? HomeScreen)?.demoRoom() }
        both("tidy") { (top() as? HomeScreen)?.demoTidy() }
        both("trash") { MadeUp.trashSome(); (top() as? HomeScreen)?.demoTrash() }
        both("search") { (top() as? HomeScreen)?.demoSearch("") }
        both("home menu") { (top() as? HomeScreen)?.demoMenu() }
        both("settings") { it.push(SettingsScreen(it)) }
        // Into the phone, then folder in folder, files of each kind, and back out.
        steps += Step("open phone again", open) { (top() as? HomeScreen)?.demoPhone() }
        both("folder DCIM") { folder()?.demoOpen("DCIM") }
        steps += Step("open DCIM", open) { folder()?.demoOpen("DCIM") }
        steps += Step("open Camera", open) { folder()?.demoOpen("Camera") }
        both("photo") { folder()?.demoTap("IMG_20261030_093344.jpg") }
        both("video") { folder()?.demoTap("VID_20261126_173012.mp4") }
        both("place sheet") { folder()?.demoPlace(true, null, "IMG_20261030_093344.jpg") }
        steps += Step("-", 400L) { it.demoBack() }
        both("details") { folder()?.demoDetails("IMG_20261030_093344.jpg") }
        both("file menu") { folder()?.demoHold("IMG_20261030_093344.jpg") }
        both("folder menu") { folder()?.demoMenu() }
        steps += back("Camera")
        steps += back("DCIM")
        steps += Step("open Download", open) { folder()?.demoOpen("Download") }
        both("pdf") { folder()?.demoTap("Lease 2026 signed.pdf") }
        both("zip") { folder()?.demoTap("Holiday photos.zip") }
        both("text") { folder()?.demoTap("Recipe - lemon tart.txt") }
        steps += back("Download")
        steps += back("phone again")
        var i = 0
        val h = Handler(Looper.getMainLooper())
        fun next() {
            traceStop()
            if (i >= steps.size) { report(a); return }
            val s = steps[i++]
            if (s.name != "-") traceStart(i, s.name)
            // Garbage collection the step waited on (the debug build makes plenty): said apart from Crate's own time.
            gcAt?.let { (name, n0, t0) -> val n = gcCount() - n0; val t = gcMs() - t0; if (n > 0) synchronized(lock) { stat(name).slow.add("gc: $n, $t ms blocking") } }
            gcAt = Triple(s.name, gcCount(), gcMs())
            step = s.name
            try { s.act(a) } catch (e: Exception) { Log.w(TAG, "step ${s.name}: $e") }
            h.postDelayed({ next() }, s.ms)
        }
        next()
    }
}
