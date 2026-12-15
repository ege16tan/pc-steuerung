# Verifikation Android – Commit `9c0f54d`

Stand: 15.12.2026, Branch `feat/chat-live-review-polish`. Kein ADB/Handy, kein Push, kein Commit.

## Geprueft

- **Umfang:** `git show --stat 9c0f54d` aendert auf Android-Seite nur `ProfileStore.kt` und neu `ProfileStoreTest.kt`. `MainActivity.kt`, `Chat.kt`, `LiveStatus.kt`, `Core.kt` sind unveraendert; Arbeitsbaum unter `Android App` ist sauber.
- **ProfileStore.decode:** `runCatching { JSONArray(...) ... getJSONObject(i) ... }.getOrDefault(emptyList())` faengt kaputtes JSON, falsche Wurzelstruktur und Nicht-Objekt-Eintraege ab. `optString`/`optInt`/`optBoolean` bleiben tolerant, fehlende Felder werden wie bisher defaultet (`id` neu, `miniPort` "8001").
- **Keystore/Altbestand:** `load` erkennt Klartext-Altdaten weiter ueber `trim().startsWith("[")` (Base64-Paket beginnt mit Versionsbyte 2, nie mit `[`). Gueltige Klartext-Arrays werden unveraendert migriert (`save` verschluesselt, entfernt Alt-Keys). Schluessel-/Formatfehler liefern ueber `KeystoreCodec.decrypt` weiterhin `null` -> leere Liste, kein Absturz. `encode` und `save` unveraendert, also keine Formatregression.
- **Profil-Aufrufer:** `MainActivity` (`active == null` -> SetupScreen), `BootReceiver` (`?: return`) und `LiveStatusService` vertragen eine leere Liste.
- **ProfileStoreTest:** 3 sinnvolle JVM-Tests (kaputtes JSON, falsche Struktur inkl. `[1,2,3]`/`[null]`, gueltiges Profil). `org.json:json:20240303` ist als Testabhaengigkeit vorhanden; Test laeuft wirklich und ist gruen.
- **Rust-Vertraeglichkeit:**
  - `/abort`: Android wertet Fehler aus. `LiveStatusService.abortShutdown` startet den Loop nur bei 2xx neu und zeigt sonst `notificationAbortFailed`; `MainActivity.runAction` zeigt nur bei 2xx die Erfolgsmeldung, sonst `HTTP 500: ...`. Dass `pending` bei Fehler serverseitig stehen bleibt, passt zum weiterlaufenden Countdown.
  - **Open-Modus/Auth:** Android nutzt `/pairing-info` (bleibt ohne Auth) fuer Discovery/MAC; 401 auf `/status` wird in `parseStatus` als „Login fehlt oder falsch“ (ERROR) dargestellt, in `LiveStatusService`/`parseLiveStatus` als nicht verfuegbar behandelt. Kein Absturz, kein falsches „Online“.
  - **Chat:** `/chat/*` und `working` in `routes.rs` unveraendert; `Chat.kt` liest `working` per `optBoolean("working", false)`.
- **Keine Fehler in den Android-Aenderungen gefunden**, daher keine Aenderung an `Android App/app/src/main/**` oder `test/**` noetig.

## Testlauf

`cd "Android App"; .\gradlew.bat testDebugUnitTest assembleDebug --console=plain`

- Ergebnis: **BUILD SUCCESSFUL**.
- Testaufgabe frisch ausgefuehrt (Testresultate vorher geloescht): **16 Suiten, 219 Tests, 0 Failures, 0 Errors**; `ProfileStoreTest`: 3/3 gruen.
- `assembleDebug`: erfolgreich (UP-TO-DATE, keine Quelländerung seit dem letzten erfolgreichen Package-Lauf), `app-debug.apk` vorhanden (36.175.068 Bytes).

## Restrisiken / offene Punkte (nicht im Android-Scope geaendert)

- Review-Befunde **28** (Warnungs-IDs/`seen`-Beschneidung) und **29** (Markdown-Links ohne Ziel) sind laut `reports/improvements-applied.md` bewusst nicht umgesetzt; unveraendert offen (P3).
- Einzelner kaputter Eintrag in einem sonst gueltigen Array verwirft die ganze Liste (dokumentiertes Verhalten, kein Datenverlust auf der Platte, da nicht gespeichert wird). Nur relevant bei manuell beschaedigtem Store.
- **Passwort-Trimmen:** `/setup` trimmt jetzt, Login-QR und Android-QR-Parser ebenfalls; die manuelle Passworteingabe in Android (Setup/Profil) trimmt nicht. Fuer ueber `/setup` angelegte Konten ist das ohne Rand-Leerzeichen identisch; wer ein Passwort mit Rand-Leerzeichen manuell eintippt, sendet die Leerzeichen mit. `POST /users` (routes.rs:1718) trimmt das Passwort weiterhin nicht, waehrend der QR-Parser trimmt – das ist ein Rust-/Produktentscheid, keine Android-Regression dieses Commits.
- Keine Geraete-/Instrumentationstests (kein ADB/Handy), daher nur JVM-Tests + Debug-Build bestaetigt.
