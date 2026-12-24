# PC Steuerung · Einstellungen

[HTML-Mockup öffnen](einstellungen.html) · Entwurf für das Galaxy A55 · Alle PC-Daten in den Beispielen sind erfunden.

## 1. Leitidee

Die Übersicht beantwortet mit einem Blick, welchen PC die App steuert und wie sie sich gerade verhält. Oben stehen der aktive PC und ein direkter Verbindungstest, darunter fünf Bereiche für den Alltag und zwei für die Wartung. Jede Zeile zeigt ihren aktuellen Wert oder sagt, was sich dort erledigen lässt. Wer eine bestimmte Option sucht, erreicht sie von jeder Ebene aus über die Lupe.

## 2. Aufbau und Texte

Die eingerückten Einträge sind die tatsächlichen Zeilen, Felder oder Aktionen. Die Texte nach dem Gedankenstrich sind Untertitel oder Hilfetexte. Eckige Klammern stehen für dynamische Werte.

```text
Einstellungen
├─ Meine PCs — [Name] · [Adresse]:[Port]
│  ├─ Gespeicherte PCs — Tippe auf einen PC, um zu wechseln.
│  │  ├─ [Name] — Aktiv · [Adresse]:[Port] oder nur [Adresse]:[Port]
│  │  └─ [Stift] PC bearbeiten — Öffnet die Daten dieses PCs.
│  ├─ QR-Code scannen — Den Code findest du in der Weboberfläche am PC.
│  ├─ PC hinzufügen — Daten von Hand eingeben.
│  └─ PC hinzufügen / PC bearbeiten
│     ├─ QR-Code scannen — Name, Adresse, Port und Zugangsdaten einlesen.
│     ├─ Verbindung
│     │  ├─ PC-Name — Zum Beispiel Arbeitszimmer
│     │  ├─ IP-Adresse — Zum Beispiel 192.168.1.24
│     │  ├─ Port — Standard 8000
│     │  └─ Mini-Agent-Port — Standard 8001. Leer lassen zum Ausschalten.
│     ├─ Anmeldung
│     │  ├─ Benutzername — Wie in der Weboberfläche am PC
│     │  └─ Passwort — [Passwort anzeigen / Passwort verbergen]
│     ├─ PC wecken
│     │  ├─ MAC-Adresse — Adresse der Netzwerkkarte für Wake-on-LAN
│     │  └─ Broadcast-Adresse — Standard 255.255.255.255
│     ├─ Herunterfahren
│     │  └─ Standard-Timer — [60 Sekunden] bis zum Herunterfahren
│     ├─ Verbindung testen — Prüft die eingegebenen Daten.
│     ├─ Änderungen speichern — Übernimmt die Daten für diesen PC.
│     └─ PC entfernen — Entfernt das Profil von diesem Handy.
├─ Verbindung testen — Prüft direkt den aktiven PC.
├─ Steuerung — [Automatischer Start · Status alle 5 s]
│  ├─ PC-Service beim Öffnen starten — Startet den Service, wenn der PC an ist.
│  └─ Status aktualisieren — So oft fragt die geöffnete App den PC ab.
│     └─ 2 s / 5 s / 10 s / 30 s
├─ Benachrichtigungen — [PC-Status und 4 Ereignisse]
│  ├─ PC-Status anzeigen — Zeigt „PC ist an“ mit Herunterfahren und Ruhezustand.
│  └─ Ereignisse
│     ├─ Steam-Downloads — Zeigt den Namen des Spiels beim Laden.
│     ├─ Countdown — Zeigt die Zeit bis zum Herunterfahren und „Abbrechen“.
│     ├─ Warnungen — Meldet, wenn der PC einen Grenzwert überschreitet.
│     └─ PC startet — Zeigt, wann der PC nach dem Wecken erreichbar ist.
├─ Darstellung — [Material 3 Expressive · System]
│  ├─ Helligkeit — System / Hell / Dunkel
│  ├─ Design — Material 3 Expressive / One UI / Polygon (Testversion)
│  ├─ Akzentfarbe — Primär / Sekundär / Tertiär / Fehler / Oberfläche
│  └─ Kacheln pro Reihe — 2 / 3, nur bei One UI und Polygon
├─ Plugins — Verwalten und Startverhalten ändern
│  ├─ Plugins auf dem PC verwalten — Öffnet die vorhandene Plugin-Seite.
│  └─ Details nach dem Start schließen — Nach erfolgreichem Start zur Liste zurückkehren.
│     └─ [Plugin-Name] — An oder aus, einzeln je Plugin
├─ Verlauf — [200 Zeilen pro Abruf]
│  └─ Zeilen pro Abruf — 200 / 500 / 1000
├─ Sichern & zurücksetzen — Export, Import und Standardwerte
│  ├─ Einstellungen exportieren — Als JSON-Datei speichern.
│  ├─ Einstellungen importieren — Aus einer JSON-Datei übernehmen.
│  └─ Bereich zurücksetzen — Nur der gewählte Bereich erhält Standardwerte.
│     ├─ Darstellung — Helligkeit, Design, Akzentfarbe und Kacheln
│     ├─ Steuerung — Automatischer Start und Aktualisierungsintervall
│     ├─ Benachrichtigungen — PC-Status und vier Ereignisse
│     ├─ Verlauf — Zeilen pro Abruf
│     ├─ Plugins — Verhalten nach dem Start
│     └─ Updates — Installationsmethode
└─ Info & Updates — Version und Updates prüfen
   ├─ PC Steuerung — Version [installierte Version]
   ├─ Nach Updates suchen — Prüft die Veröffentlichungen auf GitHub.
   ├─ Update installieren — [Neue Version] herunterladen und installieren.
   ├─ Installationsmethode — System / Shizuku
   ├─ Bibliotheken — Verwendete Software und Hinweise
   ├─ Lizenz — Lizenz der App lesen
   ├─ Berechtigungen — Wofür die App Zugriff braucht
   └─ Projekt auf GitHub — Öffnet das Projekt im Browser.
```

