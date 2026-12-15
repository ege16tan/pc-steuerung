# PC Steuerung Chat-Bruecke

Diese Host-Erweiterung startet einen kleinen HTTP-Server nur auf `127.0.0.1:17890`:

- `GET /ping` – Lebenszeichen.
- `POST /prompt` mit `{"sessionId":"session-...","text":"..."}` – speist die Nachricht
  ueber `ctx.sessionController.prompt` (Modus `queue`) in eine laufende DSH-Sitzung ein.

Der Rust-Agent von PC Steuerung (`POST /chat/send`) nutzt diese Bruecke, damit
Nachrichten aus der Android-App im Chat ankommen. Es werden keine Inhalte
gespeichert oder geloggt; der Server ist nur lokal erreichbar und wird beim
Beenden der Erweiterung geschlossen.

Grenzen: max. 8000 Zeichen, max. 64 KiB Anfrage, kein Datei- oder Bildversand.
