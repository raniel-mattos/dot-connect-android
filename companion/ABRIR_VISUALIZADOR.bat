@echo off
cd /d "%~dp0"
where python >nul 2>nul
if errorlevel 1 (
    echo Python nao encontrado. Instale Python 3.9 ou superior com Tkinter.
    pause
    exit /b 1
)
python viewer.py
if errorlevel 1 pause
