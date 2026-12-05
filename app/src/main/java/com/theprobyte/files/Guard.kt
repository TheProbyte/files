package com.theprobyte.files

import java.io.File

/**
 * Android's own folders at the top of the phone (Alarms, DCIM, Download…): apps expect them, and Android
 * makes the empty ones again when it starts. They can go to the trash, but Crate says what they are first.
 * The Android folder itself (apps' own files) is never thrown away from here.
 */
object Guard {
    val OWN = setOf("Alarms", "Audiobooks", "DCIM", "Documents", "Download", "Movies", "Music", "Notifications",
        "Pictures", "Podcasts", "Recordings", "Ringtones")

    /** One of Android's own folders, at the top of the phone's storage. */
    fun isOwn(f: File) = f.isDirectory && f.parentFile?.path == Folders.root.path && f.name in OWN

    /** The Android folder: apps keep their files there, so it stays. */
    fun kept(f: File) = f.parentFile?.path == Folders.root.path && f.name == "Android"

    /** Said when the delete button is tapped instead of held. */
    fun hint(files: List<File>): String {
        val own = files.firstOrNull { isOwn(it) }
        return when {
            files.any { kept(it) } -> "The Android folder stays: apps keep their files in it"
            own != null -> "Hold to delete. ${own.name} is one of Android's own folders: apps put things there"
            else -> "Hold to move ${if (files.size == 1) "it" else "them"} to the trash"
        }
    }

    /** A word for the picking line when one of Android's own folders is picked. */
    fun note(files: List<File>): String? {
        val own = files.filter { isOwn(it) }
        return when {
            files.any { kept(it) } -> "Android's folder stays"
            own.size == 1 -> "${own[0].name} is Android's own"
            own.size > 1 -> "${own.size} are Android's own"
            else -> null
        }
    }
}
