@echo off
title SCHAPPI SMP - whitelist
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\whitelist.ps1"
if errorlevel 1 pause
