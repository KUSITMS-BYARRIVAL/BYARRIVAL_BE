# 운영 배포

dev에 머지되면(push) `.github/workflows/deploy.yml`이 이미지를 GHCR에 올리고, 서버에서 `deploy.sh`로 블루/그린 배포를 합니다. Actions의 Deploy 워크플로를 dev 브랜치로 수동 실행해도 같습니다.

출시 전까지 이 서버는 개발 서버 역할을 합니다. 출시 전에 운영 서버 분리나 main 배포 전환 여부를 다시 정합니다.

```
Nginx(:80→:443) ─┬─ app-blue  (127.0.0.1:8081)
                 └─ app-green (127.0.0.1:8082)
PostgreSQL, Redis: 외부 포트 없음 (compose 네트워크 안에서만 접근)
Prometheus: 외부 포트 없음, app-blue·app-green의 /actuator/prometheus를 15초마다 수집
Alertmanager: Prometheus 알림을 디스코드 배치·운영 채널로 전송
node·postgres·blackbox exporter: 서버 자원, DB, 서비스 응답·인증서·Redis 확인 (모두 외부 포트 없음)
Grafana: 서버 localhost:3000에만 공개 (SSH 터널로 접속)
```

## 배포 흐름 (`deploy.sh`)

1. KST 23:30~00:30이면 아무것도 바꾸지 않고 종료합니다. 23:45 일일 배치가 두 컨테이너에서 두 번 돌거나, 배포 중 이전 컨테이너를 내리면서 끊기는 것을 막습니다. 00:30 이후 Actions에서 다시 실행합니다.
2. 쉬고 있는 쪽에 새 이미지를 띄우고 `/actuator/health`가 `UP`이 될 때까지 기다립니다. 5초 간격으로 40번 확인하고, 한 번 확인에 최대 5초까지 기다립니다(전체 최대 약 7분).
3. 통과하면 `nginx/upstream.inc`를 새 쪽으로 바꾸고 Nginx를 reload한 뒤 이전 쪽을 내립니다.
   - 헬스 체크가 실패하면 새 쪽만 내리고 기존 쪽은 그대로 둡니다.
   - Nginx 검사·reload가 실패하면 `upstream.inc`를 이전 내용으로 되돌리고 새 쪽을 내립니다.
4. 컨테이너가 쓰지 않고 만든 지 3일이 지난 이미지를 지웁니다(`docker image prune -af --filter "until=72h"`). 배포 이미지는 커밋 sha 태그가 붙어 있어 태그 없는 이미지만 지우면 계속 쌓입니다. 내려간 이전 쪽 컨테이너가 쓰는 직전 이미지는 남으므로 되돌릴 수 있습니다. 정리에 실패해도 배포는 성공으로 끝납니다.

PostgreSQL·Redis는 이미 떠 있으면 배포 때 재생성하지 않습니다(`--no-recreate`). 설정을 바꿨을 때는 아래 "DB·Redis 설정 변경" 절차로 적용합니다.

HTTP(80) 요청은 HTTPS(443)로 리다이렉트합니다. 80에서는 인증서 발급·갱신 확인 경로(`/.well-known/acme-challenge/`)만 직접 응답합니다.

`/actuator`는 Nginx에서 막혀 있어 외부에서 접근할 수 없습니다. 밖에서는 `/healthz`로 전체 상태(앱·DB·Redis)만 볼 수 있고, IP마다 초당 1회(순간 10회)로 제한합니다(넘으면 429).

### 앱 컨테이너 메모리 제한

`app-blue`·`app-green`에 `mem_limit: 1200m`을 둡니다(compose의 `x-app` 앵커라 두 쪽에 같이 걸립니다). 제한이 없으면 앱이 메모리를 과하게 써서 같은 서버의 Postgres·Redis까지 밀어낼 수 있어, 앱이 한도를 넘으면 그 컨테이너만 OOM으로 정리되도록 막는 것이 목적입니다.

