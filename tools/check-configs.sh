#!/usr/bin/env bash
# Прогон всех конфигов, что Zen собирает для sing-box, через НАСТОЯЩЕЕ ядро
# той же версии, что в libbox.aar. Ловит то, что иначе всплыло бы только на
# телефоне: удалённые поля, неверные типы, «missing domain resolver».
#
#   tools/check-configs.sh [путь к бинарнику sing-box]
#
# Без аргумента ищет sing-box в $SINGBOX или в build/sing-box-check.
# Собрать бинарник (та же ветка, что libbox.aar):
#   cd sing-box && go build -trimpath -tags with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api \
#        -o <zen>/build/sing-box-check ./cmd/sing-box
set -u
cd "$(dirname "$0")/.."
SB=${1:-${SINGBOX:-build/sing-box-check}}
[ -x "$SB" ] || { echo "нет бинарника sing-box: $SB"; exit 2; }
./gradlew -q :app:testDebugUnitTest --tests 'com.zen.blaster.core.ConfigMatrixTest' || exit 1
dir=app/build/zen-configs
ok=0; bad=0
for f in "$dir"/*.json; do
  # Проверяем то, что ядро проверить может без телефона: TUN на ПК не
  # поднимаем, exclude_package и прочее Android-only оставляем как есть.
  if out=$("$SB" check -c "$f" 2>&1); then ok=$((ok+1))
  else bad=$((bad+1)); echo "✗ $(basename "$f"): $out" | head -3; fi
done
echo "sing-box $("$SB" version 2>/dev/null | head -1 | awk '{print $3}'): принято $ok, отвергнуто $bad"

# Xray — если есть бинарник для ПК той же версии (XRAY или build/xray-check).
XR=${XRAY:-build/xray-check}
xbad=0
if [ -n "${XRAY_MODULE:-}" ] && [ ! -x "$XR" ]; then
  echo "Отсутствует обязательный Xray для проверки модуля" >&2
  exit 2
fi
if [ -x "$XR" ]; then
  xok=0; xskip=0
  for f in "$dir"/xray/*.json; do
    # XRAY_MODULE=1 (робот ядер): голый VLESS без TLS и шифрования клиент
    # модулю не отдаёт — гоняет на встроенном ядре (XrayEngine.bareVless).
    # Проверять им новый Xray незачем: он такое до IP не пускает по замыслу.
    if [ -n "${XRAY_MODULE:-}" ] && jq -e '.outbounds[0] as $o
        | ($o.streamSettings.security // "") as $s
        | ((($o.settings.vnext // [{}])[0].users // [{}])[0].encryption // "") as $u
        | $o.protocol == "vless" and ($s == "" or $s == "none") and ($u == "" or $u == "none")' \
        "$f" >/dev/null
    then xskip=$((xskip+1)); continue; fi
    # Модулю клиент отдаёт нарезку в finalmask (XrayEngine.toFinalmask, файлы
    # *-mod.json); форма с выходом frag — только для встроенного ядра.
    if [ -n "${XRAY_MODULE:-}" ] && jq -e '[.outbounds[].tag] | index("frag")' "$f" >/dev/null 2>&1
    then xskip=$((xskip+1)); continue; fi
    if out=$("$XR" run -test -c "$f" 2>&1); then xok=$((xok+1))
    else xbad=$((xbad+1)); echo "✗ xray/$(basename "$f"): $(echo "$out" | tail -2)" | head -3; continue; fi
    # ПРОБНЫЙ ДОЗВОН (22.11.2026). `-test` только разбирает конфиг, а порядок
    # масок finalmask Xray проверяет при дозвоне: «incorrect index: 1
    # *udphop.Config» прошёл -test и уронил Hysteria2 на телефоне. Конфиги с
    # масками и Hysteria поднимаем по-настоящему и стучимся через SOCKS: адреса
    # в матрице тестовые, ответа нет — но и ошибок сборки быть не должно.
    if jq -e '[.outbounds[].streamSettings.finalmask // empty] | length > 0
              or ([.outbounds[].protocol] | index("hysteria"))' "$f" >/dev/null 2>&1; then
      tmp=$(mktemp); log=$(mktemp)
      jq '.inbounds[0].port = 31999 | .inbounds[0].listen = "127.0.0.1" | .inbounds[0].settings.auth = "noauth"' "$f" > "$tmp"
      timeout 6 "$XR" run -c "$tmp" > "$log" 2>&1 & xp=$!
      sleep 1.5; curl -s -m 3 --socks5-hostname 127.0.0.1:31999 http://example.com -o /dev/null; sleep 0.5
      kill $xp 2>/dev/null; wait $xp 2>/dev/null
      pat="incorrect index|failed to build|panic"; [ -n "${XRAY_MODULE:-}" ] && pat="$pat|deprecated"
      if grep -qE "$pat" "$log"; then
        xbad=$((xbad+1)); xok=$((xok-1))
        echo "✗ xray/$(basename "$f") при дозвоне: $(grep -oE "($pat).{0,90}" "$log" | head -1)"
      fi
      rm -f "$tmp" "$log"
    fi
  done
  if [ "$xok" -eq 0 ]; then echo "Нет принятых конфигураций Xray" >&2; exit 1; fi
  echo "Xray $("$XR" version 2>/dev/null | head -1 | awk '{print $2}'): принято $xok, отвергнуто $xbad" \
    "$([ "$xskip" -gt 0 ] && echo "· модулю не отдаются (VLESS без TLS, вид для встроенного ядра): $xskip")"
fi
[ $bad -eq 0 ] && [ $xbad -eq 0 ]
