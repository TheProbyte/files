package com.theprobyte.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Google Drive, the person's whole Drive, inside Crate (they said yes to it). Crate talks to Google only here, only
 * while Drive is open in Crate or a copy is going, and only to Google's own hosts ([Google.HOSTS]): never a file,
 * a name or anything else from the phone unless it's a file the person copied to Drive themselves.
 *
 * Signing in happens in the browser at Google (Crate never sees the password), with PKCE, and comes back to Crate
 * through the redirect Google gives its client. What Google gives back to stay signed in (the refresh token) is
 * sealed with a key in the phone's Keystore before it's kept; the short-lived access token lives in memory only.
 */
object Drive {
    /** Drive's own kinds of thing: a folder, and Google's documents (which have no file until exported). */
    const val FOLDER = "application/vnd.google-apps.folder"
    private const val GOOGLE = "application/vnd.google-apps."
    private const val SCOPE = "https://www.googleapis.com/auth/drive"
    private const val KEY_ALIAS = "crate-drive"

    /** One thing in Drive. */
    class F(val id: String, val name: String, val mime: String, val size: Long, val modified: Long) {
        val dir get() = mime == FOLDER
        /** A Google Doc, Sheet, Slides or Drawing: opened and saved as a PDF (or a picture). */
        val google get() = mime.startsWith(GOOGLE) && !dir
        /** What it's called once it's a file on the phone. */
        val fileName: String get() = when {
            !google -> name
            mime == GOOGLE + "drawing" -> "$name.png"
            else -> "$name.pdf"
        }
        /** Can it be had as a file at all (Forms, Sites, shortcuts and maps can't). */
        val gettable get() = !google || exportAs != null
        val exportAs: String? get() = when (mime.removePrefix(GOOGLE)) {
            "document", "spreadsheet", "presentation" -> "application/pdf"
            "drawing" -> "image/png"
            else -> null
        }
    }

    /** What Drive holds and how much room it has, and who's signed in (kept on the phone, to say so in Settings). */
    class About(val email: String, val used: Long, val limit: Long)

    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private val reader = Executors.newFixedThreadPool(2)

    /** Told when signing in or out changes (Settings, home's chip). */
    val changed = ArrayList<() -> Unit>()
    private fun tellChanged() = main.post { for (f in changed.toList()) f() }

    /** For screenshots: a made-up Drive, nothing asked of Google. */
    var demo = false

    // ---- The client this build was made with (a GitHub variable at build time; empty: Drive isn't set up) ----

    fun client(ctx: Context): String = try {
        val ai = ctx.packageManager.getApplicationInfo(ctx.packageName, android.content.pm.PackageManager.GET_META_DATA)
        ai.metaData?.getString("com.theprobyte.files.drive").orEmpty()
    } catch (e: Exception) { "" }

    fun ready(ctx: Context) = demo || client(ctx).isNotEmpty()
    private fun scheme(client: String) = "com.googleusercontent.apps." + client.removeSuffix(".apps.googleusercontent.com")
    private fun redirect(client: String) = "${scheme(client)}:/oauth2redirect"

    fun signedIn(ctx: Context) = demo || CrateApp.prefs(ctx).driveSeal.isNotEmpty()
    fun email(ctx: Context) = if (demo) "you@example.com" else CrateApp.prefs(ctx).driveEmail

    // ---- Signing in ----

    /** Opens Google's sign-in in a browser tab over Crate; it comes back through [isReturn]/[finish]. */
    fun signIn(a: MainActivity) {
        val client = client(a)
        if (client.isEmpty()) { a.note("This version of Crate can't sign in to Google yet"); return }
        val rnd = SecureRandom()
        val verifier = b64(ByteArray(48).also { rnd.nextBytes(it) })
        val state = b64(ByteArray(18).also { rnd.nextBytes(it) })
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        // Kept only until Google answers (Android may close Crate while the browser is up).
        CrateApp.prefs(a).drivePending = "$state $verifier"
        val url = "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=" + enc(client) + "&redirect_uri=" + enc(redirect(client)) + "&response_type=code" +
            "&scope=" + enc(SCOPE) + "&code_challenge=" + challenge + "&code_challenge_method=S256" +
            "&state=" + state + "&prompt=consent&access_type=offline"
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        // A browser tab over Crate rather than the whole browser (the custom tabs protocol, no library).
        i.putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        a.launchOutside(i)
    }