- **힙은 `.env`의 `JAVA_OPTS`(`-Xms256m -Xmx768m`)로 고정합니다.** 힙을 이미 명시했으므로 `-XX:MaxRAMPercentage`(컨테이너 크기에서 힙을 역산하는 옵션)는 쓰지 않습니다. 넣어도 명시한 `-Xmx`가 우선이라 무시됩니다.
- **컨테이너 상한 = 힙 + 비힙 여유.** JVM 전체 메모리는 힙(최대 768m) 위에 메타스페이스·스레드 스택·코드 캐시·다이렉트 버퍼·GC 몫이 더 붙어 Spring Boot 기준 대략 300~400MiB가 더 듭니다. 1200m은 힙 위로 약 432MiB 여유를 둔 값입니다(통상 권장치 `Xmx × 1.5 ≈ 1152m`와 비슷).
- **배포 중 동시 기동까지 확인.** 서버는 4GB(가비아 Gen2) + swap 2GB입니다. blue+green이 같이 뜨는 전환 순간에 `2 × 1200m = 2400MiB`, 여기에 Postgres·Redis·Nginx(~550MiB)와 모니터링 스택(Prometheus·exporter·Grafana·Alertmanager 실사용 ~480MiB), OS·도커(~350MiB)를 더해도 약 3.8GiB 안에 들어옵니다. 순간 초과분은 swap이 받칩니다.
- **perf로 상한 확인.** `perf/docker-compose.perf.yml`의 앱도 `mem_limit: 1200m`·`cpus: 2`·같은 `JAVA_OPTS`로 돕니다. `perf/run.sh stress`(조회를 초당 2→10회로 올림)를 돌렸을 때 컨테이너 cgroup 최대 메모리는 **약 646MiB**(힙 768m을 다 쓰기도 전)로 1200m의 절반 수준이었고, OOM kill이나 재시작 없이 모든 p95 기준을 통과했습니다(2026-12-01 로컬 측정). 상한은 이 실측 피크가 아니라 힙 한도(`-Xmx768m`)를 기준으로 잡았습니다. 힙이 꽉 찼을 때 비힙까지 더한 전체 사용량은 대략 1,070~1,170MiB로 **추정**되지만(위 300~400MiB 비힙 추정에 기반), 이는 측정된 최댓값도 설정된 상한도 아닙니다. 조회 부하에서 잰 646MiB나 이 추정치가 배치 등 다른 워크로드의 최댓값을 보장하지는 않으며, 비힙이 추정보다 커지면 1200m 상한에 도달해 컨테이너가 OOM으로 정리될 수 있습니다. 배포 후 Grafana(JVM 힙·서버 메모리)로 실제 사용량을 확인하고, 야간 배치 시간대가 포함된 값을 보고 필요하면 조정합니다.

서버를 더 큰 사양으로 옮기면 힙(`JAVA_OPTS`)과 이 값을 함께 올립니다.

## 모니터링

### 디스코드 알림

`.env`에 웹훅 URL을 넣으면 다음 배포부터 알림이 갑니다. 비어 있으면 그 채널 알림은 보내지 않습니다.

| 채널 | 키 | 보내는 내용 |
|---|---|---|
| 서버 에러 | `DISCORD_ERROR_WEBHOOK_URL` | 500 에러(처리되지 않은 예외, 5xx BusinessException, 필터에서 난 예외). 같은 예외·메서드·URI는 5분에 한 번만 보내고, 그사이 생략한 건수를 다음 알림에 붙입니다. 서로 다른 에러가 1,000가지를 넘으면 새 에러는 알림 하나로 묶습니다. |
| 배치·운영 | `DISCORD_BATCH_WEBHOOK_URL` | 일일 배치 완료 요약(카테고리 이름별 추천 대상 기사 수, 최대 수 미달 카테고리, 소요 시간), 배치 실패와 사유(0건 실패면 빈·미달 카테고리 이름), 배치 비정상 종료, RSS Feed 자동 비활성화 |

예외 메시지에는 사용자 값이나 외부 URL이 섞일 수 있어 알림에는 예외 종류만 넣습니다. 원인은 서버 로그(`docker compose -f docker-compose.prod.yml logs app-blue`)에서 확인합니다.

웹훅은 디스코드 채널 설정 → 연동 → 웹후크에서 만듭니다. 웹훅 URL에는 토큰이 들어 있으므로 `.env`에만 두고 공유하지 않습니다.

### Prometheus·Grafana

배포할 때 `deploy.sh`가 Prometheus와 Grafana를 함께 띄웁니다. 둘 다 메모리 256MB(Alertmanager는 96MB, exporter는 64MB)로 제한하고, Prometheus는 15일(최대 1GB)만 보관합니다. 모니터링이 실패해도 앱 배포는 계속합니다. Grafana는 `.env`에 `GRAFANA_ADMIN_PASSWORD`가 있을 때만 띄웁니다. 비밀번호 없이 뜨면 기본 계정(admin/admin)이 생기므로, compose에서도 `monitoring` profile로 분리하고 비밀번호가 비어 있으면 시작하지 않게 막았습니다. 직접 띄울 때는 `docker compose -f docker-compose.prod.yml up -d grafana`처럼 서비스 이름을 지정합니다.

Grafana 접속:

```bash
ssh -L 3000:127.0.0.1:3000 ubuntu@<서버 IP>
```

터널을 연 채로 브라우저에서 `http://localhost:3000`에 `admin` / `GRAFANA_ADMIN_PASSWORD`로 로그인합니다. Prometheus 데이터 소스는 자동으로 등록됩니다. `.env`에 `LOKI_*`가 있으면 Grafana Cloud Loki 데이터 소스도 자동으로 등록되어, `BYARRIVAL 운영` 대시보드 맨 아래 `앱·Nginx 로그` 패널에서 로그를 볼 수 있습니다. `BYARRIVAL 운영` 대시보드(p95, 5xx, API별 p95, DB, 서버 자원, 백업, 로그)를 고칠 때는 `deploy/grafana/dashboards/byarrival.json`을 바꿉니다.

