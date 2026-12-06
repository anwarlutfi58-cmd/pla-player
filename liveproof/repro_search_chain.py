#!/usr/bin/env python3
"""Repeatable live repro/proof of the PLA Player search chain (HTTP layers).

Run: python3 liveproof/repro_search_chain.py
Evidence captured 2026-12-07 from the build machine (datacenter IP):

  NewPipeExtractor (app layer 3): proven earlier in CI for
    "Peterpan Ada Apa Denganmu" (20 results); from datacenter IPs
    YouTube often bot-walls it ("Sign in to confirm you're not a bot").
  InnerTube WEB_REMIX search: 20 / 20 / 26 results for the 3 queries.
  InnerTube WEB search:       19 / 19 / 20 results.
  InnerTube ANDROID search:   HTTP 400 (rejected).
  InnerTube player (audio):   ANDROID 400, WEB UNPLAYABLE,
    TVHTML5 LOGIN_REQUIRED from datacenter IP -> bot-walled here;
    kept only as a last audio layer in the app.
  Invidious hardcoded (old app): yt.chocolatemoo53.com OK (20/20/20);
    inv.nadeko.net HTTP 403; invidious.nerdvpn.de HTTP 401;
    invidious.f5.si HTTP 530 -> 3 of 4 dead, which (plus the old
    "empty result never falls through" bug) is why every search on
    Lutfi's phone came back empty.
  Dynamic list api.invidious.io/instances.json: works; at repro time
    exactly 1 healthy api=true instance (yt.chocolatemoo53.com).
  Audio proof: first "Separuh Aku" hit (NOAH, b0ZBBjViV8Y) via
    Invidious adaptiveFormats + instance proxy -> HTTP 206,
    content-type audio/webm, 1024 bytes read.
"""
import json, urllib.request, urllib.parse

UA_WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
KEY_WEB = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
QUERIES = ["Separuh Aku", "Peterpan Ada Apa Denganmu", "Pijat Lutfi Anwar"]
HARDCODED = ["https://yt.chocolatemoo53.com", "https://inv.nadeko.net",
             "https://invidious.nerdvpn.de", "https://invidious.f5.si"]


def post_json(url, body, headers):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), headers=headers, method="POST")
    with urllib.request.urlopen(req, timeout=25) as r:
        return json.loads(r.read())


def get_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": "PLA Player"})
    with urllib.request.urlopen(req, timeout=25) as r:
        return json.loads(r.read())


def remix_search(q):
    body = {"context": {"client": {"clientName": "WEB_REMIX", "clientVersion": "1.20240111.01.00",
                                   "userAgent": UA_WEB},
                        "user": {"lockedSafetyMode": False}, "request": {"useSsl": True}},
            "query": q, "params": "EgWKAQIIAWoOEAMQBBAJEA4QChAFEBU%3D"}
    j = post_json("https://music.youtube.com/youtubei/v1/search?key=" + KEY_WEB + "&prettyPrint=false",
                  body, {"Content-Type": "application/json", "User-Agent": UA_WEB,
                         "X-Youtube-Client-Name": "67", "X-Youtube-Client-Version": "1.20240111.01.00",
                         "Origin": "https://music.youtube.com"})
    out = []
    def walk(o):
        if isinstance(o, dict):
            if "musicResponsiveListItemRenderer" in o:
                r = o["musicResponsiveListItemRenderer"]
                try:
                    col = r["flexColumns"][0]["musicResponsiveListItemFlexColumnRenderer"]["text"]["runs"][0]
                    out.append((col["navigationEndpoint"]["watchEndpoint"]["videoId"], col["text"]))
                except Exception:
                    pass
            for v in o.values(): walk(v)
        elif isinstance(o, list):
            for v in o: walk(v)
    walk(j)
    return out


def web_search(q):
    body = {"context": {"client": {"clientName": "WEB", "clientVersion": "2.20240111.01.00",
                                   "userAgent": UA_WEB},
                        "user": {"lockedSafetyMode": False}, "request": {"useSsl": True}},
            "query": q}
    j = post_json("https://www.youtube.com/youtubei/v1/search?key=" + KEY_WEB + "&prettyPrint=false",
                  body, {"Content-Type": "application/json", "User-Agent": UA_WEB,
                         "X-Youtube-Client-Name": "1", "X-Youtube-Client-Version": "2.20240111.01.00",
                         "Origin": "https://www.youtube.com"})
    out = []
    def walk(o):
        if isinstance(o, dict):
            if "videoRenderer" in o:
                vr = o["videoRenderer"]
                try: out.append((vr["videoId"], vr["title"]["runs"][0]["text"]))
                except Exception: pass
            for v in o.values(): walk(v)
        elif isinstance(o, list):
            for v in o: walk(v)
    walk(j)
    return out


def invidious_search(base, q):
    arr = get_json(base + "/api/v1/search?" + urllib.parse.urlencode({"q": q, "type": "video"}))
    return [(o["videoId"], o["title"]) for o in arr if o.get("type") == "video"]


if __name__ == "__main__":
    for name, fn in [("InnerTubeMusic", remix_search), ("InnerTubeWeb", web_search)]:
        for q in QUERIES:
            try:
                r = fn(q)
                print(f"{name} q={q!r} results={len(r)} first={r[0] if r else None}")
            except Exception as e:
                print(f"{name} q={q!r} ERROR {type(e).__name__}: {e}")
    for base in HARDCODED:
        for q in QUERIES:
            try:
                r = invidious_search(base, q)
                print(f"Invidious[{base}] q={q!r} results={len(r)} first={r[0] if r else None}")
            except Exception as e:
                print(f"Invidious[{base}] q={q!r} ERROR {type(e).__name__}: {e}")
    inst = get_json("https://api.invidious.io/instances.json")
    healthy = [info["uri"] for _, info in inst if info.get("api") and info.get("type") == "https"]
    print(f"Dynamic instances (https+api): {len(healthy)} {healthy[:5]}")
