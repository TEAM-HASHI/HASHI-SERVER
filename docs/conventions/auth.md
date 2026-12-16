# 인증 / 인가 컨벤션

> `auth`(횡단, shared) 모듈 규칙과 현재 사용자·인증 주체(actor) 조회 계약.
> 인증이 필요한 API 작업 시 참조.
> 구조상 위치·의존 규칙은 `architecture.md` §9와 함께 본다.

---

## 1. 원칙

- **MUST**: `auth`는 `@Modulithic(sharedModules = "auth")`로 등록한 **횡단 관심사** 모듈이다.
- **MUST**: 인증 **강제**(요청 차단)는 Spring Security **필터 체인**이 담당한다. 도메인 모듈은 인증 로직을 갖지 않는다.
- **MUST NOT**: 도메인 모듈이 `auth`의 `internal`(JWT·OAuth·필터 등)을 import하지 않는다.
- **MUST**: 도메인에서 "현재 로그인 사용자"가 필요하면 **`CurrentUserProvider`** 로 읽는다.
- **MUST**: USER, ADMIN, ONBOARDING 유형까지 구분해야 하는 media 같은 제한된 기능은 **`CurrentActorProvider`** 로 읽는다. 일반 사용자 도메인은 이를 현재 사용자 조회 대용으로 사용하지 않는다.
- 의존 방향: **도메인 → auth** (auth는 depended-upon 위치). auth는 인증이라는 generic subdomain으로 잘 변하지 않아 불안정한 도메인이 안정적인 auth로 의존을 모은다(SDP, ADP). 현재 공개 지점은 `CurrentUserProvider`, `CurrentActorProvider`, `AuthAccountPort`, `AdminAccountPort`, `AppSessionPort`, `StoreReviewAccount`다. 도메인은 `auth.internal`에 의존하지 않고 이 공개 지점으로만 auth를 참조한다.
- **MUST**: **`auth`는 어떤 도메인 모듈도 되참조하지 않는다**(순환 방지·안정성 유지). `shared`라서 순환 검사가 면제되는 게 아니라, auth가 도메인을 되참조하지 않아 무순환이 유지된다 — auth가 도메인을 관찰해야 하면 **이벤트**로 붙인다. 단, 탈퇴처럼 회원 삭제와 인증 계정 정리가 함께 커밋돼야 하는 처리는 도메인이 `AuthAccountPort`를 호출한다(§3).

---

## 2. 현재 사용자 조회

현재 `auth`가 노출하는 공개 지점은 `CurrentUserProvider`(현재 사용자 조회),
`CurrentActorProvider`(인증 주체의 유형과 식별자 조회), `AuthAccountPort`(온보딩 계정 연결·탈퇴 계정 정리),
`AdminAccountPort`(관리자 응답의 확인자 로그인 ID 일괄 조회), `AppSessionPort`(기기 등록과 심사 예약·저장의 앱 세션 확인),
`StoreReviewAccount`(심사 로그인용 회원 준비 SPI)다.

심사 자격 증명을 검증한 auth의 `StoreReviewProvisioner`가 user의 `StoreReviewAccount` 구현을 호출한다.
회원과 심사 신원 연결이 함께 커밋되어야 하므로 동기 호출을 허용한다. 기존 회원 번호는 `STORE_REVIEW` 연결에서만 읽는다.
서명된 심사 권한은 앱과 WebView 재발급에도 유지한다. 예약·공지·식당 조회는 `CurrentUserProvider.isStoreReview()`를 사용한다.

일반적인 현재 사용자 조회는 `CurrentUserProvider`를 쓰고, media의 역할별 권한과 소유권 검사는
`CurrentActorProvider`를 쓴다.

`AdminAccountPort`는 `admin` 진입점이 저장된 관리자 내부 ID로 현재 로그인 ID를 표시할 때만 사용한다.
포트 안에서도 ADMIN 인증을 검사하며 없는 계정은 결과에서 제외한다. 확인 기록은 내부 ID로 유지하고,
로그인 ID를 요청에서 받거나 과거 시점의 계정명으로 해석하지 않는다. 비밀번호·계정 엔티티는 반환하지 않는다.

