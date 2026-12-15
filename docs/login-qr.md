# Handy-Login per QR-Code (Payload-Version 2)

Die Web-UI kann im Tab **Einstellungen** (Karte „Handy-Anmeldung per QR-Code“)
und direkt auf der Abschlussseite der Ersteinrichtung einen Login-QR-Code für
die Android-App erzeugen. Der Schnellzugriff **„Handy-Login“** in der Kopfzeile
springt zur Karte. Der bisherige Setup-QR (`GET /pairing-info`,
`GET /pairing-qr.svg`) bleibt unverändert und enthält weiterhin keine
Zugangsdaten.

## Endpunkt

`POST /pairing-login-qr.svg`

- **Body (JSON, beide Felder optional):** `{"user":"...","password":"..."}`
- **Antwort:** SVG-QR mit `Content-Type: image/svg+xml; charset=utf-8` und
  `Cache-Control: no-store`.
- **Zugriff:** `localhost` mit CSRF-Header `X-PC-Steuerung: 1` oder LAN mit
  Admin-Basic-Auth (`WriteAuth`). `viewer` erhalten `403`.
- **Fehler:** `503` ohne LAN-IPv4, `400` bei zu langen Feldern (Benutzer max.
  128, Passwort max. 256 Zeichen), `422` wenn die Daten nicht in einen QR-Code
  passen.

Payload (JSON im QR-Code):

```json
{"app":"pc-steuerung","version":2,"host":"192.168.1.20","port":8000,"name":"Wohnzimmer-PC","mac":"AA:BB:CC:DD:EE:FF","user":"admin","password":"..."}
```

`mac` wird nur bei aktivem Wake-on-LAN gesetzt, `user` und `password` nur, wenn
sie nach dem Trimmen nicht leer sind. Version 1 (ohne Zugangsdaten) bleibt für
die Gerätesuche gültig.

## Sicherheit

- Der Login-QR enthält Benutzername und Passwort **im Klartext**. Nicht teilen,
  nicht abfotografieren, nicht in Chats posten.
- Der Agent kennt das Klartext-Passwort nicht (nur den PBKDF2-Hash). Das
  Passwort wird ausschließlich für das SVG verwendet: nicht gespeichert, nicht
  geloggt und nicht in JSON-Antworten zurückgegeben.
- Die Übertragung läuft wie die übrige Web-UI über HTTP im LAN (kein TLS).
  Nur in einem vertrauenswürdigen Heimnetz verwenden.
- Die Web-UI leert Passwortfeld und QR-Bild beim Ausblenden, Tabwechsel oder
  Gerätewechsel.
- **Ersteinrichtung:** Solange keine Zugangsdaten gesetzt sind
  (`GET /setup-status` → `required: true`), akzeptiert der Agent LAN-Zugriffe
  ohne Anmeldung (`auth.rs`). Die Web-UI weist darauf hin und erzeugt dann
  einen QR-Code ohne Passwort.

## Tests

Payload-Aufbau (Version 2, optionale Felder, Trimmen): `src/pairing.rs`.
Request-Felder: `src/routes.rs`. Prüfung: `cargo test` im Ordner
`PC Agent Rust`.