앱이 따로 남기는 메트릭:

| 메트릭 | 내용 |
|---|---|
| `byarrival_batch_duration_seconds{result="success"\|"failure"}` | 일일 배치 실행 시간과 횟수 |
| `byarrival_batch_last_success` | 마지막 배치 성공 시각(epoch seconds). 하루 넘게 그대로면 배치가 돌지 않은 것 |
| `byarrival_batch_category_articles{categoryId}` | 마지막 성공 배치의 카테고리별 저장 기사 수 |
| `byarrival_feed_fetch_failures_total` | RSS Feed 수집 실패 수 |
| `byarrival_feed_deactivated_total` | 연속 실패로 자동 비활성화한 Feed 수 |

blue/green 중 쉬고 있는 쪽은 꺼져 있으므로 Prometheus Targets에서 한쪽이 DOWN으로 보이는 것이 정상입니다.

### 로그 수집 (Alloy → Grafana Cloud Loki)

Docker 로그는 컨테이너당 10MB×3개까지만 남아, 장애가 난 뒤에는 원인 로그가 이미 지워져 있을 수 있습니다. 그래서 수집기 **Alloy**가 앱(blue/green)·Nginx 컨테이너 로그를 모아 **Grafana Cloud Loki**(무료 티어)로 보냅니다. 서버 부담을 줄이려고 Loki를 직접 띄우지 않고 서버에는 수집기만 둡니다. 설정은 `deploy/alloy/config.alloy`에 있고, `.env`에 `LOKI_TOKEN`이 있을 때만 `deploy.sh`가 띄웁니다(메모리 128MB 제한).

Alloy는 메트릭도 중계합니다. 로컬 Prometheus의 `remote_write`를 받아 Grafana Cloud로 전달해, Grafana Cloud 접속 정보(로그·메트릭 모두)를 Alloy 한 곳에 모읍니다. 그래서 `prometheus.yml`에는 비밀도 환경별 값도 들어가지 않습니다. 예전에는 서버 `prometheus.yml`에만 `remote_write`를 수동으로 넣어 배포 때마다 지워졌는데, 이제 저장소의 설정으로 관리합니다. Alloy가 떠 있지 않으면 `remote_write`가 실패해 Prometheus에 경고 로그가 남지만, 로컬 메트릭 수집과 대시보드는 영향받지 않습니다.

Nginx 접근 로그는 JSON으로 남깁니다(`deploy/nginx/default.conf`의 `log_format json_combined`). Grafana의 Loki 패널에서 `{job="byarrival", service="nginx"} | json`으로 필드를 풀어 조회합니다. 앱 로그는 `{job="byarrival", service=~"app-.*"}`로 봅니다. Alloy UI는 서버 localhost의 12345 포트에 열려 있어 `ssh -L 12345:127.0.0.1:12345 ...`로 접속해 수집 상태를 확인할 수 있습니다.

**Docker 소켓 마운트(보안):** Alloy는 컨테이너 목록과 로그를 Docker API로 읽으려고 `/var/run/docker.sock`을 **읽기 전용(`:ro`)**으로 마운트합니다. 읽기 전용이어도 Docker API 조회 권한(컨테이너·이미지·네트워크 열람 등)이 생기므로, 소켓에 접근할 수 있는 컨테이너는 호스트 정보를 폭넓게 볼 수 있습니다. 로그 수집기로는 공식 `grafana/alloy` 이미지만 쓰고, 운영 서버가 단일 호스트라는 전제에서 이 권한을 감수합니다. 더 줄이려면 소켓 대신 `/var/lib/docker/containers`를 읽기 전용으로 tail 하는 방식이 있으나, 컨테이너 이름 라벨이 사라져 보류했습니다.

**보관 기간:** Grafana Cloud 무료 티어는 로그를 14일 보관합니다. 이 로그(앱 stdout·Nginx 접근 로그)는 장애 원인 추적용 **운영 로그**로 보며, 14일 보관을 수용합니다. Nginx 접근 로그의 IP·User-Agent도 14일 뒤 Cloud에서 자동 삭제됩니다. `LOG-01`(로그 6개월 보관 후 파기)은 DB에 남기는 **이용 이벤트**(앱 접속·기사 열람·노선 완주, `.claude/spec/features/common.md` 참고)를 가리키며, 이번 인프라 로그와는 별개입니다.