**Bewusst zusammengelegt.** „Dauerkarte“ hat genau einen Schalter, „PC-Status anzeigen“. „Live-Karte“ heißt jetzt „Benachrichtigungen“. Die vier Ereignisse bleiben unabhängig. „Darstellung“ und „Design-Stil“ teilen sich einen Einstieg. „Status-Aktualisierung“ gehört zur Steuerung. „Sicherung“ und „Zurücksetzen“ teilen sich eine Seite, ebenso „Über die App“ und „Aktualisierungen“.

**Bewusst umbenannt.** „Service automatisch starten“ nennt jetzt den Zeitpunkt. „Manager offen lassen“ wird zu „Details nach dem Start schließen“. An bedeutet schließen, Aus bedeutet offen lassen. „Polygon (Testversion)“ behält die vorhandene Palette und ihren experimentellen Charakter. „Meine PCs“ ersetzt „PC-Profile“.

## 3. Bildschirm für Bildschirm

Die Rahmen zeigen die Reihenfolge. Eine Leerzeile trennt Gruppen. Jede Gruppe erhält eine gemeinsame Fläche. „›“ öffnet eine Seite oder Auswahl, „↗“ verlässt die App. Alle Seiten haben Zurück und Suche. Längere Inhalte scrollen.

### Übersicht und Suche

```text
←                              Lupe     ←  [ timer                 × ]
Einstellungen
                                        Meine PCs › PC bearbeiten
▣  Meine PCs                      ›     Standard-Timer              ›
   Arbeitszimmer · 192.168.1.24:8000    60 Sekunden
   ───────────────────────────────
          Verbindung testen             Benachrichtigungen
                                        Countdown                   ›
☷  Steuerung                      ›     Zeit bis zum Herunterfahren
   Automatischer Start · Status alle 5 s
◉  Benachrichtigungen             ›
   PC-Status und 4 Ereignisse
◐  Darstellung                    ›
   Material 3 Expressive · System
⊞  Plugins                        ›
   Verwalten und Startverhalten ändern
◷  Verlauf                        ›
   200 Zeilen pro Abruf

↓  Sichern & zurücksetzen         ›
   Export, Import und Standardwerte
ⓘ  Info & Updates                 ›
   Version und Updates prüfen
```

