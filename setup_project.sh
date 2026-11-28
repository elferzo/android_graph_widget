#!/usr/bin/env bash
# Раскладывает проект из корня репозитория по структуре Gradle.
# Запускать из корня репозитория: ./setup_project.sh
set -euo pipefail

PKG="app/src/main/java/com/example/graphwidget"
RES="app/src/main/res"
LAYOUT="$RES/layout"
VALUES="$RES/values"
XMLDIR="$RES/xml"

mkdir -p "$PKG" "$LAYOUT" "$VALUES" "$XMLDIR"

MISSING=0
WARN=0
fail() { echo "MISS $*"; MISSING=1; }
warn() { echo "WARN $*"; WARN=1; }
ok()   { echo "ok   $*"; }

# ── 1. Исходники Kotlin ──────────────────────────────────────────────
SRC=(MainActivity.kt GraphWidget.kt ActivityWidget.kt BootReceiver.kt GarminStore.kt PanelClient.kt)
for f in "${SRC[@]}"; do
  if [ -f "$f" ]; then cp -f "$f" "$PKG/$f"; ok "$f"
  else fail "$f — нет в корне репозитория"; fi
done

# GarminClient больше не нужен: сеть к Garmin ушла на сервер.
# Из пакета убираем, в корне оставляем (его требует Preflight в build_apk.yml).
for stale in GarminClient.kt "GarminStore (2).kt"; do
  if [ -f "$PKG/$stale" ]; then rm -f "$PKG/$stale"; echo "rm   $stale (не используется)"; fi
done

# ── 2. Каркас Gradle: без него gradle не видит модуль :app ───────────
copy_txt() {  # copy_txt <файл-в-корне> <куда положить>
  local src="$1" dst="$2"
  mkdir -p "$(dirname "$dst")"
  if [ -f "$src" ]; then cp -f "$src" "$dst"; ok "$src -> $dst"
  elif [ -f "$dst" ]; then ok "$dst (уже в проекте)"
  else fail "$src — нет в корне репозитория (нужен $dst)"; fi
}

copy_txt root_build_gradle.txt    build.gradle
copy_txt app_build_gradle.txt     app/build.gradle
copy_txt AndroidManifest.xml      app/src/main/AndroidManifest.xml
copy_txt strings.xml              "$VALUES/strings.xml"
copy_txt widget_info.xml          "$XMLDIR/widget_info.xml"
copy_txt widget_activity_info.xml "$XMLDIR/widget_activity_info.xml"

# ── 3. settings.gradle обязан подключать :app ────────────────────────
if [ -f settings.gradle ]; then
  if grep -Eq "include[[:space:]]*\(?['\"]:app['\"]" settings.gradle; then
    ok "settings.gradle -> include ':app'"
  else
    fail "settings.gradle не подключает :app (нет include ':app')"
  fi
else
  fail "settings.gradle — нет в корне репозитория"
fi

# ── 4. Корневой build.gradle должен объявлять AGP ────────────────────
if [ -f build.gradle ]; then
  if grep -q "com.android.application" build.gradle; then
    ok "build.gradle -> AGP объявлен"
  else
    warn "build.gradle не упоминает com.android.application — плагин не найдётся"
  fi
fi

# ── 5. Layout виджетов ───────────────────────────────────────────────
for xml in widget_calorie_chart.xml widget_activity_chart.xml; do
  if [ -f "$xml" ]; then cp -f "$xml" "$LAYOUT/$xml"; ok "$xml"
  elif [ -f "$LAYOUT/$xml" ]; then ok "$LAYOUT/$xml (уже в проекте)"
  else fail "$xml — положите в корень репозитория или в $LAYOUT"; fi
done

if [ "$MISSING" -ne 0 ]; then
  echo "Сборка неполная: см. строки MISS выше."; exit 1
fi
if [ "$WARN" -ne 0 ]; then
  echo "Готово, но есть предупреждения (см. WARN)."
else
  echo "Готово."
fi
echo "Проверка: gradle -q projects | grep ':app'"
