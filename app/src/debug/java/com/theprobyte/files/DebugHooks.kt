package com.theprobyte.files

import android.content.Intent

/**
 * Debug builds only (never in what's installed from Releases): CI opens each screen with
 * `am start ... --es shot <name>` and takes a screenshot, so every build can be looked at before it
 * reaches the phone.
 */
object DebugHooks {
    fun handle(a: MainActivity, i: Intent?) {
        val shot = i?.getStringExtra("shot") ?: return
        i.removeExtra("shot")
        // The CI emulator's software graphics stop dead on the eased many-step fade: a plain one for screenshots.
        Ease.simple = true
        go(a, shot)
    }

    private fun home(a: MainActivity): HomeScreen {
        a.hideKeyboard()
        a.undo.dismiss()
        val h = HomeScreen(a)
        a.replaceAll(h)
        return h
    }

    private fun go(a: MainActivity, shot: String) {
        val p = CrateApp.prefs(a)
        // Colours from a made-up wallpaper (a blue sea) for "wall" only; Bloom's for the rest.
        val wall = shot == "wall" || shot == "wall_look"
        p.wallColors = wall
        if (wall) p.wallPhotoColors = intArrayOf(0xFF4F8FD6.toInt(), 0xFF5CC8B4.toInt(), 0xFFE9A35B.toInt(), 0xFFB9C96A.toInt(), 0xFFD9584A.toInt())
        Retro.applyRing(if (wall) p.wallPhotoColors else null)
        Smoothness.set(a, false)
        when (shot) {
            "welcome" -> { a.hideKeyboard(); a.replaceAll(WelcomeScreen(a)) }
            "home", "wall" -> home(a)
            "menu" -> { val h = home(a); h.postDelayed({ h.demoMenu() }, 600) }
            "settings" -> { home(a); a.push(SettingsScreen(a), slide = false) }
            "settings_search" -> { home(a); val s = SettingsScreen(a); a.push(s, slide = false); s.postDelayed({ s.demoSearch("colour") }, 400) }
            "settings_look", "wall_look" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.LOOK), slide = false) }
            "settings_feel" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.FEEL), slide = false) }
            "settings_updates" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.UPDATES), slide = false) }
            "settings_help" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.HELP), slide = false) }
            else -> a.note("No screen called $shot")
        }
    }
}
