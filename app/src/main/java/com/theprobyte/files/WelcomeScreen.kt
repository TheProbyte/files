package com.theprobyte.files

import android.annotation.SuppressLint
import android.view.Gravity
import android.widget.LinearLayout

/**
 * The first open: what Crate is, and one plain line on why it asks to see every file. The button opens
 * Android's own page for it; back from there, Crate opens into home.
 */
@SuppressLint("ViewConstructor")
class WelcomeScreen(host: MainActivity) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private var done = false

    override val way: Way get() = Way.FADE

    init {
        val col = page.content
        col.setPadding((26 * d).toInt(), 0, (26 * d).toInt(), (18 * d).toInt())
        col.addView(GlyphView(context, Glyphs.G.CRATE, Retro.MUSTARD), LinearLayout.LayoutParams((64 * d).toInt(), (64 * d).toInt()).apply { bottomMargin = (22 * d).toInt() })
        col.addView(Ui.text(context, "Crate", 48f, Fonts.displayBig), Ui.lp())
        col.addView(Ui.text(context, "Every file on your phone, in Bloom's colours.", 17f, Fonts.body, Retro.INK), Ui.lp(top = (6 * d).toInt()))
        col.addView(Ui.text(context, "To sort, move and tidy them, Crate needs to see all of them. Android calls this All files access.",
            15f, Fonts.body, Retro.DIM).apply { setLineSpacing(0f, 1.25f) }, Ui.lp(top = (18 * d).toInt()))
        val safe = Ui.hbox(context)
        safe.gravity = Gravity.TOP
        safe.addView(GlyphView(context, Glyphs.G.LOCK, Retro.TEAL), LinearLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt()).apply { rightMargin = (10 * d).toInt(); topMargin = (1 * d).toInt() })
        safe.addView(Ui.text(context, "Crate never sends a file anywhere by itself. It goes online only for its own updates, and Google Drive if you sign in.", 15f, Fonts.body, Retro.DIM).apply { setLineSpacing(0f, 1.25f) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        col.addView(safe, Ui.lp(top = (14 * d).toInt()))

        page.dock.addView(Ui.button(context, "Allow all files access", filled = true, glyph = Glyphs.G.FOLDER) { Access.ask(host) }, Ui.lp(h = (54 * d).toInt()))
        page.dock.addView(Ui.text(context, "Android opens its page for Crate: turn on the switch, then come back", 12.5f, Fonts.body, Retro.FAINT).apply { gravity = Gravity.CENTER },
            Ui.lp(top = (10 * d).toInt(), bottom = (8 * d).toInt()))
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        Motion.enter((0 until col.childCount).map { col.getChildAt(it) }, step = 60L, startDelay = 120L)
    }

    /** Allowed in Android's settings: home develops in its place. */
    fun allowed() {
        if (done) return
        done = true
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        val home = HomeScreen(host)
        host.replaceAll(home)
        Motion.develop(home)
    }
}
