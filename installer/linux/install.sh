#!/usr/bin/env bash
# Installiert den PC-Steuerung-Agenten als systemd-User-Service unter Linux.
#
# Aufruf aus dem Ordner "installer/linux":
#   ./install.sh
#
# Voraussetzungen: Rust (cargo) zum Bauen, systemd. Es werden keine root-Rechte
# benoetigt; nur die optionalen polkit-Regeln werden mit sudo installiert.

set -euo pipefail

HIER="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
QUELLE="$(cd "$HIER/../../PC Agent Rust" && pwd)"
BIN_ZIEL="${HOME}/.local/bin"
SERVICE_ZIEL="${HOME}/.config/systemd/user"
ENV_ZIEL="${HOME}/.config/pc-steuerung"

echo "==> Release bauen"
if command -v cargo >/dev/null 2>&1; then
    (cd "$QUELLE" && cargo build --release)
    BIN="$QUELLE/target/release/pc-agent"
elif [ -x "$QUELLE/target/release/pc-agent" ]; then
    BIN="$QUELLE/target/release/pc-agent"
else
    echo "Fehler: cargo fehlt und keine fertige Release-Binary gefunden." >&2
    exit 1
fi

echo "==> Binary nach ${BIN_ZIEL}/pc-agent kopieren"
mkdir -p "$BIN_ZIEL"
install -m 0755 "$BIN" "$BIN_ZIEL/pc-agent"

echo "==> systemd-User-Service installieren"
mkdir -p "$SERVICE_ZIEL"
install -m 0644 "$HIER/pc-steuerung-agent.service" \
    "$SERVICE_ZIEL/pc-steuerung-agent.service"

echo "==> Konfigurationsdatei anlegen (falls nicht vorhanden)"
mkdir -p "$ENV_ZIEL"
if [ ! -f "$ENV_ZIEL/agent.env" ]; then
    cat >"$ENV_ZIEL/agent.env" <<'ENV'
# PC Steuerung Agent - lokale Einstellungen.
# Standard ist Simulation (nur Log). Fuer echten Betrieb:
#PC_AGENT_SIMULATE=0
#PC_AGENT_PORT=8000
#PC_WOL_BROADCAST=192.168.1.255
#PC_AGENT_CORS=http://192.168.1.50:8000
ENV
    chmod 0600 "$ENV_ZIEL/agent.env"
fi

systemctl --user daemon-reload
systemctl --user enable --now pc-steuerung-agent.service

echo
echo "Fertig. Der Dienst laeuft als User-Service:"
echo "  systemctl --user status pc-steuerung-agent.service"
echo "  journalctl --user -u pc-steuerung-agent.service -f"
echo
echo "Web-Oberflaeche: http://localhost:8000/"
echo
echo "Fuer echte Aktionen (Herunterfahren/Ruhezustand) in einem User-Service"
echo "die polkit-Regel installieren (siehe 50-pc-steuerung.rules):"
echo "  sudo groupadd -f pc-steuerung"
echo "  sudo usermod -aG pc-steuerung \"\$USER\"   # danach neu anmelden"
echo "  sudo install -m 0644 $HIER/50-pc-steuerung.rules /etc/polkit-1/rules.d/"
