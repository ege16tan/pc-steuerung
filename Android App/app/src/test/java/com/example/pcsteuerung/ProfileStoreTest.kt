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

    @Test
    fun neuesProfilNutzt47821_undBestandsprofileBehalten8000() {
        assertEquals("47821", Profile(id = "neu").port)
        assertEquals("8000", ProfileStore.decode("""[{"id":"alt","host":"192.168.1.2"}]""").single().port)
        assertEquals("8000", ProfileStore.decode("""[{"id":"alt","host":"192.168.1.2","port":"8000"}]""").single().port)
    }

    @Test
    fun neues_profil_wird_angehaengt_und_aktiv() {
        val a = Profile(id = "a", host = "192.168.1.2")
        val b = Profile(id = "b", host = "192.168.1.3")
        val (list, active) = ProfileStore.upsertProfiles(listOf(a), b, "a")
        assertEquals(listOf("a", "b"), list.map { it.id })
        assertEquals("b", active)
    }

    @Test
    fun bearbeiten_laesst_den_aktiven_pc_unveraendert() {
        val a = Profile(id = "a", name = "Wohnzimmer", host = "192.168.1.2")
        val b = Profile(id = "b", name = "Arbeitszimmer", host = "192.168.1.3")
        val (list, active) = ProfileStore.upsertProfiles(
            listOf(a, b),
            b.copy(name = "Büro"),
            activeId = "a",
        )
        assertEquals("a", active)
        assertEquals(listOf("Wohnzimmer", "Büro"), list.map { it.name })
    }

    @Test
    fun letzter_pc_laesst_sich_nicht_entfernen() {
        val a = Profile(id = "a", host = "192.168.1.2")
        assertTrue(ProfileStore.removeProfile(listOf(a), "a", "a") == null)
        assertTrue(ProfileStore.removeProfile(listOf(a), "unbekannt", "a") == null)
    }

    @Test
    fun entfernen_des_aktiven_pc_wechselt_zum_naechsten() {
        val a = Profile(id = "a", host = "192.168.1.2")
        val b = Profile(id = "b", host = "192.168.1.3")
        val result = ProfileStore.removeProfile(listOf(a, b), "a", "a")!!
        assertEquals(listOf("b"), result.first.map { it.id })
        assertEquals("b", result.second)
        // Inaktiven PC entfernen laesst den aktiven PC stehen.
        val other = ProfileStore.removeProfile(listOf(a, b), "b", "a")!!
        assertEquals(listOf("a"), other.first.map { it.id })
        assertEquals("a", other.second)
    }
}