Der Test ist eine flache Textaktion mit eigenem Touch-Ziel. Währenddessen steht dort „Verbindung wird geprüft …“ mit kleinem Fortschrittskreis. Danach ersetzt „Verbunden · Erneut testen“ die Aktion. Bei Fehler bleibt der PC sichtbar. „PC nicht erreichbar. Prüfe WLAN und Adresse.“ oder „Anmeldung fehlgeschlagen. Prüfe die Zugangsdaten.“ Darunter „Erneut testen“ und „PC bearbeiten“. Keine grüne Online-Anzeige allein aufgrund eines gespeicherten Profils.

Die Lupe öffnet eine seitenübergreifende Suche mit Tastatur. Ohne Eingabe bleiben die bisherigen Inhalte sichtbar. Treffer zeigen Bereich, Titel und Untertitel. Auch „Dauerkarte“, „Live-Karte“, „Manager“, „Debug“, „Timer“ und „WoL“ finden die neuen Begriffe. Bei „Keine Treffer.“ folgt „Suche löschen“. Ein Treffer scrollt zum Feld und hebt es kurz hervor. Zurück stellt Suchtext und Trefferposition wieder her, ein weiteres Zurück die Ausgangsseite. Profilfelder beziehen sich auf den aktiven PC. Keine Passwörter oder QR-Inhalte indexieren.

### Meine PCs und Formular

```text
←                            Lupe     ←                            Lupe
Meine PCs                             PC bearbeiten
                                      [ QR-Code scannen ]
Gespeicherte PCs                      Verbindung
● Arbeitszimmer                ✎      [ PC-Name       Arbeitszimmer ]
  Aktiv · 192.168.1.24:8000            [ IP-Adresse     192.168.1.24 ]
○ Wohnzimmer                   ✎      [ Port                   8000 ]
  192.168.1.36:8000                   [ Mini-Agent-Port        8001 ]
                                      Anmeldung
[       QR-Code scannen        ]      [ Benutzername                ]
[        PC hinzufügen         ]      [ Passwort           ••••   ◉ ]
                                      Zugangsdaten findest du in der
Den QR-Code findest du in der         Weboberfläche am PC.
Weboberfläche am PC.                  PC wecken                  ˅
                                      Herunterfahren · 60 s      ˅
                                      [ Verbindung testen ]
                                      PC entfernen
                                      ────────────────────────────────
                                      [    Änderungen speichern    ]
```

Tippen auf Name oder Radiobutton wechselt sofort. Der Stift öffnet den gewählten PC ohne Wechsel. Die Bereiche „PC wecken“ und „Herunterfahren“ klappen auf. Bei einem Fehler oder Suchtreffer öffnet sich die passende Gruppe automatisch. Der Timer nutzt die vorhandene Zeitauswahl. Der Speichern-Knopf bleibt über Tastatur und Gestenbereich erreichbar.

„PC hinzufügen“ öffnet ein neues Formular mit Standardwerten. Scannen aus der Liste öffnet dasselbe Formular vorausgefüllt. Im Editor ersetzt ein Scan nur die fünf genannten Felder. Bei vorhandenen Eingaben zuerst „Daten aus QR-Code übernehmen? Name, Adresse, Port und Anmeldung werden ersetzt.“ Aktionen „Abbrechen“ und „Übernehmen“. Bei ungültigem Code „Das ist kein QR-Code für PC Steuerung.“ Bei fehlender Kameraerlaubnis „Kamerazugriff erlauben“ oder „Von Hand eingeben“. Ein abgebrochener Scan lässt die Eingaben stehen.

### Steuerung und Benachrichtigungen

```text
←                            Lupe     ←                            Lupe
Steuerung                             Benachrichtigungen

PC-Service beim Öffnen       [An]     PC-Status anzeigen           [An]
starten                               „PC ist an“ mit Herunterfahren
Startet den Service, wenn der         und Ruhezustand
PC an ist.
                                      Ereignisse
Status aktualisieren                  Steam-Downloads              [An]
[ 2 s | ✓ 5 s | 10 s | 30 s ]        Countdown                    [An]
                                      Warnungen                    [An]
                                      PC startet                  [Aus]
```

