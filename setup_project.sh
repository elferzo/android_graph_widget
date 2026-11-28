#!/usr/bin/env bash
# Раскладывает исходники из корня репозитория по пакету Android и готовит res/layout.
# Запускать из корня репозитория: ./setup_project.sh
set -euo pipefail

PKG="app/src/main/java/com/example/graphwidget"
LAYOUT="app/src/main/res/layout"

mkdir -p "$PKG" "$LAYOUT"

SRC=(
  MainActivity.kt
  GraphWidget.kt
  ActivityWidget.kt
  BootReceiver.kt
  GarminStore.kt
  PanelClient.kt
)

MISSING=0
for f in "${SRC[@]}"; do
  if [ -f "$f" ]; then
    cp -f "$f" "$PKG/$f"
    echo "ok   $f"
  else
    echo "MISS $f — файла нет в корне репозитория"
    MISSING=1
  fi
done

# GarminClient больше никому не нужен: сеть к Garmin ушла на сервер.
for stale in GarminClient.kt; do
  if [ -f "$PKG/$stale" ]; then
    rm -f "$PKG/$stale"
    echo "rm   $stale (не используется)"
  fi
done

# Layout виджетов должен существовать, иначе сборка упадёт на R.layout.*
for xml in widget_calorie_chart.xml widget_activity_chart.xml; do
  if [ -f "$LAYOUT/$xml" ]; then
    echo "ok   $xml"
  else
    echo "WARN $LAYOUT/$xml — нет такого файла, положите его в репозиторий"
    MISSING=1
  fi
done

if [ "$MISSING" -ne 0 ]; then
  echo "Сборка неполная: см. строки MISS/WARN выше."
  exit 1
fi

echo "Готово: исходы разложены в $PKG"
