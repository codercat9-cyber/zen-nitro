#!/usr/bin/env bash
# Стенд: переживает ли Hysteria2 смену ИСХОДНОГО порта клиента (новая четвёрка).
# Пути к бинарникам — под ПК сборщика (sing-box-check, xray 26.11.9, hysteria 2.10).
# tools/hop-bench.sh <server: singbox|apernet> <client: xray|singbox> <mode>
#   mode для xray: intervalLocal | intervalRemote | none ; для singbox: hop | none
set -u
SRV=$1; CLI=$2; MODE=$3
SB="/home/cat-operator/Рабочий стол/ZenNitro/zen-nitro/build/sing-box-check"
XR=~/build/xray-linux/x/xray
HY="/home/cat-operator/Рабочий стол/ВПН-ы/RKNSOSILINUX/hysteria"
T=$(mktemp -d); trap 'kill $(jobs -p) 2>/dev/null; rm -rf "$T"' EXIT
cd "$T"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 2 \
  -subj "/CN=bench.test" -keyout k.pem -out c.pem >/dev/null 2>&1
head -c 6000000 /dev/urandom > big.bin
PIN=$(openssl x509 -in c.pem -outform der | sha256sum | cut -d" " -f1)
HP=$((21000 + RANDOM % 4000)); QP=$((25000 + RANDOM % 4000)); SP=$((29000 + RANDOM % 4000))
busybox httpd -f -p 127.0.0.1:$HP -h "$T" & sleep 0.3
if [ "$SRV" = singbox ]; then
  cat > s.json <<EOF
{"log":{"level":"warn"},"inbounds":[{"type":"hysteria2","listen":"127.0.0.1","listen_port":$QP,
 "users":[{"password":"pw"}],"obfs":{"type":"salamander","password":"obfsbenchpassword12345"},
 "tls":{"enabled":true,"alpn":["h3"],"certificate_path":"$T/c.pem","key_path":"$T/k.pem"}}],
 "outbounds":[{"type":"direct"}]}
EOF
  "$SB" run -c s.json > s.log 2>&1 &
else
  cat > s.yaml <<EOF
listen: 127.0.0.1:$QP
tls: {cert: $T/c.pem, key: $T/k.pem}
auth: {type: password, password: pw}
obfs: {type: salamander, salamander: {password: obfsbenchpassword12345}}
EOF
  "$HY" server -c s.yaml > s.log 2>&1 &
fi
sleep 1
if [ "$CLI" = xray ]; then
  HOPM=""
  [ "$MODE" != none ] && HOPM=',{"type":"udphop","settings":{"mode":"'$MODE'","interval":"5-5","remotePorts":"'$QP'"}}'
  cat > c.json <<EOF
{"log":{"loglevel":"warning"},"inbounds":[{"listen":"127.0.0.1","port":$SP,"protocol":"socks","settings":{"udp":true}}],
 "outbounds":[{"protocol":"hysteria","settings":{"version":2,"address":"127.0.0.1","port":$QP},
  "streamSettings":{"network":"hysteria","hysteriaSettings":{"version":2,"auth":"pw"},
   "security":"tls","tlsSettings":{"serverName":"bench.test","pinnedPeerCertSha256":"$PIN","alpn":["h3"]},
   "finalmask":{"udp":[{"type":"salamander","settings":{"password":"obfsbenchpassword12345"}}$HOPM]}}}]}
EOF
  "$XR" run -c c.json > c.log 2>&1 &
else
  HOPS=""
  [ "$MODE" = hop ] && HOPS='"server_ports":["'$QP':'$QP'"],"hop_interval":"5s","hop_interval_max":"5s",'
  [ "$MODE" = hop ] || HOPS='"server_port":'$QP','
  cat > c.json <<EOF
{"log":{"level":"warn"},"inbounds":[{"type":"mixed","listen":"127.0.0.1","listen_port":$SP}],
 "outbounds":[{"type":"hysteria2","tag":"p","server":"127.0.0.1",$HOPS"password":"pw",
  "obfs":{"type":"salamander","password":"obfsbenchpassword12345"},"tls":{"enabled":true,"server_name":"bench.test","insecure":true,"alpn":["h3"]}}]}
EOF
  "$SB" run -c c.json > c.log 2>&1 &
fi
CP=$!; sleep 1.5; kill -0 $CP 2>/dev/null || { echo "клиент не запустился:"; cat c.log | tail -2 | cut -c1-500; exit 1; }
( for i in $(seq 1 24); do ss -uanp 2>/dev/null | grep "pid=$CP," | awk "{print \$4}" | grep -v ":$SP\$"; sleep 1; done | sort -u > ports.list; wc -l < ports.list > ports.txt ) &
W=$!; ( sleep 4; ls -l /proc/$CP/fd 2>/dev/null | grep -c socket > ss.dbg; cat /proc/$CP/net/udp /proc/$CP/net/udp6 2>/dev/null | wc -l >> ss.dbg; ss -uanp 2>&1 | tail -4 >> ss.dbg ) &
r=$(env -u HTTPS_PROXY -u HTTP_PROXY -u ALL_PROXY -u NO_PROXY -u no_proxy -u https_proxy -u http_proxy -u all_proxy curl --noproxy ""  -s -m 60 --limit-rate 280K -o got.bin \
  -w "%{http_code} %{size_download} %{time_total}" -x "socks5h://127.0.0.1:$SP" "http://127.0.0.1:$HP/big.bin")
wait $W
same=$(cmp -s big.bin got.bin && echo цел || echo НЕ_ЦЕЛ)
printf "%-8s %-8s %-15s → %s · файл %s · локальных UDP-портов клиента: %s\n" "$SRV" "$CLI" "$MODE" "$r" "$same" "$(cat ports.txt)"
tail -4 c.log | cut -c1-300; tail -3 s.log | cut -c1-300
grep -iE "error|fatal|fail" c.log s.log | head -3 | cut -c1-400
