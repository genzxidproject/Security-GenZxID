package com.example

import com.example.data.sftp.*
import org.junit.Assert.*
import org.junit.Test

class EditableTextTest {
    private fun roundTrip(content: String) = content.toByteArray().let { EditableText.decode("/a", it) }.let { String(it.encode(it.text)) }

    @Test fun lineEndingsAndByteOrderMarkSurvive() {
        for (content in listOf("", "a", "a\nb\n", "a\r\nb\r\n", "a\r\nb\n", "a\rb", "\uFEFFa\r\nb", "é界\n")) assertEquals(content, roundTrip(content))
        val windows = EditableText.decode("/a", "a\r\nb".toByteArray())
        assertEquals("a\nb", windows.text)
        assertEquals("a\r\nc\r\nb", String(windows.encode("a\nc\nb")))
        assertEquals(EditIssue.NOT_TEXT, assertThrows(EditException::class.java) { EditableText.decode("/a", byteArrayOf(0xC3.toByte(), 0x28)) }.issue)
    }

    @Test fun accessBitsAreReadFromTheListing() {
        assertEquals("755", accessBits("drwxr-xr-x")!!.toString(8))
        assertEquals("640", accessBits("-rw-r-----")!!.toString(8))
        assertEquals("setuid with run, sticky without", "754", accessBits("-rwsr-xr-T")!!.toString(8))
        assertNull(accessBits("-"))
        assertNull(accessBits("-rw?r--r--"))
    }
}
