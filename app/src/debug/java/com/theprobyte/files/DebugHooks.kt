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
        // Screenshots never look for updates (a "new version" pill would sit over them).
        CrateApp.prefs(a).autoCheckUpdates = false
        MadeUp.layOut(a)
        go(a, shot)
    }

    private fun home(a: MainActivity): HomeScreen {
        a.hideKeyboard()
        a.undo.dismiss()
        val h = HomeScreen(a)
        a.replaceAll(h)
        return h
    }

    /** Another app handing Crate a file: a link only that app could read (so it's copied), or a PDF on the phone. */
    private fun outside(a: MainActivity, shot: String) {
        home(a)
        val root = Folders.root
        val (uri, type) = when (shot) {
            "outside_pdf" -> android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/Lease 2026 signed.pdf") to "application/pdf"
            "outside_zip" -> FileShare.uriOf(java.io.File(root, "Download/Holiday photos.zip")) to "application/zip"
            else -> FileShare.uriOf(java.io.File(root, "DCIM/Camera/IMG_20261030_093344.jpg")) to "image/jpeg"
        }
        a.window.decorView.postDelayed({
            // Crate can pass on its own links, not Android's storage page's (that one is found by its path, never read through).
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).setClass(a, ViewActivity::class.java)
            if (uri.authority == FileShare.AUTHORITY) i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            a.startActivity(i.putExtra("shot", shot)
                .putExtra(Intent.EXTRA_REFERRER, android.net.Uri.parse("android-app://com.android.chrome")))
        }, 600)
    }

    private fun go(a: MainActivity, shot: String) {
        val p = CrateApp.prefs(a)
        // Colours from a made-up wallpaper (a blue sea) for "wall" only; Bloom's for the rest.
        val wall = shot == "wall" || shot == "wall_look"
        p.wallColors = wall
        if (wall) p.wallPhotoColors = intArrayOf(0xFF4F8FD6.toInt(), 0xFF5CC8B4.toInt(), 0xFFE9A35B.toInt(), 0xFFB9C96A.toInt(), 0xFFD9584A.toInt())
        Retro.applyRing(if (wall) p.wallPhotoColors else null)
        Smoothness.set(a, false)
        // Folders as they first are: lines, by name, hidden files tucked away (the grid shot asks for its own).
        p.grid = shot == "camera_grid"
        p.sort = Order.NAME
        p.showHidden = false
        val root = Folders.root
        Carry.stop()
        Music.stop()
        Jobs.demoSlow = 0L
        p.places = emptyList()
        p.sortAll(Order.NAME)
        p.saidSort = true
        // Android's own question about notifications would sit over the picture.
        p.askedNotify = true
        // A made-up Google Drive for its own shots (nothing is asked of Google); signed out for the rest.
        Drive.demo = shot.startsWith("gdrive") || shot == "settings_drive"
        TidyScreen.demoNothing = shot == "tidy_alltidy"
        // A phone that's nearly full, for the brick in home's sky and along Room's surface.
        Fill.demoFull = shot.endsWith("_full")
        // Two folders pinned to home, as a person might.
        p.pinned = listOf(java.io.File(root, "Documents/Taxes 2025").path, java.io.File(root, "DCIM/Camera").path)
        fun folder(path: String): FolderScreen {
            home(a)
            val f = FolderScreen(a, if (path.isEmpty()) root else java.io.File(root, path))
            a.push(f, slide = false)
            return f
        }
        when (shot) {
            // The real first open: whatever Crate shows by itself (the welcome, before All files access).
            "first_open" -> {}
            // Every kind of thing opened and closed in turn, the main thread timed throughout (Tour.kt).
            "tour" -> Tour.run(a) { home(a) }
            "tour_trace" -> Tour.run(a, trace = true) { home(a) }
            "welcome" -> { a.hideKeyboard(); a.replaceAll(WelcomeScreen(a)) }
            "home", "wall", "home_full" -> home(a)
            // Android's "View downloads" (screens.sh sends it with this shot): home first, then Download over it.
            "view_downloads" -> home(a)
            // "Open with" Crate from another app (as if from Chrome): the viewer, and what it shows.
            "outside_photo", "outside_more", "outside_details", "outside_pdf", "outside_zip" ->
                if (a is ViewActivity) when (shot) {
                    "outside_more" -> a.window.decorView.postDelayed({ (a.top() as? PreviewScreen)?.demoMore() }, 2500)
                    "outside_details" -> a.window.decorView.postDelayed({ (a.top() as? PreviewScreen)?.demoDetails() }, 2500)
                    else -> {}
                } else outside(a, shot)
            "menu" -> { val h = home(a); h.postDelayed({ h.demoMenu() }, 600) }
            "settings" -> { home(a); a.push(SettingsScreen(a), slide = false) }
            "settings_search" -> { home(a); val s = SettingsScreen(a); a.push(s, slide = false); s.postDelayed({ s.demoSearch("colour") }, 400) }
            "settings_look", "wall_look" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.LOOK), slide = false) }
            "settings_feel" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.FEEL), slide = false) }
            "settings_updates" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.UPDATES), slide = false) }
            "settings_help" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.HELP), slide = false) }
            "recent" -> { val h = home(a); h.postDelayed({ h.demoRecent() }, 700) }
            "recent_menu" -> { val h = home(a); h.postDelayed({ h.demoRecent(); h.postDelayed({ (a.top() as? FolderScreen)?.demoMenu() }, 1200) }, 700) }
            // Recent (and all the photos) held still part way back into home.
            "recent_back_30", "recent_back_12", "recent_back_3" -> { val h = home(a); h.postDelayed({ h.demoRecent(); h.postDelayed({ (a.top() as? GrowScreen)?.demoPart(shot.substringAfterLast('_').toInt() / 100f) }, 1500) }, 700) }
            "photos_back_12" -> { val h = home(a); h.postDelayed({ h.demoKind(Kind.PHOTO); h.postDelayed({ (a.top() as? GrowScreen)?.demoPart(0.12f) }, 1500) }, 700) }
            "photos" -> { val h = home(a); h.postDelayed({ h.demoKind(Kind.PHOTO) }, 700) }
            "documents" -> { val h = home(a); h.postDelayed({ h.demoKind(Kind.DOC) }, 700) }
            "picking" -> { val f = folder("Download"); f.postDelayed({ f.demoPick("Boarding pass LIS-AMS.pdf", "Concert tickets.pdf", "Lease 2026 signed.pdf") }, 900) }
            "carrying" -> { Carry.start(listOf(java.io.File(root, "Download/Concert tickets.pdf"), java.io.File(root, "Download/Lease 2026 signed.pdf")), move = false); folder("Documents") }
            // The sheet that asks where: its places (two used lately), then looking inside one.
            "place", "place_in" -> {
                p.places = listOf(java.io.File(root, "Documents/Taxes 2025").path, java.io.File(root, "Music/Podcasts").path)
                val f = folder("Download")
                f.postDelayed({ f.demoPlace(shot == "place", if (shot == "place_in") java.io.File(root, "Documents") else null, "Concert tickets.pdf", "Lease 2026 signed.pdf") }, 900)
            }
            // A name already taken there: what to do about it.
            "clash" -> { val f = folder("Download"); f.postDelayed({ Jobs.send(a, listOf(java.io.File(root, "Download/Lease 2026 signed.pdf")), java.io.File(root, "Documents"), move = false) {} }, 900) }
            // Dragged: two files held over a folder.
            "dragging" -> { val f = folder("Documents"); f.postDelayed({ f.demoDrag("Taxes 2025", "Budget.csv", "Ideas.md") }, 900) }
            // Carried out to home; and moved somewhere else, with Show beside Undo.
            "home_carry" -> { Carry.start(listOf(java.io.File(root, "Download/Concert tickets.pdf"), java.io.File(root, "Download/Lease 2026 signed.pdf")), move = true); home(a) }
            "moved_show", "moved_shown" -> {
                val f = folder("Download")
                f.postDelayed({ Jobs.send(a, listOf(java.io.File(root, "Download/Recipe - lemon tart.txt")), java.io.File(root, "Documents/Taxes 2025"), move = false) {} }, 900)
                if (shot == "moved_shown") f.postDelayed({ a.showIn(java.io.File(root, "Documents/Taxes 2025"), java.io.File(root, "Documents/Taxes 2025/Recipe - lemon tart.txt").path) }, 2200)
            }
            // A long copy (slowed): its line, how long's left and Stop; then stopped.
            "copy_going" -> { Jobs.demoSlow = 12L; val f = folder("Music"); f.postDelayed({ Jobs.send(a, listOf(java.io.File(root, "Music/Sunday rehearsal.wav")), java.io.File(root, "Documents"), move = false) {} }, 600) }
            "copy_stop" -> { home(a); Jobs.stop() }
            "copied" -> { Carry.start(listOf(java.io.File(root, "Download/Recipe - lemon tart.txt")), move = false); val f = folder("Documents"); f.postDelayed({ f.demoPut() }, 900) }
            "trash" -> { MadeUp.trashSome(); val h = home(a); h.postDelayed({ h.demoTrash() }, 600) }
            "trash_loading" -> { MadeUp.trashSome(); home(a); val t = TrashScreen(a, null); a.push(t, slide = false); t.postDelayed({ t.demoWaiting() }, 900) }
            "scroll_bar" -> { val f = folder("Documents/Receipts"); f.postDelayed({ f.demoScrollBar() }, 1500) }
            "trash_menu" -> { MadeUp.trashSome(); home(a); val t = TrashScreen(a, null); a.push(t, slide = false); t.postDelayed({ t.demoMenu() }, 1000) }
            "zip_menu" -> { val f = folder("Download"); f.postDelayed({ f.demoTap("Holiday photos.zip") }, 1200) }
            "zip_inside" -> { val f = folder("Download"); f.postDelayed({ f.demoTap("Holiday photos.zip"); f.postDelayed({ (a.top() as? ZipScreen)?.demoTap("Beach") }, 1500) }, 900) }
            "zip_photo" -> { val f = folder("Download"); f.postDelayed({ f.demoTap("Holiday photos.zip"); f.postDelayed({ (a.top() as? ZipScreen)?.demoTap("Beach"); f.postDelayed({ (a.top() as? ZipScreen)?.demoTap("IMG_20260812_102412.jpg") }, 1200) }, 1200) }, 700) }
            "unzipped" -> { val f = folder("Download"); f.postDelayed({ f.demoUnzip("Holiday photos.zip") }, 900) }
            "search" -> { val h = home(a); h.postDelayed({ h.demoSearch("") }, 600) }
            "search_results" -> { val h = home(a); h.postDelayed({ h.demoSearch("2026") }, 600) }
            "search_none" -> { val h = home(a); h.postDelayed({ h.demoSearch("passport") }, 600) }
            // Narrowed by kind and size with nothing typed; and the kinds to choose from.
            "search_filter", "search_kinds" -> { val h = home(a); h.postDelayed({ h.demoSearch(""); h.postDelayed({ (a.top() as? SearchScreen)?.demoNarrow(Kind.VIDEO, 4, shot == "search_kinds") }, 900) }, 600) }
            // A folder with an order of its own, and a file pinned beside a folder.
            "own_sort" -> { p.setSort(java.io.File(root, "Documents").path, Order.BIGGEST); val f = folder("Documents"); f.postDelayed({ f.demoMenu() }, 900) }
            "home_pinned" -> { p.pinned = listOf(java.io.File(root, "Documents/Taxes 2025").path, java.io.File(root, "Download/Boarding pass LIS-AMS.pdf").path); home(a) }
            "folder_search" -> { val f = folder("Documents"); f.postDelayed({ f.demoSearch("tax") }, 900) }
            "photo" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("IMG_20261030_093344.jpg") }, 1200) }
            "photo_more" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("IMG_20261030_093344.jpg"); f.postDelayed({ (a.top() as? PreviewScreen)?.demoMore() }, 1500) }, 1200) }
            "video" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("VID_20261126_173012.mp4"); f.postDelayed({ (a.top() as? VideoScreen)?.demoPaused(2400) }, 2600) }, 1200) }
            "video_swipe" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("VID_20261126_173012.mp4"); f.postDelayed({ (a.top() as? VideoScreen)?.demoSwipe(back = true) }, 2400) }, 1200) }
            "video_playing" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("VID_20261126_173012.mp4") }, 1200) }
            "photo_hold" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("IMG_20261030_093344.jpg"); f.postDelayed({ (a.top() as? PreviewScreen)?.demoDetails() }, 1500) }, 1200) }
            "photo_next" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("IMG_20261030_093344.jpg"); f.postDelayed({ (a.top() as? PreviewScreen)?.demoNext() }, 1500) }, 1200) }
            "pdf" -> { val f = folder("Download"); f.postDelayed({ f.demoTap("Lease 2026 signed.pdf") }, 1200) }
            // Cropping a photo; a text file's words being changed.
            "crop" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("IMG_20261030_093344.jpg"); f.postDelayed({ (a.top() as? PreviewScreen)?.demoCrop() }, 1500) }, 1200) }
            "text_edit" -> { val f = folder("Documents"); f.postDelayed({ f.demoTap("Ideas.md"); f.postDelayed({ (a.top() as? PreviewScreen)?.demoWords() }, 1500) }, 1200) }
            // Really saved: a turned crop beside its photo, and a text file with a line more.
            "cropped" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoTap("IMG_20261030_093344.jpg"); f.postDelayed({ (a.top() as? PreviewScreen)?.demoCropped() }, 1200) }, 900) }
            "text_saved" -> { val f = folder("Documents"); f.postDelayed({ f.demoTap("Ideas.md"); f.postDelayed({ (a.top() as? PreviewScreen)?.demoWrote("- Songs that play in it\n") }, 1200) }, 900) }
            // Music: one with a cover, one without (really playing), and home's row for it.
            "music" -> { MadeUp.tunes(); val f = folder("Music"); f.postDelayed({ f.demoTap("Tide song.wav"); f.postDelayed({ MadeUp.sleeve(a) }, 1200) }, 1200) }
            "music_plain" -> { MadeUp.tunes(); val f = folder("Music"); f.postDelayed({ f.demoTap("Tide song.wav") }, 1200) }
            // Does the song move on? Crate's player and a bare one of Android's side by side (CrateMusic in log.txt).
            "music_check" -> {
                MadeUp.tunes()
                val f = folder("Music")
                f.postDelayed({ f.demoTap("Tide song.wav") }, 900)
                val bare = android.media.MediaPlayer()
                bare.setDataSource(java.io.File(root, "Music/Slow tide.wav").path)
                bare.prepare(); bare.start()
                for (i in 1..9) f.postDelayed({
                    android.util.Log.i("CrateMusic", "com.theprobyte.files at ${i * 700} ms: Crate ${Music.position()} of ${Music.lengthMs} playing ${Music.playing}, page ${(a.top() as? MusicScreen)?.demoSaid()}, bare ${bare.currentPosition} playing ${bare.isPlaying}")
                    if (i == 9) bare.release()
                }, i * 700L)
            }
            "music_cant" -> { val f = folder("Music"); f.postDelayed({ f.demoTap("Night drive.mp3") }, 1200) }
            "home_music" -> { MadeUp.tunes(); home(a); MadeUp.sleeve(a) }
            // Saved from another app's share menu: where to, then saved.
            "save", "saved", "save_words" -> if (a is SaveActivity) {
                if (shot == "saved") a.window.decorView.postDelayed({ a.demoSave(java.io.File(root, "Documents")) }, 1500)
            } else {
                home(a)
                a.window.decorView.postDelayed({
                    val i = if (shot == "save_words") Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Lemon tart: 4 lemons, 5 eggs, 200 g sugar\nBake at 160")
                    else {
                        val us = arrayListOf(FileShare.uriOf(java.io.File(root, "DCIM/Camera/IMG_20261030_093344.jpg")), FileShare.uriOf(java.io.File(root, "Download/Concert tickets.pdf")))
                        Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, us)
                    }
                    a.startActivity(i.setClass(a, SaveActivity::class.java).putExtra("shot", shot))
                }, 600)
            }
            "text" -> { val f = folder("Documents"); f.postDelayed({ f.demoTap("Budget.csv") }, 1200) }
            "settings_drive" -> { home(a); a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, SettingsPage.DRIVE), slide = false) }
            "gdrive_home" -> home(a)
            "gdrive" -> { home(a); a.push(DriveScreen(a, from = null), slide = false) }
            "gdrive_folder" -> { home(a); val s = DriveScreen(a, from = null); a.push(s, slide = false); s.whenLoaded({ s.postDelayed({ s.demoTap("Work") }, 400) }) }
            "gdrive_menu" -> { home(a); val s = DriveScreen(a, from = null); a.push(s, slide = false); s.whenLoaded({ s.postDelayed({ s.demoHold("Lease.pdf") }, 500) }) }
            "gdrive_carry" -> { val f = folder("Download"); f.postDelayed({ f.demoToDrive("Holiday photos.zip", "pixel-factory-image.zip") }, 900) }
            "drive_home" -> { Folders.findDrives(a); Folders.drives.firstOrNull()?.let { MadeUp.onDrive(it.dir) }; home(a) }
            // Backing up to it: the sheet, then done; and the phone's photos with the card's among them.
            "backup", "backed_up" -> {
                Folders.findDrives(a)
                Folders.drives.firstOrNull()?.let { dr ->
                    MadeUp.onDrive(dr.dir)
                    home(a)
                    val f = FolderScreen(a, dr.dir); a.push(f, slide = false)
                    f.postDelayed({ if (shot == "backup") a.showSheet(BackupSheet(a, dr)) else Jobs.backup(a, dr, listOf(java.io.File(root, "DCIM"), java.io.File(root, "Pictures"))) }, 900)
                }
            }
            "drive_place" -> { Folders.findDrives(a); val f = folder("Download"); f.postDelayed({ f.demoPlace(true, null, "Concert tickets.pdf") }, 900) }
            "drive_photos" -> { Folders.findDrives(a); home(a); a.push(FolderScreen(a, root, kind = Kind.PHOTO), slide = false) }
            "drive" -> {
                Folders.findDrives(a)
                val dr = Folders.drives.firstOrNull()
                if (dr == null) a.note("No drive plugged in") else {
                    MadeUp.onDrive(dr.dir)
                    home(a)
                    a.push(FolderScreen(a, dr.dir), slide = false)
                }
            }
            "show_in" -> { val f = folder("DCIM/Camera"); f.focus = java.io.File(root, "DCIM/Camera/IMG_20261030_093344.jpg").path }
            "apps", "apps_ask", "apps_menu" -> {
                val h = home(a)
                h.postDelayed({ h.demoRoom(); h.postDelayed({
                    (a.top() as? RoomScreen)?.demoApps()
                    h.postDelayed({
                        val s = a.top() as? AppsScreen
                        s?.demo(madeUpApps(), usage = shot != "apps_ask")
                        if (shot == "apps_menu") h.postDelayed({ s?.demoMenu() }, 900)
                    }, 200)
                }, 1400) }, 600)
            }
            "tidy" -> { val h = home(a); h.postDelayed({ h.demoTidy() }, 600) }
            "tidy_alltidy" -> { val h = home(a); h.postDelayed({ h.demoTidy() }, 600) }
            "tidy_end" -> { val h = home(a); h.postDelayed({ h.demoTidy(); h.postDelayed({ (a.top() as? TidyScreen)?.demoEnd() }, 3000) }, 600) }
            "tidy_copies", "tidy_chat", "tidy_shots", "tidy_lines", "tidy_bursts", "tidy_look", "tidy_toss", "tidy_view", "tidy_swipe", "tidy_swipe_end", "tidy_one", "tidy_swipe_tall", "tidy_keep" -> {
                val h = home(a)
                h.postDelayed({ h.demoTidy(); h.postDelayed({
                    val ch = when (shot) {
                        "tidy_chat" -> Tidy.Chore.CHAT; "tidy_shots", "tidy_swipe_tall", "tidy_keep" -> Tidy.Chore.SCREENSHOTS; "tidy_bursts" -> Tidy.Chore.BURSTS
                        else -> Tidy.Chore.DUPLICATES
                    }
                    (a.top() as? TidyScreen)?.demoOpen(ch)
                    h.postDelayed({
                        val r = a.top() as? TidyReview
                        when (shot) {
                            "tidy_shots" -> r?.demoToggle(1)
                            "tidy_lines" -> r?.demoLines()
                            "tidy_bursts" -> r?.demoTrashAll()
                            "tidy_look" -> r?.demoLook(1)
                            "tidy_toss" -> r?.demoToss()
                            "tidy_view" -> r?.demoView()
                            "tidy_one" -> r?.demoOneByOne()
                            "tidy_keep" -> r?.demoKeepAll()
                            "tidy_swipe", "tidy_swipe_end", "tidy_swipe_tall" -> {
                                r?.demoOneByOne()
                                h.postDelayed({
                                    val sw = a.top() as? TidySwipe
                                    when (shot) { "tidy_swipe" -> sw?.demoDrag(-0.24f); "tidy_swipe_tall" -> sw?.demoDrag(0.08f); else -> sw?.demoAll() }
                                }, 1400)
                            }
                        }
                    }, 1600)
                }, 1200) }, 600)
            }
            "trash_empty" -> { val h = home(a); h.postDelayed({ h.demoTrash() }, 600) }
            "room", "room_full" -> { val h = home(a); h.postDelayed({ h.demoRoom() }, 600) }
            "details" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoDetails("IMG_20261030_093344.jpg") }, 900) }
            "pick_more" -> { val f = folder("Download"); f.postDelayed({ f.demoPickMore("Lease 2026 signed.pdf") }, 900) }
            "dates" -> { val pr = CrateApp.prefs(a); pr.dates = true; val f = folder("Download"); f.postDelayed({ pr.dates = false }, 3000) }
            "pinch_half" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoPinch(0.5f, 0L, letGo = false) }, 1200) }
            "pinch_grid" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoPinch(1f, 0L, letGo = true) }, 1200) }
            "pinch_run" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoPinch(1f, 600L, letGo = true) }, 1500) }
            "sort_flip" -> { val f = folder("Download"); f.postDelayed({ f.demoSortFlip() }, 900) }
            "rename_many" -> { val f = folder("DCIM/Camera"); f.postDelayed({ f.demoRenameMany(4) }, 900) }
            "pick_own" -> { val f = folder(""); f.postDelayed({ f.demoPick("Alarms") }, 900) }
            "picking_bin" -> { val f = folder("Download"); f.postDelayed({ f.demoPick("Holiday photos.zip", "pixel-factory-image.zip") }, 900) }
            "phone" -> { val h = home(a); h.postDelayed({ h.demoPhone() }, 500) }
            "downloads" -> folder("Download")
            "camera_grid" -> folder("DCIM/Camera")
            "folder_menu" -> { val f = folder("Download"); f.postDelayed({ f.demoMenu() }, 900) }
            "file_menu" -> { val f = folder("Download"); f.postDelayed({ f.demoHold("Lease 2026 signed.pdf") }, 1200) }
            "trail" -> { val f = folder("Documents/Taxes 2025"); f.postDelayed({ f.demoTrail() }, 900) }
            "new_folder" -> { val f = folder("Documents"); f.postDelayed({ f.demoNewFolder() }, 900) }
            "empty" -> folder("Documents/Notes export")
            "nested" -> { val f = folder(""); f.postDelayed({ f.demoOpen("Documents") }, 1200) }
            else -> a.note("No screen called $shot")
        }
    }

    /** Made-up apps for the Apps screen: what it would show for a phone with a few of your own. */
    private fun madeUpApps(): List<AppInfo> {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val mb = 1_000_000L
        // Each borrows an icon from one of the emulator's own apps, so marks show (the last ones have none: letters).
        fun app(label: String, pkg: String?, app: Long, data: Long, used: Double, installed: Double) =
            AppInfo(pkg ?: "demo.${label.lowercase().replace(' ', '.')}", label, app * mb, data * mb, data * mb / 5,
                if (used < 0) 0L else now - (used * day).toLong(), now - (installed * day).toLong())
        return listOf(
            app("Trail Run", "com.android.camera2", 182, 2410, 0.2, 400.0), app("Pocket Chess", "com.android.deskclock", 96, 38, 3.0, 220.0),
            app("Photo Lab", "com.android.gallery3d", 240, 1320, 130.0, 500.0), app("Language Club", "com.android.contacts", 156, 890, 1.0, 90.0),
            app("Old Racing Game", "com.android.dialer", 1830, 420, -1.0, 900.0), app("Weather", "com.android.calendar", 44, 61, 0.5, 700.0),
            app("Budget", "com.android.settings", 38, 12, 9.0, 300.0), app("Podcasts", "com.android.documentsui", 72, 3100, 2.0, 650.0),
            app("Recipes", null, 64, 210, 210.0, 420.0), app("Night Sky", null, 118, 95, 46.0, 380.0))
    }
}
