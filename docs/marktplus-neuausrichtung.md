# Markt+ und Plugins – Problemnotiz

**Status:** Nutzerfeedback als Ausgangspunkt für die nächste Aufgabe. Noch kein
beschlossenes Design.

## Was aktuell stört

- Android-Funktionen wie Timer und Verlauf sind bereits in der App eingebaut.
  Markt+ schaltet sie über einen Installiert-Status frei, entfernt ihren Code
  aber nicht aus der App.
- Die Aufteilung sollte offenbar Platz sparen, wenn jemand bestimmte Funktionen
  nicht möchte. In der jetzigen Form erreicht sie dieses Ziel nicht.
- Markt+ enthält dadurch Einträge und Verwaltungsaufwand, die keinen klaren
  Nutzen bringen. Der Eindruck des Nutzers: Dort ist zu viel „Scheiß, der nicht
  sein sollte“.
- PC-Plugins werden im Markt angezeigt/installiert, ihre Detail- und
  Laufzeitverwaltung liegt aber separat auf der Plugins-Seite.

## Zielrichtung

Markt+ und Plugin-Verwaltung sollen von unnötigen oder nur scheinbar
installierbaren Einträgen bereinigt werden. Eine Funktion soll nur dann als
installierbar oder entfernbar erscheinen, wenn die Aktion tatsächlich etwas
Passendes bewirkt. Die konkrete Lösung und der gewünschte Umfang bleiben für die
nächste Aufgabe offen.

## Vorhandene Stellen im Code

- `Android App/app/src/main/java/com/example/pcsteuerung/Modules.kt` –
  Android-Module und lokale Installiert-Markierung.
- `Android App/app/src/main/java/com/example/pcsteuerung/MainActivity.kt` –
  Markt+-Ansicht mit Core, Android-Modulen, PC-Plugins und Cache-Status.
- `Android App/app/src/main/java/com/example/pcsteuerung/Plugins.kt` –
  Plugin-Katalogdaten und Status.
- `PC Agent Rust/src/main.rs` – Plugin- und Bundle-API-Routen.

## Noch zu klären

- Welche Funktionen sollen Nutzer wirklich optional hinzufügen oder entfernen
  können?
- Bedeutet „Platz sparen“ vor allem kleinere APK-Datei, weniger belegten
  Gerätespeicher oder eine aufgeräumtere Oberfläche?
- Sollen Markt+ und die Plugin-Seite zu einer Verwaltung zusammengeführt werden,
  oder soll Markt+ nur echte Erweiterungen anbieten?
