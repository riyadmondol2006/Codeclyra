package com.riyadm.codeclyra.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateInfoTest {
    private val hash = "a".repeat(64)
    private fun text(name: String = "1.0.7", code: Int = 7, sum: String = hash, size: Long = 5) =
        """{"versionName":"$name","versionCode":$code,"notes":"- New","later":true,"files":{"arm64-v8a":{"url":"https://x/a.apk","size":$size,"sha256":"$sum"},"universal":{"url":"https://x/u.apk","size":9,"sha256":"$hash"}}}"""

    @Test
    fun readsTheDescriptionOfARelease() {
        val i = UpdateInfo.parse(text())!!
        assertEquals("1.0.7", i.versionName); assertEquals(7, i.versionCode); assertEquals("- New", i.notes)
        assertEquals("the smaller file", "https://x/a.apk", i.fileFor(listOf("arm64-v8a"))!!.url)
        assertEquals("a CPU type without its own file", "https://x/u.apk", i.fileFor(listOf("x86", "riscv64"))!!.url)
        assertNull(i.copy(files = i.files - "universal").fileFor(listOf("x86")))
    }

    @Test
    fun refusesAnythingElse() {
        for (t in listOf("", "<html>Not found</html>", "{}", "[]", text(code = 0), text(name = ""), text(name = "../../x"), text(sum = "abc"), text(sum = "A".repeat(64)), text(size = 0))) assertNull(t, UpdateInfo.parse(t))
        assertNotNull(UpdateInfo.parse(text(name = "2.0.0-beta+1")))
    }
}
