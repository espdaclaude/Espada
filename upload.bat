@echo off
cd /d "%~dp0"
if not exist ".github\workflows\build.yml" (
  echo This file must be INSIDE the project folder, next to README.md and the launcher folder.
  echo Move upload.bat there and run it again.
  pause
  exit /b 1
)
where git >nul 2>&1
if errorlevel 1 (
  echo Git not found. Install Git first, then run this file again.
  pause
  exit /b 1
)
git config --global user.name >nul 2>&1 || git config --global user.name "espdaclaude"
git config --global user.email >nul 2>&1 || git config --global user.email "espdaclaude@users.noreply.github.com"
if not exist .git git init
git add -A
git commit -m "Espada 1.0.0"
git branch -M main
git remote remove origin >nul 2>&1
git remote add origin https://github.com/espdaclaude/Espada.git
git push -u origin main --force
echo.
echo Done. Check https://github.com/espdaclaude/Espada
pause
