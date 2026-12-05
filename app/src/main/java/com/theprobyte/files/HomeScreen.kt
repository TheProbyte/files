package com.theprobyte.files

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Home, laid out like Notes' board: the title low, so what you reach for is in thumb reach; how much room
 * the phone has; and the dock (the menu on the left).
 */
@SuppressLint("ViewConstructor")
class HomeScreen(host: MainActivity) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val title = Ui.title(context, "Crate", 40f)
    private val sub = Ui.text(context, "", 14f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val roomCard = RoomCard(context)
    private val menuButton = RoundButton(context, Glyphs.G.MENU) { openMenu() }.apply { size = 56 }
    private var menu: MenuPop? = null

    override val way: Way get() = Way.FADE

    init {
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        val col = page.content
        col.setPadding((14 * d).toInt(), (30 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((8 * d).toInt(), 0, (8 * d).toInt(), (18 * d).toInt())
        head.addView(title, Ui.lp())
        head.addView(sub, Ui.lp(top = (2 * d).toInt()))
        col.addView(head, Ui.lp())
        col.addView(roomCard, Ui.lp())

        val row = FrameLayout(context)
        row.minimumHeight = (66 * d).toInt()
        row.addView(menuButton, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        page.dock.addView(row, Ui.lp())
        Hold.attach(menuButton) { _, _ -> Buzz.buzz(menuButton, Buzz.Kind.LONG); openMenu() }
        refresh()
        Motion.enter(listOf(head, roomCard), step = 50L)
    }

    override fun onShown() = refresh()

    private fun refresh() {
        val r = Room.now()
        sub.text = "${Sizes.words(r.free)} free of ${Sizes.words(r.total)}"
        roomCard.show(r)
    }

    /** The menu: Settings for now, as a round button across the top. */
    private fun openMenu(): MenuPop? {
        if (menu != null) return null
        lateinit var m: MenuPop
        m = MenuPop(context, menuButton, emptyList(), { host.note(it) }, {
            if (menu === m) { menu = null; Motion.blurBehind(page, false) }
        }, listOf(MenuPop.Row("Settings", Glyphs.G.GEAR, Retro.ORANGE) { host.push(SettingsScreen(host)) }))
        menu = m
        Motion.blurBehind(page, true)
        m.open(this)
        return m
    }

    override fun onBack(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        return false
    }

    // For screenshots (debug builds only).
    fun demoMenu() { openMenu() }
}

/** How full the phone is: a ring that fills to it, what's free in big type, and what's used under it. */
@SuppressLint("ViewConstructor")
class RoomCard(ctx: android.content.Context) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val ring = RingView(ctx).apply { stroke = 5f; color = Retro.TEAL }
    private val big = Ui.text(ctx, "", 26f, Fonts.display, Retro.INK).apply { fontFeatureSettings = "tnum" }
    private val small = Ui.text(ctx, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val fill = Motion.text(0f)
    private var run: Motion.Runner? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Glass(24 * d, d)
        setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
        addView(ring, LayoutParams((58 * d).toInt(), (58 * d).toInt()))
        val words = Ui.vbox(ctx)
        words.addView(Ui.label(ctx, "Phone storage"))
        words.addView(big, Ui.lp(top = (2 * d).toInt()))
        words.addView(small)
        addView(words, LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (16 * d).toInt() })
    }

    fun show(r: Room) {
        big.text = "${Sizes.words(r.free)} free"
        small.text = "${Sizes.words(r.used)} used of ${Sizes.words(r.total)}"
        // Nearly full, the ring turns brick.
        ring.color = if (r.usedK > 0.9f) Retro.BRICK else Retro.TEAL
        fill.to(r.usedK)
        run?.cancel()
        if (!Motion.on) { fill.snap(r.usedK); ring.progress = r.usedK; return }
        run = Motion.run(ring, fill, { k -> ring.progress = k })
    }
}
