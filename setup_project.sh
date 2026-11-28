#!/usr/bin/env bash
# Раскладывает проект из корня репозитория по структуре Gradle.
# Запускать из корня репозитория: ./setup_project.sh
set -euo pipefail

PKG="app/src/main/java/com/example/graphwidget"
RES="app/src/main/res"
LAYOUT="$RES/layout"
VALUES="$RES/values"
XMLDIR="$RES/xml"
MIPMAP="$RES/mipmap"

mkdir -p "$PKG" "$LAYOUT" "$VALUES" "$XMLDIR" "$MIPMAP"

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

# ── 5. Иконка приложения: манифест ссылается на @mipmap/ic_launcher ──
# Без неё AAPT падает: resource mipmap/ic_launcher not found.
if [ -f ic_launcher.png ]; then
  cp -f ic_launcher.png "$MIPMAP/ic_launcher.png"; ok "ic_launcher.png -> $MIPMAP"
elif [ -f "$MIPMAP/ic_launcher.png" ]; then
  ok "$MIPMAP/ic_launcher.png (уже в проекте)"
elif [ -f "$RES/drawable/ic_launcher.png" ]; then
  cp -f "$RES/drawable/ic_launcher.png" "$MIPMAP/ic_launcher.png"
  ok "иконка взята из drawable"
else
  fail "ic_launcher.png — нет ни в корне, ни в $MIPMAP. Положите файл в корень репозитория"
fi

# круглая иконка: если манифест её просит, а файла нет — подкладываем ту же
if [ -f "$MIPMAP/ic_launcher.png" ] && [ ! -f "$MIPMAP/ic_launcher_round.png" ]; then
  cp -f "$MIPMAP/ic_launcher.png" "$MIPMAP/ic_launcher_round.png"
  ok "ic_launcher_round.png создана копией"
fi

# ── 6. HTTP (не HTTPS) к панели ──────────────────────────────────────
# targetSdk 28+ запрещает cleartext по умолчанию, а панель отдаёт http://.
# Без этого приложение пишет: Cleartext HTTP traffic to ... not permitted.
# Разрешаем открытый HTTP только для адреса панели, для остальных — как есть.
PANEL_HOST="${PANEL_HOST:-178.208.86.99}"
NSC="$XMLDIR/network_security_config.xml"
cat > "$NSC" <<XML
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false">
        <trust-anchors>
            <certificates src="system" />
        </trust-anchors>
    </base-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">$PANEL_HOST</domain>
    </domain-config>
</network-security-config>
XML
ok "network_security_config.xml -> http разрешён только к $PANEL_HOST"

MANIFEST="app/src/main/AndroidManifest.xml"
if [ -f "$MANIFEST" ]; then
  if grep -q 'networkSecurityConfig' "$MANIFEST"; then
    ok "AndroidManifest.xml -> networkSecurityConfig уже указан"
  elif grep -q '<application' "$MANIFEST"; then
    cp -f "$MANIFEST" "$MANIFEST.bak"
    sed -i '0,/<application/s||<application\n        android:networkSecurityConfig="@xml/network_security_config"|' "$MANIFEST"
    if grep -q 'networkSecurityConfig' "$MANIFEST"; then
      ok "AndroidManifest.xml -> добавлен networkSecurityConfig"
    else
      cp -f "$MANIFEST.bak" "$MANIFEST"
      fail "AndroidManifest.xml — не удалось добавить networkSecurityConfig"
    fi
  else
    fail "AndroidManifest.xml — нет тега <application>"
  fi
else
  fail "AndroidManifest.xml — нет в проекте"
fi

if [ "$MISSING" -ne 0 ]; then
  echo "Сборка неполная: см. строки MISS выше."; exit 1
fi
if [ "$WARN" -ne 0 ]; then
  echo "Готово, но есть предупреждения (см. WARN)."
else
  echo "Готово."
fi
echo "Проверка: gradle -q projects | grep ':app'"
