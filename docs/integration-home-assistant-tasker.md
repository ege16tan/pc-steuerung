# Home Assistant und Tasker einbinden

Der PC-Agent bringt alles mit, was für Home Assistant und Tasker nötig ist: eine
HTTP-API mit Basic Auth auf Port `8000`. Diese Anleitung zeigt, wie du sie aus dem
Heimnetz nutzt – ohne neues Plugin, ohne Add-on, ohne Cloud und ohne Änderung am
Agenten. Kopierfertige Vorlagen stehen im
[HA-Paket](integration/home-assistant-package.yaml).

## Voraussetzungen und Sicherheit

- Der Agent läuft und ist im LAN unter `http://<PC-IP>:8000` erreichbar; die
  Ersteinrichtung in der Web-UI ist abgeschlossen.
- Home Assistant (getestete Syntax: 2024.8+) oder Tasker erreicht den PC im selben
  Netz. Die Windows-Firewall bleibt auf `LocalSubnet` begrenzt, es gibt **keine**
  Portfreigabe ins Internet.
- **Basic Auth:** Benutzername und Passwort aus der Web-UI-Einrichtung. Für
  schreibende Befehle (`POST`) braucht der Benutzer die Rolle **`admin`**; mit
  **`viewer`** gehen nur lesende Aufrufe, schreibende beantwortet der Agent mit
  `403`. Fehlende oder falsche Zugangsdaten ergeben `401`.
- Der Agent spricht **HTTP im Klartext**. Benutzername und Passwort liegen als
  Base64 auf der Leitung – das ist nur fürs Heimnetz gedacht. Zugangsdaten
  gehören ausschließlich in `secrets.yaml` bzw. in Tasker-Variablen, nie in
  Dateien, Screenshots oder ins Repository.
- Der Header `X-PC-Steuerung: 1` ist nur für schreibende Aufrufe **von localhost**
  nötig (CSRF-Schutz der Web-UI). Aus dem LAN genügt Basic Auth; der Header ist
  dort nicht erforderlich.
- **Aktionen sind echt.** Es gibt keinen Simulationsmodus. `POST /shutdown` und
  `POST /hibernate` fahren den PC wirklich herunter bzw. versetzen ihn in den
  Ruhezustand.

## Endpunkte des Agenten

Lesend (Rolle `viewer` oder `admin`):

| Methode | Pfad | Rückgabe (Auszug) |
|---|---|---|
| GET | `/status` | `online`, `host`, `device_name`, `power_plan`, `pending_shutdown` (verbleibende Sekunden, `0` = kein Countdown), `pending_seconds` (geplante Gesamtdauer), `bind_address`, `webui_enabled`, `wol_enabled`, `setup_required`, `role` |
| GET | `/metrics` | `cpu_percent` (erste Antwort `null`), `cpu_cores`, `ram_used_mb`, `ram_total_mb`, `ram_percent`, `uptime_s` |
| GET | `/sensors` | `cpu`, `ram`, `gpu`, `network`, `disks`, `fans`, `temperatures` – nicht messbare Teile kommen mit `available: false` und `reason`, nie mit erfundenen Werten |
| GET | `/warnings`, `/events`, `/routines`, `/steam`, `/downloads`, `/ping` | Warnungen, Ereignisse, Routinen, Steam-Status, Downloads, Verbindungstest |

Schreibend (nur Rolle `admin`, aus dem LAN ohne CSRF-Header):

| Methode | Pfad | Wirkung |
|---|---|---|
| POST | `/shutdown?delay=60` | Herunterfahren in `delay` Sekunden (`0..86400`; fehlt `delay`, gilt `0` = sofort). **Echt.** |
| POST | `/abort` | Laufendes Herunterfahren abbrechen. **Echt.** |
| POST | `/hibernate` | Ruhezustand. **Echt.** |
| POST | `/power-plan?name=high\|balanced\|saver` | Energieplan wechseln |
| POST | `/routines/{id}/run` | Routine sofort starten; `id` aus `GET /routines` (Format `r-` + 8 Hex-Zeichen) |
| POST | `/wake?mac=&port=` | Wake-on-LAN-Magic-Packet senden (nur der Vollständigkeit halber genannt) |