    fun isReturn(ctx: Context, i: Intent?): Boolean {
        val u = i?.data ?: return false
        val client = client(ctx)
        return client.isNotEmpty() && u.scheme == scheme(client)
    }

    /** Google came back: the code is swapped for tokens, away from the main thread. */
    fun finish(a: MainActivity, u: Uri) {
        val prefs = CrateApp.prefs(a)
        val pending = prefs.drivePending.split(' ')
        prefs.drivePending = ""
        val code = u.getQueryParameter("code")
        when {
            pending.size != 2 || u.getQueryParameter("state") != pending[0] -> { a.note("That sign-in didn't come from Crate, so it was ignored"); return }
            code == null -> { a.note(if (u.getQueryParameter("error") == "access_denied") "Drive wasn't allowed: nothing changed" else "Google didn't sign you in. Try again"); return }
        }
        val client = client(a)
        val app = a.applicationContext
        pool.execute {
            val said = try {
                val j = Google.form("https://oauth2.googleapis.com/token", mapOf(
                    "client_id" to client, "code" to code!!, "code_verifier" to pending[1],
                    "grant_type" to "authorization_code", "redirect_uri" to redirect(client)))
                val refresh = j.optString("refresh_token")
                if (refresh.isEmpty()) throw IllegalStateException("no refresh token")
                keep(app, j)
                CrateApp.prefs(app).driveSeal = seal(refresh)
                val about = about(app)
                CrateApp.prefs(app).driveEmail = about.email
                "Signed in to Drive as ${about.email}"
            } catch (e: Exception) {
                "Google didn't finish signing you in. Try again"
            }
            main.post { a.undo.note(said, 3200L); tellChanged() }
        }
    }