**토큰 발급·교체:** Grafana Cloud의 Access Policy 토큰 하나에 `logs:write`·`logs:read`·`metrics:write` 범위를 주면 로그·메트릭에 모두 쓸 수 있습니다(사용자 ID만 로그·메트릭이 다름: `LOKI_USER`는 Loki 인스턴스 ID, `PROM_REMOTE_WRITE_USER`는 Prometheus 인스턴스 ID). 토큰은 `.env`의 `LOKI_TOKEN`·`PROM_REMOTE_WRITE_TOKEN`에만 두고 저장소에 올리지 않습니다. 교체는 새 토큰을 발급해 `.env`에 넣고 다음 배포로 반영한 뒤, 콘솔에서 옛 토큰을 폐기(revoke)합니다. 데모 때 화면에 노출됐던 토큰은 반드시 폐기합니다.

### 알림 규칙

규칙은 `prometheus/rules/byarrival.yml`에 있고, Alertmanager가 디스코드 배치·운영 채널(`DISCORD_BATCH_WEBHOOK_URL`)로 보냅니다. 문제가 풀리면 "✅ 해결됨" 알림을 보냅니다(본문은 "정상으로 돌아왔습니다."). 긴급은 1시간, 경고는 6시간마다 다시 알립니다.

| 항목 | 경고 | 긴급 |
|---|---|---|
| 전체 API p95 (5분에 30건 이상일 때) | 500ms 초과 5분 | 1초 초과 5분 |
| API별 p95 (5분에 20건 이상일 때) | 1초 초과 10분 | - |
| 5xx 비율 (5분에 30건 이상일 때) | - | 5% 초과 5분 |
| 서비스(`/healthz`)·Redis·PostgreSQL 응답 없음 | - | 1분 |
| 인증서 만료 | 2일 전 | 1일 전 |
| 일일 배치 성공 기록 | 26시간 없음 | - |
| DB 백업 / S3 업로드 | 기록 없음 / 26시간 없음 | 26시간 없음 / - |
| DB 커넥션 대기, DB 접속 80%, 교착, 10분 넘은 트랜잭션 | 발생 시 | - |
| JVM 힙 90%, 서버 메모리 10% 미만, CPU 90% | 10분 | - |
| 디스크 여유 | 15% 미만 | 7% 미만 |
| 감시 컨테이너 수집 실패 | 5분 | - |

알림 규칙을 고친 뒤에는 저장소 루트에서 테스트합니다.

```bash
docker run --rm -v "$PWD/deploy/prometheus:/etc/prometheus:ro" --entrypoint promtool prom/prometheus:v3.5.0 test rules /etc/prometheus/tests/byarrival_test.yml
```

### 감시 프로그램 감시

Prometheus나 Alertmanager가 죽으면 다른 알림이 모두 조용해집니다. `deploy.sh`가 등록한 cron이 5분마다 `watchdog.sh`를 실행해 Prometheus·Alertmanager·Grafana를 확인하고, 두 번 이어서 실패하면 디스코드 배치·운영 채널로 직접 알립니다. 서버가 통째로 죽는 경우는 아래 "서버 밖 다운 감시"가 알립니다.

### 배포·CI 알림

GitHub Actions가 배포 성공·실패와 PR의 CI 실패를 디스코드로 알립니다(GitHub Secrets `DISCORD_OPS_WEBHOOK_URL`). 포크에서 온 PR은 Secret을 쓸 수 없어 알리지 않습니다.

### 서버 밖 다운 감시

서버가 통째로 죽으면 서버 안의 Prometheus는 알릴 수 없습니다. `.github/workflows/uptime.yml`이 약 5분마다 밖에서 `https://<서버>/healthz`를 확인하고(인증서도 검증), 3번 실패하면 디스코드로 다운을, 다시 살아나면 복구를 알립니다.

- GitHub Secrets에 `DISCORD_OPS_WEBHOOK_URL`을 등록해야 알립니다. 없으면 실패만 Actions에 남습니다.
- GitHub 예약 실행은 몇 분에서 수십 분 늦을 수 있습니다. 저장소에 60일 동안 활동이 없으면 꺼집니다.

## DB 관리

### 백업

배포할 때 `deploy.sh`가 cron을 등록해 매일 03:00(KST)에 `db/backup.sh`를 실행합니다.

- 서버 `~/byarrival/backups`에 7일 보관합니다(권한 600). 백업에는 개인정보가 들어 있으므로 다른 곳에 복사해 두지 않습니다.
- `.env`에 `BACKUP_S3_*`가 있으면 전용 S3 버킷에도 올립니다. 없으면 서버에만 둡니다.
- 성공과 실패를 디스코드로 알리고, 26시간 동안 성공이 없으면 Prometheus도 알립니다.
- 매일 03:00 백업이 끝날 때, 다음 03:00까지 두면 7일이 넘는 파일을 지웁니다. 직접 실행한 백업도 만든 시각과 상관없이 7일을 넘기지 않습니다. 백업이 실패해도 지웁니다. 실패가 7일 이어지면 서버 백업이 모두 사라지므로 실패 알림을 받으면 바로 고칩니다.
- 탈퇴 회원 파기(MY-10) 뒤에도 서버 백업에는 최대 7일 남습니다(03:00 정리가 정상으로 돌 때). S3는 수명 주기 규칙이 하루 단위로 돌아 조금 더 남을 수 있습니다.

