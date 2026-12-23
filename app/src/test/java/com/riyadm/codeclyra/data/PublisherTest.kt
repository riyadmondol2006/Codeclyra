package com.riyadm.codeclyra.data

import com.riyadm.codeclyra.data.Publisher.Companion.fromPattern
import com.riyadm.codeclyra.data.Publisher.Companion.mimeFor
import com.riyadm.codeclyra.data.Publisher.Companion.sanitize
import com.riyadm.codeclyra.data.Publisher.Companion.shelf
import com.riyadm.codeclyra.data.Publisher.Companion.spotFromDocument
import com.riyadm.codeclyra.data.Publisher.Companion.uniqueName
import com.riyadm.codeclyra.data.Publisher.Shelf
import com.riyadm.codeclyra.data.Publisher.Spot
import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PublisherTest {
    @Test
    fun namesAreSafe() {
        assertEquals("a_b_c_d_e_f_g_h_i_j", sanitize("a/b\\c:d*e?f\"g<h>i|j"))
        assertEquals("line_break", sanitize("line\nbreak"))
        assertEquals("hidden files stay visible", "hidden", sanitize("..hidden"))
        assertEquals("output", sanitize("  ")); assertEquals("output", sanitize("..."))
        assertEquals("বাংলা 日本 😀", sanitize("বাংলা 日本 😀"))
    }

    @Test
    fun longNamesAreCutBetweenCharacters() {
        for (s in listOf("a".repeat(500), "日".repeat(200), "😀".repeat(120), "x" + "😀".repeat(120))) {
            val out = sanitize(s)
            assertTrue("${out.encodeToByteArray().size} bytes", out.encodeToByteArray().size in 190..200)
            assertEquals("half an emoji is left", out, out.encodeToByteArray().decodeToString())
            assertTrue(s.startsWith(out))
        }
    }

    @Test
    fun equalNamesAreNumbered() {
        val there = mutableSetOf<String>()
        fun add() = uniqueName("a.b.mp4") { it in there }.also { there += it }
        assertEquals(listOf("a.b.mp4", "a.b (1).mp4", "a.b (2).mp4"), List(3) { add() })
        assertEquals("no ending", "clip (1)", uniqueName("clip") { it == "clip" })
        val last = uniqueName("a.mp4") { it.length < 13 }
        assertTrue("never gives up: $last", last.startsWith("a") && last.endsWith(".mp4") && last.length >= 13)
    }

    @Test
    fun patternsBecomeNames() {
        fun name(p: String, n: String = "Trip", res: String = "1080p", codec: String = "hevc") = fromPattern(p, n, "compressed", res, codec)
        assertEquals("Trip_compressed", name("{name}_{tool}"))
        assertEquals("Trip_compressed", name("{name}_{res}_{tool}", res = ""))
        assertEquals("Trip", name("{name}_{codec}", codec = ""))
        assertEquals("Trip", name("{res} {name}", res = ""))
        assertEquals("separators chosen by the user stay", "Trip - 1080p", name("{name} - {res}"))
        assertEquals("the original name stays as it is", "My film - part 1__x_compressed", name("{name}_{tool}", "My film - part 1__x"))
        assertEquals("a name is not a pattern", "{tool}_compressed", name("{name}_{tool}", "{tool}"))
        val long = name("{name}_{tool}", "नाम".repeat(100))
        assertTrue("a long name keeps the ending: $long", long.endsWith("_compressed") && long.startsWith("नाम") && long.encodeToByteArray().size <= 190)
        assertEquals("Trip", name("")); assertEquals("Trip", name("{res}", res = ""))
        assertTrue(name("{name} {date} {time}").matches(Regex("""Trip \d{4}-\d\d-\d\d \d\d-\d\d-\d\d""")))
    }

    @Test
    fun typesAreSpecificAndMatchTheKind() {
        val phone = mapOf("mp4" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "mp3" to "audio/mpeg", "gif" to "image/gif", "ogg" to "application/ogg", "ts" to "application/typescript", "flac" to "audio/flac")
        fun mime(ext: String, kind: Kind, image: Boolean = false) = mimeFor(ext, kind, image) { phone[it] }
        assertEquals("video/mp4", mime("mp4", Kind.VIDEO)); assertEquals("audio/mp4", mime("m4a", Kind.AUDIO)); assertEquals("audio/ogg", mime("ogg", Kind.AUDIO))
        assertEquals("not the programming language", "video/mp2ts", mime("ts", Kind.VIDEO))
        assertEquals("audio in a video container", "audio/x-webm", mime("webm", Kind.AUDIO))
        assertEquals("image/gif", mime("gif", Kind.VIDEO, true))
        assertEquals("unknown to Android", "video/x-vob", mime("vob", Kind.VIDEO))
        // MediaStore refuses a video type in the audio collection and the other way round.
        Container.entries.forEach { c -> assertTrue("$c", mime(c.ext, c.kind).startsWith(if (c.kind == Kind.AUDIO) "audio/" else "video/")) }
    }

    @Test
    fun onlyFoldersThatAndroidAccepts() {
        assertEquals(Shelf.VIDEO, shelf("DCIM/Camera", Kind.VIDEO, false)); assertEquals(Shelf.AUDIO, shelf("Music/Album", Kind.AUDIO, false)); assertEquals(Shelf.IMAGES, shelf("Pictures", Kind.VIDEO, true))
        assertEquals(Shelf.DOWNLOADS, shelf("Download/Films", Kind.AUDIO, false))
        assertNull("sound taken from a camera video", shelf("DCIM/Camera", Kind.AUDIO, false))
        assertNull("a messenger's own folder", shelf("Android/media/com.whatsapp/WhatsApp/Media", Kind.VIDEO, false))
        assertNull(shelf("Movies", Kind.VIDEO, true)); assertNull(shelf("", Kind.VIDEO, false)); assertNull(shelf("DCIMx", Kind.VIDEO, false))
    }

    @Test
    fun foldersOfBrowsedFiles() {
        assertEquals(Spot(Publisher.PRIMARY, "DCIM/Camera"), spotFromDocument("primary:DCIM/Camera/clip.mp4"))
        assertEquals("the card, not the phone", Spot("1a2b-3c4d", "DCIM/100: x"), spotFromDocument("1A2B-3C4D:DCIM/100: x/clip.mp4"))
        assertNull("top of the drive", spotFromDocument("primary:clip.mp4")); assertNull(spotFromDocument("msf:123")); assertNull(spotFromDocument("123"))
    }

    @Test
    fun galleryDocuments() {
        assertEquals("video" to 28L, galleryEntry("video:28")); assertEquals("audio" to 5L, galleryEntry("audio:5"))
        assertNull("a folder", galleryEntry("videos_bucket:7")); assertNull(galleryEntry("video:x")); assertNull(galleryEntry("28"))
    }

    @Test
    fun fullDisksAreRecognised() {
        assertTrue(Publisher.outOfSpace(IOException("x", IOException("write failed: ENOSPC (No space left on device)"))))
        assertFalse(Publisher.outOfSpace(IOException("Permission denied"))); assertFalse(Publisher.outOfSpace(IOException()))
    }
}