    /** Signs out: Google is told to forget Crate's access, and the sealed token is thrown away. */
    fun signOut(ctx: Context) {
        val app = ctx.applicationContext
        val prefs = CrateApp.prefs(app)
        val sealed = prefs.driveSeal
        prefs.driveSeal = ""; prefs.driveEmail = ""
        access = null
        tellChanged()
        if (sealed.isEmpty()) return
        pool.execute {
            try { unseal(sealed)?.let { Google.form("https://oauth2.googleapis.com/revoke", mapOf("token" to it)) } } catch (e: Exception) {}
            try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY_ALIAS) } catch (e: Exception) {}
        }
    }

    // ---- The access token (memory only) ----

    private var access: String? = null
    private var accessUntil = 0L

    private fun keep(ctx: Context, j: JSONObject) {
        access = j.getString("access_token")
        accessUntil = SystemClock.elapsedRealtime() + (j.optLong("expires_in", 3600) - 120) * 1000
    }

    /** Signed out by Google (the access was taken away, or it ran out): said once, and Crate forgets it. */
    class SignedOut : Exception()

    /** A token good for a while; refreshed when needed. Off the main thread only. */
    @Synchronized
    fun token(ctx: Context): String {
        access?.let { if (SystemClock.elapsedRealtime() < accessUntil) return it }
        val refresh = unseal(CrateApp.prefs(ctx).driveSeal) ?: throw SignedOut()
        try {
            keep(ctx, Google.form("https://oauth2.googleapis.com/token", mapOf(
                "client_id" to client(ctx), "refresh_token" to refresh, "grant_type" to "refresh_token")))
        } catch (e: Google.Refused) {
            if (e.code == 400 || e.code == 401) {
                CrateApp.prefs(ctx).driveSeal = ""; access = null; tellChanged()
                throw SignedOut()
            }
            throw e
        }
        return access!!
    }

    // ---- Asking Drive ----

    private const val API = "https://www.googleapis.com/drive/v3"
    private const val FIELDS = "nextPageToken,files(id,name,mimeType,size,modifiedTime)"

    /** What's in a folder ("root": My Drive), folders first, by name. Everything, page after page. */
    fun list(ctx: Context, folder: String): List<F> {
        if (demo) return DemoDrive.list(folder)
        val q = if (folder == SHARED) "sharedWithMe and trashed = false" else "'$folder' in parents and trashed = false"
        val out = ArrayList<F>()
        var page: String? = null
        do {
            val j = Google.get(ctx, "$API/files?q=${enc(q)}&fields=${enc(FIELDS)}&pageSize=1000&orderBy=folder,name_natural" +
                (page?.let { "&pageToken=" + enc(it) } ?: ""))
            val a = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until a.length()) out.add(file(a.getJSONObject(i)))
            page = j.optString("nextPageToken").ifEmpty { null }
        } while (page != null && out.size < 20000)
        return out
    }

    /** Shared with me, shown as a folder at the top of My Drive. */
    const val SHARED = "shared-with-me"

    fun about(ctx: Context): About {
        if (demo) return About("you@example.com", 9_420_000_000L, 15_000_000_000L)
        val j = Google.get(ctx, "$API/about?fields=${enc("user(emailAddress),storageQuota(limit,usage)")}")
        val q = j.optJSONObject("storageQuota")
        return About(j.optJSONObject("user")?.optString("emailAddress").orEmpty(), q?.optString("usage")?.toLongOrNull() ?: 0L, q?.optString("limit")?.toLongOrNull() ?: 0L)
    }

    private fun file(o: JSONObject) = F(o.getString("id"), o.optString("name"), o.optString("mimeType"),
        o.optString("size").toLongOrNull() ?: 0L, parseTime(o.optString("modifiedTime")))

    private fun parseTime(s: String): Long = try { java.time.Instant.parse(s).toEpochMilli() } catch (e: Exception) { 0L }

    /** A new folder in [parent]; its id. */
    fun makeFolder(ctx: Context, parent: String, name: String): String {
        if (demo) return DemoDrive.make(parent, name, FOLDER, 0L)
        val body = JSONObject().put("name", name).put("mimeType", FOLDER).put("parents", JSONArray().put(parent))
        return Google.send(ctx, "POST", "$API/files?fields=id", body).getString("id")
    }

    /** Into Drive's own trash, or back out of it (Undo). */
    fun trash(ctx: Context, id: String, on: Boolean) {
        if (demo) { DemoDrive.trash(id, on); return }
        Google.send(ctx, "PATCH", "$API/files/${enc(id)}?fields=id", JSONObject().put("trashed", on))
    }

    fun rename(ctx: Context, id: String, name: String) {
        if (demo) { DemoDrive.rename(id, name); return }
        Google.send(ctx, "PATCH", "$API/files/${enc(id)}?fields=id", JSONObject().put("name", name))
    }

    /** Downloads [f] into [to] (a part first, renamed when whole); Google's own documents come as a PDF or picture. */
    fun download(ctx: Context, f: F, to: File, step: (Long) -> Boolean) {
        val part = File(to.parentFile, ".crate-part-" + to.name)
        try {
            if (demo) { DemoDrive.write(f, part); step(part.length()) }
            else {
                val url = f.exportAs?.let { "$API/files/${enc(f.id)}/export?mimeType=${enc(it)}" } ?: "$API/files/${enc(f.id)}?alt=media"
                Google.stream(ctx, url) { input -> part.outputStream().use { out -> copy(input, out, step) } }
            }
            if (!part.renameTo(to)) throw IllegalStateException("rename")
        } finally {
            if (part.exists()) part.delete()
        }
    }

    /** Copies a phone file into the Drive folder [parent] (a folder: everything in it, as folders in Drive); the new id. */
    fun upload(ctx: Context, src: File, parent: String, step: (Long) -> Boolean): String {
        if (src.isDirectory) {
            val id = makeFolder(ctx, parent, src.name)
            for (c in src.listFiles()?.sortedBy { it.name } ?: emptyList()) if (!c.name.startsWith(".crate-")) upload(ctx, c, id, step)
            return id
        }
        if (demo) { step(src.length()); return DemoDrive.make(parent, src.name, Kind.mime(src.name), src.length()) }
        val meta = JSONObject().put("name", src.name).put("parents", JSONArray().put(parent))
        val at = Google.startUpload(ctx, meta, Kind.mime(src.name), src.length())
        return Google.putFile(ctx, at, src, Kind.mime(src.name), step).getString("id")
    }

    fun bytesOf(files: List<File>): Long = files.sumOf { f -> if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length() }

    private fun copy(input: InputStream, out: java.io.OutputStream, step: (Long) -> Boolean) {
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (!step(n.toLong())) throw Moves.Stopped()
        }
    }

    // ---- Doing it in the background ----

    /** Reading (a list, the room): its own threads, so a long copy never holds it up. [then] gets null if it failed, and why. */
    fun <T> read(ctx: Context, work: () -> T, then: (T?, String?) -> Unit) {
        reader.execute {
            val r = try { work() to null } catch (e: SignedOut) { null to "Drive signed you out. Sign in again in Settings"
            } catch (e: java.io.IOException) { null to "Can't reach Google: the phone may be offline"
            } catch (e: Exception) { null to "Drive didn't answer. Try again" }
            main.post { then(r.first, r.second) }
        }
    }

    // ---- Keeping the refresh token sealed (AES-256-GCM, the key in the phone's Keystore) ----

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    private fun seal(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.doFinal(s.toByteArray())
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + "." + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun unseal(s: String): String? {
        if (s.isEmpty()) return null
        return try {
            val (iv, body) = s.split('.').let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(c.doFinal(body))
        } catch (e: Exception) { null }
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/**
 * Every request to Google goes through here, and only to [HOSTS]: anything else is refused before a connection is
 * made. The token goes only to googleapis.com; a download Google sends on from elsewhere is followed by hand.
 */
object Google {
    val HOSTS = setOf("oauth2.googleapis.com", "www.googleapis.com")
    private fun allowed(u: URL) = u.protocol == "https" && (u.host in HOSTS || u.host.endsWith(".googleusercontent.com"))

    class Refused(val code: Int) : Exception("HTTP $code")

    private fun open(url: String, method: String, token: String?): HttpURLConnection {
        val u = URL(url)
        if (!allowed(u)) throw SecurityException("Crate talks only to Google here")
        val c = u.openConnection() as HttpURLConnection
        c.requestMethod = if (method == "PATCH") "POST" else method
        if (method == "PATCH") c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        c.instanceFollowRedirects = false
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.setRequestProperty("User-Agent", "Crate-app")
        if (token != null && u.host.endsWith("googleapis.com")) c.setRequestProperty("Authorization", "Bearer $token")
        return c
    }

    private fun answer(c: HttpURLConnection): JSONObject {
        try {
            val code = c.responseCode
            if (code !in 200..299) throw Refused(code)
            val s = c.inputStream.bufferedReader().use { it.readText() }
            return if (s.isBlank()) JSONObject() else JSONObject(s)
        } finally { c.disconnect() }
    }

    /** A form post (tokens). */
    fun form(url: String, fields: Map<String, String>): JSONObject {
        val c = open(url, "POST", null)
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        val body = fields.entries.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
        c.outputStream.use { it.write(body.toByteArray()) }
        return answer(c)
    }

    fun get(ctx: Context, url: String): JSONObject = answer(open(url, "GET", Drive.token(ctx)))

    fun send(ctx: Context, method: String, url: String, body: JSONObject): JSONObject {
        val c = open(url, method, Drive.token(ctx))
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        return answer(c)
    }

    /** Reads a file's bytes, following Google's hop to where it keeps them (Google's hosts only). */
    fun stream(ctx: Context, url: String, read: (InputStream) -> Unit) {
        var c = open(url, "GET", Drive.token(ctx))
        var hops = 0
        while (c.responseCode in 300..399 && hops < 4) {
            val next = c.getHeaderField("Location") ?: break
            c.disconnect()
            c = open(next, "GET", Drive.token(ctx))
            hops++
        }
        try {
            if (c.responseCode !in 200..299) throw Refused(c.responseCode)
            c.inputStream.use(read)
        } finally { c.disconnect() }
    }

    /** Starts a resumable upload; where to send the bytes. */
    fun startUpload(ctx: Context, meta: JSONObject, mime: String, length: Long): String {
        val c = open("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id", "POST", Drive.token(ctx))
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        c.setRequestProperty("X-Upload-Content-Type", mime)
        c.setRequestProperty("X-Upload-Content-Length", length.toString())
        c.outputStream.use { it.write(meta.toString().toByteArray()) }
        try {
            if (c.responseCode !in 200..299) throw Refused(c.responseCode)
            return c.getHeaderField("Location") ?: throw Refused(0)
        } finally { c.disconnect() }
    }

    fun putFile(ctx: Context, at: String, src: File, mime: String, step: (Long) -> Boolean): JSONObject {
        val c = open(at, "PUT", Drive.token(ctx))
        c.doOutput = true
        c.setFixedLengthStreamingMode(src.length())
        c.setRequestProperty("Content-Type", mime)
        c.outputStream.use { out ->
            src.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (!step(n.toLong())) throw Moves.Stopped()
                }
            }
        }
        return answer(c)
    }
}

