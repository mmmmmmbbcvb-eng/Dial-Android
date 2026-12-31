#!/usr/bin/env python3
"""Update the Dial GitHub Trending badge from GitHub's public Java trending page."""
import json
import re
import urllib.request
from pathlib import Path

REPOSITORY = "mmmmmmbbcvb-eng/Dial-Android"
URL = "https://github.com/trending/java?since=daily"
OUTPUT = Path("docs/trending-badge.json")

request = urllib.request.Request(
    URL,
    headers={"User-Agent": "Dial-Trending-Badge/1.0"}
)
try:
    with urllib.request.urlopen(request, timeout=30) as response:
        html = response.read().decode("utf-8", errors="replace")

    cards = re.findall(r"<article\b[\s\S]*?</article>", html, flags=re.IGNORECASE)
    rank = None
    for index, card in enumerate(cards, start=1):
        links = re.findall(r'href=["\'](/[^"\']+)["\']', card)
        if "/" + REPOSITORY in links:
            rank = index
            break

    if rank is None:
        message = "Not ranked today"
        color = "64748b"
    else:
        message = f"#{rank} on Java"
        color = "16a34a" if rank == 1 else ("2563eb" if rank <= 3 else "7c3aed")

    data = {
        "schemaVersion": 1,
        "label": "GitHub Trending · Daily",
        "message": message,
        "color": color,
        "namedLogo": "github",
        "logoColor": "white"
    }
except Exception as error:
    # Keep the last successful badge if GitHub temporarily blocks the request.
    if OUTPUT.exists():
        raise
    data = {
        "schemaVersion": 1,
        "label": "GitHub Trending · Daily",
        "message": "Awaiting first check",
        "color": "64748b",
        "namedLogo": "github",
        "logoColor": "white"
    }

OUTPUT.parent.mkdir(parents=True, exist_ok=True)
OUTPUT.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
