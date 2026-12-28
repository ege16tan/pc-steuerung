package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Test

class GameMetadataTest {
    @Test
    fun `gameMetaKey normalisiert Schreibweise und Leerzeichen`() {
        assertEquals("alan wake", gameMetaKey("  Alan   Wake  "))
        assertEquals("", gameMetaKey("   "))
        assertEquals("alan wake#108710", gameMetaCacheKey("Alan Wake", 108710))
        assertEquals("alan wake", gameMetaCacheKey("Alan Wake"))
    }

}
