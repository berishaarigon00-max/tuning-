"""Videos untersuchen: Länge und Standbilder (für Claude) per ffmpeg, falls installiert."""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path


def has_ffmpeg() -> bool:
    return bool(shutil.which("ffmpeg") and shutil.which("ffprobe"))


def duration_seconds(path: Path) -> float | None:
    if not has_ffmpeg():
        return None
    try:
        out = subprocess.run(
            ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "json", str(path)],
            capture_output=True, text=True, timeout=30, check=True,
        ).stdout
        return float(json.loads(out)["format"]["duration"])
    except (subprocess.SubprocessError, KeyError, ValueError):
        return None


def frames_jpeg(path: Path, count: int = 3, width: int = 512) -> list[bytes]:
    """Gleichmäßig verteilte Standbilder als JPEG-Bytes (leer, wenn ffmpeg fehlt)."""
    dur = duration_seconds(path)
    if not dur:
        return []
    frames = []
    for i in range(count):
        t = dur * (i + 0.5) / count
        try:
            jpg = subprocess.run(
                ["ffmpeg", "-v", "error", "-ss", f"{t:.2f}", "-i", str(path), "-frames:v", "1",
                 "-vf", f"scale={width}:-2", "-f", "image2", "-c:v", "mjpeg", "-q:v", "5", "pipe:1"],
                capture_output=True, timeout=30, check=True,
            ).stdout
        except subprocess.SubprocessError:
            continue
        if jpg:
            frames.append(jpg)
    return frames