Der automatische Start weckt keinen ausgeschalteten PC. Bei leerem Mini-Agent-Port bleibt der globale Wunsch gespeichert. Die Zeile zeigt „Für diesen PC fehlt der Mini-Agent-Port.“ mit „PC bearbeiten“. Der Statustakt gilt für den normalen Abruf bei geöffneter App. Schnellabfragen beim Start und die Hintergrundabfragen bleiben getrennt.

Bei ausgeschaltetem PC-Status und aktiven Warnungen direkt unter „Warnungen“ einblenden „Ohne PC-Status ruft die App Warnungen nur ab, solange eine andere Live-Anzeige läuft.“ Bei blockierten Android-Mitteilungen steht oben „Android hat Benachrichtigungen für PC Steuerung ausgeschaltet.“ mit „Android-Einstellungen öffnen“. Gespeicherte Schalter bleiben sichtbar. Die Übersicht zählt aktivierte Ereignisse, etwa „Nur PC-Status“, „1 Ereignis“ oder „Alle aus“.

### Darstellung

```text
←                                  Lupe
Darstellung
┌─────────────────┬───────────────────┐
│ ⏻ Steuerung     │ ∿ Systemwerte     │
└─────────────────┴───────────────────┘
Helligkeit
[ ✓ System   |   Hell   |   Dunkel   ]

Design
Material 3 Expressive                ●
One UI                               ○
Polygon (Testversion)                ○

Akzentfarbe · Primär
[  ◉       ●       ●       ●       ●  ]

Kacheln pro Reihe        [ ✓ 2 | 3 ]
(nur bei One UI und Polygon)
```

Die Vorschau übernimmt sofort Helligkeit, Form, Akzent und Raster. Bei drei Spalten erscheint „Plugins“ als dritte Kachel. „System“ folgt Android. Ein Wechsel zu Expressive blendet die Spaltenwahl aus und bewahrt die letzte Auswahl für die Rückkehr. Bei „Oberfläche“ bleibt ein kontrastierender Auswahlring sichtbar.

### Plugins und Verlauf

```text
←                            Lupe     ←                           Lupe
Plugins                               Verlauf
Plugins auf dem PC verwalten   ›      Zeilen pro Abruf
                                      [ ✓ 200 | 500 | 1000 ]
Details nach dem Start schließen
Game Optimizer              [Aus]     Mehr Zeilen brauchen mehr Daten
System Monitor               [An]     und laden langsamer.
                                      Der PC verschiebt ältere Einträge
                                      von agent.log nach agent.log.1.
                                      Diese Auswahl löscht keine Einträge.
```

Ein fehlgeschlagener Plugin-Start lässt die Details offen. „Noch keine Plugins installiert.“ behält den Zugang zur Verwaltung. Bei fehlender Verbindung stattdessen „Plugins konnten nicht geladen werden.“ und „Erneut versuchen“. Die Auswahl im Verlauf wirkt beim nächsten Abruf.

### Sichern, zurücksetzen und aktualisieren

```text
←                               Lupe    ←                            Lupe
Sichern & zurücksetzen                  Info & Updates

Einstellungen exportieren         ›     PC Steuerung
Einstellungen importieren         ›     Version [Version]
Enthält Einstellungen und die           [ Nach Updates suchen ]
Auswahl der Module. PCs und             Installationsmethode      System ›
Passwörter bleiben außen vor.
                                        Über die App
Bereich zurücksetzen                    Bibliotheken                  ›
Darstellung                       ›     Lizenz                        ›
Steuerung                         ›     Berechtigungen                ›
Benachrichtigungen                ›     Projekt auf GitHub            ↗
Verlauf                           ›
Plugins                           ›
Updates                           ›
Deine PCs bleiben erhalten.
```

Export und Import öffnen den Android-Dateidialog. Abbrechen ist folgenlos. Nach dem Export „Einstellungen gespeichert.“ Bei Schreibfehler „Datei konnte nicht gespeichert werden. Anderen Speicherort wählen.“ Import prüft Format und Version vor der Bestätigung. Fehlertexte „Datei konnte nicht gelesen werden.“, „Diese Datei ist keine Sicherung von PC Steuerung.“ oder „Diese Version der Sicherung wird nicht unterstützt.“ Bei Fehlern bleiben die Einstellungen unverändert.

