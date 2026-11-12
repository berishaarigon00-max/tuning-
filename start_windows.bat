@echo off
REM AutoTuner starten (Windows). Doppelklick genügt.
cd /d "%~dp0"
python -m pip install -q -r requirements.txt
echo.
echo Gefundene Adapter:
python -m autotuner ports
echo.
set /p PORT="Port eingeben (z.B. COM3, tcp:192.168.0.10:35000 oder sim fuer Simulator): "
python -m autotuner gui --port %PORT%
pause
