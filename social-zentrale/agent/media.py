"""Medien untersuchen und umwandeln (per ffmpeg, falls installiert)."""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path

from . import ANDROID

VIDEO_EXT = {".mp4", ".mov", ".webm"}
IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp"}
IMAGE_MIME = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".webp": "image/webp"}


def kind_of(name: str) -> str | None:
    ext = Path(name).suffix.lower()
    return "video" if ext in VIDEO_EXT else "image" if ext in IMAGE_EXT else None


def has_ffmpeg() -> bool:
    return bool(shutil.which("ffmpeg") and shutil.which("ffprobe"))


def duration_seconds(path: Path) -> float | None:
    if not has_ffmpeg() or kind_of(path.name) != "video":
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


def preview_images(path: Path) -> list[tuple[bytes, str]]:
    """Bilder, die Claude zu sehen bekommt: (Bytes, MIME-Typ)."""
    if kind_of(path.name) == "image":
        if has_ffmpeg():  # verkleinern spart Kontingent
            try:
                jpg = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-vf", "scale='min(1024,iw)':-2",
                                      "-frames:v", "1", "-f", "image2", "-c:v", "mjpeg", "-q:v", "4", "pipe:1"],
                                     capture_output=True, timeout=30, check=True).stdout
                if jpg:
                    return [(jpg, "image/jpeg")]
            except subprocess.SubprocessError:
                pass
        return [(path.read_bytes(), IMAGE_MIME[path.suffix.lower()])]
    return [(f, "image/jpeg") for f in frames_jpeg(path)]


def image_to_video(path: Path, seconds: int = 6) -> Path:
    """Bild → kurzes Hochkant-Video (1080×1920, unscharfer Hintergrund) für TikTok/YouTube."""
    out = path.with_suffix(".bild.mp4")
    if out.exists() and out.stat().st_mtime >= path.stat().st_mtime:
        return out
    if not has_ffmpeg() and ANDROID:
        return _android_image_to_video(path, out, seconds)
    if not has_ffmpeg():
        raise RuntimeError("Für Bilder auf TikTok/YouTube wird ffmpeg benötigt (Windows: winget install ffmpeg).")
    vf = ("[0:v]scale=1080:1920:force_original_aspect_ratio=increase,crop=1080:1920,boxblur=30:5[bg];"
          "[0:v]scale=1080:1920:force_original_aspect_ratio=decrease[fg];"
          "[bg][fg]overlay=(W-w)/2:(H-h)/2,format=yuv420p")
    try:
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-loop", "1", "-i", str(path),
                        "-f", "lavfi", "-i", "anullsrc=channel_layout=stereo:sample_rate=44100",
                        "-filter_complex", vf, "-t", str(seconds), "-r", "30", "-c:v", "libx264",
                        "-preset", "veryfast", "-c:a", "aac", "-shortest", "-movflags", "+faststart", str(out)],
                       capture_output=True, timeout=180, check=True)
    except subprocess.CalledProcessError as e:
        raise RuntimeError(f"Bild konnte nicht in ein Video umgewandelt werden: {e.stderr.decode(errors='ignore')[-200:]}")
    return out


def can_image_video() -> bool:
    return has_ffmpeg() or ANDROID


def _android_image_to_video(path: Path, out: Path, seconds: int) -> Path:
    """In der Android-App übernimmt der Video-Encoder des Handys die Umwandlung."""
    from java import jclass  # nur in der App vorhanden
    tmp = out.with_suffix(".tmp.mp4")
    try:
        jclass("de.socialzentrale.ImageVideo").make(str(path), str(tmp), int(seconds))
    except Exception as e:
        tmp.unlink(missing_ok=True)
        raise RuntimeError(f"Bild konnte nicht in ein Video umgewandelt werden: {e}")
    tmp.replace(out)
    return out
