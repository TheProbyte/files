# Crate: house rules

Crate is a personal file manager for one person on one Android phone (Pixel, Android 13+), sideloaded. It lives
in TheProbyte/files. It is Bloom's (TheProbyte/kade-launcher), Vault's (TheProbyte/vault) and Notes'
(TheProbyte/notes) sibling: same look, same code habits. Read this before changing anything.

## Build

- GitHub Actions is the only compiler that ships. Every push runs `testReleaseUnitTest` and builds; pushes to
  the default branch are also signed and published as `build-N` (versionCode = run number, versionName `0.1.N`,
  the file `Crate-0.1.N.apk`).
- Gradle never sees the signing key. The `build` job makes an unsigned APK with no secrets; the `release` job
  signs it with `apksigner` (key from repo secrets `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`),
  deletes the key, and publishes with `gh`. Never commit a keystore, never add a fallback key, never add
  signing to Gradle.
- No third-party actions. GitHub's own actions are pinned to commit SHAs (keep the `# vX` comment).
- Every dependency is checked against `gradle/verification-metadata.xml`. After changing dependencies,
  regenerate it: `./gradlew --write-verification-metadata sha256 testReleaseUnitTest assembleRelease assembleDebug`.
  The wrapper is pinned by `distributionSha256Sum`.