Antworten sind JSON, bei Erfolg meist `{"ok": true, "detail": "..."}`. Typische
Fehlercodes: `401` (Login fehlt/falsch), `403` (`viewer` bei POST oder
CSRF-Header fehlt bei localhost), `404` (Routine unbekannt), `422` (ungültiger
Parameter), `500` (Aktion fehlgeschlagen).

Nur für localhost bestimmt und aus dem LAN bewusst **nicht** nutzbar:
`POST /auto-logon`, `POST /auto-logon/setup-task`, `POST /setup`. Sie sind kein
Integrationsweg für Home Assistant oder Tasker.

## Home Assistant

### 1. Paket einbinden

1. `docs/integration/home-assistant-package.yaml` nach
   `packages/pc_steuerung.yaml` kopieren (Pfad in deiner HA-Installation).
2. In der Kopie `<PC-IP>` durch die LAN-IP des PCs ersetzen (z. B.
   `192.168.1.50`).
3. In der `secrets.yaml` von Home Assistant ergänzen – Platzhalter durch die
   echten Zugangsdaten ersetzen:

   ```yaml
   pc_agent_user: "DEIN_BENUTZER"
   pc_agent_password: "DEIN_PASSWORT"
   ```

   `!secret pc_agent_user` und `!secret pc_agent_password` liest Home Assistant
   aus dieser Datei; die Werte stehen nicht im Paket. Für die schreibenden
   Befehle muss der Benutzer `admin` sein. Wer nur lesen will, nimmt einen
   `viewer` und lässt die `rest_command`-Aufrufe weg (sie enden sonst mit 403).
4. Pakete in der `configuration.yaml` aktivieren, falls noch nicht geschehen:

   ```yaml
   homeassistant:
     packages: !include_dir_named packages
   ```

5. Konfiguration prüfen und die REST-Integrationen neu laden
   (Entwicklerwerkzeuge → Aktionen → `rest.reload` und `rest_command.reload`)
   oder Home Assistant neu starten.

### 2. REST-Sensoren

Das Paket legt zwei REST-Ressourcen an: `/status` (Takt 15 s) und `/metrics`
(Takt 30 s). Ausschnitt:

```yaml
rest:
  - resource: "http://<PC-IP>:8000/status"
    authentication: basic
    username: !secret pc_agent_user
    password: !secret pc_agent_password
    scan_interval: 15
    timeout: 5
    sensor:
      - name: "PC Energieplan"
        unique_id: pc_steuerung_energieplan
        value_template: "{{ value_json.power_plan | default('unbekannt') }}"
        json_attributes:
          - host
          - device_name
          - pending_shutdown
          - pending_seconds
          - wol_enabled
          - role
    binary_sensor:
      - name: "PC Agent erreichbar"
        unique_id: pc_steuerung_agent_erreichbar
        device_class: connectivity
        value_template: "{{ value_json.online | default(false) }}"
      - name: "PC Herunterfahren geplant"
        unique_id: pc_steuerung_shutdown_geplant
        value_template: "{{ (value_json.pending_shutdown | default(0)) | int(0) > 0 }}"

  - resource: "http://<PC-IP>:8000/metrics"
    authentication: basic
    username: !secret pc_agent_user
    password: !secret pc_agent_password
    scan_interval: 30
    timeout: 5
    sensor:
      - name: "PC CPU-Auslastung"
        unique_id: pc_steuerung_cpu_auslastung
        unit_of_measurement: "%"
        state_class: measurement
        availability: "{{ value_json.cpu_percent is number }}"
        value_template: "{{ value_json.cpu_percent }}"
      - name: "PC RAM-Auslastung"
        unique_id: pc_steuerung_ram_auslastung
        unit_of_measurement: "%"
        state_class: measurement
        value_template: "{{ value_json.ram_percent }}"
```

Die übrigen Sensoren (`PC RAM belegt`, `PC Laufzeit`) stehen vollständig im
Paket. Daraus entstehen diese Entitäten (die ID bildet Home Assistant beim
ersten Anlegen aus dem Namen; falls abweichend, in eigenen Karten anpassen):