```java
// auth/CurrentUserProvider.java  (auth가 공개)
public interface CurrentUserProvider {
    Long currentUserId();          // 인증 안 됐으면 예외(UNAUTHORIZED)
    boolean isAuthenticatedUser();   // 정식 로그인 회원(ROLE_USER)만 true — 어드민·온보딩은 false
    boolean isStoreReview();        // 심사 세션만 true
}
```

```java
// 도메인 service — 현재 사용자 사용 예
public ReviewResponse write(CreateReviewRequest req) {
    Long userId = currentUserProvider.currentUserId();   // ✅
    // ...
}
```

- **MUST NOT**: 컨트롤러 파라미터로 `userId`를 받아 **신뢰**하지 않는다(위변조 가능). 항상 `CurrentUserProvider`(또는 `@AuthenticationPrincipal`)에서 얻는다.
- **MUST NOT**: 도메인이 `SecurityContextHolder`를 직접 뒤지지 않는다. `CurrentUserProvider` 뒤로 숨긴다.

### 2-1. 역할 단위 actor 조회

이미지 업로드처럼 USER, ADMIN, ONBOARDING을 모두 받으면서 유형별 권한과 소유권을
구분해야 하는 기능은 `CurrentActorProvider`를 사용한다. 미디어 소유권 확인과 온보딩 계정별 연락처 인증 발급 한도 계산에 사용하며,
`auth.internal.security.CurrentActorProviderImpl`이 인증 컨텍스트 해석을 담당한다.

```java
// auth가 공개하는 현재 인증 주체 조회 계약
public interface CurrentActorProvider {
    CurrentActor currentActor();
}
```

- 반환값 `CurrentActor`는 `ActorType type`과 `Long subjectId`를 가진다.
  `ActorType`은 USER, ADMIN, ONBOARDING이며 `subjectId`는 auth 내부 식별자다.
- 인증 정보가 없거나 principal과 role이 맞지 않거나 허용 role이 둘 이상이면 기존
  `UNAUTHORIZED`로 거부한다. 도메인은 principal이나 SecurityContext를 직접 해석하지 않는다.
- **MUST**: actor 유형과 식별자를 함께 비교한다. USER 1과 ADMIN 1을 같은 소유자로 취급하지 않는다.
- **MUST NOT**: ONBOARDING의 내부 subject를 API 응답이나 로그에 노출하지 않는다.
- **MUST NOT**: 요청 DTO의 actor 유형이나 소유자 ID를 신뢰하지 않는다.
- **MUST**: 역할 구분이 필요 없는 사용자 도메인은 기존 `CurrentUserProvider`를 유지한다.

---

## 3. auth 모듈 내부 (요약)

> 상세 구현은 auth 모듈 소관. 도메인 작업자는 알 필요 없음(§2만 알면 됨).

```text
auth/
├─ CurrentUserProvider          # 공개 지점 (현재 사용자 조회)
├─ CurrentActorProvider         # 공개 지점 (인증 주체 유형과 식별자 조회)
├─ CurrentActor · ActorType     # actor 조회 계약의 반환값과 유형
├─ AuthAccountPort              # 공개 지점 (온보딩 소셜 계정 연결·탈퇴 계정 정리 — user가 원자적 커밋 위해 호출)
├─ AdminAccountPort             # 공개 지점 (ADMIN 화면 확인자 표시용 현재 로그인 ID 일괄 조회)
├─ UserLoggedOutEvent           # 발행 이벤트 (기기를 밝힌 로그아웃 — notification이 기기 연결 해제)
├─ code/  AuthErrorCode · AuthSuccessCode
└─ internal/                     # 관심사별 하위 패키지 (경계 넘는 협력자는 public, 모듈 밖엔 여전히 비공개)
   ├─ account/    AuthAccount · AuthAccountRepository · AuthAccountService · AuthProvider · AuthAccountPortImpl
   ├─ jwt/        JwtProvider · JwtProperties · MemberPrincipal · OnboardingPrincipal · AuthRoles
   ├─ token/      RefreshTokenStore(Redis) · OnboardingTokenStore(Redis) · TokenBlacklist(Redis)
   ├─ kakao/      KakaoOAuthClient · KakaoProperties · KakaoLoginRequest/Response
   ├─ security/   SecurityConfig · JwtAuthenticationFilter · JwtAuthenticationEntryPoint · JwtAccessDeniedHandler · CookieUtil · OriginValidator · CurrentUserProviderImpl · CurrentActorProviderImpl
   ├─ onboarding/ OnboardingJwtIssuer(응답 후처리로 정식 JWT 부착)
   ├─ admin/      Admin · AdminRepository · AdminAuthService · AdminAuthController   # 어드민 ID/PW 로그인·로그아웃
   ├─ web/        AuthController
   └─ UserAuthService                              # 로그인·재발급·로그아웃 오케스트레이터
```

