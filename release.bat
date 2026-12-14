@echo off
cd /d "%~dp0"
git config core.autocrlf false

set LAST=
for /f "delims=" %%t in ('git describe --tags --abbrev^=0 2^>nul') do set LAST=%%t
if defined LAST (echo Last tag: %LAST%) else (echo No tags yet)

set /p VER=Version tag (for example v1.0.8): 
if "%VER%"=="" exit /b 1

git rev-parse -q --verify "refs/tags/%VER%" >nul 2>&1
if not errorlevel 1 goto :exists
git ls-remote --exit-code --tags origin "refs/tags/%VER%" >nul 2>&1
if not errorlevel 1 goto :exists

git add -A
git commit -m "Release %VER%"
git push
if errorlevel 1 goto :fail
git tag %VER%
if errorlevel 1 goto :fail
git push origin %VER%
if errorlevel 1 goto :fail

echo.
echo Done. Build: https://github.com/espdaclaude/Espada/actions
pause
exit /b 0

:exists
echo.
echo Tag %VER% already exists. Nothing was changed. Run again and enter a NEW version.
pause
exit /b 1

:fail
echo.
echo Something failed above. The release was NOT published.
pause
exit /b 1