| Entität | Quelle | Bedeutung |
|---|---|---|
| `binary_sensor.pc_agent_erreichbar` | `/status` | `on`, solange der Agent antwortet; `unavailable`, wenn der PC aus ist oder der Agent nicht läuft |
| `sensor.pc_energieplan` | `/status` | aktiver Plan; Attribute u. a. `host`, `device_name`, `pending_shutdown`, `pending_seconds`, `role` |
| `binary_sensor.pc_herunterfahren_geplant` | `/status` | `on`, wenn ein Herunterfahren läuft (`pending_shutdown > 0`) |
| `sensor.pc_cpu_auslastung` | `/metrics` | CPU in %; anfangs `unavailable`, bis der erste echte Messwert vorliegt (`cpu_percent` ist zuerst `null`) |
| `sensor.pc_ram_auslastung` | `/metrics` | RAM in % |
| `sensor.pc_ram_belegt` | `/metrics` | belegter RAM in MiB |
| `sensor.pc_laufzeit` | `/metrics` | Sekunden seit Systemstart (`uptime_s`) |

Für GPU, Datenträger, Netzwerk, Lüfter und Temperaturen liefert `GET /sensors`
weitere Werte; nicht messbare Teile melden `available: false` mit `reason`.
Ein eigenes `rest:`-Objekt dafür ist optional.

### 3. REST-Commands

Alle Befehle nutzen Basic Auth mit den Secrets und die Methode `POST`. Die
Parameter werden als Variablen in die URL gesetzt:

```yaml
rest_command:
  pc_agent_shutdown:
    url: "http://<PC-IP>:8000/shutdown?delay={{ delay | default(60) | int }}"
    method: POST
    authentication: basic
    username: !secret pc_agent_user
    password: !secret pc_agent_password

  pc_agent_abort:
    url: "http://<PC-IP>:8000/abort"
    method: POST
    authentication: basic
    username: !secret pc_agent_user
    password: !secret pc_agent_password

  pc_agent_hibernate:
    url: "http://<PC-IP>:8000/hibernate"
    method: POST
    authentication: basic
    username: !secret pc_agent_user
    password: !secret pc_agent_password

  pc_agent_power_plan:
    url: "http://<PC-IP>:8000/power-plan?name={{ plan | default('balanced') }}"
    method: POST
    authentication: basic
    username: !secret pc_agent_user
    password: !secret pc_agent_password

  pc_agent_routine_run:
    url: "http://<PC-IP>:8000/routines/{{ routine_id }}/run"
    method: POST
    authentication: basic
    username: !secret pc_agent_user
    password: !secret pc_agent_password
```

Aufruf aus Automation, Skript oder Button (moderne Syntax ab 2024.8):

```yaml
actions:
  - action: rest_command.pc_agent_shutdown
    data:
      delay: 60
  - action: rest_command.pc_agent_power_plan
    data:
      plan: high          # high | balanced | saver
  - action: rest_command.pc_agent_routine_run
    data:
      routine_id: r-1a2b3c4d   # Beispiel-ID; echte ID aus GET /routines
```

Ohne `data.delay` nimmt `pc_agent_shutdown` 60 Sekunden, ohne `data.plan` gilt
`balanced`. Die Routine-ID ermittelst du z. B. mit
`Invoke-RestMethod "http://<PC-IP>:8000/routines" -Headers @{ Authorization = $auth }`
(siehe Schnelltest unten) und suchst dort nach `id` und `name`.

### 4. Lovelace-Buttons

Beispiel für eine Button-Karte im YAML-Editor eines Dashboards. `confirmation`
fragt vor echten Aktionen nach; `data` gibt die Variablen an den REST-Command
weiter:

```yaml
type: button
name: Herunterfahren (60 s)
icon: mdi:power
tap_action:
  action: perform-action
  perform_action: rest_command.pc_agent_shutdown
  data:
    delay: 60
  confirmation:
    text: PC wirklich in 60 Sekunden herunterfahren?
```

Weitere Karten (Abbrechen, Ruhezustand, Statusübersicht) stehen als
kommentierter Block am Ende des [HA-Pakets](integration/home-assistant-package.yaml).
**Ältere Home-Assistant-Versionen (< 2024.8):** statt `action: perform-action`
mit `perform_action:` die alte Schreibweise `action: call-service` mit
`service: rest_command.pc_agent_shutdown` und `service_data:` verwenden.

## Tasker

Tasker braucht kein Plugin – die eingebaute Aktion **Net → HTTP Request**
genügt. Sie löst die alten Aktionen HTTP Get/Post ab.

### Vorbereitung

1. Globales Tasker-Variablenpaar für die URL-Basis ist nicht nötig; die
   Beispiele tragen `<PC-IP>` direkt ein.
