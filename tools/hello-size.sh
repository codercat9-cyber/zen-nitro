#!/usr/bin/env bash
# Замер ClientHello sing-box: tools/hello-size.sh <sing-box> <отпечаток> <reality|tls>
# Приёмник nc ловит первое, что уходит к серверу (ответа нет — уходит одно приветствие).
SB=$1; FP=$2; MODE=$3
P1=$((20000 + RANDOM % 20000)); P2=$((P1 + 1))
T=$(mktemp -d)
if [ "$MODE" = reality ]; then
  TLS='{"enabled":true,"server_name":"www.microsoft.com","utls":{"enabled":true,"fingerprint":"'$FP'"},"reality":{"enabled":true,"public_key":"jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0","short_id":"ab12"}}'
else
  TLS='{"enabled":true,"server_name":"grpc.example.com","utls":{"enabled":true,"fingerprint":"'$FP'"}}'
fi
cat > "$T/c.json" <<EOF
{"log":{"level":"error"},
 "inbounds":[{"type":"mixed","listen":"127.0.0.1","listen_port":$P1}],
 "outbounds":[{"type":"vless","tag":"proxy","server":"127.0.0.1","server_port":$P2,
   "uuid":"3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10","tls":$TLS}],
 "route":{"final":"proxy"}}
EOF
timeout 6 nc -l 127.0.0.1 "$P2" > "$T/h.bin" 2>/dev/null &
NP=$!
"$SB" run -c "$T/c.json" > "$T/sb.log" 2>&1 &
BP=$!
sleep 1
env -u HTTPS_PROXY -u HTTP_PROXY -u ALL_PROXY curl -s -m 3 -x "socks5h://127.0.0.1:$P1" https://example.com/ >/dev/null 2>&1
sleep 0.5
kill $BP 2>/dev/null; wait $NP 2>/dev/null
n=$(stat -c%s "$T/h.bin")
hex=$(xxd -p "$T/h.bin" | tr -d '\n')
# Гибридный ключ X25519MLKEM768 в key_share: группа 0x11ec, длина 1216 (0x04c0).
pq="нет"; [[ $hex == *11ec04c0* ]] && pq="ДА"
# Сколько TCP-сегментов при MSS 1460
seg=$(( (n + 1459) / 1460 ))
printf "%-8s %-11s %5s байт  сегм.%s  MLKEM:%s\n" "$MODE" "$FP" "$n" "$seg" "$pq"
[ "$n" = 0 ] && tail -3 "$T/sb.log"
rm -rf "$T"