> ⚠️ 예정: 가입 SMS 인증(MVP 제외)은 도입 시 관심사 하위 패키지(`sms/`)에 둔다.

- 유저 인증 = 카카오 OAuth, 어드민 인증 = ID/PW. 둘 다 JWT 발급, 권한은 `ROLE_USER` / `ROLE_ADMIN`로 구분.
- **토큰 전달**: 웹 액세스 토큰은 `Authorization: Bearer` **헤더**로, 리프레시 토큰은 **HttpOnly 쿠키**로 내린다. RN 앱은 별도 `/auth/app/**` API에서 토큰을 본문으로 받고 OS 보안 저장소에 보관한다. WebView에는 앱 토큰 대신 60초 일회용 코드와 S256 검증을 사용한다. [앱 인증 계약](../contracts/app-auth.md)을 따른다.
- **회전(rotation)**: 재발급 시 리프레시 토큰을 갱신(Redis 교체)한다. 사용자 새 토큰은 `sid`별로 관리하고, 재사용된 토큰의 세션을 폐기한다. 앱 세션이면 연결된 WebView도 폐기하되 다른 앱/브라우저는 유지한다. 기존 `sid` 없는 웹 토큰은 이전 키 검증 후 원자적으로 새 세션으로 옮긴다. 관리자 키는 기존 방식을 유지한다.
- 리프레시 토큰·온보딩 임시 토큰은 Redis에 **TTL과 함께** 보관한다.
- **토큰 무효화**: 리프레시 토큰은 Redis에서 삭제한다. 액세스 토큰(무상태 JWT)은 삭제할 수 없으므로 **Redis 블랙리스트**에 회원 단위로 등록하고(TTL = 리프레시 만료시간 — 그 전에 발급된 어떤 토큰보다 오래 산다), `JwtAuthenticationFilter`가 매 요청, 재발급이 회전 전에 대조해 차단한다.
- **앱의 알림 기기 연결 해제**: `POST /api/v1/auth/app/logout`에서 auth가 앱 세션을 폐기한다. 유효한 `X-Installation-Id`가 있으면 `AppDeviceLoggedOutEvent`를 동기로 발행한다. 알림 모듈은 회원 ID와 앱 세션 ID가 일치하는 기기 연결을 해제하고 커밋한다. 세션이 이미 종료됐어도 같은 설치 ID와 서명이 유효한 앱 refresh로 재시도할 수 있다.
- **앱 세션 조회**: `AppSessionPort`는 알림 모듈이 기기를 등록할 때 현재 앱 세션과 활성 여부를 확인하는 읽기 전용 계약이다. 세션 ID가 없던 기기 연결은 활성 앱의 다음 등록에서 값을 채운다. 예약·회원 모듈은 심사 요청에서만 `AppSessionPort.requireStoreReviewScope()`를 호출한다. auth는 활성 앱 세션을 확인하고 여기에 연결된 WebView와 앱에 동일한 식별값을 반환한다. 심사 데이터 분리에는 원본 세션 ID를 전달하지 않는다.
- **웹 로그아웃 이벤트**: `POST /api/v1/auth/logout`에서 유효한 설치 ID를 보내면 `UserLoggedOutEvent`를 발행한다. WebView 요청의 이벤트에는 부모 앱 세션 ID가 포함된다. 리스너는 대상 기기의 연결만 해제하고, 실패한 publication은 알림 모듈에서 재제출한다. 웹 이벤트 발행 자체가 실패하면 WARN을 기록한다.
- **사용자 로그아웃**(`POST /api/v1/auth/logout`): 리프레시 쿠키를 받아 유저 리프레시 토큰만 수용하고 Redis에서 삭제한 뒤 쿠키를 만료시킨다(어드민 로그아웃과 동일 패턴). 쿠키 기반 엔드포인트라 reissue와 같이 **Origin 검증**(CSRF 방어)을 거친다. 액세스 토큰은 무상태 JWT라 잔여 만료까지 유효하며 로그아웃은 블랙리스트에 등록하지 않는다.
- **회원 탈퇴 시 인증 정리**: 탈퇴(`DELETE /api/v1/users/me`)는 `user` 소유이며, 탈퇴 트랜잭션 안에서 `user`가 `AuthAccountPort.unlinkWithdrawnAccount`를 호출해 auth_account 삭제·리프레시 삭제·액세스 블랙리스트 등록을 함께 처리한다. 이벤트가 아니라 포트인 이유: 회원 삭제와 계정 삭제를 원자적으로 커밋하고, 커밋 직후 잔여 토큰이 통과하는 틈을 없애기 위해서다(블랙리스트는 커밋 전에 기록하고 롤백되면 되돌린다). 탈퇴 후 같은 소셜 계정으로 로그인하면 미가입자로 온보딩한다.

