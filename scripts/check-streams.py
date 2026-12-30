#!/usr/bin/env python3
"""Plays 40 seconds of every live channel in LivePlayer.kt and saves a picture of each.

usage: check-streams.py <folder for the pictures> [YouTube video ID that should be live ...]
"""
import re, subprocess, sys, time, urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

SOURCE = Path(__file__).parents[1] / "app/src/main/java/com/evofactory/homeboard/LivePlayer.kt"
SECONDS = 40  # More than a playlist holds back at the start, so new pieces have to arrive


def stream(channel):
    name, url = channel
    picture = pictures / f"{name}.jpg"
    picture.unlink(missing_ok=True)
    start = time.time()
    command = ["ffmpeg", "-nostdin", "-v", "error", "-i", url, "-t", str(SECONDS), "-c", "copy", "-f", "framecrc", "-",
               "-frames:v", "1", "-vf", "scale=640:-1", str(picture)]
    try:
        run = subprocess.run(command, capture_output=True, text=True, errors="replace", timeout=80)
    except subprocess.TimeoutExpired:
        return False, f"{name}: stalled, {SECONDS} s of video hadn't arrived after 80 s"
    # One line for each piece of video or audio: stream, dts, pts, duration, ...
    arrived = {}
    for kind in ("video", "audio"):
        number = re.search(rf"#media_type (\d): {kind}", run.stdout)
        tick = number and re.search(rf"#tb {number[1]}: (\d+)/(\d+)", run.stdout)
        lengths = re.findall(rf"^{number[1]},[^,]+,[^,]+, *(\d+),", run.stdout, re.M) if tick else []
        arrived[kind] = sum(map(int, lengths)) * int(tick[1]) / int(tick[2]) if tick else 0
    size = re.search(r"#dimensions \d: \d+x(\d+)", run.stdout)
    line = f"{name}: {size[1] if size else 0}p, {arrived['video']:.0f} s of video and {arrived['audio']:.0f} s of audio in {time.time() - start:.0f} s"
    if run.returncode or min(arrived.values()) < SECONDS - 2 or not picture.exists() or not picture.stat().st_size:
        return False, f"{line}; {(run.stderr.strip().splitlines() or ['no picture' if not picture.exists() else 'too short'])[-1][:200]}"
    return True, line


def youtube(video):
    request = urllib.request.Request(f"https://www.youtube.com/watch?v={video}", headers={"User-Agent": "Mozilla/5.0", "Cookie": "SOCS=CAI"})
    try:
        page = urllib.request.urlopen(request, timeout=20).read().decode("utf8", "replace")
    except OSError as error:
        return False, f"YouTube {video}: {error}"
    title = re.search(r"<title>([^<]*)", page)
    live = '"isLiveNow":true' in page
    return live, f"YouTube {video}: {'live' if live else 'NOT live'}, {title[1] if title else 'no title'}"


pictures = Path(sys.argv[1])
pictures.mkdir(parents=True, exist_ok=True)
channels = re.findall(r'^    [A-Z]+\("(\w+)".*"(https://[^"]+\.m3u8)"\)', SOURCE.read_text(), re.M)
if not channels:
    sys.exit(f"No channels found in {SOURCE}")
with ThreadPoolExecutor() as pool:
    results = [*pool.map(stream, channels), *pool.map(youtube, sys.argv[2:])]
for ok, line in results:
    print("ok  " if ok else "FAIL", line)
sys.exit(not all(ok for ok, _ in results))
