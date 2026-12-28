# 개발 서버 배포 문서

> 이 문서는 개발 서버 배포 구조와 운영 기준을 정리한다.
> 비밀번호, 토큰, access key, private key, 공개 IP, AWS 계정 ID, DB 계정, DB 비밀번호, 내부 AWS 리소스 endpoint 값은 문서에 작성하지 않는다.

`develop` 머지 후 [Build Spring for GKE](https://github.com/TEAM-HASHI/HASHI-SERVER/actions/workflows/gke-build.yml)가 이미지를 빌드한다. 개발 배포는 `k8s` 저장소의 GitHub-hosted runner가 GKE DNS 엔드포인트를 통해 수행한다. 서버 Actions 실행 요약에서 연결된 배포 실행을 확인한다. [현재 개발 배포 절차](https://github.com/TEAM-HASHI/k8s/blob/main/docs/dev-delivery.md)

---

## 1. 이전 EC2 배포 기록

개발 환경은 GitHub Actions를 통해 EC2에 자동 배포한다.

배포 흐름은 다음과 같다.

1. `develop` 브랜치에 push 또는 merge한다.
2. GitHub Actions가 Spring Boot 애플리케이션을 빌드한다.
3. GitHub Actions가 Docker 이미지를 빌드하고 Docker Hub에 push한다.
4. GitHub Actions가 SSH로 개발 EC2에 접속한다.
5. GitHub Actions가 compose 파일과 Prometheus/Grafana 설정을 EC2 배포 디렉터리에 업로드한다.
6. EC2가 최신 Docker 이미지를 pull하고 애플리케이션 및 모니터링 컨테이너를 기동하며, 변경된 서비스를 재생성한다.
7. GitHub Actions가 `/actuator/health`로 배포 상태를 확인한다.

### PR 테스트 재사용

`develop`에 병합하면 Flyway 순서 검사를 거친 뒤 같은 저장소의 해당 PR에서 실행한 최신 CI를 확인한다.
두 테스트 작업과 합산 검증이 모두 성공하고, 두 작업이 검사한 임시 병합 커밋의 Git 트리가 배포할 커밋과 같을 때만
`clean bootJar`로 앱을 패키징한다. squash로 커밋 SHA가 바뀌어도 모든 추적 파일이 같으면 재사용할 수 있다.
Actions 실행 요약에서 재사용한 CI 링크와 트리 SHA를 확인할 수 있다.

직접 push, 검증 기록 누락, API 조회 실패, 트리 불일치 시에는 `clean build`로 전체 테스트를 실행한다.
수동 개발 배포도 항상 전체 테스트를 실행하며 기존과 같이 Flyway 순서 검사를 건너뛴다.

---

## 2. 배포 전 확인 사항

개발 서버 배포 전 다음 항목을 확인한다.

- EC2에 Docker, Docker Compose, Nginx가 설치되어 있다.
- 배포 계정(`DEV_EC2_USER`, 기본값 `ubuntu`)이 sudo 없이 Docker와 Docker Compose를 실행할 수 있다.
- EC2에 `/home/ubuntu/hashi-dev/.env.dev`가 존재한다.
- GitHub Secrets에 배포에 필요한 값이 등록되어 있다.
- Docker Hub에 애플리케이션 이미지를 push할 수 있다.
- EC2에서 RDS MySQL에 접속할 수 있다.
- EC2에서 ElastiCache Redis에 접속할 수 있다.
- EC2 IAM Role로 S3 object upload/download/delete가 가능하다.
- Nginx가 애플리케이션 컨테이너의 `127.0.0.1:8080`으로 proxy한다.
- 개발 API 도메인이 EC2로 연결되어 있다.
- 개발 API 도메인에 HTTPS 인증서가 적용되어 있다.
- `.env.dev`에 Grafana 관리자 비밀번호가 설정되어 있다.
- Grafana 3000 포트의 접근 범위가 개발 환경 운영 정책에 맞게 설정되어 있다.
- Nginx가 `/actuator/prometheus` 외부 요청을 차단한다.

---

## 3. AWS 리소스

개발 환경은 다음 AWS 리소스를 사용한다.

| 리소스 | 목적 | 비고 |
| --- | --- | --- |
| EC2 | Docker, Docker Compose, Nginx, 애플리케이션 컨테이너 실행 | 런타임 환경변수는 EC2 내부에서 관리한다. |
| RDS MySQL | 개발 DB | 애플리케이션 서버 보안 그룹에서만 접근 가능해야 한다. |
| ElastiCache Redis | refresh token 및 cache 저장소 | 애플리케이션은 primary Redis endpoint를 사용한다. |
| S3 | 업로드 파일 저장 | 애플리케이션은 S3 object key를 저장한다. |
| CloudFront | 업로드 파일 HTTPS 조회 경로 | CloudFront가 private S3 bucket에 접근한다. |
| IAM Role | EC2의 AWS 리소스 접근 권한 부여 | 정적 AWS access key 대신 EC2 IAM Role을 사용한다. |

실제 AWS 리소스 endpoint나 인증 정보는 repository에 커밋하지 않는다.

---

## 4. GitHub Secrets

GitHub Actions에는 배포에 필요한 값만 저장한다.

| Secret | 목적 |
| --- | --- |
| `DOCKER_USERNAME` | Docker Hub 이미지 push/pull에 사용할 사용자명 |
| `DOCKER_TOKEN` | GitHub Actions 및 EC2 Docker login에 사용할 Docker Hub token |
| `DEV_EC2_HOST` | 개발 EC2 SSH host |
| `DEV_EC2_USER` | 개발 EC2 SSH user |
| `DEV_EC2_SSH_KEY` | GitHub Actions가 EC2에 접속할 때 사용할 private key |

배포 전략이 바뀌기 전까지 애플리케이션 런타임 secret은 GitHub Actions에 중복 저장하지 않는다.

---

## 5. EC2 런타임 환경변수

애플리케이션은 다음 파일에서 런타임 환경변수를 읽는다.

```text
/home/ubuntu/hashi-dev/.env.dev
```

이 파일은 EC2 내부에만 존재해야 하며, 권한은 제한한다.

```bash
chmod 600 /home/ubuntu/hashi-dev/.env.dev
```

필수 key는 다음과 같다.

```text
DOCKER_USERNAME

DB_HOST
DB_PORT
DB_NAME
DB_USERNAME
DB_PASSWORD

REDIS_HOST
REDIS_PORT

JWT_SECRET

KAKAO_CLIENT_ID
KAKAO_CLIENT_SECRET
KAKAO_REDIRECT_URI

AWS_REGION
AWS_S3_BUCKET
AWS_MEDIA_ORIGINAL_BUCKET
CLOUDFRONT_DOMAIN

CORS_ALLOWED_ORIGINS
CORS_ALLOWED_ORIGIN_PATTERNS

HASHI_MAP_GOOGLE_PLACES_ENABLED
HASHI_MAP_GOOGLE_PLACES_API_KEY
HASHI_MAP_PLACES_SELECTION_ENABLED
HASHI_MAP_PLACES_SELECTION_SIGNING_KEY
HASHI_MAP_PLACES_SELECTION_TOKEN_TTL

GRAFANA_ADMIN_PASSWORD
```

선택 key는 다음과 같다.

```text
GRAFANA_ADMIN_USER
HASHI_AUTH_MIGRATION_TRACKING
HASHI_AUTH_MIGRATION_GENERATION
HASHI_RESTAURANT_MAP_SESSION_ENABLED
HASHI_RESTAURANT_MAP_SESSION_SIGNINGKEY
HASHI_RESTAURANT_MAP_REDIS_MODE
HASHI_RESTAURANT_MAP_REDIS_HOST
HASHI_RESTAURANT_MAP_REDIS_PORT
HASHI_RESTAURANT_MAP_REDIS_SSL
HASHI_RESTAURANT_MAP_REDIS_USERNAME
HASHI_RESTAURANT_MAP_REDIS_PASSWORD
HASHI_RESTAURANT_MAP_REDIS_CONNECTTIMEOUT
HASHI_RESTAURANT_MAP_REDIS_TIMEOUT
```

인증 Redis를 이전할 때는 원본에 쓰는 모든 서버에서 `HASHI_AUTH_MIGRATION_TRACKING=true`로 변경 키를 기록한다.
이 서버들에는 `HASHI_AUTH_MIGRATION_GENERATION`을 동일한 양의 정수로 지정한다. 앞에 0을 붙이지 않는다. 세대 변수를 생략하면 쓰기 권한을 검사하지 않는다.
세대를 지정하면 서버는 인증 정보를 변경하기 전에 같은 Lua 실행에서 현재 Redis가 primary인지 확인한다.
`dw3:gate` 값이 `<세대>:<현재 primary의 run_id>`와 일치해야 한다. 키가 없거나 값이 다르면 서버는 HTTP 503과 `AUTH-016`을 반환한다.

앱 계정에는 `INFO server`, `INFO replication`과 `dw3:gate` 읽기를 허용한다. `dw3:gate` 쓰기 권한은 전환 제어기에만 준다.
세대 검사가 켜지면 앱은 차단 표식을 저장하는 Lua 안에서 `dw3:withdrawals` 해시에 요청별 표식과 차단 키를 기록한다.
커밋 시 해당 요청의 대기 항목만 제거하고 롤백 시 저장된 표식이 일치하는 경우에만 차단까지 해제한다.
원본 앱에 이 해시의 HSET, HGET, HDEL을 허용하고 제어기와 복사 계정에는 HLEN만 허용한다.

기존 클라이언트와 트랜잭션을 정리한 뒤 TEAM-HASHI/k8s#12의 제어기로 인계한다.
같은 Lua 실행에서 HLEN이 0일 때만 원본 쓰기를 닫는다. 게이트를 직접 덮어쓰지 않는다.
결과 불명, 프로세스 종료, primary 교체 또는 콜백 실패 시 대기 항목이 남으면 인계를 보류한다.
원본의 단독 쓰기 권한과 DB 트랜잭션 결과를 확인한 후 원래 요청 표식으로만 처리를 재시도한다.
표식을 로그로 출력하거나 대기 해시를 일괄 삭제하지 않는다.
이 설정만으로 다른 클라이언트의 쓰기나 장애 조치 후 양쪽 저장소의 동시 쓰기를 막을 수는 없다.

지도 세션은 `HASHI_RESTAURANT_MAP_SESSION_ENABLED=false`가 기본값이다. 키 준비와 공개 활성화는
별개이며, 키는 현재 EC2 런타임 환경 파일에서 관리한다. `HASHI_RESTAURANT_MAP_SESSION_SIGNINGKEY`는
모든 서버가 공유하는 Base64 형식 32~64 byte 비밀값이다. 실제 키는 repository나 GitHub Actions에 중복 저장하지 않는다.
비활성화 상태에서는 유효한 키를 넣어도 지도 목록 세 모드가 DB/Redis 접근 전에 RESTAURANT-014 / 503을 반환한다.
활성화한 상태에서 키가 없거나 잘못되면 부팅은 유지하고 시작 시 값·예외 원문 없는 WARN을 한 번 남기며,
지도 세션 요청은 같은 503을 반환한다. 비활성화 상태에서는 키 누락/오류로 WARN을 남기지 않는다.

지도에는 별도 Redis 연결을 사용한다. `HASHI_RESTAURANT_MAP_REDIS_HOST`가 비어 있으면
인증용 `REDIS_HOST`로 대체하지 않고 지도 요청만 503으로 반환한다. 기본 포트는 6379,
연결 timeout은 2초, 명령 timeout은 3초다. TLS가 필요한 Redis는 `..._SSL=true`로 설정하고
Redis 인증이 필요한 경우 `..._PASSWORD`를 넣고, ACL 사용자를 지정할 때 `..._USERNAME`도 넣는다.
비밀번호만 사용하는 Redis도 지원한다. 인증 Redis의 TLS 설정과 별개다.
기존 ElastiCache를 재사용할 때는 `..._MODE=shared`와 기존 endpoint를 명시하고 `volatile-lru`를 유지한다.
기본 mode는 dedicated이며 별도 `noeviction` Redis에서만 사용한다. 인증 Redis의 정책을 바꾸지 않는다.
shared 최초 사용이나 회계 키 유실 후에는 최대 세션 수명인 30분간 503으로 준비/복구하므로 공개 전에 확인한다.
별도 연결이 추가되어도 기존 인증 연결·RedisTemplate·캐시 설정은 유지한다.
호스트가 없거나 설정이 유효하지 않으면 활성화된 경우에만 값 없는 WARN을 남긴다.
포트·SSL·timeout은 문자열로 받은 뒤 검증하므로 형식 오타도 앱 시작을 막지 않는다.
잘못된 SSL 값을 false로 대체하지 않고 지도 요청을 거절한다.
연결은 첫 정상 지도 요청 또는 활성 상태의 주기 관측에서 생성한다.
비활성 상태에서는 연결을 만들지 않으므로 앱 시작에 지도 Redis가 필요 없다.

추가 ElastiCache나 EC2 Redis 컨테이너는 만들지 않고 기존 ElastiCache를 우선 사용한다.
전체 사용량·지도 예약량·요청 제한과 사전 알림을 함께 확인하며 공유 자체가 인증 장애 격리를 보장하지는 않는다.
서버 활성화와 Grafana 알림 등록은 이 설정 추가만으로 실행되지 않는다.
[공유 운영과 사전 알림](../map/map-pagination.md#지도-redis-연결과-공유-운영)을 따른다.

공개 활성화 전 신뢰 가능한 ingress 제한·호출자 식별 경계와 정상 트래픽 용량을 검증하고,
실제 후보 규모가 세션별 계획 상한(`snapshot-bytes / 32`)과 직렬화 byte 예산 안에 드는지 확인해야 한다.
[후속 이슈 #252](https://github.com/TEAM-HASHI/HASHI-SERVER/issues/252)에서 이를 별도로 다룬다.
기본 비활성화 추가로 해당 문제가 해결되지는 않는다. 고정 500개 상한은 없으며, 계획 상한이나 실제
byte 예산을 넘으면 RESTAURANT-016 / 503으로 전체 요청을 실패시키고 결과를 잘라내지 않는다.
상세 계약은 [지도 목록 운영 경계](../map/map-pagination.md#설정오류와-운영-경계)를 따른다.

`GRAFANA_ADMIN_USER`를 생략하면 `admin`을 기본값으로 사용한다.
`GRAFANA_ADMIN_PASSWORD`는 기본값이 없으며, 누락하거나 빈 값으로 두면 Docker Compose 실행이 실패한다.
비밀번호에 `$` 등 Docker Compose가 해석하는 문자가 포함될 수 있으므로 실제 값은 작은따옴표로 감싸 입력한다.

```text
GRAFANA_ADMIN_PASSWORD='실제 비밀번호'
```

비밀번호 자체에 작은따옴표가 포함되면 `\'`로 이스케이프한다.
실제 관리자 비밀번호는 repository, 이슈, PR, 문서에 기록하지 않는다.

`CORS_ALLOWED_ORIGINS`에는 고정된 프론트엔드 Origin을 콤마로 구분해 입력한다.
Vercel Preview처럼 배포마다 호스트가 달라지는 경우에만 `CORS_ALLOWED_ORIGIN_PATTERNS`에
Spring 와일드카드 패턴을 입력한다.

```text
CORS_ALLOWED_ORIGIN_PATTERNS=https://hashi-client-*-<vercel-team-slug>.vercel.app
```

크리덴셜을 포함한 요청을 허용하므로 `https://*.vercel.app`처럼 다른 프로젝트까지 포함하는
넓은 패턴은 사용하지 않는다.

Google Places 관리자 위치 검토 기능은 기본적으로 꺼져 있다. 활성화 준비 시 아래 값을 서버 환경 파일에
설정하되, 애플리케이션 설정과 DB의 `SEARCH`, `DETAILS` 예산 행을 별도로 검토하고 활성화한다.

```text
HASHI_MAP_GOOGLE_PLACES_ENABLED=false
HASHI_MAP_GOOGLE_PLACES_API_KEY=
HASHI_MAP_PLACES_SELECTION_ENABLED=false
HASHI_MAP_PLACES_SELECTION_SIGNING_KEY=
HASHI_MAP_PLACES_SELECTION_TOKEN_TTL=10m
```

Google Cloud에서 같은 API key에 Geocoding API와 Places API (New)를 모두 허용한 경우에도
`HASHI_MAP_GOOGLE_PLACES_API_KEY`에는 그 값을 별도로 주입한다. selection 서명키는 provider API key와
다른 전용 비밀값이며, Base64 디코딩 후 32바이트 이상이어야 한다. 실제 key와 token은 repository,
이슈, PR, 문서와 로그에 기록하지 않는다.

다음 key는 `.env.dev`에 넣지 않는다.

```text
AWS_ACCESS_KEY
AWS_SECRET_KEY
```

애플리케이션 서버의 AWS 접근은 EC2 IAM Role을 사용한다.

이미지 변환 stack과 queue를 도입할 때의 리소스 소유 경계, OIDC 배포 변수와 rollback 절차는
[`infra/media/README.md`](../../infra/media/README.md)를 따른다. 기존 AWS binding 값은 환경별 GitHub
repository variable에서 관리하고, 생성된 stack output 중 Spring runtime에 필요한 bucket과 queue 값은
EC2 환경 파일에서 관리한다. 실제 값은 repository에 기록하지 않는다.

---

## 6. Docker Compose

개발 서버는 다음 compose 파일을 사용한다.

```text
docker/docker-compose.dev.yml
```

compose 파일은 다음 경로의 환경변수 파일을 읽는다.

```yaml
env_file:
  - ../.env.dev
```

기존 `env_file`만으로도 정확한 이름의 지도 세션 환경변수를 컨테이너에 전달할 수 있다.
명시적인 `environment` 매핑은 기본 비활성화와 빈 키 기본값을 드러내기 위한 것이다.
`environment`가 `env_file`보다 우선하므로, 기존 배포 명령처럼 `--env-file ../.env.dev`를 지정해
같은 파일을 Compose 변수 치환에도 사용한다. 운영 compose도 `--env-file ../.env.prod`를 사용한다.
이 옵션을 빼고 기본 치환값이 적용되면 `env_file`의 키가 빈 값으로 덮일 수 있다.
실제 환경에서 `docker compose config` 전체 출력으로 키를 확인하지 않는다.

애플리케이션 컨테이너는 localhost에만 바인딩한다.

```yaml
ports:
  - "127.0.0.1:8080:8080"
```

외부 HTTP 요청은 애플리케이션 컨테이너로 직접 접근하지 않고 Nginx를 통해 전달한다.

---

## 7. 도메인 및 HTTPS

개발 API 서버는 별도 API 서브도메인을 사용한다.

```text
https://dev-api.hashi.kr
```

도메인 관리는 다음 원칙을 따른다.

- `hashi.kr`, `www.hashi.kr` 등 프론트 메인 도메인은 백엔드 배포 문서에서 관리하지 않는다.
- 전체 도메인의 네임서버를 Route 53으로 이전하지 않는다.
- API 서버에 필요한 서브도메인만 도메인 구매처의 DNS에서 관리한다.
- 개발 API 서브도메인은 개발 EC2의 Elastic IP를 바라보는 A 레코드로 연결한다.
- 운영 API 서브도메인은 운영 서버가 준비된 뒤 별도로 연결한다.

HTTPS는 EC2의 Nginx와 Certbot/Let's Encrypt를 사용해 적용한다.

- HTTP 요청은 HTTPS로 리다이렉트한다.
- 인증서는 Certbot의 systemd timer로 자동 갱신한다.
- 인증서 파일 경로와 private key는 문서나 repository에 기록하지 않는다.

HTTPS 적용 후 외부 확인은 다음 경로를 기준으로 한다.

```bash
curl -I https://dev-api.hashi.kr/actuator/health
```

애플리케이션 컨테이너가 아직 실행 중이 아니면 HTTPS 연결은 성공하더라도 Nginx에서 `502 Bad Gateway`가 응답될 수 있다.
이 경우 TLS/DNS 문제가 아니라 애플리케이션 upstream 문제로 보고 컨테이너 상태를 확인한다.

---

## 8. Nginx

Nginx는 외부 HTTP 요청을 받고 애플리케이션 컨테이너로 proxy한다.

proxy 대상은 다음과 같다.

```text
http://127.0.0.1:8080
```

Nginx 설정을 변경한 뒤에는 문법 검사 후 Nginx만 reload한다.

```bash
sudo nginx -t
sudo systemctl reload nginx
```

Prometheus 메트릭은 컨테이너 내부 네트워크에서만 수집하고 외부 API 도메인에는 노출하지 않는다.
개발 API Nginx의 HTTPS server block에 다음 exact-match location을 둔다.

```nginx
location = /actuator/prometheus {
    access_log off;
    return 404;
}
```

Nginx systemd unit file을 변경한 경우에만 systemd 설정을 다시 읽고 Nginx를 reload한다.

```bash
sudo systemctl daemon-reload
sudo nginx -t
sudo systemctl reload nginx
```

---

## 9. 보안 그룹

개발 환경 보안 그룹은 다음 원칙을 따른다.

- HTTP는 HTTPS 리다이렉트와 인증서 갱신 검증을 위해 허용한다.
- HTTPS는 외부 애플리케이션 접근을 위해 허용한다.
- SSH는 현재 GitHub Actions 배포를 위해 사용한다.
- Grafana 3000 포트는 개발 단계의 팀 접근이 필요한 경우에만 외부 접근을 허용한다.
- RDS MySQL은 애플리케이션 서버 보안 그룹에서만 접근 가능해야 한다.
- ElastiCache Redis는 애플리케이션 서버 보안 그룹에서만 접근 가능해야 한다.
- RDS와 Redis는 public IPv4 범위에 노출하지 않는다.

SSH를 전체 IPv4 범위에 여는 설정은 개발 배포를 위한 임시 설정으로만 사용한다.
추후 다음 방식 중 하나로 변경하는 것을 권장한다.

- AWS Systems Manager Session Manager
- GitHub Actions runner IP allowlist 자동화
- VPC 내부 self-hosted runner
- 접근 범위가 제한된 bastion host

개발 환경에서 Grafana를 외부에 공개하는 경우 개발 데이터만 사용하고, 관리자 비밀번호를 `.env.dev`에서 명시적으로 주입한다.
운영 환경에서는 강한 관리자 비밀번호를 secret으로 관리하고, 3000 포트를 직접 공개하지 않는다.
운영 Grafana는 SSM, VPN 또는 HTTPS reverse proxy 등 제한된 접근 경로를 사용한다.

---

## 10. S3 및 CloudFront

S3 bucket은 private 상태를 유지한다.

업로드 파일의 public read 경로는 CloudFront를 사용한다.

조회 흐름은 다음과 같다.

```text
Client -> CloudFront -> private S3 bucket
```

CloudFront는 Origin Access Control(OAC) 등 private origin access 방식을 사용해 S3에 접근한다.

업로드는 애플리케이션이 presigned URL을 발급하고, 클라이언트가 S3에 직접 업로드한다.

애플리케이션은 전체 presigned URL이 아니라 S3 object key만 저장한다.

---

## 11. Prometheus 및 Grafana

개발 서버 모니터링 흐름은 다음과 같다.

```text
Grafana -> Prometheus -> app:8080/actuator/prometheus
```

- Prometheus는 호스트 포트를 공개하지 않고 Docker 내부 네트워크에서 애플리케이션 메트릭을 수집한다.
- Grafana는 동일한 Docker 내부 네트워크의 Prometheus data source를 조회한다.
- Grafana 회원가입은 비활성화하고 관리자 계정만 사용한다.
- Grafana 3000 포트의 외부 접근 범위는 개발 환경 운영 정책에 따라 EC2 보안 그룹에서 관리한다.
- `/actuator/prometheus`는 Spring Security에서 내부 수집을 위해 허용하되 Nginx에서 외부 접근을 차단한다.

Grafana 관리자 환경변수는 `grafana-data` volume이 처음 생성될 때 관리자 계정 초기화에 사용된다.
이미 volume이 생성된 뒤 `.env.dev`의 비밀번호만 변경해도 기존 관리자 비밀번호는 바뀌지 않는다.
기존 volume의 비밀번호를 변경할 때는 `.env.dev`를 같은 값으로 갱신한 뒤 다음과 같이 안전하게 재설정한다.

```bash
set +x
IFS= read -r -s -p "New Grafana password: " GRAFANA_PASSWORD
echo
if printf '%s\n' "$GRAFANA_PASSWORD" \
  | docker exec -i hashi-dev-grafana grafana cli --homepath /usr/share/grafana \
    admin reset-admin-password --password-from-stdin; then
  unset GRAFANA_PASSWORD
else
  unset GRAFANA_PASSWORD
  false
fi
```

비밀번호를 명령 인수에 직접 작성하지 않고 표준입력으로 전달해 shell history와 프로세스 인수에 남기지 않는다.
`set +x`로 shell trace를 비활성화하며, 재설정이 실패해도 비밀번호 변수는 해제하고 명령 블록은 실패 상태를 반환한다.

모니터링 컨테이너 상태를 확인한다.

```bash
cd /home/ubuntu/hashi-dev/docker
docker compose --env-file ../.env.dev -f docker-compose.dev.yml ps
curl -fsS http://127.0.0.1:3000/api/health
docker exec hashi-dev-prometheus promtool query instant http://localhost:9090 'up{job="hashi-server"}'
```

외부 API 도메인에서 Prometheus 메트릭이 차단되는지 확인한다.

```bash
status="$(curl -sS -o /dev/null -w '%{http_code}' https://dev-api.hashi.kr/actuator/prometheus)" &&
  test "$status" = "404"
```

응답은 `404 Not Found`여야 한다.

---

## 12. 배포 확인

배포 후 애플리케이션 health endpoint를 확인한다.

```bash
curl -fsS http://127.0.0.1:8080/actuator/health
```

실행 중인 컨테이너를 확인한다.

```bash
docker ps
```

애플리케이션 로그를 확인한다.

```bash
docker logs --tail=200 hashi-dev-app
```

외부에서는 Nginx를 통해 HTTP 요청이 전달되는지 확인한다.

```bash
curl -I https://dev-api.hashi.kr/actuator/health
```

---

## 13. 운영 메모

- `.env.dev`는 커밋하지 않는다.
- AWS access key는 커밋하지 않는다.
- 애플리케이션 런타임을 위해 장기 AWS access key를 EC2에 저장하지 않는다.
- 현재 개발 환경에서는 런타임 secret을 EC2 내부 `.env.dev`에서 관리한다.
- 프론트 메인 도메인과 API 서브도메인 관리는 책임 범위를 분리한다.
- 운영 환경에서는 AWS Systems Manager Parameter Store 또는 AWS Secrets Manager 사용을 우선 고려한다.
- SSM 또는 Secrets Manager 기반으로 배포 전략이 바뀌면 이 문서와 `docker-compose.dev.yml`을 함께 수정한다.
- V60(예약 재요청 개편) 적용 뒤 이전 버전으로 롤백했다가 다시 배포하면, 롤백 동안 실패 처리된 예약은 `reservation.failed_at`이 비어 대안 화면이 바로 만료로 보인다. 재배포 직후 V60의 보정 UPDATE(`SET failed_at = DATE_SUB(updated_at, INTERVAL 9 HOUR) WHERE reservation_status = 'FAILED' AND failed_at IS NULL AND updated_at IS NOT NULL`)를 한 번 더 실행한다. 9시간은 앱 컨테이너 `TZ=Asia/Seoul` 기준이므로 시간대가 다르면 맞춰 바꾼다.
- V60 이후에는 고객이 직접 취소한 재요청 뒤에 같은 실패 예약에서 새 재요청이 생길 수 있다(원 예약당 재요청 여러 행). V60 이전 버전으로 롤백하면 그 버전은 원 예약당 재요청을 한 건으로 가정해 해당 실패 예약의 대안 화면·재요청이 500이 된다. 롤백 전에 `SELECT original_reservation_id, COUNT(*) FROM reservation WHERE original_reservation_id IS NOT NULL GROUP BY original_reservation_id HAVING COUNT(*) > 1`로 영향 범위를 확인한다. 이런 행이 있으면 V60 스키마(`uk_reservation_original` 복구)도 되돌릴 수 없으므로 앱 롤백 대신 수정 배포로 대응한다.
