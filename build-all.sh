#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"
echo "=== 1/3 Сборка мода (JDK 21 + Gradle 9.2+) ==="
(cd mod && gradle build)
cp mod/build/libs/aimassist-1.0.jar launcher/mod/aimassist-1.21.11.jar
echo "=== 2/3 Зависимости лаунчера (Node.js 18+) ==="
(cd launcher && npm install)
echo "=== 3/3 Сборка установщика ==="
(cd launcher && npm run dist)
echo "Готово: launcher/dist/"
