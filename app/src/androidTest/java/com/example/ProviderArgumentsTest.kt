package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.hermes.emptyToolArguments
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// Run on ART as well as the JVM: their regex parsers disagree on a bare closing brace.
@RunWith(AndroidJUnit4::class)
class ProviderArgumentsTest {
    @Test fun emptyArgumentsOnAndroid() {
        assertTrue(emptyToolArguments("{}"))
        assertTrue(emptyToolArguments(" \n{\t }\r"))
        assertFalse(emptyToolArguments("{}{}"))
        assertFalse(emptyToolArguments("{\"command\":\"id\"}"))
    }
}
