# Android-Redesign: Entscheidungen und Referenzstand

Referenz für die Funktionsseiten ist [funktionsseiten.html](funktionsseiten.html);
[material-3-expressive.html](material-3-expressive.html) bleibt der erste Entwurf für
Startseite und Farbwelt. Die HTML-Dateien sind **nur Designreferenz**: alle
Schaltflächen, Dialoge, Timer und Chat-Nachrichten laufen lokal im Browser und
sprechen kein Netzwerk an. Die echten Systemaktionen liegen unverändert in der
Compose-App (Agent bzw. Mini-Agent).

## Konkrete Entscheidungen

- **Ausschalt-Timer statt Material-TimePicker:** Die Dauer ist ein Countdown, keine
  Uhrzeit. Drei Zahlenfelder (Stunden 0–24, Minuten/Sekunden 0–59) plus vier
  Schnellwahl-Chips (30 Minuten, 1 Stunde, 2 Stunden, 4 Stunden). Gültig ist
  10 s bis 86 400 s; der Startknopf ist außerhalb dieses Bereichs deaktiviert,
  die Hinweiszeile nennt den Grund. Die Endzeit wird als „Heute um …“, „Morgen
  um …“ oder „am TT.MM.JJJJ um …“ angezeigt. Die Rechenlogik steht ohne
  Compose/Android in `TimerInput.kt` und ist mit `TimerInputTest.kt` geprüft.
- **Timer nicht mehr vom optionalen Modul abhängig:** Der Entwurf zeigt den Timer
  als festen Teil der Steuerungsseite. Die App bindet ihn deshalb nicht mehr an
  `MODULE_TIMER`; der Aufruf bleibt derselbe (`/shutdown?delay=<Sekunden>`).
  Das Modul bleibt im Marktplatz bestehen, der Verlauf-Knopf hängt weiter an
  `MODULE_LOG`.
- **Startknopf sendet nur nach ausdrücklichem Tippen:** Felder, Chips und
  Endzeit sind rein lokale UI. Kein Timer startet von selbst; die HTML-Vorschau
  simuliert das Ausschalten nur.
- **Gemeinsame Bausteine:** `ExpressiveUi.kt` bündelt Farbfläche (`feature`),
  Papierkarte (`box`), Zeile, Chip und Messwertbalken. Die Seiten verwenden
  weiterhin ihre bestehenden Datenflüsse, Dialoge, Berechtigungen und
  Callback-Signaturen; nur die Anordnung und Darstellung wurde umgebaut.
- **Palette:** Alle Farben kommen aus `MaterialTheme.colorScheme`, daher
  funktioniert die neue Anordnung auch mit One UI und Polygon. Die dicke
  Rundung und die große Typografie stammen aus der Palette `MATERIAL_YOU`.
- **Preview-App:** Der Build-Typ `preview` erbt von `debug`, trägt die App-ID
  `com.example.pcsteuerung.preview` und den Namen „PC Steuerung Preview“. Er
  ist eine eigenständige Installation und überschreibt die normale App nicht.
  Die Vorschau ist nicht mit den simulierten HTML-Aktionen zu verwechseln: die
  Preview-App spricht wie die normale App den echten Agenten an; destruktive
  Aktionen wurden bei der Geräteprüfung nicht ausgelöst.
- **Chat-Vorschau vs. App:** Im HTML sendet der Composer nur eine lokale
  Beispielnachricht. Die App behält ihr echtes Senden über `POST /chat/send`,
  Abbrechen und Polling; nur die Sitzungswahl wurde von Dropdown auf Chips
  umgestellt.
- **Wake & Login:** Der Entwurf fasst Vormerken, Herunterfahren und Wecken als
  Zeitleiste zusammen. Die App zeigt diesen Ablauf, ändert aber nichts an
  ADR-002 (Registry, Task, Keystore, Bestätigungen bleiben unverändert).

## Geprüft

- `funktionsseiten.html`: headless Edge über Playwright bei 390×844 und
  360×800; alle 15 Seiten ohne JavaScript-Fehler, Timer-Grenzwerte (9/10 s,
  24:00:00/24:00:01, Feldgrenzen), Schnellwahl, Start/Countdown/Abbruch,
  Bestätigungsdialoge, Service/Web-UI-Simulation, Routine anlegen/starten/
  entfernen, Regel anlegen, Profil ändern, Chat senden, Suche, Energieplan,
  Dunkelmodus; keine Netzwerkanfragen außer der lokalen Datei.
- `gradlew.bat testDebugUnitTest assemblePreview assembleDebug` (JDK 17,
  compileSdk 36): erfolgreich.
- Gerät (Samsung SM-A556B, Android 17): Preview-APK installiert und Start,
  Steuerung inkl. Timer-Schnellwahl und Dienste, Systemwerte, Energieplan,
  Routinen, Steam, Plugins, Markt+, Spiele, Warnungen, Wake & Login, Verlauf,
  Chat und Einstellungen per Screenshot geprüft. Keine destruktive Aktion
  ausgelöst.
