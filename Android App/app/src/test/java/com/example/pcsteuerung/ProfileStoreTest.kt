package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pruefungen fuer das robuste Einlesen der gespeicherten Profile. */
class ProfileStoreTest {

    @Test
    fun kaputtes_json_liefert_leere_liste() {
        assertEquals(emptyList<Profile>(), ProfileStore.decode("kein json"))
        assertEquals(emptyList<Profile>(), ProfileStore.decode("{"))
        assertEquals(emptyList<Profile>(), ProfileStore.decode(""))
    }

    @Test
    fun falsche_struktur_liefert_leere_liste() {
        assertEquals(emptyList<Profile>(), ProfileStore.decode("{\"host\":\"x\"}"))
        assertEquals(emptyList<Profile>(), ProfileStore.decode("[1, 2, 3]"))
        assertEquals(emptyList<Profile>(), ProfileStore.decode("[null]"))
    }

    @Test
    fun gueltige_profile_werden_gelesen() {
        val raw = """[{"id":"a","name":"PC","host":"192.168.1.2","port":"8000","defaultDelay":60}]"""
        val profiles = ProfileStore.decode(raw)
        assertEquals(1, profiles.size)
        assertEquals("a", profiles[0].id)
        assertEquals("192.168.1.2", profiles[0].host)
        assertTrue(profiles[0].miniPort.isNotEmpty())
    }
}