---

## 4. 회원가입 흐름 (온보딩 임시 토큰)

- 흐름: 카카오 OAuth 성공 → 가입 이력 없으면 `auth`가 **온보딩 임시 토큰**(Redis TTL·1회용·온보딩용 제한 권한) 발급 → 온보딩 폼(프로필 사진·연락처·영문 이름(선택)) 제출 → `user`가 User 저장 → 가입 완료 시 임시 토큰 폐기 + 정식 JWT 발급.
- **MUST**: 온보딩 요청은 **임시 토큰으로 인증**되며 auth의 Security 필터가 검증한다. `user`는 필터가 검증한 컨텍스트만 신뢰해 User를 저장하고, **소셜 계정 연결은 `AuthAccountPort`로 호출한다** — 회원 생성과 계정 연결이 **한 트랜잭션에서 원자적으로 커밋**되도록 예외적으로 허용한 `user → auth` 호출이다(그 외 auth 내부는 참조하지 않는다). 연결 대상 제공자·kakaoId는 auth가 온보딩 컨텍스트에서 직접 읽는다.
- **MUST**: 임시 토큰은 정식 JWT와 **권한을 구분**해, 아래 허용 경로 외에는 인증이 필요한 일반 API에 접근할 수 없게 한다. 비로그인 사용자도 조회할 수 있는 공개 경로는 이 제한과 별개다.
  현재 `SecurityConfig`가 허용하는 인증된 ONBOARDING 주체의 추가 진입점은 다음과 같다.

  - **`GET /api/v1/auth/me`**: 클라 진입 라우팅용 인증 상태 조회다. 리소스 접근이 아니며,
    응답은 토큰 컨텍스트(`subjectId`·`role`)만 담는다. ONBOARDING의 `subjectId`는 내부 식별자를
    숨기기 위해 `null`로 내린다(USER·ADMIN은 각각 userId·adminId).
  - **`POST /api/v1/users/availability`**: 온보딩 폼의 닉네임·연락처·이메일 중복 확인이다. 내 정보 수정
    화면(회원)도 같은 경로를 쓰며, 전달된 필드의 사용 가능 여부만 돌려준다(리소스 접근이 아니다).
  - **`POST /api/v1/users/onboarding/invite-code/validate`**: 선택한 초대 코드의 유효성을 확인한다.
  - **`POST /api/v1/users/onboarding/phone/challenges`, `POST /api/v1/users/onboarding/phone/confirm`**: 온보딩 세션에서 연락처 인증을 발급하고 확인한다.
  - **`/api/v1/uploads/**`**: 프로필 사진을 위한 기존 presigned URL 발급 경로다.
  - **`/api/v1/media/**`**: 신규 이미지 업로드·완료·상태 조회 경로다. filter가 actor 유형을
    확인하고, media Service가 purpose별 권한과 소유권을 검사한다. ONBOARDING의 신규 업로드
    purpose는 PROFILE만 허용하며, 이 경로 허용이 다른 actor의 이미지 접근을 허용하지 않는다.