2. Basic Auth steckt im Header `Authorization: Basic <Base64>` (Tasker hat im
   HTTP-Request-Dialog kein eigenes Benutzer/Passwort-Feld). Base64 einmalig
   erzeugen – die Ausgabe ist wertgleich mit dem Passwort und wird nur in der
   globalen Tasker-Variable `%PC_AUTH` gespeichert:

   ```powershell
   $pair = "admin:DEIN_PASSWORT"   # nur lokal tippen, nicht in Dateien speichern
   [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($pair))
   ```

   In Tasker eine globale Variable `PC_AUTH` mit diesem Wert anlegen.
3. Jede HTTP-Request-Aktion: **Headers** `Authorization:Basic %PC_AUTH`
   (Format `Schlüssel:Wert`, ein Header pro Zeile, keine Leerzeichen um den
   Doppelpunkt), **Timeout** z. B. `10`, **Body** leer, **Trust Any Certificate**
   aus (der Agent spricht HTTP, kein TLS). Aus dem LAN ist kein
   `X-PC-Steuerung`-Header nötig.

### Aktionen

| Schaltfläche / Aufgabe | Methode | URL | Hinweis |
|---|---|---|---|
| PC herunterfahren (60 s) | `POST` | `http://<PC-IP>:8000/shutdown?delay=60` | **echt**; `200` → `%http_data` enthält `{"ok":true,...}` |
| Abbrechen | `POST` | `http://<PC-IP>:8000/abort` | `200` nur, wenn ein Countdown lief; sonst `500` mit `detail` |
| Ruhezustand | `POST` | `http://<PC-IP>:8000/hibernate` | **echt**, sofort |
| Energieplan | `POST` | `http://<PC-IP>:8000/power-plan?name=%PC_PLAN` | globale Variable `%PC_PLAN` = `high`, `balanced` oder `saver` |
| Routine starten | `POST` | `http://<PC-IP>:8000/routines/%PC_ROUTINE_ID/run` | `%PC_ROUTINE_ID` aus `GET /routines`, z. B. `r-1a2b3c4d` |
| Status abfragen | `GET` | `http://<PC-IP>:8000/status` | JSON in `%http_data` |
| Messwerte abfragen | `GET` | `http://<PC-IP>:8000/metrics` | JSON in `%http_data` |

Rückgabewerte des HTTP Request: `%http_response_code` (z. B. `200`, `401`, `403`)
und `%http_data` (Antwortkörper). Bei Netzwerkfehlern bleiben `%err`/`%errmsg`
gesetzt – sinnvoll für eine Fehlermeldung per Flash.

Typischer Ablauf für die Schaltfläche „PC herunterfahren (60 s)“:

1. Aktion **HTTP Request**: Methode `POST`, URL
   `http://<PC-IP>:8000/shutdown?delay=60`, Header `Authorization:Basic %PC_AUTH`,
   Timeout `10`.
2. Aktion **If** `%http_response_code eq 200` → **Flash** „PC wird in 60 s
   heruntergefahren“, sonst **Flash** „Fehler %http_response_code“.

Status abfragen: `GET http://<PC-IP>:8000/status`; `%http_data` enthält das
JSON-Objekt (u. a. `power_plan`, `pending_shutdown`). Einzelne Felder holst du
z. B. mit einem Tasker-**JavaScriptlet** (`JSON.parse(http_data).power_plan`)
oder optional mit dem Plugin **AutoTools (JSON Read)** heraus – nötig ist
weder das eine noch das andere.

## Schnelltest mit curl und PowerShell

Nur lesende Aufrufe – löst keine Aktion am PC aus. Das Passwort wird in die
Sitzung getippt und nicht in Dateien geschrieben.

```powershell
# PowerShell: Passwort abfragen, Basic-Auth-Header bauen
$user = "admin"
$pass = Read-Host "Agent-Passwort"
$auth = "Basic " + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${user}:${pass}"))

Invoke-RestMethod "http://<PC-IP>:8000/status"   -Headers @{ Authorization = $auth }
Invoke-RestMethod "http://<PC-IP>:8000/metrics"  -Headers @{ Authorization = $auth }
Invoke-RestMethod "http://<PC-IP>:8000/sensors"  -Headers @{ Authorization = $auth }
Invoke-RestMethod "http://<PC-IP>:8000/routines" -Headers @{ Authorization = $auth }
```

