@echo off
rem Social-Zentrale starten (Windows)
cd /d "%~dp0"
chcp 65001 >nul
where python >nul 2>nul || (echo Python fehlt: https://www.python.org/downloads/ installieren, "Add Python to PATH" anhaken. & pause & exit /b 1)
if not exist .venv (
  echo Erster Start: richte Python-Umgebung ein...
  python -m venv .venv || (pause & exit /b 1)
  .venv\Scripts\pip install -q -r requirements.txt || (pause & exit /b 1)
)
where ffmpeg >nul 2>nul || echo Tipp: "winget install ffmpeg" - dann sieht Claude Bilder aus deinen Videos.
.venv\Scripts\python -m agent %*
pause
