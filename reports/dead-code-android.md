# Toter Code Android (Aufraeumen 2026-12-15)

Branch: `feat/chat-live-review-polish` – nur Android-Seite, keine funktionalen Aenderungen, kein Commit, kein Push.

Vorgehen: Referenzzaehlung per Skript ueber `Android App/app/src/main` und `app/src/test` (inkl. String-Templates), Sichtpruefung der Treffer, zusaetzlich Android Lint (`lintDebug`, `UnusedResources`) fuer Ressourcen.

## Entfernt

### Kotlin (ungenutzte Imports, Referenzen = 0)
- `Android App/app/src/main/java/com/example/pcsteuerung/AppUpdater.kt`: Import `androidx.compose.material3.FilterChip`.
- `Android App/app/src/main/java/com/example/pcsteuerung/Chat.kt`: Importe `androidx.compose.foundation.layout.widthIn`, `androidx.compose.ui.draw.shadow`.
- `Android App/app/src/main/java/com/example/pcsteuerung/MainActivity.kt`: Importe `androidx.annotation.StringRes`, `androidx.compose.animation.core.Spring`, `androidx.compose.animation.core.spring`.
- `Android App/app/src/test/java/com/example/pcsteuerung/WarningsTest.kt`: Import `org.junit.Assert.assertFalse`.

### Kotlin (tote Deklarationen, Referenzen = 0 in main + test)
- `Android App/app/src/main/java/com/example/pcsteuerung/MainActivity.kt`: `private fun SettingsResetRow(enabled, onClick)` samt KDoc. Wurde nirgends aufgerufen (das Zuruecksetzen laeuft ueber die anderen Settings-Komponenten); Compose-Aufrufstellen: 0.
- `Android App/app/src/main/java/com/example/pcsteuerung/NetworkDiscovery.kt`: `fun localIpv4(context)`. Weder in main noch in Tests/XML referenziert; `discoverPcs` nutzt intern `discoveryWifiTarget`.
- `Android App/app/src/main/java/com/example/pcsteuerung/Modules.kt`: `ModuleStore.loadVersions(context)`. Einziger Aufrufer waere die Funktion selbst; die App nutzt `loadVersionsRaw` (MainActivity.kt:1446).
- `Android App/app/src/main/java/com/example/pcsteuerung/Routines.kt`: `RoutineInfo.triggerAt`, `RoutineInfo.triggerDays`. Beide Kurzformen haben 0 Referenzen (auch keine Tests); `trigger.type/at/days` werden direkt gelesen, `triggerType` bleibt.

### Ressourcen
- `Android App/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml`: von Android Lint als `UnusedResources` gemeldet; `AndroidManifest.xml` verweist mit `android:roundIcon` auf `@mipmap/ic_launcher`, nicht auf `ic_launcher_round` (Referenzen = 0). `ic_launcher.xml` bleibt.
- `Android App/app/src/main/res/values/strings.xml`: 39 Strings, jeweils einzige Fundstelle war die Definition selbst (zusaetzlich Lint `UnusedResources`), kein dynamisches `getIdentifier` in der App:
  `tab_control`, `tab_market`, `tab_energy`, `tab_settings`, `mode_simulation`, `setup_discover_sub`, `settings_accent_color`, `settings_backup_export_sub`, `settings_backup_import_sub`, `settings_backup_done`, `settings_reset_done`, `plugins_tile_games`, `plugins_tile_games_status`, `plugins_tile_games_empty`, `tile_control`, `tile_pending`, `sensors_down_up`, `sensors_no_disks`, `warnings_since_epoch`, `simulation_activated`, `module_timer_name`, `module_log_name`, `power_plan_basic`, `power_plan_status`, `power_plan_hibernate`, `power_plan_energy`, `section_connection`, `section_appearance`, `section_control`, `section_plugins`, `section_history`, `section_updates`, `section_data`, `section_about`, `autologon_confirm_title`, `autologon_confirm_text`, `autologon_disarm_confirm`, `chat_live`, `chat_session_fallback`.
  Die dadurch leere Kommentarzeile `<!-- Navigation -->` wurde mit entfernt. XML bleibt wohlgeformt.

## Bewusst behalten (Kandidaten, nicht sicher tot)
- `Chat.kt`: Felder `ChatSession.updatedAt`, `ChatMessages.cwd`, `ChatMessages.updatedAt`, `ChatMessages.total` werden in der UI nicht gelesen, aber `ChatTest.kt` prueft sie als Parservertrag (u. a. Z. 57, 64, 92, 115–117, 144–147, 177, 198, 226). Entfernen waere eine API-/Vertragsaenderung, daher nicht angefasst.
- `LiveStatus.kt`: `LiveStatusService.startWaitOnline(...)` hat 0 Aufrufer, ist aber oeffentlicher Einstieg fuer die dokumentierte Startphase; der zugehoerige Service-Intent `ACTION_WAIT_ONLINE`/`EXTRA_WAIT_SECONDS` bleibt als oeffentlicher Intent-Vertrag erreichbar. Nicht entfernt, nur als offener Kandidat genannt.
- `build.gradle.kts`: keine Dependency entfernt. Stichprobe: Gson, CameraX, ML Kit, Shizuku (im Code als `rikka.shizuku.*`), Lifecycle und Material Icons werden alle verwendet.
- Compiler-Warnungen (deprecated `Notification.Builder.addAction`, unnoetige Safe-Calls, `ExperimentalGetImage`-Annotation) sind kein toter Code und wurden nicht angefasst.
- Keine weiteren privaten/top-level Deklarationen mit 0 Referenzen gefunden; `CHAT_LIMIT` und `PAIRING_PATH` werden in String-Templates genutzt und bleiben.

## Testergebnis
- `cd "Android App"; .\gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**; 219 Tests in 16 Testsuiten, 0 Fehler, 0 Errors, 0 uebersprungen.
- `.\gradlew.bat lintDebug --console=plain` → **BUILD SUCCESSFUL**; keine `UnusedResources`-Meldungen mehr.
- Keine ADB-/Geraetetests, kein Release-Build (nicht noetig), kein Commit/Push.