Vom PC selbst (localhost, ohne Login) genügt z. B.
`Invoke-RestMethod "http://127.0.0.1:8000/status"`.

```bat
:: cmd.exe: Passwort in die Sitzung tippen, dann lesend testen
set /p PC_PASS=Agent-Passwort:
curl.exe -s -u "admin:%PC_PASS%" "http://<PC-IP>:8000/status"
curl.exe -s -u "admin:%PC_PASS%" "http://<PC-IP>:8000/metrics"
```

In PowerShell `curl.exe` (mit `.exe`) aufrufen, nicht `curl` – das ist dort ein
Alias für `Invoke-WebRequest`.

### Echte Aktionen – nur bewusst ausführen

Die folgenden POSTs wirken sofort am PC und sind **kein** Teil des Schnelltests:

```bat
:: ECHT: Herunterfahren in 60 s; Abbrechen; Ruhezustand; Energieplan; Routine
curl.exe -s -X POST -u "admin:%PC_PASS%" "http://<PC-IP>:8000/shutdown?delay=60"
curl.exe -s -X POST -u "admin:%PC_PASS%" "http://<PC-IP>:8000/abort"
curl.exe -s -X POST -u "admin:%PC_PASS%" "http://<PC-IP>:8000/hibernate"
curl.exe -s -X POST -u "admin:%PC_PASS%" "http://<PC-IP>:8000/power-plan?name=high"
curl.exe -s -X POST -u "admin:%PC_PASS%" "http://<PC-IP>:8000/routines/r-1a2b3c4d/run"
```

```powershell
# ECHT: fährt den PC in 60 Sekunden herunter (nur bewusst ausführen)
Invoke-RestMethod -Method Post -Uri "http://<PC-IP>:8000/shutdown?delay=60" -Headers @{ Authorization = $auth }
```

Für POSTs **von localhost** zusätzlich `-H "X-PC-Steuerung: 1"` (curl) bzw.
`-Headers @{ Authorization = $auth; "X-PC-Steuerung" = "1" }` (PowerShell)
mitgeben, sonst antwortet der Agent mit `403`.

## Grenzen und Betrieb

- **PC aus = Agent weg.** Läuft `pc-agent.exe` nicht, schlagen Abfragen fehl und
  die REST-Entitäten in Home Assistant werden `unavailable`. Diese Integration
  kann den PC nicht einschalten. Dafür eignet sich die HA-eigene
  [`wake_on_lan`-Integration](https://www.home-assistant.io/integrations/wake_on_lan/),
  die das Magic Packet unabhängig vom Agenten sendet (WoL muss im BIOS/UEFI und
  der Netzwerkkarte aktiv sein).
- **Mini-Agent (Randnotiz):** `pc-mini-agent.exe` läuft als Dienst auf Port
  `8001` bereits vor der Windows-Anmeldung – im LAN aber nur, wenn `MiniLan`
  aktiviert ist. Details stehen in
  [`architecture/mini-agent-android.md`](architecture/mini-agent-android.md); er
  ist nicht Teil dieser Integration.
- **Kein Auto-Login und kein Setup aus dem LAN.** `/auto-logon`,
  `/auto-logon/setup-task` und `/setup` sind nur am PC selbst (localhost)
  erreichbar und werden hier nicht angebunden (siehe [`../SECURITY.md`](../SECURITY.md)).
- **Klartext-HTTP, keine Cloud.** Home Assistant und Tasker sprechen direkt mit
  dem Agenten im LAN. Nichts davon ins Internet exponieren oder per
  Portfreigabe veröffentlichen; Basic Auth ist Base64, keine Verschlüsselung.
- **Rollen:** `viewer` liest, `admin` schreibt. Schreibende Aufrufe sind echte
  Systemaktionen; Buttons mit `confirmation` schützen vor Fehlgriffen.

## Weiterführende Links

- Home Assistant: [RESTful integration](https://www.home-assistant.io/integrations/rest/),
  [RESTful Command](https://www.home-assistant.io/integrations/rest_command/),
  [Button-Karte](https://www.home-assistant.io/dashboards/button/),
  [Aktionen in Karten](https://www.home-assistant.io/dashboards/actions/)
- Tasker: [HTTP Request](https://tasker.joaoapps.com/userguide/en/help/ah_http_request.html)
- Projekt: [Dokumentationsübersicht](README.md), [Sicherheitsmodell](../SECURITY.md)