처음 배포한 뒤 한 번 직접 실행해 확인합니다.

```bash
cd ~/byarrival && ./db/backup.sh
```

S3 버킷은 직접 한 번 준비합니다.

1. 비공개 버킷을 새로 만들고(모든 퍼블릭 액세스 차단) 프로필 이미지 버킷과 섞지 않습니다.
2. 수명 주기 규칙으로 7일 지난 객체를 지웁니다. 버전 관리를 켰다면 이전 버전도 지웁니다.
3. IAM 사용자에는 이 버킷의 `s3:PutObject`만 줍니다. 서버 키가 새더라도 백업을 읽거나 지울 수 없습니다.

### 복구

`db/restore.sh`는 항상 **새 DB**에 복구하고 운영 DB는 건드리지 않습니다. 한 달에 한 번 복구해 건수를 확인하고 지웁니다.

```bash
./db/restore.sh backups/byarrival-<날짜>.dump
docker exec byarrival-postgres sh -c 'dropdb -U "$POSTGRES_USER" byarrival_restore'
```

실제 장애로 운영 DB를 바꿀 때는 팀에 알린 뒤 다음 순서로 합니다. 앱이 멈춰 있는 동안 서비스가 중단됩니다.

1. `./db/backup.sh`로 지금 상태를 먼저 남깁니다.
2. `./db/restore.sh <백업 파일> byarrival_restore`로 복구하고 건수를 확인합니다.
3. 앱과 DB를 보는 exporter를 내립니다: `docker compose -f docker-compose.prod.yml stop app-blue app-green postgres-exporter`
4. `postgres` DB에 접속해(`docker exec -it byarrival-postgres sh -c 'psql -U "$POSTGRES_USER" -d postgres'`) 남은 세션을 확인하고 끊은 뒤 이름을 바꿉니다. 세션이 남아 있으면 이름 변경이 실패합니다. 기존 DB는 확인이 끝날 때까지 지우지 않습니다.

   ```sql
   SELECT pid, usename, application_name, state FROM pg_stat_activity WHERE datname IN ('byarrival', 'byarrival_restore');
   SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('byarrival', 'byarrival_restore') AND pid <> pg_backend_pid();
   ALTER DATABASE byarrival RENAME TO byarrival_old;
   ALTER DATABASE byarrival_restore RENAME TO byarrival;
   ```

5. 지금 연결된 쪽(`cat nginx/upstream.inc`)의 앱과 exporter를 다시 띄웁니다: `docker compose -f docker-compose.prod.yml start app-<쪽> postgres-exporter`

### 느린 쿼리·상태 점검

```bash
./db/report.sh
```

접속 상태, 오래 열린 트랜잭션, 큰 테이블, 쓰지 않는 인덱스, 느린 쿼리를 읽기 전용으로 보여 줍니다. 500ms 넘는 쿼리와 잠금 대기는 `docker logs byarrival-postgres`에 남고, 바인드 값은 개인정보일 수 있어 남기지 않습니다.

이 설정은 DB를 다시 시작해야 켜집니다. 아래 "DB·Redis 설정 변경"대로 적용한 뒤 한 번 실행합니다.

```bash
docker exec byarrival-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "CREATE EXTENSION IF NOT EXISTS pg_stat_statements"'
```

### 실행 계획 설정 (`random_page_cost`)

SSD에 맞춰 1.1로 둡니다(PostgreSQL 기본값은 HDD 기준 4.0). 기본값에서는 인기 기사 집계가 인덱스 대신 `route_card` 전체를 읽었습니다. compose에 있는 값이라 아래 "DB·Redis 설정 변경"대로 DB를 다시 만들 때 적용됩니다.

재시작 없이 먼저 켜려면 DB에서 실행합니다.

```sql
ALTER SYSTEM SET random_page_cost = 1.1;
SELECT pg_reload_conf();
```

되돌릴 때는 compose의 값을 4.0으로 바꿔 DB를 다시 만듭니다. 위 SQL로만 켠 상태라면 `ALTER SYSTEM RESET random_page_cost;`와 `SELECT pg_reload_conf();`를 실행합니다. 운영 디스크는 SSD입니다(2026-11-24 확인). 서버를 옮길 때는 디스크 종류를 다시 확인합니다.

## 부하 테스트

`perf/README.md`를 봅니다. 로컬 전용이며 운영 서버에는 실행하지 않습니다.

## 팀원 서버 접속

서버 설정은 이미 끝나 있어서 팀원이 따로 세팅할 것은 없습니다. 접속용 키만 등록하면 됩니다.
서버 공인 IP는 팀 공유 채널에서 확인합니다. 개인 키(pem 포함)는 메신저로 주고받지 않습니다.

