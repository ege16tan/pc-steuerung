package com.example.pcsteuerung

import android.content.Context
import org.json.JSONArray

/**
 * Persistiert installierte Modul-IDs aus der frueheren Markt+-Zeit.
 * Das Modulsystem selbst (Katalog, Versionen, Update-Hinweis) ist entfernt;
 * die gespeicherten IDs werden nur noch fuer Sicherungen/Import gelesen und
 * geschrieben. Module fuer die ganze App gelten unter eigenem Key.
 */
object ModuleStore {

    private const val PREFS = "settings"
    private const val KEY_MODULES = "installed_modules"

    fun load(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MODULES, null) ?: return emptySet()
        return try {
            val arr = JSONArray(raw)
            val out = LinkedHashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val id = arr.optString(i).trim()
                if (id.isNotEmpty()) out.add(id)
            }
            out
        } catch (e: Exception) {
            // Kaputter Altspeicher darf die App nicht am Start hindern.
            emptySet()
        }
    }

    fun save(context: Context, ids: Set<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODULES, arr.toString())
            .apply()
    }
}
