# Geplante Überarbeitung der Android-Oberfläche

Status: Entwurf – weitere Wünsche folgen. Noch nicht zur Umsetzung freigegeben.

## Referenzen

- `docs/screenshots/android-referenzen/chat.jpg`
- `docs/screenshots/android-referenzen/statusleiste.jpg`

## Allgemeine Größe und Gestaltung

- Schriften, Abstände und Icons verkleinern; die Oberfläche soll übersichtlich und gut lesbar bleiben.
- Am Stil des Chat-Layouts orientieren, ohne es 1:1 zu kopieren.

## Chat

- Die untere App-Navigation (Start, Steuern, System, Mehr) im Chat ausblenden. Sie soll grundsätzlich nur auf den Hauptseiten der ersten Ebene erscheinen und auf untergeordneten Seiten verschwinden.
- Die echte Android-Statusleiste oben mit Uhr, WLAN, Akku und weiteren Systemsymbolen sichtbar lassen, wie in `statusleiste.jpg`. Kein vollständiger Vollbildmodus; die Zurück-Navigation bleibt erhalten.

## PC Apps (früher Markt+)

- Apps als eigenständige Objekte mit eigenen Einstellungen behandeln.
- Als Raster mit drei Reihen und jeweils einem Icon gestalten.
- Beim Antippen eine App vergrößern und Aktionen anzeigen, etwa „Entfernen“ oder „Eine Runde aussetzen“. Weitere sinnvolle Aktionen vorschlagen.
- Vor der Umsetzung klären, was „eine Runde“ bedeutet und ob feste PC-Apps tatsächlich entfernt oder nur ausgeblendet werden sollen.

## Spiele hinzufügen und Bibliothek

- Eigene Bildschirmseite mit sichtbarer Android-Statusleiste oben und ohne untere App-Navigation.
- Automatisch auf dem PC nach installierten Spielen suchen und anschließend ein Spiel auswählen.
- Alternativ manuell eine Programmdatei suchen.
- Name, Bewertung und weitere sinnvolle Angaben erfassen. Die Darstellung der Bewertung soll in den Einstellungen zwischen Sternen (1–5) und Zahl wählbar sein.
- Hinzugefügte Spiele in einer Spielebibliothek anzeigen.
- Vor der Umsetzung klären, wie die Auswahl einer Programmdatei auf dem PC vom Android-Gerät aus erfolgen soll.

## Spiele-Optimierung

- Den Eintrag `whatsapp.root.exe` mit Entfernen-Button ersetzen.
- Dafür zuerst eine konkrete, sinnvolle Optimierungsfunktion vorschlagen und die Entscheidung abwarten, bevor sie umgesetzt wird.

## Steam

- Steam vollständig entfernen, auch im PC-Bereich. Vor der Umsetzung betroffene Funktionen und Daten prüfen.

## Vorgehen und Team

Dieser UI-Plan hat aktuell Vorrang; Sicherheits- und 1.0-Arbeiten bleiben für später vorgemerkt. Weitere Wünsche werden erst gesammelt. Keine Implementierung, bevor der Umfang geklärt ist.

1. Projektleitung bündelt Wünsche, priorisiert und prüft Ergebnisse.
2. UI-Research untersucht passende Android-Muster und Referenzen; anschließend werden konkrete Gestaltungsvorschläge abgestimmt.
3. Getrennte Entwicklungsaufgaben für UI und Funktionen/Daten festlegen; nur unabhängige Teile parallel bearbeiten. Für die spätere Implementierung gilt die DeepSeek-Harness-Vorgabe aus AGENTS.md.
4. Integration und Review: Navigation, Datenübernahme, Bedienbarkeit und Tests gemeinsam prüfen; anschließend Sichtprüfung auf einem Android-Gerät.

## Erste technische Erkenntnisse

- Android-Navigation und Spieleoberfläche liegen überwiegend in `Android App/app/src/main/java/` (insbesondere `MainActivity.kt`); Chat und PC-Apps haben eigene Dateien. Vor Änderungen die tatsächlichen Aufrufstellen prüfen.
- `whatsapp.root.exe` kann aus der gespeicherten Prozessliste stammen. Bestehende Benutzerdaten nicht pauschal löschen; zuerst die Ersatzfunktion abstimmen.
- Steam-Entfernung betrifft auch Benachrichtigungen, PC-Apps und möglicherweise die Spielsuche. Abhängigkeiten und Erhalt bestehender Spiele vor der Umsetzung klären.
- Für Bewertungen und Bibliothek Speicherung und Übernahme vorhandener Spiele planen. Die Android-Dateiauswahl sieht nicht automatisch Dateien auf dem PC.
- Eingebaute PC-Apps sind derzeit nicht löschbar; Bedeutung von „Entfernen“ klären.

## Gestaltungsleitplanken

- Kompakter gestalten, aber Android-Schriftgrößen respektieren und ausreichend große Bedienflächen beibehalten (Richtwert 48 dp). [Android: Barrierefreiheit](https://developer.android.com/guide/topics/ui/accessibility/apps)
- Die echte Android-Systemstatusleiste verwenden; Statussymbole und Benachrichtigungschips kontrolliert das System. Der Chip aus der Referenz kann je nach Gerät und Android-Version anders aussehen. [Android: Systemleisten](https://developer.android.com/design/ui/mobile/guides/foundations/system-bars)
- Systemleisten, Aussparungen und Tastatur bei Edge-to-edge berücksichtigen; Zurück-Navigation im Chat erhalten. [Android: Insets](https://developer.android.com/develop/ui/compose/system/insets)

