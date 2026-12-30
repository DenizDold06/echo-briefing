#!/usr/bin/env python3
# Koppelt den LichtPI mit der Hue Bridge und speichert die Zugangsdaten.
import json, os, ssl, sys, time, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
CONFIG = os.path.join(HERE, "config.json")

# Hue Bridge (Pro) nutzt HTTPS mit eigenem (selbstsigniertem) Zertifikat im Heimnetz.
CTX = ssl.create_default_context()
CTX.check_hostname = False
CTX.verify_mode = ssl.CERT_NONE

def http_json(url, data=None, method=None, timeout=5):
    req = urllib.request.Request(url, method=method)
    body = None
    if data is not None:
        body = json.dumps(data).encode()
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, data=body, timeout=timeout, context=CTX) as r:
        return json.loads(r.read().decode())

def reachable(ip):
    try:
        http_json("https://%s/api/config" % ip, timeout=3)
        return True
    except Exception:
        return False

def find_bridge():
    ip = None
    # 1) Offizielle Cloud-Discovery
    try:
        res = http_json("https://discovery.meethue.com", timeout=8)
        if res and res[0].get("internalipaddress"):
            ip = res[0]["internalipaddress"]
    except Exception:
        pass
    print("\nDie Bridge-IP steht in der Hue-App unter Einstellungen > Hue Bridges > (Bridge antippen).")
    if ip:
        ok = reachable(ip)
        print("Automatisch gefunden: %s  (%s)" % (ip, "erreichbar" if ok else "NICHT erreichbar"))
        ans = input("Enter zum Verwenden, oder richtige IP eingeben: ").strip()
        if ans:
            ip = ans
    else:
        ip = input("Bridge-IP eingeben (z. B. 192.168.178.40): ").strip()
    if ip and not reachable(ip):
        print("WARNUNG: %s antwortet nicht. Wenn der Knopf-Schritt gleich scheitert," % ip)
        print("hängen Pi und Bridge wahrscheinlich in getrennten Netzen (WLAN-Isolation).")
    return ip or None

def create_user(ip):
    print("\n>>> Drücke JETZT den großen runden Knopf oben auf der Hue Bridge. <<<")
    print("    Danach hast du 30 Sekunden Zeit.\n")
    input("    Knopf gedrückt? Dann hier Enter drücken ...")
    for i in range(30):
        try:
            res = http_json("https://%s/api" % ip, data={"devicetype": "lichtpi#deniz"}, method="POST")
            if isinstance(res, list) and res and "success" in res[0]:
                return res[0]["success"]["username"]
            if isinstance(res, list) and res and "error" in res[0]:
                if res[0]["error"].get("type") == 101:
                    print("    Warte auf Knopfdruck ... (%d)" % (30 - i))
                    time.sleep(1)
                    continue
                print("    Fehler:", res[0]["error"].get("description"))
        except Exception as e:
            print("    ...", e)
        time.sleep(1)
    return None

def main():
    ip = find_bridge()
    if not ip:
        print("Keine Bridge-IP. Abbruch.")
        sys.exit(1)
    print("Bridge gefunden:", ip)
    user = create_user(ip)
    if not user:
        print("\nKoppeln fehlgeschlagen. Knopf drücken und Skript nochmal starten.")
        sys.exit(1)
    cfg = {"bridge": ip, "user": user}
    with open(CONFIG, "w") as f:
        json.dump(cfg, f)
    # Lampen auflisten
    try:
        lights = http_json("https://%s/api/%s/lights" % (ip, user))
        print("\nGekoppelt! Gefundene Lampen:")
        for lid, l in lights.items():
            print("  [%s] %s" % (lid, l.get("name")))
    except Exception:
        pass
    print("\nFertig. Zugangsdaten gespeichert in config.json.")

if __name__ == "__main__":
    main()
