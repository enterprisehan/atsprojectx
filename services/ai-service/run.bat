@echo off
title Talent Hiring - AI Service (:8088)
echo ============================================================
echo Starting Talent Hiring AI Service (FastAPI on Port 8088)
echo ============================================================

cd /d "%~dp0"

if not exist "keys\public_key.pem" (
    echo [ERROR] Public key file keys\public_key.pem not found.
    pause
    exit /b 1
)

python -m app.main