- **MUST**: 온보딩 성공 시 **정식 JWT 발급은 `auth`가 담당**한다. `user`는 프로필 저장만 하고, `auth`의 **인터셉터(응답 후처리)**가 저장 성공 응답에 정식 JWT(access 헤더 + refresh 쿠키)를 실어준다 — `user`가 JWT 발급을 위해 `auth`를 호출하지 않는다(순환 방지). → 가입과 동시에 로그인 상태가 된다.
- 프로필(연락처·프로필 사진·영문 이름) 저장 책임은 **`user`** 모듈. `auth`는 인증·임시 토큰·정식 JWT 발급만.
- **⚠️ MVP 제외 — SMS 전화번호 인증**: 원래 가입 필수 조건(카카오 성공 → SMS 인증 → 저장)이었으나 MVP에서 제외. 추후 도입 시, SMS 완료 여부(`auth` 소유)는 `user`가 조회하지 않고 **auth 필터가 검증 결과를 온보딩 컨텍스트에 주입**하는 방식으로 붙인다(도메인이 auth 내부를 뒤지지 않도록 — auth가 도메인을 되참조하지 않는 원칙 유지).

---

## 5. 인가(권한)

- **SHOULD**: 메서드/URL 단위 권한은 Spring Security 설정(`SecurityConfig`, `@PreAuthorize` 등)으로 처리한다.
- **MUST**: 어드민 전용 API는 `ROLE_ADMIN`을 요구한다.
- **MUST**: "본인 리소스만 접근"(내 리뷰·내 예약 등)은 도메인 service에서 `currentUserId()`와 리소스 소유자를 비교해 검증한다.
- **MUST**: **소유자 전용 리소스**의 소유자 검증 실패는 `FORBIDDEN`(403)이 아니라 **도메인 `NOT_FOUND`(404)로 응답**한다 — 403을 주면 그 id의 리소스가 실제로 존재한다는 사실이 노출된다(id 열거 방지). 타인이 접근할 정상 시나리오가 없는 리소스이므로 클라이언트 UX 손실도 없다. **역할 기반 접근 제어**(어드민 전용 API 등 존재가 비밀이 아닌 경우)는 403을 유지한다.

```java
// 소유자 전용 리소스 — 미존재와 타인 소유를 구분하지 않고 존재를 숨긴다(404)
Review review = reviewRepository.findById(reviewId)
        .filter(found -> found.ownedBy(currentUserProvider.currentUserId()))
        .orElseThrow(() -> new BusinessException(ReviewErrorCode.NOT_FOUND));
```

---

## 빠른 점검

- [ ] 도메인이 `auth.internal`을 import하지 않는가
- [ ] 현재 사용자를 `CurrentUserProvider`로 얻는가 (요청 파라미터 userId 신뢰 금지)
- [ ] 역할 단위 소유권이 필요한 구현은 `CurrentActorProvider`로 actor 유형과 식별자를 함께 검증하는가
- [ ] 어드민 API에 `ROLE_ADMIN`을 요구하는가
- [ ] 본인 리소스 접근을 소유자 검증으로 막는가 (검증 실패는 403이 아니라 404로 존재를 숨기는가)
- [ ] (가입·탈퇴) 온보딩이 임시 토큰으로 인증되고, 소셜 계정 연결·탈퇴 계정 정리만 `AuthAccountPort`로(원자적 커밋) 하며 그 외 auth 내부는 참조하지 않는가 (SMS 인증은 ⚠️ MVP 제외)
- [ ] `auth`가 어떤 도메인 모듈도 되참조하지 않는가(도메인 관찰이 필요하면 이벤트)
- [ ] 액세스 토큰은 헤더, 리프레시 토큰은 HttpOnly 쿠키로 내리고, 재발급 시 회전하는가

환율 보정은 `CurrentActorProvider`에서 관리자 유형을 확인하고 관리자 ID를 보정 이력에 남긴다.
