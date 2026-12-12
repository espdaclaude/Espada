@echo off
chcp 65001 >nul
echo === 1/3 Сборка мода (нужны JDK 21 и Gradle 9.2+) ===
cd /d "%~dp0mod" || exit /b 1
call gradle build || (echo Ошибка сборки мода & exit /b 1)
copy /Y build\libs\aimassist-1.0.jar ..\launcher\mod\aimassist-1.21.11.jar || exit /b 1
echo === 2/3 Установка зависимостей лаунчера (нужен Node.js 18+) ===
cd /d "%~dp0launcher" || exit /b 1
call npm install || exit /b 1
echo === 3/3 Сборка установщика ===
call npm run dist || exit /b 1
echo.
echo Готово! Установщик: launcher\dist\Espada-Setup-1.0.0.exe
pause