Ein Auswahlblatt für die Installationsmethode zeigt „System – Android führt dich durch die Installation.“ und „Shizuku – Verwendet die eingerichtete Shizuku-Verbindung.“ Auswahl übernimmt sofort. Bei fehlender Verbindung „Shizuku ist nicht erreichbar.“ mit „System verwenden“. Prüfung zeigt „Suche nach Updates …“, „Du hast die aktuelle Version.“, „Version [x] ist verfügbar.“ mit „Update installieren“ oder „Updates konnten nicht geprüft werden. Erneut versuchen.“ Beim Laden Fortschritt zeigen und doppelte Starts sperren. Bei Fehler „Installation fehlgeschlagen. Erneut versuchen.“ Die vorhandene Android-Bestätigung bleibt erhalten.

## 4. Visuelles System

| Element | Vorgabe |
|---|---|
| Schrift | Systemschrift der Palette. Seitentitel 32/40 sp, kompakt 22/28 sp, Gruppentitel 14/20 sp medium, Zeilen 16/24 sp medium, Untertitel 14/20 sp, Aktionen 14/20 sp medium. |
| Aufbau | 16 dp Außenrand, 16 dp zwischen Gruppen, 12–16 dp Innenrand, 12 dp zwischen Icon und Text. Zeilen mindestens 68 dp mit Untertitel und 56 dp ohne. Höhe wächst mit der Schrift. |
| Flächen | Eine Fläche je Gruppe, keine Schattenstapel. 1 dp dünne Trennlinien ab Textkante. Keine Versalien für Gruppen. |
| Symbole | Vorhandene Material Icons, etwa Computer, Tune, Notifications, Palette, Extension, History, SettingsBackupRestore, Info. 22–24 dp in 36 dp Farbflächen, nur in der Übersicht. Bei fehlenden Icons vorhandene Vektoren nutzen. |
| Material 3 Expressive | Leicht violetter Grund, 24 dp Gruppenradius, getönte Iconflächen, klar gefüllte Auswahl. Violett ist der Ausgangsakzent. |
| One UI | Hellgrauer Grund, weiße Gruppen mit 20 dp Radius, blaue Auswahl. Mehr Luft über dem Titel, beim Scrollen kompakt. Dunkel mit anthrazitfarbenen Flächen. |
| Polygon | 16 dp Radius, 1 dp Kontur, ruhige Flächen über dem geometrischen Verlauf. Dunkel in Marineblau, hell in blassem Blaugrau. Keine Muster unter Text. |
| Kontrast | Hintergrund und Text aus passenden surface/onSurface-Paaren. Dunkelmodus mit helleren Akzenten. 4,5 zu 1 für normalen Text anstreben. Fehler mit Text und Symbol kennzeichnen, auch wenn „Fehler“ als Akzent gewählt ist. |
| Bewegung | Auswahl und Farbwechsel 150 ms, Gruppen aufklappen 200 ms. Beim Navigieren kurze seitliche Bewegung. Androids Einstellung für reduzierte Bewegung respektieren. |

## 5. Verhalten und Bedienung

- Schalter, Radioauswahl, Segmente und Farbfelder ändern den gemeinsamen Einstellungszustand sofort. Keine Speicherleiste auf diesen Seiten. Feste Werte bekommen Segmente statt eines stufenlosen Reglers.
- Neue PCs erst beim Speichern anlegen und aktivieren. Bearbeiten eines anderen PCs lässt den aktiven PC unverändert. Beim Wechsel alte Testergebnisse entfernen und laufende Antworten dem geprüften PC zuordnen. Kein automatischer Wechsel bei Verbindungsfehler.
- Nur geänderte, gültige Formulare lassen sich speichern. Ein erreichbarer PC ist keine Voraussetzung. Der Test verwendet den Entwurf und speichert nichts. Passwort anfangs verdeckt, beim Verlassen wieder verbergen. Feldfehler direkt am Feld, etwa „Port muss zwischen 1 und 65535 liegen.“ oder „Prüfe die MAC-Adresse.“ Beim Zurückgehen mit Änderungen nachfragen.
- Entfernen nur bei mindestens zwei PCs. Beim letzten PC „Mindestens ein PC muss gespeichert bleiben.“ Beim aktiven PC den Nachfolger vor der Bestätigung nennen. Keine Aktion auf dem Windows-PC auslösen.
- Zurücksetzen ist pro Bereich möglich. Ein globaler Löschknopf entfällt. Die sechs Bereiche sind direkt unter der Sicherung sichtbar. Jeder Dialog nennt die betroffenen Werte. Das Zurücksetzen von Updates ändert nur die Methode.
- Einhändig erreichbar bleiben primäre Formularaktionen am unteren Rand. Auswahlblätter lassen sich durch Zurück oder Wischen schließen. Große Schriften dürfen Untertitel umbrechen lassen. Enge Segmente weichen einer vertikalen Radioauswahl. Gesten- und Tastaturabstände berücksichtigen.
- Mindestens 48 × 48 dp je Aktion. Die ganze Zeile schaltet genau einmal. TalkBack liest etwa „PC-Status anzeigen, Schalter, an“, „Arbeitszimmer, ausgewählt“ und „Arbeitszimmer bearbeiten“. Stift und Profilwahl sind getrennte Ziele. Dekorative Icons bleiben stumm. Testergebnisse als höfliche Live-Meldung vorlesen. Fokus nach Dialogschluss zum Auslöser zurückführen.

