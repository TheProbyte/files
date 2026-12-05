package com.theprobyte.files

import java.io.File

/** What a file is, from its name: how it's drawn (glyph and colour) and where it's gathered on home. */
enum class Kind(val one: String, val many: String, val glyph: Glyphs.G) {
    FOLDER("Folder", "Folders", Glyphs.G.FOLDER),
    PHOTO("Photo", "Photos", Glyphs.G.IMAGE),
    VIDEO("Video", "Videos", Glyphs.G.VIDEO),
    AUDIO("Audio", "Audio", Glyphs.G.MUSIC),
    DOC("Document", "Documents", Glyphs.G.NOTE),
    APK("App", "APKs", Glyphs.G.APK),
    ARCHIVE("Archive", "Archives", Glyphs.G.ZIP),
    OTHER("File", "Other files", Glyphs.G.FILE);

    /** Its colour, from the ring in use (Bloom's, or the wallpaper's), so kinds keep apart either way. */
    val color: Int get() = when (this) {
        FOLDER -> Retro.MUSTARD
        PHOTO -> Retro.ORANGE
        VIDEO -> Retro.TEAL
        AUDIO -> Retro.AVOCADO
        DOC -> Retro.blend(Retro.INK, Retro.MUSTARD, 0.25f)
        APK -> Retro.blend(Retro.TEAL, Retro.AVOCADO, 0.5f)
        ARCHIVE -> Retro.blend(Retro.ORANGE, Retro.MUSTARD, 0.5f)
        OTHER -> Retro.DIM
    }

    /** A screen of every one on the phone: "All photos", "All APKs" (so it's never taken for a folder). */
    val all: String get() = "All " + if (many.drop(1).any { it.isUpperCase() }) many else many.lowercase()

    companion object {
        private val PHOTOS = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng", "avif", "svg", "raw", "tif", "tiff")
        private val VIDEOS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "wmv", "flv", "ts", "mpg", "mpeg")
        private val SOUNDS = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr", "wma", "mid", "midi", "3ga")
        private val DOCS = setOf("pdf", "doc", "docx", "odt", "rtf", "txt", "md", "markdown", "xls", "xlsx", "ods", "csv", "tsv",
            "ppt", "pptx", "odp", "epub", "json", "xml", "html", "htm", "log", "ini", "yaml", "yml", "pages", "numbers", "key", "tex", "srt", "vcf", "ics")
        private val ARCHIVES = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "jar", "aab", "xapk", "apks", "obb")
        /** Files a text preview can show as they are. */
        private val TEXTS = setOf("txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "log", "ini", "yaml", "yml", "srt", "vcf", "ics",
            "kt", "java", "py", "js", "css", "sh", "c", "h", "cpp", "rs", "go", "toml", "gradle", "properties", "conf", "cfg", "nfo")

        fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

        fun of(name: String): Kind {
            val e = ext(name)
            return when {
                e.isEmpty() -> OTHER
                e in PHOTOS -> PHOTO
                e in VIDEOS -> VIDEO
                e in SOUNDS -> AUDIO
                e == "apk" -> APK
                e in ARCHIVES -> ARCHIVE
                e in DOCS || e in TEXTS -> DOC
                else -> OTHER
            }
        }

        fun of(f: File): Kind = if (f.isDirectory) FOLDER else of(f.name)

        /** Words a text preview can show (plain text, code, lists of data). */
        fun isText(name: String) = ext(name) in TEXTS

        /** What Android calls it, for handing it to another app (plain bytes when even Android doesn't know). */
        fun mime(name: String): String {
            val e = ext(name)
            if (e.isEmpty()) return "application/octet-stream"
            return when (e) {
                // A few Android's own table misses or gets wrong.
                "md", "markdown" -> "text/markdown"
                "apk" -> "application/vnd.android.package-archive"
                "heic" -> "image/heic"
                "heif" -> "image/heif"
                "opus" -> "audio/ogg"
                "mkv" -> "video/x-matroska"
                "kt", "java", "py", "js", "css", "sh", "c", "h", "cpp", "rs", "go", "toml", "gradle", "properties", "conf", "cfg", "log", "ini", "yaml", "yml", "nfo" -> "text/plain"
                else -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: "application/octet-stream"
            }
        }
    }
}