/** A made-up Drive for screenshots (debug builds turn [Drive.demo] on): never asks Google anything. */
object DemoDrive {
    private val now = System.currentTimeMillis()
    private const val DAY = 86_400_000L
    private var next = 100
    private val trashed = HashSet<String>()
    private val names = HashMap<String, String>()
    private val tree = linkedMapOf(
        "root" to mutableListOf(
            Drive.F("work", "Work", Drive.FOLDER, 0, now - 2 * DAY), Drive.F("photos", "Photos", Drive.FOLDER, 0, now - 5 * DAY),
            Drive.F("taxes", "Taxes 2026", Drive.FOLDER, 0, now - 40 * DAY),
            Drive.F("plan", "Trip plan", "application/vnd.google-apps.document", 0, now - 3 * 3600_000L),
            Drive.F("budget", "Budget", "application/vnd.google-apps.spreadsheet", 0, now - DAY),
            Drive.F("lease", "Lease.pdf", "application/pdf", 482_000, now - 12 * DAY),
            Drive.F("beach", "Beach.jpg", "image/jpeg", 3_400_000, now - 30 * DAY),
            Drive.F("song", "Demo take 3.m4a", "audio/mp4", 5_100_000, now - 60 * DAY),
            Drive.F("form", "RSVP", "application/vnd.google-apps.form", 0, now - 90 * DAY)),
        "work" to mutableListOf(Drive.F("deck", "Pitch", "application/vnd.google-apps.presentation", 0, now - DAY),
            Drive.F("notes", "Meeting notes.txt", "text/plain", 2_400, now - 2 * DAY)),
        "photos" to (1..9).map { Drive.F("p$it", "IMG_2026${10 + it % 3}0${it}_1${it}2233.jpg", "image/jpeg", 2_000_000L + it * 310_000L, now - it * 7 * DAY) }.toMutableList(),
        Drive.SHARED to mutableListOf(Drive.F("rec", "Recipes", Drive.FOLDER, 0, now - 20 * DAY), Drive.F("menu", "Menu.pdf", "application/pdf", 210_000, now - 8 * DAY)),
    )

    fun list(folder: String): List<Drive.F> = (tree[folder] ?: emptyList<Drive.F>())
        .filter { it.id !in trashed }.map { f -> names[f.id]?.let { Drive.F(f.id, it, f.mime, f.size, f.modified) } ?: f }
    fun make(parent: String, name: String, mime: String, size: Long): String {
        val id = "made${next++}"
        tree.getOrPut(parent) { mutableListOf() }.add(Drive.F(id, name, mime, size, System.currentTimeMillis()))
        if (mime == Drive.FOLDER) tree[id] = mutableListOf()
        return id
    }
    fun trash(id: String, on: Boolean) { if (on) trashed.add(id) else trashed.remove(id) }
    fun rename(id: String, name: String) { names[id] = name }
    fun write(f: Drive.F, to: File) { to.writeText("${f.name}\n\nA made-up file from a made-up Drive.\n") }
}
