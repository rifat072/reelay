package app.reelay.domain

import app.reelay.domain.model.FileCategory
import app.reelay.domain.model.StreamType
import app.reelay.domain.player.CommandException
import app.reelay.domain.util.FileNames
import app.reelay.domain.util.MediaUris
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileNamesTest {
    @Test
    fun `sanitize strips path traversal and directories`() {
        assertEquals("passwd", FileNames.sanitize("../../etc/passwd"))
        assertEquals("movie.mkv", FileNames.sanitize("C:\\Users\\me\\movie.mkv"))
        assertEquals("evil.mp4", FileNames.sanitize("/sdcard/../evil.mp4"))
        assertEquals("a b.mp4", FileNames.sanitize("a<>|? b.mp4"))
    }

    @Test
    fun `sanitize rejects empty and dot names`() {
        assertNull(FileNames.sanitize(".."))
        assertNull(FileNames.sanitize("   "))
        assertNull(FileNames.sanitize("../"))
        assertEquals("hidden.mp4", FileNames.sanitize(".hidden.mp4"))
    }

    @Test
    fun `sanitize removes control characters and keeps unicode`() {
        assertEquals("Film été.mkv", FileNames.sanitize("Film\u0000 été.mkv"))
        assertTrue(FileNames.sanitize("映画.mp4") == "映画.mp4")
    }

    @Test
    fun `long names keep their extension`() {
        val long = "a".repeat(400) + ".mkv"
        val result = FileNames.sanitize(long)!!
        assertTrue(result.length <= 150)
        assertTrue(result.endsWith(".mkv"))
    }

    @Test
    fun `categories`() {
        assertEquals(FileCategory.VIDEO, FileNames.categoryOf("x.MKV"))
        assertEquals(FileCategory.AUDIO, FileNames.categoryOf("x.flac"))
        assertEquals(FileCategory.SUBTITLE, FileNames.categoryOf("x.en.srt"))
        assertNull(FileNames.categoryOf("x.exe"))
    }

    @Test
    fun `pretty titles`() {
        assertEquals("The Movie 2024 1080p", FileNames.prettyTitle("The.Movie_2024.1080p.mkv"))
    }
}

class MediaUrisTest {
    @Test
    fun `valid urls`() {
        assertEquals("https://example.com/a.m3u8", MediaUris.parseRemoteUrl(" https://example.com/a.m3u8 ").url)
        assertEquals("http://192.168.1.2:8000/movie%20one.mp4", MediaUris.parseRemoteUrl("http://192.168.1.2:8000/movie one.mp4").url)
        MediaUris.parseRemoteUrl("rtsp://user:pass@cam.local:554/stream")
    }

    @Test
    fun `invalid urls throw friendly errors`() {
        assertFailsWith<CommandException> { MediaUris.parseRemoteUrl("") }
        assertFailsWith<CommandException> { MediaUris.parseRemoteUrl("example.com/video.mp4") }
        assertFailsWith<CommandException> { MediaUris.parseRemoteUrl("file:///sdcard/secret.mp4") }
        assertFailsWith<CommandException> { MediaUris.parseRemoteUrl("javascript:alert(1)") }
        assertFailsWith<CommandException> { MediaUris.parseRemoteUrl("http://") }
    }

    @Test
    fun `kodi style headers are parsed`() {
        val parsed = MediaUris.parseRemoteUrl("https://cdn.example.com/live.m3u8|Referer=https%3A%2F%2Fsite.com%2F&User-Agent=Foo")
        assertEquals("https://cdn.example.com/live.m3u8", parsed.url)
        assertEquals("https://site.com/", parsed.headers["Referer"])
        assertEquals("Foo", parsed.headers["User-Agent"])
    }

    @Test
    fun `header injection is rejected`() {
        val headers = MediaUris.sanitizeHeaders(mapOf("X-Test" to "a\r\nEvil: 1", "Good" to "ok", "Bad Name" to "x"))
        assertEquals(mapOf("Good" to "ok"), headers)
    }

    @Test
    fun `stream type inference`() {
        assertEquals(StreamType.HLS, MediaUris.inferStreamType("https://x.com/path/master.m3u8?token=1"))
        assertEquals(StreamType.DASH, MediaUris.inferStreamType("https://x.com/manifest.mpd"))
        assertEquals(StreamType.HLS, MediaUris.inferStreamType("https://x.com/play?type=m3u8"))
        assertEquals(StreamType.RTSP, MediaUris.inferStreamType("rtsp://cam/stream"))
        assertEquals(StreamType.AUTO, MediaUris.inferStreamType("https://x.com/movie.mp4"))
    }

    @Test
    fun `titles from urls`() {
        assertEquals("Big Buck Bunny", MediaUris.titleFromUrl("https://x.com/videos/Big_Buck_Bunny.mp4?x=1"))
        assertEquals("show1", MediaUris.titleFromUrl("https://x.com/show1/hls/master.m3u8"))
        assertEquals("x.com", MediaUris.titleFromUrl("https://x.com/"))
    }
}
