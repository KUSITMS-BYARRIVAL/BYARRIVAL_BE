#!/usr/bin/env bash
# 블루/그린 무중단 배포
# 사용법: ./deploy.sh <이미지>   예) ./deploy.sh ghcr.io/kusitms-byarrival/byarrival_be:<sha>
#
# 1. 배치 시간대(KST 23:30~00:30)이면 아무것도 바꾸지 않고 종료한다.
# 2. 쉬고 있는 쪽(blue/green)에 새 이미지를 띄우고 헬스 체크를 기다린다(5초 간격 40회).
# 3. 헬스 체크가 통과하면 Nginx를 새 쪽으로 돌리고, 이전 쪽을 내린다.
#    통과하지 못하면 새 쪽만 내리고 기존 쪽은 그대로 둔다.
set -euo pipefail

cd "$(dirname "$0")"

APP_IMAGE="${1:?배포할 이미지를 인자로 넘겨야 합니다}"
export APP_IMAGE

COMPOSE=(docker compose -f docker-compose.prod.yml)
UPSTREAM_FILE="nginx/upstream.inc"
HEALTH_RETRIES=40
HEALTH_INTERVAL=5

log() { echo "[deploy] $(TZ=Asia/Seoul date '+%F %T') $*"; }

# 1. 23:45 일일 배치와 겹치면 배치가 두 번 돌거나 중간에 끊기므로 배포하지 않는다
now=$((10#$(TZ=Asia/Seoul date +%H%M)))
if (( now >= 2330 || now < 30 )); then
  log "KST 23:30~00:30은 일일 배치 시간대라 배포하지 않습니다. 00:30 이후 다시 실행해 주세요."
  exit 1
fi

port_of() { [[ "$1" == "blue" ]] && echo 8081 || echo 8082; }

if [[ -f "$UPSTREAM_FILE" ]] && grep -q "app-blue" "$UPSTREAM_FILE"; then
  active="blue"; target="green"
elif [[ -f "$UPSTREAM_FILE" ]] && grep -q "app-green" "$UPSTREAM_FILE"; then
  active="green"; target="blue"
else
  active=""; target="blue"
fi
target_port="$(port_of "$target")"
log "현재: ${active:-없음(첫 배포)} → 배포 대상: $target ($APP_IMAGE)"

# DB와 Redis가 떠 있는지 확인한다. 이미 떠 있으면 설정이 바뀌었어도 재생성하지 않는다
# (구 앱이 서비스 중이므로 DB·Redis 설정 변경은 README의 별도 절차로 적용한다)
"${COMPOSE[@]}" up -d --wait --no-recreate postgres redis

# 모니터링. 설정 파일이 바뀌었을 수 있으므로 매번 다시 만든다(수집한 데이터는 볼륨에 남는다).
# 모니터링이 실패해도 앱 배포는 계속한다.
# metrics·backups는 컨테이너가 먼저 만들면 root 소유가 되어 backup.sh가 쓰지 못하므로 여기서 만든다
mkdir -p metrics backups
chmod 700 backups
chmod 755 metrics
for service in node-exporter postgres-exporter blackbox-exporter prometheus; do
  if ! "${COMPOSE[@]}" up -d --no-deps --force-recreate "$service"; then
    log "$service 를 띄우지 못했습니다. 앱 배포는 계속합니다."
  fi
done
if grep -Eq '^DISCORD_BATCH_WEBHOOK_URL=.+' .env; then
  if ! "${COMPOSE[@]}" up -d --no-deps --force-recreate alertmanager; then
    log "Alertmanager를 띄우지 못했습니다. 앱 배포는 계속합니다."
  fi
else
  log ".env에 DISCORD_BATCH_WEBHOOK_URL이 없어 Alertmanager를 띄우지 않습니다."
fi
if grep -Eq '^GRAFANA_ADMIN_PASSWORD=.+' .env; then
  if ! "${COMPOSE[@]}" up -d --force-recreate grafana; then
    log "Grafana를 띄우지 못했습니다. 앱 배포는 계속합니다."
  fi
else
  log ".env에 GRAFANA_ADMIN_PASSWORD가 없어 Grafana를 띄우지 않습니다."
fi
# 로그·메트릭을 Grafana Cloud로 보내는 수집기(Alloy). LOKI_TOKEN이 있을 때만 띄운다.
# Alloy가 없으면 Prometheus의 remote_write가 실패해 경고만 남고 로컬 수집은 계속된다.
if grep -Eq '^LOKI_TOKEN=.+' .env; then
  if ! "${COMPOSE[@]}" up -d --no-deps --force-recreate alloy; then
    log "Alloy를 띄우지 못했습니다. 앱 배포는 계속합니다."
  fi
else
  log ".env에 LOKI_TOKEN이 없어 Alloy(로그·메트릭 수집기)를 띄우지 않습니다."
fi

# cron 등록(서버 시간대 KST). 이미 등록돼 있으면 그대로 둔다
register_cron() {
  local name="$1" script="$2" line="$3"
  if crontab -l 2>/dev/null | grep -Fq "$script"; then
    return 0
  fi
  if { crontab -l 2>/dev/null || true; echo "$line"; } | crontab -; then
    log "$name cron을 등록했습니다."
  else
    log "$name cron을 등록하지 못했습니다. README를 확인해 주세요."
  fi
}
register_cron "DB 백업" "$PWD/db/backup.sh" "0 3 * * * $PWD/db/backup.sh >> $PWD/backups/backup.log 2>&1"
register_cron "감시 프로그램 확인" "$PWD/watchdog.sh" "*/5 * * * * $PWD/watchdog.sh > /dev/null 2>&1"
"${COMPOSE[@]}" up -d certbot

# Nginx는 인증서 파일이 없으면 뜨지 않는다. 처음에는 임시 자체 서명 인증서를 두고,
# 실제 인증서는 init-cert.sh 로 발급한다 (README 참고)
CERT_LIVE="/etc/letsencrypt/live/byarrival"
ensure_certificate() {
  if "${COMPOSE[@]}" run --rm --no-deps --entrypoint test certbot -f "$CERT_LIVE/fullchain.pem"; then
    return 0
  fi
  log "인증서가 없어 임시 자체 서명 인증서를 만듭니다. init-cert.sh 로 실제 인증서를 발급해 주세요."
  local tmp
  tmp="$(mktemp -d)"
  openssl req -x509 -nodes -newkey rsa:2048 -days 1 -subj "/CN=localhost" \
    -keyout "$tmp/privkey.pem" -out "$tmp/fullchain.pem" 2>/dev/null
  "${COMPOSE[@]}" run --rm --no-deps -v "$tmp:/dummy:ro" --entrypoint sh certbot \
    -c "mkdir -p $CERT_LIVE && cp /dummy/privkey.pem /dummy/fullchain.pem $CERT_LIVE/"
  rm -rf "$tmp"
}
ensure_certificate

# 2. 새 쪽 기동
"${COMPOSE[@]}" pull "app-$target"
"${COMPOSE[@]}" up -d --no-deps --force-recreate "app-$target"

log "헬스 체크 대기: http://127.0.0.1:$target_port/actuator/health"
healthy=false
for ((i = 1; i <= HEALTH_RETRIES; i++)); do
  if curl -fsS --connect-timeout 2 --max-time 5 "http://127.0.0.1:$target_port/actuator/health" 2>/dev/null | grep -q '"status":"UP"'; then
    healthy=true
    break
  fi
  sleep "$HEALTH_INTERVAL"
done

if [[ "$healthy" != true ]]; then
  log "헬스 체크 실패. app-$target 을 내리고 기존 상태를 유지합니다."
  "${COMPOSE[@]}" logs --tail 100 "app-$target" || true
  "${COMPOSE[@]}" stop "app-$target"
  exit 1
fi
log "app-$target 정상 기동"

# 3. Nginx 전환. 실패하면 upstream.inc를 이전 내용으로 되돌리고 새 쪽을 내린다
previous_upstream=""
[[ -f "$UPSTREAM_FILE" ]] && previous_upstream="$(cat "$UPSTREAM_FILE")"

cat > "$UPSTREAM_FILE" <<EOF
upstream app {
    server app-$target:8080;
    keepalive 16;
}
EOF

nginx_id() { "${COMPOSE[@]}" ps -q --status running nginx; }

# Nginx가 지금 upstream.inc 를 읽은 상태로 실행 중이게 한다.
# compose 설정이 바뀌었으면 컨테이너가 다시 만들어지고(새 컨테이너는 시작할 때 upstream.inc 를 읽는다),
# 같은 컨테이너가 그대로면 reload 한다.
apply_nginx() {
  local before after
  before="$(nginx_id)"
  "${COMPOSE[@]}" up -d --no-deps nginx || return 1
  sleep 2
  after="$(nginx_id)"
  [[ -n "$after" ]] || return 1
  if [[ "$before" == "$after" ]]; then
    "${COMPOSE[@]}" exec -T nginx nginx -s reload || return 1
  fi
}

# 설정을 임시 컨테이너로 먼저 검사한 뒤 적용한다
switch_nginx() {
  "${COMPOSE[@]}" run --rm --no-deps nginx nginx -t || return 1
  apply_nginx
}

if ! switch_nginx; then
  log "Nginx 전환 실패. upstream.inc를 되돌립니다."
  if [[ -z "$previous_upstream" ]]; then
    rm -f "$UPSTREAM_FILE"
    "${COMPOSE[@]}" stop "app-$target"
    exit 1
  fi
  printf '%s\n' "$previous_upstream" > "$UPSTREAM_FILE"
  # 실패 지점에 따라 Nginx가 내려갔거나 새 쪽을 바라보고 있을 수 있으므로 이전 쪽으로 다시 맞춘다
  if apply_nginx; then
    log "Nginx를 app-$active 로 되돌렸습니다. app-$target 을 내립니다."
    "${COMPOSE[@]}" stop "app-$target"
  else
    log "Nginx 복구 실패. 두 앱을 모두 남겨 둡니다. 서버에서 Nginx 상태를 직접 확인해 주세요:"
    log "  docker compose -f docker-compose.prod.yml logs --tail 50 nginx"
  fi
  exit 1
fi
log "Nginx가 app-$target 을 바라보도록 전환했습니다"

# 이전 쪽 종료 (진행 중인 요청은 Spring graceful shutdown으로 마무리된다)
if [[ -n "$active" ]]; then
  sleep 5
  "${COMPOSE[@]}" stop "app-$active"
  log "app-$active 종료"
fi

# 배포 이미지는 커밋 sha 태그가 붙어 있어 태그 없는 이미지만 지우는 prune으로는 지워지지 않고 쌓인다.
# 컨테이너가 쓰지 않고 만든 지 3일이 지난 이미지를 지운다. 쉬고 있는 쪽 컨테이너가 쓰는 직전 이미지는 남아 되돌릴 수 있다.
# 정리에 실패해도 배포는 이미 끝났으므로 실패로 처리하지 않는다
if ! docker image prune -af --filter "until=72h" > /dev/null; then
  log "오래된 이미지 정리에 실패했습니다. 배포는 완료됐습니다."
fi
log "배포 완료"
