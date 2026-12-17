"""Read-only traffic for the internal Compose API."""
import argparse
import json
import math
import random
import signal
import threading
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection, HTTPException

PLACES = "/api/v1/business/places"
MISSING = PLACES + "/9223372036854775807"
PRIVATE = "/api/v1/cart"
SPIKE_SECONDS = 180
SPIKE_RPS = 30


def background_rate(seconds):
    # A ten-minute cycle with a smaller, two-minute ripple.
    return 2 + 1.25 * math.sin(math.tau * seconds / 600) + 0.25 * math.sin(math.tau * seconds / 120)


def choose_path(ids):
    roll = random.random()
    if roll < 0.015:
        return PRIVATE
    if roll < 0.03:
        return MISSING
    if not ids or roll < 0.35:
        return PLACES
    place = random.choice(ids)
    return f"{PLACES}/{place}" if roll < 0.6 else f"/api/v1/places/{place}/menu"


def request(path):
    conn = HTTPConnection("app", 8080, timeout=2)
    try:
        conn.request("GET", path, headers={"User-Agent": "shawarma-demo-traffic"})
        response = conn.getresponse()
        data = response.read()
        if path == PLACES and response.status == 200:
            rows = json.loads(data)
            return 200, [r["id"] for r in rows if isinstance(r, dict) and type(r.get("id")) is int]
        return response.status, None
    except (OSError, HTTPException, ValueError, TypeError):
        return 0, None
    finally:
        conn.close()


def alert_state():
    conn = HTTPConnection("prometheus", 9090, timeout=2)
    try:
        conn.request("GET", "/api/v1/alerts")
        alerts = json.loads(conn.getresponse().read())["data"]["alerts"]
        return next((a["state"] for a in alerts
                     if a["labels"]["alertname"] == "HighApiRequestRate"), "inactive")
    except (OSError, HTTPException, ValueError, TypeError, KeyError):
        return "unknown"
    finally:
        conn.close()


def run(spike, stop):
    start = last_report = time.monotonic()
    limit = 8 if spike else 1
    pending = set()
    counts = Counter()
    ids = []
    failures = 0
    fired = False
    with ThreadPoolExecutor(max_workers=limit) as pool:
        while not stop.is_set():
            now = time.monotonic()
            elapsed = now - start
            if spike and elapsed >= SPIKE_SECONDS:
                break
            for future in tuple(pending):
                if not future.done():
                    continue
                pending.remove(future)
                status, places = future.result()
                counts[status] += 1
                if places is not None:
                    ids = places
                failures = failures + 1 if status == 0 or status == 429 or status >= 500 else 0
            if now - last_report >= 15:
                print(f"rps={counts.total()/(now-last_report):.2f} statuses={dict(counts)}")
                if spike:
                    state = alert_state()
                    print(f"HighApiRequestRate={state}")
                    fired |= state == "firing"
                counts.clear()
                last_report = now
            if failures >= 3:
                print("API unavailable or overloaded")
                if spike:
                    return 1
                stop.wait(15)
                failures = 0
                continue
            # No backlog or catch-up bursts if the API slows down.
            if len(pending) < limit:
                pending.add(pool.submit(request, PLACES if spike else choose_path(ids)))
            delay = 1 / SPIKE_RPS if spike else random.uniform(0.8, 1.2) / background_rate(elapsed)
            stop.wait(delay)
    print("Traffic stopped")
    if spike and not stop.is_set() and not fired:
        print("HighApiRequestRate firing not observed")
        return 1
    return 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["background", "spike"])
    stop = threading.Event()
    signal.signal(signal.SIGTERM, lambda *_: stop.set())
    raise SystemExit(run(parser.parse_args().mode == "spike", stop))