1. 내 컴퓨터에서 키를 만듭니다. 맥 터미널과 윈도우 PowerShell 모두 같은 명령입니다.

   ```bash
   ssh-keygen -t ed25519 -C "byarrival-<이름>"
   ```

2. 공개 키(`~/.ssh/id_ed25519.pub`, `ssh-ed25519 AAAA...`로 시작하는 한 줄)를 이미 접속할 수 있는 팀원에게 보냅니다.
3. 그 팀원이 서버에서 `~/.ssh/authorized_keys`에 한 줄 추가합니다.
4. 접속합니다.

   ```bash
   ssh ubuntu@<서버 IP>
   ```

## 서버 구성 (설정 완료)

| 항목 | 내용 |
|---|---|
| 서버 | 가비아 클라우드 Gen2, Ubuntu 24.04 LTS, 4GB 메모리, swap 2GB |
| 타임존 | Asia/Seoul |
| 보안 그룹 인바운드 | 22, 80, 443 (80은 인증서 발급·갱신에 필요, DB·Redis 포트는 열지 않음) |
| HTTPS 인증서 | Let's Encrypt 인증서, `api.byarrival.kr`과 서버 IP 함께 (`~/byarrival/certbot/conf`, 자동 갱신) |
| 배포 폴더 | `~/byarrival` (compose, 스크립트, Nginx 설정은 배포 때 Actions가 복사) |
| 환경 변수 | `~/byarrival/.env` (서버에만 있음, 권한 600) |
| 배포 키 | GitHub Actions 전용 키가 `authorized_keys`에 등록됨 |
| GitHub Secrets | `SERVER_HOST`, `SERVER_USER`, `SERVER_SSH_KEY`, `DISCORD_OPS_WEBHOOK_URL`(다운 감시, 배포·CI 알림) |

GHCR 로그인은 워크플로의 `GITHUB_TOKEN`을 쓰므로 따로 등록하지 않습니다.

### `.env` 키 목록

값을 추가하거나 바꿀 때 참고합니다. 앱이 읽는 값(`DB_*`, `REDIS_*`, `KAKAO_*`, `APPLE_*`, `JWT_SECRET`, `JAVA_OPTS`, `DISCORD_*`, `FCM_*`, `ANTHROPIC_API_KEY`, `S3_*`, `ADMIN_*`, `POSTHOG_*`)은 수정 후 다음 배포부터 적용됩니다. `POSTGRES_*`는 아래 "DB·Redis 설정 변경"을 따릅니다.

