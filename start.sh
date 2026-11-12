#!/usr/bin/env bash
# AutoTuner starten (Linux/macOS)
cd "$(dirname "$0")"
python3 -m pip install -q -r requirements.txt
python3 -m autotuner ports
read -rp "Port (z.B. /dev/ttyUSB0, tcp:192.168.0.10:35000 oder sim): " PORT
python3 -m autotuner gui --port "$PORT"