- Fonts (Fraunces, Outfit, Space Mono, Righteous, Space Grotesk; all OFL) live in `app/src/main/assets/fonts/`.
- CI boots an emulator and screenshots every screen on every push (job `screens`, artifact `screens`, plus
  `crashes.txt` and `frames.txt`); started by hand (workflow_dispatch) with `shots`, it photographs only those.
  It first shoots the real first open (`first_open`, before All files access), then allows access with `appops`; at the end it plugs in the emulator's virtual SD card (`sm set-virtual-disk`) for `drive_home` and `drive`.
  The hooks live only in `app/src/debug` (`DebugHooks`; `MadeUp` lays out made-up files once: drawn photos, PDFs,
  Crate's own APK, empty big videos); release builds get the no-op in `app/src/release`. Add new screens to
  `.github/screens.sh`. Always start the app with a `shot` there: the hooks switch to the plain fade
  (`Ease.simple`), and the emulator's software graphics crash on the eased one.
- Local check (if an Android SDK is around): `./gradlew testReleaseUnitTest assembleRelease`.

## Code

- Plain Kotlin, one module, package `com.theprobyte.files`. No Jetpack Compose, no AndroidX, no XML layouts.
  No dependencies at all (JUnit and org.json for JVM tests only).
- Custom Views drawn on Canvas. Paints, RectFs and Paths are made once and reused. Redraw only while
  something is moving (`Spring` + `Motion.run`). Use `Motion`'s springs and `Buzz` kinds, never new constants.
- Comments say what the person sees. Text lives inline (no strings.xml beyond what Android reads), in a short,
  warm, plain voice: sentence case, no exclamation marks, numbers as digits. No dialogs: use the undo pill.
- Numbers that change in place use tabular figures (`fontFeatureSettings = "tnum"`). Sizes are written as the
  phone's Settings writes them (`Sizes.words`: 1000s, "2.4 MB").
- Commits: small, one change each, message says what changed for the person using it.

## Rules

- Internet is for updates only (`Updater`: this repo's GitHub releases, asked for and downloaded as Notes does; the
  person chose this). Crate can see every file, so it never sends a file, a name or anything else from the phone,
  and talks to no host but GitHub. Google Drive would need more: that's the person's decision, asked for
  separately, never slipped in.
- All files access (MANAGE_EXTERNAL_STORAGE) is asked for kindly on first open (`WelcomeScreen`, `Access`),
  with a plain line saying why; if it's taken away, Crate goes back to the welcome.
- `allowBackup="false"`. Crash logs (`CrashLog`) hold stack traces only, never file names.
- Other apps get files only through `FileShare`: read only, one file per grant, nothing outside the phone's storage.
  App files go to Android's installer (REQUEST_INSTALL_PACKAGES), which asks before installing anything.
- File pictures (`Thumbs`) are made in memory and never written anywhere.
- Thumb first: everything you press lives in a `Page`'s bottom dock or low on the screen; the top is for reading.
  Destructive things are held (`HoldPill`, `HoldRound`, a held `MenuPop` row) and can be undone with the pill.
  Deleting goes to Crate's trash first (30 days); only the trash deletes for good, and that's held too.

## Where things are

| File | What it does |
|---|---|
| `MainActivity.kt` | The one activity: a stack of `Screen`s on the house springs (`Way`: SLIDE, RISE, FADE; `glass` screens grow over a frosted one), back gestures that follow the finger, the system pickers, `note` (the pill) |
| `CrateApp.kt`, `Prefs.kt` | Start-up, `Buzz` kinds, `CrashLog`, `BuildInfo`; settings (look, vibration, lines or grid, sort, hidden files, pinned folders) |
| `Phone.kt`, `Updater.kt` | `Access` (All files access), `Room` (how full the phone is), `Sizes` (sizes in words), `Updates` (when this version was installed); `Updater` (Notes' own: every few hours while open, or from Settings › Updates, asks GitHub for the newest release, downloads its APK into the cache and installs it with PackageInstaller; `InstallReceiver`; the pill offers a found version; screenshots switch it off) |
| `WelcomeScreen.kt` | First open: what Crate is, why it asks, and the button to Android's page |
| `HomeScreen.kt`, `Library.kt` | Home, low like Notes' board: reading at the top (name, room left, a ring), then, nearest the thumb last, `KindTile`s (4 across), drives plugged in and pinned folders (chips; drives come and go as they're plugged in), Recent (`RecentTile`s, the newest 20) and the newest 3 downloads; the dock: menu, the big Phone button, search. Everything on it grows its screen out of itself (home is an `Opener`). `Library`: every ordinary file by kind and the newest 24 (last 30 days), from Android's own index of the storage (MediaStore), read in the background; the dock's three side by side in the middle, as on Notes' board; pulled down past the top and let go, home stays lower (`SpringScroll.restAt`: the kinds nearer the thumb) until pushed up, the space above is tapped, or Back. Every `Page` does the same (`Screen.raise`: Back first lifts a lowered page) |
| `Kinds.kt`, `Folders.kt`, `Search.kt` | `Kind` (what a file is from its name: glyph, colour, Android's mime type, text or not); `Item` (a row: read once when its folder is listed), `Order` (name as a person reads it, numbers by value; newest, biggest, kind; folders first), `Folders` (the phone's root, "Phone", `trail`, `inside`, listing in the background; `drives`: SD cards and USB drives plugged in, from StorageManager's volumes, reached as plain folders through All files access (no picker needed), each a root of its own (`roots`, `rootOf`, named as Android names them)); Notes' forgiving search for names (accents and case aside, one letter forgiven in words of 5 or more, ranked); `Order.FLIP` turns a sort round (oldest, smallest, Z to A: tap the sort in use), each name folded once per sort |
| `FileList.kt`, `Thumbs.kt` | `FileList`: a folder's files on one canvas, lines or 3 across, rows drawn into kept blocks of 8 near the screen only (Vault's `RowsView` way), rising in from the top on a new list; tap to open, hold for the menu (same finger slides onto a choice); `spotOf`/`drawRowOf` for growing out of a row. `Thumbs`: pictures of photos, videos, songs' covers, app files' icons and PDFs' first pages, made in the background (newest asked first), in memory only; `dates` (Settings › Look › Dates on lines: the date small on the right); a pinch (`onPinch`) crossfades lines and the grid about the fingers, both layouts kept as RenderNodes, the file under the fingers staying put, the page scrolled to match |
| `GrowScreen.kt` | `Opener` (a screen things grow out of) and `GrowScreen`: glass growing out of a row, as a note grows out of its card in Notes (the row carried on the glass, fading into the page; the screen behind frosts and steps back; back shrinks it into the row again, or it sinks if the row's gone; back gestures pull it aside). Folders in folders keep only the screen just behind drawn. `key` changes with `rekey` (a photo swiped to) |
| `FolderScreen.kt` | A folder (or, with `kind`, every photo, video… on the phone from `Library`: each line says its folder; photos and videos as a grid): where it is (quiet, top), its name, count and size, its `FileList` or an `EmptyMark`; the dock: back (held: the folders above, and Home), the menu (lines or grid, hidden files, pin, Settings; sort rows), + for a new folder, search (in here); holding a file picks it (`Sweep`: sliding on picks every row passed, scrolling at the edges; held on home, its folder opens with it picked, `pickFirst`), and the dock is one quiet row: Done, what's picked, Copy, Move, Delete (held; `Guard`: Android's own folders are said, the Android folder stays) and More (`pickMore`: Share, Zip, Pick all, and for one: Open (or Open with, Unzip), Rename (`Rename.kt`: `check`, `one` with Undo, pins follow), Details (`DetailsSheet`: its picture and name at the top (tap the name to rename it there, `Rename.one`), its size, when it changed and what reading it tells (pixels, length, pages, an app's version, a folder's whole size) as three glass tiles, then when taken, camera and where with Copy), Pin, Duplicate or Show in its folder); a tapped zip opens its menu (Unzip); carrying (the dock: "Copy 3 here"). The dock's rows sit in one frame and fade into each other. `NameSheet` (a name to type, says what's wrong) |
| `SearchScreen.kt` | Search, grown out of a search circle (home's: everywhere; a folder's: it and the folders in it; a kind's: among those): the field low in the dock, the keyboard up on landing; before typing, what changed lately (home's Recent); results best first (`Names.find` in Search.kt: Notes' forgiving match, folders first among equals, then newest; at most 300), each saying where it is; tap opens (a folder grows out of its line), hold: `FileMenu`. names are folded once into a `Names.Index` and a search overtaken by newer typing stops; `Names.walk` reads every name under a folder in the background each time it opens (not Android/, hidden things only if shown, no parts or trash); tested in `FindTest` |
| `PreviewScreen.kt`, `VideoScreen.kt` | Files Crate shows itself (`Preview.can`: photos but SVG, TIFF and raw; videos; PDFs; text files), grown out of their row (or a Recent tile); everything else goes to another app. Photos (`PhotoView`): full screen under the words and the dock, decoded in the background at 1.25× the screen (the one showing and either side, the rest let go; the one opening comes small and quick first, the whole one fading in over it, so it never goes blank), GIFs play; pinch or double tap to look closer, swipe to the next photo in the list (it keeps the finger's speed; `rekey`: back shrinks into that row; the name and date fade across, `Motion.retell`), drag down to put it back, tap to hide the words and dock. PDFs (`PdfDoc`, `PdfPage`): Android's PdfRenderer on one thread, pages within a screen drawn, those 3 screens away let go. Text: the first 128 kB, selectable. The dock: back, Share, Open with. `VideoScreen`: Android's own player (`MediaPlayer` on a `TextureView`, no libraries), its first frame (`Thumbs.first`) until the video's own first frame, which it fades into, playing once grown; swipe to the next video in the list (the ones either side ready as pictures), drag down to put it back; tap hides everything but the video (and it hides itself while playing); the dock: back, play and pause, `Scrub` with its times (`Playtime`), More; it stops for other sound, headphones out, leaving or Crate going away (`Screen.onAway`); one Android can't play says so and its button opens it elsewhere |
| `RoomScreen.kt` | What takes room, grown out of home's ring (or the menu's Room tile): `RoomBar` (a part per kind in its colour, apps and Android's own in grey, growing in one after another), the Tidy up card, each kind's size and count (tap: all of them, grown out of its line; Apps and Android: `AppsScreen`), the 20 biggest files (hold: `FileMenu`) |
| `Apps.kt`, `AppsScreen.kt` | The apps you installed (`QUERY_ALL_PACKAGES`), biggest first, least used or A to Z, each with its icon, size and (with Usage access, `PACKAGE_USAGE_STATS`, asked for kindly on the page, never needed) what it keeps and when it was last opened, unopened ones in mustard; tap: Open, App info, Uninstall (held; Android's own uninstaller asks first, `REQUEST_DELETE_PACKAGES`); back from it, a removed app fades from the list and the pill says the room it gave back. Android and its own apps: said, can't be removed |
| `Tidy.kt`, `TidyScreen.kt` | Tidy up (home's menu, Room's card): `Tidy.Chore`s, each found in the background on the phone and only suggested (copies by SHA-256, one kept: the camera's or the oldest; app files for apps installed at that version or newer; screenshots older than 30 days, by month; videos over 100 MB untouched 6 months, none picked; zips whose folder beside them holds everything, the same sizes; empty folders, the topmost, never Android's own; chat media (WhatsApp, Telegram), only copies of what you sent picked; `Android/media` folders of removed apps; bursts, the cover or biggest kept); plain JVM, tested in `TidyTest`. `TidyScreen`: a card per chore (room it would make, or All tidy). `TidyReview`: what it means, Stays and Goes to the trash counted at the top, `TidyList` (one canvas, rows near the screen drawn): every file with a Stays or Trash pill, pictures big two across (`big`, the default when most are pictures; the dock's button turns them into lines): tap to change, hold to see it full size grown out of its tile (the review is an `Opener`) and swipe through the rest; a bunch's Keep all and Trash all; copies and bursts can all go, but it's said ("none kept" in brick), and the dock's `HoldPill` moving only what's marked to go to Crate's trash, thrown into the bin first (`Toss`: each picture arcs into the button's bin, which bobs as each lands), with Undo |
| `FileMenu.kt` | The short menu for a file shown away from its folder (Room, search): Open with (or Open), Share, Show in its folder (the folder lands on the file: `FolderScreen.focus` scrolls to it, `FileList.glow` lights its row), Move to trash held |
| `Outside.kt` | `FileShare` (read-only links for another app to one file inside the phone's storage) and `Outside` (open, open with, share) |
| `Moves.kt`, `Jobs.kt` | `Moves`: copying and moving never half done (written as a hidden `.crate-part-…` beside where it goes, renamed into place when whole; a move on the same storage is one rename; free names "Lease (2).pdf"; a folder never into itself); plain JVM, tested in `MovesTest`. `Jobs`: one at a time, in order, in the background (reading only, a list or a count, goes through `Jobs.read`, its own thread, so it never waits behind a copy), progress on the pill, Undo when done (copies taken away, moves put back); `Carry` (files picked with Copy or Move, carried until "Copy here"); `prefs.partsIn` remembers where parts may be left, swept on the next start; `numbered` and `renameAll` (Rename all: one name, numbered in the order shown, each keeping its ending; two steps through `.crate-renaming-` names, nothing half done, never over a file not picked) |
| `Zips.kt` | Zipping and unzipping with Java's own zip, never half done (a part, renamed when whole); unzipping into a new folder beside the zip, never writing outside it (entries with `..` or a root path are left out and counted); only .zip and its kin (`canOpen`), the rest open in another app; plain JVM, tested in `ZipsTest`. `Jobs.zip`/`Jobs.unzip` run it with progress and Undo; a tapped zip opens its menu (Unzip) instead of leaving Crate |
| `Trash.kt`, `TrashScreen.kt` | Crate's own trash: `.crate-trash` on the same storage, the phone's or a drive's (one rename in, one out; `Trash` sees every can as one trash), a box per thing with a note of where it was (`TrashCan`, plain JVM, tested in `TrashTest`); 30 days, swept at start. `TrashScreen`: where each was and days left; tap or hold: Put back, Delete for good (held); Empty trash (`HoldPill`). Thrown away from a file's menu (held row) or the picking dock (`HoldRound`), always with Undo |
| `SettingsScreen.kt` | Settings as in Vault and Notes: the hub (status cards, a glass tile per page, `SettingsIndex` search in the dock) and `SettingsPageScreen` per `SettingsPage` (Look, Feel, Updates, Help) |
| `Theme.kt`, `Ui.kt`, `Motion.kt`, `Spring.kt`, `Sheet.kt`, `Glyphs.kt`, `UndoPill.kt`, `Bits.kt`, `Smoothness.kt` | The house kit, from Notes: Bloom's palette (or the wallpaper's: `WallPalette`), fonts, `Glass` at three depths, `Lens` (every button's glass), `TouchLight`, `Page` (content + frosted bottom dock, `LiquidGlass`), `SpringScroll`, `Sheet`, `HoldPill`, `MenuPop` (tiles across the top, rows under; opened by a tap or a hold with `Hold.attach`), line icons (`Glyphs`, with Crate's own `CRATE`), `RoundButton`, the undo pill, `EmptyMark`, the smoothness meter. `Motion.retell` fades words out and back in round a change (a name, a date); `Motion.show` can fade one dock row through to another (`after`, `quick`, `grow`; the row on a hardware layer while it moves); `LiquidGlass` bends the frost as much as each button shows (its alpha down the tree) |

## Kotlin traps (each one broke Bloom at least once)

- In a class with `init {}`, properties declared below the block are still null/0 while it runs. Declare above.
- Two properties that refer to each other need explicit types ("recursive problem").
- `super.x()` inside a lambda: wrap it in a private method.
- An EditText reports its selection while it's still being built: listeners are set after.
- `ViewPropertyAnimator` keeps `startDelay`: always `setStartDelay(0)`. A replaced animation never runs `withEndAction`.
- Back needs `android:enableOnBackInvokedCallback="true"` (it's set).