| 키 | 값 |
|---|---|
| `POSTGRES_DB`, `POSTGRES_USER` | `byarrival` |
| `POSTGRES_PASSWORD` | 무작위 비밀번호 (DB를 처음 만들 때만 적용되므로 이후 `.env`만 바꿔서는 변경되지 않음) |
| `DB_URL` | `jdbc:postgresql://postgres:5432/byarrival` |
| `DB_USERNAME`, `DB_PASSWORD` | `POSTGRES_USER`, `POSTGRES_PASSWORD`와 같은 값 |
| `REDIS_HOST`, `REDIS_PORT` | `redis`, `6379` |
| `KAKAO_APP_ID` | 카카오 앱 ID |
| `APPLE_TEAM_ID` | Apple Developer Team ID. 회원 탈퇴 시 Apple 연결 끊기에 씁니다 |
| `APPLE_KEY_ID` | 로그인용(Sign in with Apple) 키의 Key ID |
| `APPLE_PRIVATE_KEY_BASE64` | 로그인용 .p8 키 파일을 base64로 인코딩한 한 줄. Apple 값 중 하나라도 없으면 Apple 토큰 저장과 연결 끊기를 건너뜁니다 |
| `TOKEN_ENCRYPTION_KEY` | Apple refresh token을 DB에 암호화해 저장하는 AES 키(base64, 32바이트 권장: `openssl rand -base64 32`). 없으면 토큰을 저장하지 않습니다. 바꾸면 이미 저장한 토큰을 읽을 수 없습니다 |
| `KAKAO_ADMIN_KEY` | 카카오 Admin 키. 회원 탈퇴 시 카카오 연결 끊기에 씁니다. 없으면 연결 끊기를 건너뜁니다 |
| `APPLE_CLIENT_ID` | iOS 앱 Bundle ID |
| `FCM_ENABLED` | `true`면 FCM으로 푸시를 보냅니다. 없거나 `false`면 로그만 남깁니다 |
| `FCM_CREDENTIALS_BASE64` | Firebase 서비스 계정 키 JSON 파일을 base64로 인코딩한 한 줄 (`base64 -w0 키파일.json`) |
| `JWT_SECRET` | JWT 서명 키. 32바이트 이상 무작위 문자열(예: `openssl rand -base64 48`). 없으면 앱이 시작되지 않고, 바꾸면 발급된 액세스 토큰이 모두 무효가 됨 |
| `JAVA_OPTS` | `-Xms256m -Xmx768m` (전환 중 앱 두 개가 같이 뜨므로 4GB 서버 기준으로 제한). 컨테이너 상한 `mem_limit: 1200m`은 이 힙에 맞춰 정했습니다 → "앱 컨테이너 메모리 제한" |
| `DISCORD_ERROR_WEBHOOK_URL` | 서버 에러 채널 디스코드 웹훅 URL. 비우면 알림 끔 |
| `DISCORD_BATCH_WEBHOOK_URL` | 배치·운영 채널 디스코드 웹훅 URL. Prometheus 알림과 백업 실패도 이 채널로 감. 비우면 알림 끔 |
| `ANTHROPIC_API_KEY` | AI 요약에 쓰는 Claude API 키(운영 전용 키, `sk-ant-`로 시작). 없으면 앱은 뜨지만 요약이 모두 실패함. 키의 만료일을 팀 캘린더에 적어 둠 |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY` | 프로필 이미지를 S3 `byarrival-media` 버킷에 올리고 지우는 IAM 사용자의 액세스 키. 권한은 이 버킷의 `PutObject`·`GetObject`·`DeleteObject`만 줍니다. 없으면 프로필 이미지 업로드가 503으로 끝납니다. 운영 파일은 버킷의 `prod/` 폴더에 저장되고 CloudFront 주소로 읽습니다 |
| `ADMIN_ALLOWED_ORIGINS` | 어드민 웹 주소(쉼표로 구분, 예: `http://localhost:3000,https://admin.example.com`). 쿠키를 함께 보내므로 정확한 주소만 넣습니다. 목록에 없는 주소에서 오는 어드민 요청은 preflight와 변경 요청 모두 403으로 막힙니다. 개발 기간에는 프론트 로컬 주소(`http://localhost:3000`)도 넣습니다. 줄을 아예 빼면 `http://localhost:3000`, `http://localhost:5173`만 허용합니다 |
| `ADMIN_COOKIE_SAME_SITE` | 어드민 로그인 쿠키의 SameSite(`Strict`·`Lax`·`None`). 보통 넣지 않습니다. 비워 두면 HTTPS에서는 `None`으로 발급해 다른 주소의 어드민 웹이 쿠키를 보낼 수 있습니다. 다른 사이트의 변경 요청은 `ADMIN_ALLOWED_ORIGINS` 검사로 막습니다 |
| `POSTHOG_PERSONAL_API_KEY` | 어드민 지표(ADM-S08)를 PostHog에서 조회하는 Personal API Key(`phx_`로 시작). PostHog 설정 → Personal API keys에서 프로젝트 하나와 `Query: Read` 권한만 주고 만듭니다. 없으면 지표 API가 503으로 응답합니다. 만든 사람 계정에 묶이므로 그 사람이 조직에서 빠지면 새로 발급합니다 |
| `BACKUP_S3_BUCKET`, `BACKUP_S3_ACCESS_KEY`, `BACKUP_S3_SECRET_KEY` | DB 백업을 올릴 전용 S3 버킷과 IAM 키. 하나라도 없으면 서버에만 보관. 리전이 `ap-northeast-2`가 아니면 `BACKUP_S3_REGION`도 넣음 |
| `GRAFANA_ADMIN_PASSWORD` | Grafana `admin` 비밀번호. 없으면 Grafana를 띄우지 않음. Grafana를 처음 띄울 때만 적용되므로 이후 변경은 Grafana 화면에서 함 |
| `LOKI_URL` | Grafana Cloud Loki 베이스 URL(경로 없이, 예 `https://logs-prod-0xx.grafana.net`). Alloy가 로그를 보내고 Grafana가 로그를 조회하는 데 씀. `LOKI_TOKEN`이 있어야 Alloy를 띄움 |
| `LOKI_USER` | Grafana Cloud Loki 인스턴스 ID(숫자) |
| `LOKI_TOKEN` | Grafana Cloud Access Policy 토큰(`logs:write`+`logs:read`). 없으면 Alloy(로그·메트릭 수집기)를 띄우지 않음. 저장소에 올리지 않음 |
| `PROM_REMOTE_WRITE_URL` | Grafana Cloud Prometheus remote_write URL(예: `https://prometheus-prod-xx-...grafana.net/api/prom/push`). Alloy가 로컬 Prometheus 메트릭을 전달하는 데 씀 |
| `PROM_REMOTE_WRITE_USER` | Grafana Cloud Prometheus 인스턴스 ID(숫자) |
| `PROM_REMOTE_WRITE_TOKEN` | Grafana Cloud Access Policy 토큰(`metrics:write`). `LOKI_TOKEN`과 같은 범위의 토큰 하나로 겸용 가능. 저장소에 올리지 않음 |

## 서버를 새로 만들 때만

서버를 옮기거나 다시 만들 때만 필요한 순서입니다.