## 6. Dialogtexte

| Titel | Text | Aktionen |
|---|---|---|
| Änderungen verwerfen? | Deine Änderungen an diesem PC sind noch nicht gespeichert. | Weiter bearbeiten · Verwerfen |
| Arbeitszimmer entfernen? | Das Profil wird von diesem Handy entfernt. Danach ist Wohnzimmer aktiv. | Abbrechen · Entfernen |
| Einstellungen importieren? | Die Datei ersetzt deine App-Einstellungen und Modulauswahl. Deine PCs und Passwörter bleiben erhalten. | Abbrechen · Importieren |
| Darstellung zurücksetzen? | Helligkeit, Design, Akzentfarbe und Kachelanzahl erhalten ihre Standardwerte. Deine PCs bleiben erhalten. | Abbrechen · Zurücksetzen |
| Benachrichtigungen zurücksetzen? | PC-Status, Downloads, Countdown, Warnungen und Startanzeige werden wieder eingeschaltet. | Abbrechen · Zurücksetzen |
| Update installieren? | Version [x] von GitHub herunterladen und mit [Methode] installieren? | Abbrechen · Installieren |

Beim Entfernen eines inaktiven PCs entfällt der zweite Satz. Für die übrigen Rücksetzdialoge die Feldlisten aus Abschnitt 2 einsetzen. Erfolg knapp bestätigen, etwa „Verlauf zurückgesetzt.“ Bei alten Sicherungen mit PCs zusätzlich „PC-Profile aus der Datei wurden übersprungen.“

## 7. HTML-Mockup

[einstellungen.html](einstellungen.html) enthält vier Handyrahmen mit 390 × 844 CSS-Pixeln. Übersicht hell und dunkel, PC-Liste und Darstellung. Die letzte Ansicht lässt Design, Helligkeit, Akzent und Raster lokal ausprobieren. Die ersten drei sind Standbilder. Keine externen Schriften, Bibliotheken, Netzwerkzugriffe oder echten PC-Aktionen.

## 8. Umsetzung in Jetpack Compose

In `MainActivity.kt` bleiben `SettingsTab` und die vorhandenen Callbacks die Verbindung zur App. Den Inhalt von `SettingsOverview` durch die drei Gruppen ersetzen. `ProfileCard` in kompakte PC-Zeile und Textaktion zerlegen. `SettingsGroup`, `SettingsGroupDivider`, `SettingsOverviewRow` und `SettingsSwitchRow` weiterverwenden. Einzelne `SettingsRowCard`- und `SettingsDetailCard`-Hüllen in Gruppen entfallen.

