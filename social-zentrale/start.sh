#!/usr/bin/env bash
# Social-Zentrale starten (Mac/Linux)
set -e
cd "$(dirname "$0")"
if [ ! -d .venv ]; then
  echo "Erster Start: richte Python-Umgebung ein..."
  python3 -m venv .venv
  .venv/bin/pip install -q --disable-pip-version-check -r requirements.txt
fi
command -v ffmpeg >/dev/null || echo "Tipp: ffmpeg installieren, dann sieht Claude Bilder aus deinen Videos."
exec .venv/bin/python -m agent "$@"