1. Ubuntu 서버 생성, 공인 IP 할당, 보안 그룹 인바운드 22·80·443
2. `sudo timedatectl set-timezone Asia/Seoul`, swap 2GB, Docker와 Compose 플러그인 설치, `ubuntu` 계정을 `docker` 그룹에 추가
3. `~/byarrival/.env`를 위 키 목록대로 만들고 `chmod 600`
4. 배포 전용 키를 만들어 공개 키를 서버 `authorized_keys`에 추가

   ```bash
   ssh-keygen -t ed25519 -C "github-actions-deploy" -f ~/.ssh/byarrival-deploy -N ""
   ```

5. GitHub Secrets의 `SERVER_HOST`, `SERVER_USER`, `SERVER_SSH_KEY`(배포 전용 개인 키 전체)를 새 서버 기준으로 갱신
6. 첫 배포가 끝나면 아래 "HTTPS 인증서"의 최초 발급을 실행

### DB·Redis 설정 변경

`docker-compose.prod.yml`의 postgres·redis 설정이나 `.env`의 `POSTGRES_*`를 바꾼 경우에만 필요합니다. 컨테이너를 다시 만드는 동안 DB 요청이 실패하므로 사용자가 적은 시간에 합니다(KST 23:30~00:30 배치 시간대는 피합니다).

```bash
cd ~/byarrival
docker compose -f docker-compose.prod.yml up -d --wait postgres redis
```

`POSTGRES_PASSWORD`는 DB 데이터가 처음 만들어질 때만 적용됩니다. 비밀번호를 바꾸려면 DB 안에서 `ALTER USER`로 바꾼 뒤 `.env`의 `POSTGRES_PASSWORD`와 `DB_PASSWORD`를 같은 값으로 고치고 다시 배포합니다.

## HTTPS 인증서

API 주소는 `https://api.byarrival.kr`입니다. 도메인 `byarrival.kr`은 가비아에서 관리하고, DNS의 `api` A 레코드가 서버 공인 IP를 가리킵니다.

Let's Encrypt 인증서 하나에 **도메인과 서버 공인 IP를 함께** 넣습니다. 이전 버전의 앱은 IP로 API를 부르기 때문에 IP로도 HTTPS 접속이 되어야 합니다. Let's Encrypt 정책상 IP가 들어간 인증서는 **6일짜리**(shortlived)만 발급됩니다.

- `certbot` 컨테이너가 12시간마다 확인해 만료 3일 전에 갱신합니다.
- `nginx` 컨테이너는 6시간마다 reload해서 갱신된 인증서를 읽습니다.
- 갱신이 3일 넘게 실패하면 인증서가 만료되므로 가끔 아래 "상태 확인"을 봅니다.

### 최초 발급 (서버에서 한 번)

인증서가 없으면 `deploy.sh`가 임시 자체 서명 인증서를 만들어 Nginx를 띄웁니다. 이 상태에서는 브라우저가 경고를 띄우므로, HTTPS 설정이 처음 배포된 직후 실제 인증서를 발급합니다. 도메인은 DNS A 레코드가 서버 IP를 가리킨 뒤에 넣을 수 있습니다(`nslookup api.byarrival.kr`로 확인).

```bash
cd ~/byarrival
./init-cert.sh <서버 공인 IP> api.byarrival.kr --staging   # 시험 발급 (신뢰되지 않는 인증서, 발급 횟수 제한 없음)
./init-cert.sh <서버 공인 IP> api.byarrival.kr             # 실제 발급
```

도메인을 빼면 IP만 넣은 인증서를 받습니다. 시험 발급이 성공해야 실제 발급을 합니다. 시험 발급은 실제 인증서를 신뢰되지 않는 인증서로 바꾸므로, 이미 운영 중이라면 바로 이어서 실제 발급까지 합니다. 실패하면 보안 그룹의 80 포트와 `http://api.byarrival.kr/.well-known/acme-challenge/` 접근을 확인합니다.

### 상태 확인

```bash
docker compose -f docker-compose.prod.yml logs --tail 50 certbot
echo | openssl s_client -connect localhost:443 2>/dev/null | openssl x509 -noout -dates   # notAfter가 만료 시각
```

### 인증서에서 IP를 뺄 때

출시된 앱이 모두 `https://api.byarrival.kr`을 쓰게 되면 IP를 빼고 도메인만 넣은 인증서로 바꿀 수 있습니다. 도메인 인증서는 90일짜리라 `init-cert.sh`에서 `--ip-address`, `--preferred-profile shortlived`, `renew_before_expiry` 조정을 빼고 발급합니다. 이때 `prometheus/rules/byarrival.yml`의 인증서 만료 경보 기준도 90일 인증서에 맞춰 다시 정합니다.

## 자주 쓰는 명령 (서버의 `~/byarrival`)

```bash
docker compose -f docker-compose.prod.yml ps
docker compose -f docker-compose.prod.yml logs -f --tail 100 app-blue
cat nginx/upstream.inc   # 지금 연결된 쪽
```