```text
SettingsTab
└─ Scaffold + SettingsPageHeader + BackHandler
   ├─ SettingsSearchResults(query, entries, onSelect)
   └─ LazyColumn je SettingsDestination
      ├─ SettingsOverview(active, settings, testState)
      ├─ PcListScreen(profiles, activeId, onSwitch, onEdit, onAdd)
      ├─ PcEditorScreen(draft, errors, testState, onSave)
      ├─ ControlSettings(settings, active, onSettingsChange)
      ├─ NotificationSettings(settings, onSettingsChange)
      ├─ AppearanceSettings(settings, onSettingsChange)
      │  └─ TilePreview + SingleChoiceSegmentedButtonRow + RadioButton
      ├─ PluginPreferences(plugins, settings, onSettingsChange)
      ├─ HistorySettings(settings, onSettingsChange)
      ├─ BackupSettings(onExport, onImport, onResetArea)
      └─ AboutAndUpdates(versionName, updateState, onCheck, onInstall)
```

1. **Navigation.** Vorhandenes `SettingsDestination` um Übersicht, PC-Liste, Editor, Steuerung und Plugins ergänzen. `LIVE_CARD` wird Benachrichtigungen, `RESET` geht in `BACKUP` auf. Ziel, Suchtext, Ausgangsziel und Scrollposition pro Seite mit `rememberSaveable` halten. Für Suche `SettingsSearchEntry`, `matchesSettingsQuery` und `searchSettings` aus `Settings.kt` mit stabilen Zielschlüsseln nutzen. Aliase separat zuordnen. Treffer per `LazyListState.animateScrollToItem` ansteuern. Kein neuer Navigationsrahmen.
2. **Daten.** `AppSettings` und `AppSettingsStore` bleiben die Quelle. Sofortige Änderungen über `onSettingsChange(settings.copy(...))`. Vorhandene Schlüssel und Enum-Werte erhalten. Alle Texte in `res/values/strings.xml`, Mengen mit `plurals`. `Theme.kt` liefert Farben, Typografie und Formen.
3. **Profile.** Den bisherigen gemeinsamen Profilblock trennen. `addProfile()` erst beim Speichern persistieren. `saveProfile(updated)` über die Profil-ID zuordnen. Beim Bearbeiten das bestehende Profil kopieren, damit Auto-Login-Felder erhalten bleiben. Entwurf und Passwort nur im Arbeitsspeicher halten, keine Zugangsdaten in Navigation, Logs oder Saved State. Bestehende QR-Auswertung und Validierung teilen. `onTestConnection: () -> Unit` um den zu prüfenden Profilentwurf erweitern. Ladezustand, Erfolg und Fehler nach Änderung der Eingaben verwerfen. Ein Test darf den Service nicht starten.
4. **Schalter.** `onlineCard` genau einmal, daneben `liveDownloads`, `liveCountdown`, `liveWarnings`, `liveStarting`. `miniAutoStart` und `refreshSeconds` unter Steuerung. Laufende `LiveStatusService`-Instanz bei geänderten Optionen aktualisieren. Für Plugins die bestehende Reihenfolge `pluginAutoClose[id] ?: pluginAutoClose["*"] ?: false` beibehalten. Das bestehende Plugin-Detail greift auf denselben Zustand zu.
5. **Rücksetzen.** In `Settings.kt` sowohl `settingsAreaFields` als auch `resetSettingsArea` anpassen. `refreshSeconds` von APPEARANCE nach CONTROL, `onlineCard` von CONTROL nach LIVE_CARD. Defaults aus `AppSettings()` beziehen. Das ändert die Gruppenzuordnung für künftiges Zurücksetzen, keine gespeicherten Werte.
6. **Sicherung.** Der aktuelle Export schreibt über `settingsExportProfile` Name, Host, Port und MAC. Für den gewünschten Export das Feld `profiles` und den Parameter aus `settingsExportJson` sowie dessen Aufrufern entfernen. Modulauswahl erhalten. `parseSettingsImport` soll Altdateien weiterhin lesen und Profile ignorieren. Vorhandene Android-Dateidialoge, Update-Logik und Shizuku-Anbindung weiterverwenden.
7. **Abnahme bei Umsetzung.** `SettingsTest.kt` für Suchbegriffe, die sechs unabhängigen Rücksetzbereiche und Sicherungen ohne Profildaten ergänzen. In `ProfileStoreTest.kt` den letzten PC und Bearbeiten eines inaktiven PCs prüfen. Mit Testdaten Offline-Speichern, abgebrochenen Scan, veraltete Testantwort, große Schrift, TalkBack und alle Paletten in Hell/Dunkel prüfen. Keine echten PC-Aktionen auslösen.
