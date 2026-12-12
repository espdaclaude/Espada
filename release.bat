@echo off
cd /d "%~dp0"
set /p VER=Version tag (for example v1.0.0): 
if "%VER%"=="" exit /b 1
git add -A
git commit -m "Release %VER%"
git push
git tag %VER%
git push origin %VER%
echo.
echo Done. Build: https://github.com/espdaclaude/Espada/actions
pause
