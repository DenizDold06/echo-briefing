#!/usr/bin/env bash
# LichtPI – einmaliges Setup: Abhängigkeiten, Hue koppeln, Autostart.
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"

echo "== LichtPI Setup =="
echo "Installiere Abhaengigkeiten (kann auf dem alten Pi ein paar Minuten dauern) ..."
apt-get update -y
apt-get install -y python3-flask

echo
echo "== Hue Bridge koppeln =="
python3 "$DIR/pair.py"
if [ ! -f "$DIR/config.json" ]; then
  echo "Keine config.json gefunden – Koppeln fehlgeschlagen. Abbruch."
  exit 1
fi

echo
echo "Richte Autostart ein ..."
cat > /etc/systemd/system/lichtserver.service <<EOF
[Unit]
Description=LichtPI Dashboard und Hue Server
After=network-online.target
Wants=network-online.target

[Service]
ExecStart=/usr/bin/python3 $DIR/app.py
WorkingDirectory=$DIR
Restart=always
User=root

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable lichtserver >/dev/null 2>&1
systemctl restart lichtserver

IP=$(hostname -I | awk '{print $1}')
echo
echo "== Fertig! =="
echo "Dein Dashboard laeuft jetzt auf:   http://$IP/"
echo "Auf dem Echo im Browser oeffnen:   http://$IP/"
echo "Status pruefen mit:  systemctl status lichtserver"
