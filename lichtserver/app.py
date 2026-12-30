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
        out = [{"id": lid, "name": l.get("name"), "on": l.get("state", {}).get("on", False)}
               for lid, l in data.items()]
        return jsonify(out)
    except Exception as e:
        return jsonify({"error": str(e)}), 500

@app.route("/api/light/<lid>", methods=["POST"])
def set_light(lid):
    on = bool(request.json.get("on"))
    try:
        hue("/lights/%s/state" % lid, data={"on": on}, method="PUT")
        return jsonify({"ok": True, "on": on})
    except Exception as e:
        return jsonify({"error": str(e)}), 500

@app.route("/api/all", methods=["POST"])
def set_all():
    on = bool(request.json.get("on"))
    try:
        hue("/groups/0/action", data={"on": on}, method="PUT")
        return jsonify({"ok": True, "on": on})
    except Exception as e:
        return jsonify({"error": str(e)}), 500

if __name__ == "__main__":
    app.run(host="0.0.0.0", port=80)
