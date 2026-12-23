package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.Hdr
import com.riyadm.codeclyra.media.StreamType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeParserTest {
    private fun one(fields: String) = ProbeParser.parse("""{"streams":[{"index":0,"codec_type":"video","codec_name":"h264","width":1920,"height":1080,$fields}],"format":{}}""").streams[0]
    private fun depth(pix: String) = one(""""pix_fmt":"$pix"""").bitDepth

    @Test
    fun rotationIsStoredClockwise() {
        // A phone held upright writes a matrix that ffprobe reports as -90: turn the picture 90 degrees clockwise.
        val s = one(""""side_data_list":[{"side_data_type":"Display Matrix","rotation":-90}]""")
        assertEquals(90, s.rotation)
        assertEquals(1080 to 1920, s.displayWidth to s.displayHeight)
        assertEquals(270, one(""""side_data_list":[{"rotation":90}]""").rotation)
        assertEquals(180, one(""""side_data_list":[{"rotation":-180}]""").rotation)
        assertEquals(180, one(""""side_data_list":[{"rotation":180}]""").rotation)
        assertEquals(0, one(""""side_data_list":[{"rotation":0}]""").rotation)
        // Files from older tools carry a tag instead, which counts clockwise.
        assertEquals(90, one(""""tags":{"rotate":"90"}""").rotation)
    }

    @Test
    fun hdrComesFromTheTransferCurve() {
        assertEquals(Hdr.PQ, one(""""color_transfer":"smpte2084"""").hdr)
        assertEquals(Hdr.HLG, one(""""color_transfer":"arib-std-b67"""").hdr)
        assertEquals(Hdr.DOLBY, one(""""color_transfer":"arib-std-b67","side_data_list":[{"side_data_type":"DOVI configuration record"}]""").hdr)
        assertEquals(Hdr.NONE, one(""""color_transfer":"bt709"""").hdr)
        assertEquals(Hdr.NONE, one(""""bits_per_raw_sample":"10"""").hdr)
    }

    @Test
    fun bitDepthComesFromThePixelFormat() {
        listOf("yuv420p", "yuvj420p", "nv12", "nv21", "rgb24", "pal8", "gray", "yuv410p", "").forEach { assertEquals(it, 8, depth(it)) }
        listOf("yuv420p10le", "yuv422p10le", "yuv444p10be", "yuva444p10le", "p010le", "p210le", "gbrp10le").forEach { assertEquals(it, 10, depth(it)) }
        listOf("yuv444p12le", "yuv420p12le", "gbrp12le").forEach { assertEquals(it, 12, depth(it)) }
    }

    @Test
    fun bitDepthOfFormatsWithoutPlanes() {
        listOf("gray10le", "x2rgb10le").forEach { assertEquals(it, 10, depth(it)) }
        assertEquals(12, depth("gray12le"))
        listOf("yuv420p16le", "p016le", "gray16le").forEach { assertTrue(it, depth(it) > 8) }
    }

    @Test
    fun coverPicturesAreNotTheVideo() {
        val i = ProbeParser.parse(
            """{"streams":[
            {"index":0,"codec_type":"video","codec_name":"mjpeg","width":500,"height":500,"disposition":{"attached_pic":1}},
            {"index":1,"codec_type":"audio","codec_name":"mp3","sample_rate":"44100","channels":2,"bit_rate":"320000","tags":{"language":"und"}},
            {"index":2,"codec_type":"audio","codec_name":"aac","disposition":{"default":1},"tags":{"language":"deu","title":"Kommentar"}}],
            "format":{"format_name":"mp3","duration":"12.5","size":"500000","tags":{"title":"Song","date":"1999"}},"chapters":[{"id":0},{"id":1}]}""",
        )
        assertNull(i.video)
        assertEquals(0, i.cover!!.index)
        assertEquals("the default track wins", 2, i.audio!!.index)
        assertEquals("", i.audios[0].language)
        assertEquals("deu", i.audios[1].language)
        assertEquals(12_500, i.durationMs)
        assertEquals("the bitrate follows from size and length", 320_000, i.bitrate)
        assertEquals(2, i.chapters)
        assertEquals("Song", i.tags["title"])
    }

    @Test
    fun missingFieldsDoNotStopTheParser() {
        val empty = ProbeParser.parse("{}", 42)
        assertTrue(empty.streams.isEmpty())
        assertEquals(0, empty.durationMs)
        assertEquals(42, empty.sizeBytes)
        val s = ProbeParser.parse("""{"streams":[{"codec_type":"video"},{"codec_type":"strange"}]}""").streams
        assertEquals("unknown", s[0].codec)
        assertEquals(1.0, s[0].sar, 0.0)
        assertEquals(0.0, s[0].fps, 0.0)
        assertEquals(StreamType.DATA, s[1].type)
        // Values ffprobe uses for "not known".
        val n = one(""""avg_frame_rate":"0/0","r_frame_rate":"90000/1","sample_aspect_ratio":"0:1","bit_rate":"N/A","duration":"N/A","field_order":"unknown"""")
        assertEquals(0.0, n.fps, 0.0)
        assertEquals(1.0, n.sar, 0.0)
        assertEquals(0, n.bitrate)
        assertFalse(n.interlaced)
    }

    @Test
    fun frameRateAndShape() {
        val s = one(""""avg_frame_rate":"30000/1001","r_frame_rate":"30000/1001","sample_aspect_ratio":"64:45","field_order":"tt"""")
        assertEquals(29.97, s.fps, 0.001)
        assertFalse(s.variableFps)
        assertTrue(s.interlaced)
        assertEquals(1920 * 64 / 45.0, s.displayWidth.toDouble(), 1.0)
        assertTrue("phones vary the frame rate", one(""""avg_frame_rate":"27/1","r_frame_rate":"30/1"""").variableFps)
        assertEquals("the average is missing in some files", 25.0, one(""""avg_frame_rate":"0/0","r_frame_rate":"25/1"""").fps, 0.0)
    }

    @Test
    fun longestStreamStandsInForAMissingLength() {
        assertEquals(9_000, ProbeParser.parse("""{"streams":[{"codec_type":"video","duration":"8.0"},{"codec_type":"audio","duration":"9.0"}],"format":{}}""").durationMs)
    }
}
