#!/usr/bin/env python3
# LichtPI: liefert das Dashboard aus und schaltet die Hue-Lampen.
import json, os, ssl, urllib.request
from flask import Flask, jsonify, request, send_from_directory

HERE = os.path.dirname(os.path.abspath(__file__))
CONFIG = os.path.join(HERE, "config.json")

CTX = ssl.create_default_context()
CTX.check_hostname = False
CTX.verify_mode = ssl.CERT_NONE

app = Flask(__name__, static_folder=HERE)

# Erlaube Zugriff aus der nativen Capy-App (file://) und von ueberall im Heimnetz
@app.after_request
def _cors(resp):
    resp.headers["Access-Control-Allow-Origin"] = "*"
    resp.headers["Access-Control-Allow-Headers"] = "Content-Type"
    resp.headers["Access-Control-Allow-Methods"] = "GET,POST,OPTIONS"
    return resp

def cfg():
    with open(CONFIG) as f:
        return json.load(f)

def hue(path, data=None, method="GET"):
    c = cfg()
    url = "https://%s/api/%s%s" % (c["bridge"], c["user"], path)
    req = urllib.request.Request(url, method=method)
    body = None
    if data is not None:
        body = json.dumps(data).encode()
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, data=body, timeout=5, context=CTX) as r:
        return json.loads(r.read().decode())

@app.route("/")
def index():
    return send_from_directory(HERE, "dashboard.html")

@app.route("/api/lights")
def lights():
    try:
        data = hue("/lights")
        out = []
        for lid, l in data.items():
            s = l.get("state", {})
            out.append({
                "id": lid,
                "name": l.get("name"),
                "on": s.get("on", False),
                "bri": s.get("bri"),
                "hasColor": ("hue" in s or "xy" in s),
                "hasCT": ("ct" in s),
            })
        return jsonify(out)
    except Exception as e:
        return jsonify({"error": str(e)}), 500

@app.route("/api/light/<lid>", methods=["POST"])
def set_light(lid):
    body = request.json or {}
    state = {}
    for k in ("on", "bri", "hue", "sat", "ct"):
        if k in body:
            state[k] = body[k]
    # Bei Helligkeit/Farbe automatisch einschalten
    if "on" not in state and any(k in state for k in ("bri", "hue", "sat", "ct")):
        state["on"] = True
    try:
        hue("/lights/%s/state" % lid, data=state, method="PUT")
        return jsonify({"ok": True})
    except Exception as e:
        return jsonify({"error": str(e)}), 500

@app.route("/api/all", methods=["POST"])
def set_all():
    body = request.json or {}
    action = {}
    for k in ("on", "bri", "hue", "sat", "ct", "bri_inc"):
        if k in body:
            action[k] = body[k]
    if "on" not in action and any(k in action for k in ("bri", "hue", "sat", "ct")):
        action["on"] = True
    try:
        hue("/groups/0/action", data=action, method="PUT")
        return jsonify({"ok": True})
    except Exception as e:
        return jsonify({"error": str(e)}), 500

if __name__ == "__main__":
    import threading
    from werkzeug.serving import make_server
    cert = os.path.join(HERE, "cert.pem")
    key = os.path.join(HERE, "key.pem")
    # HTTPS auf 443 (noetig fuer Mikrofon / "Hey Capy"), wenn ein Zertifikat da ist
    if os.path.exists(cert) and os.path.exists(key):
        try:
            sctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            sctx.load_cert_chain(cert, key)
            https = make_server("0.0.0.0", 443, app, ssl_context=sctx)
            threading.Thread(target=https.serve_forever, daemon=True).start()
            print(" * LichtPI HTTPS laeuft: https://<pi-ip>/")
        except Exception as e:
            print(" ! HTTPS konnte nicht starten:", e)
    # HTTP auf 80 (ohne Mikrofon nutzbar) im Hauptthread
    app.run(host="0.0.0.0", port=80)
