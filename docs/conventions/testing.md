# 테스트 컨벤션

> 모듈러 모놀리스 테스트 작성법과 구조 검증. 테스트 작성, 모듈 경계·의존 검증 시 참조.
> "구조를 강제한다"는 규칙은 `architecture.md` §10, 여기서는 **작성 방법**을 다룬다.

---

## 단위 테스트 우선과 테스트 비율

새 동작은 도메인 객체나 서비스의 공개 메서드를 직접 호출하는 JUnit 테스트부터 작성한다. 상태와 반환값으로 규칙을 검증하고, 시계나 외부 포트에는 고정값이나 간단한 대역을 전달한다. 같은 객체 내부 메서드를 spy로 가로채거나, static·생성자 모킹, deep stub, 복잡한 `doAnswer`로 구현 순서를 재현해야 한다면 **해당 도메인 객체의 역할과 책임 경계가 잘못 잡혔다는 코드 스멜**이다. 판단을 소유할 객체와 외부 의존성을 먼저 재검토한다. 포트의 성공·실패를 반환하는 평범한 Mockito 스텁은 사용할 수 있다.

트랜잭션 커밋·롤백, 실제 SQL과 잠금, Spring 설정 바인딩, HTTP 직렬화처럼 여러 구성 요소의 연결이 검증 대상이면 통합 테스트를 둔다. 예를 들어 큐 URL의 공백 제거와 풀 크기의 유효성은 생성자를 호출해 검증하고, 환경 설정값을 빈에 바인딩하는 경로는 Spring에서 확인한다. [단위 테스트](../../src/test/java/org/sopt/hashi/media/internal/queue/MediaQueuePropertiesTest.java) · [바인딩 테스트](../../src/test/java/org/sopt/hashi/media/internal/queue/MediaQueuePropertiesBindingTest.java)

**이 저장소의 목표는 단위 70~80%이며 CI 하한 목표는 70%다.** 저장소 루트에서 JDK 21로 실행한다.

```sh
./scripts/ci/test-pyramid
```

기본 명령은 현재 작업 트리(미커밋·신규 파일 포함)와 `HEAD`를 비교해 전체 비율과 변경된 클래스별 증감을 출력한다. 커밋한 브랜치 전체는 `./scripts/ci/test-pyramid origin/develop`으로 확인한다. PR의 `Validate PR Convention` 작업 요약에서 같은 결과를 볼 수 있다.

집계 단위는 기본 CI 대상 Java 소스에 선언한 JUnit 테스트 메서드다. 파라미터, 반복 횟수, 테스트 팩터리가 생성한 케이스, 상속 재실행은 선언 하나로 센다. 비활성화된 테스트와 별도 실행하는 부하·라이브 테스트는 제외한다. Spring 테스트 컨텍스트, Testcontainers, 공통 MySQL, 도구가 인식하는 컨텍스트 러너·HTTP 서버·구조 검사 픽스처를 사용하는 테스트는 통합으로 센다. 수동으로 여러 구성 요소를 연결하는 테스트와 사용자 정의 통합 픽스처에는 클래스나 메서드에 `@Tag("integration")`를 붙인다. 경계가 다른 테스트는 별도 클래스로 나누면 분류가 명확하다. [집계 기준](../../scripts/ci/TestPyramid.java)

CI는 최초 도입 PR에서 기준을 기록한다. 이후 PR은 base와 비교해 70%까지의 부족분(`max(0, 7 × 통합 − 3 × 단위)`)이 늘어나면 실패한다. 70%에 도달한 뒤에는 전체 비율을 70% 이상 유지한다. 비율을 맞추기 위해 필요한 통합 검증을 지우거나 같은 단언을 여러 메서드로 쪼개지 않는다.

---

## 1. 구조 검증 (필수)

모듈 경계·순환 의존을 빌드 단계에서 강제한다.

- **MUST**: `ApplicationModules.verify()` 테스트를 둔다. 경계 위반·순환 의존 시 빌드 실패.

```java
class ModularityTests {
    static final ApplicationModules modules =
            ApplicationModules.of(HashiApplication.class);

    @Test
    void 모듈_경계와_순환의존_규칙을_검증한다() {
        modules.verify();
    }

    @Test  // (선택) 모듈 구조 문서 자동 생성
    void 모듈_구조_문서를_생성한다() {
        new Documenter(modules).writeModulesAsPlantUml().writeModuleCanvases();
    }
}
```

### ArchUnit — shared 보호
- **SHOULD**: `shared`가 도메인 모듈을 의존하면 실패하는 규칙을 둔다(공유 커널이 common으로 퇴화하는 것 방지).

```java
@AnalyzeClasses(packages = "org.sopt.hashi")
class SharedKernelTest {
    @ArchTest
    static final ArchRule shared_는_도메인_모듈을_의존하지_않는다 =
        noClasses().that().resideInAPackage("..shared..")
            .should().dependOnClassesThat()
            .resideInAnyPackage(
                "..restaurant..", "..review..", "..reservation..",
                "..point..", "..magazine..", "..user..", "..support..",
                "..media..");
}
```

### media 구조와 상태 검증

- **MUST**: `media` 모듈 통합 테스트는 `@ApplicationModuleTest`로 격리하고 외부 storage와 queue adapter를 모킹한다.
- **MUST**: Aggregate 상태 전이, 중복 result, 순서가 뒤바뀐 result, active와 target spec 전환,
  sourceVersionId, specVersion 또는 currentJobId가 다른 늦은 결과를 테스트한다.
- **MUST**: 실제 MySQL 전용 migration과 unique 제약은 Testcontainers MySQL로 검증한다. H2 `create-drop` 결과만으로 통과 처리하지 않는다.
- **MUST**: 콘텐츠 모듈의 일반 요청 테스트는 media 구현을 직접 부트스트랩하지 않고
  `MediaPort`를 모킹한다. migration 전용 backfill runner 테스트만 `MediaBackfillPort`를
  모킹하며 Controller와 일반 Service 테스트에서는 이 Port를 사용하지 않는다.
- **MUST**: Java publisher와 Node worker는 같은 request, success result와 failure result JSON
  Schema 또는 golden fixture로 specDigest를 포함한 queue wire 계약을 검증한다.
- **MUST**: Java publisher와 Node worker는 append-only canonical spec manifest와 같은 manifest
  JSON Schema를 사용하고 version, SHA-256 digest와 exact 산출 규격을 동일하게 해석하는지
  검증한다.
- **MUST**: 목록의 asset 수가 늘어도 `MediaPort` bulk 호출과 rendition 조회 query 수가 고정되는지
  query-count 회귀 테스트를 둔다. 응답 item별 media 조회는 실패로 처리한다.

---

## 2. 모듈 통합 테스트

- **MUST**: 모듈 통합 테스트는 `@ApplicationModuleTest`로 **해당 모듈만** 부트스트랩한다(전체 컨텍스트 로딩 금지).
- **MUST**: 다른 모듈은 실제 빈이 아니라 **포트를 모킹**한다(모듈 격리).

```java
@ApplicationModuleTest
class ReviewModuleTest {

    @MockitoBean ReservationPort reservationPort;   // 타 모듈은 포트로 모킹
    @MockitoBean RestaurantPort restaurantPort;
    @MockitoBean PointPort pointPort;
    @MockitoBean UserPort userPort;                 // 작성자 닉네임·프사 enrich

    @Test
    void 본인의_방문완료_예약만_리뷰를_작성한다(Scenario scenario) {
        given(reservationPort.findById(anyLong()))
                .willReturn(new ReservationInfo(/* ownerId=본인, status=VISITED, restaurantId */));
        // when/then ...
    }
}
```

### 공유 MySQL로 통합 테스트 작성하기

DB를 사용하는 통합 테스트는 공통 MySQL을 사용한다. Spring에서 제약 조건, 정렬, 트랜잭션을 검증할 때는 테스트 클래스에 `@SharedMySql`을 붙인다. 같은 테스트 JVM의 클래스들이 MySQL 8.4 서버 하나를 사용하고, 각 클래스의 Spring 컨텍스트에는 전용 DB와 계정이 주어진다. 테이블을 조회할 때는 주입받은 Repository나 `JdbcTemplate`을 사용한다.

아래 예시는 Flyway가 만든 메뉴 이미지의 유일 인덱스를 확인한다. `@SharedMySql`이 JPA 슬라이스의 내장 DB 자동 교체도 막는다.

```java
package org.sopt.hashi.restaurant.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;

@DataJpaTest(properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@SharedMySql
class RestaurantMenuIndexTest {
    @Autowired JdbcTemplate jdbc;

    @Test
    void 메뉴_이미지_asset_ID에는_유일_인덱스가_있다() {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'restaurant_menu'
                  AND index_name = 'uq_restaurant_menu_asset_id'
                  AND column_name = 'image_asset_id' AND non_unique = 0
                """, Integer.class);
        assertThat(count).isEqualTo(1);
    }
}
```

Docker를 켜고 저장소 루트에서 `bash gradlew test --tests 'org.sopt.hashi.restaurant.domain.RestaurantMenuIndexTest'`로 실행한다. `@DataJpaTest`의 기본 트랜잭션은 테스트가 끝나면 롤백된다. 같은 클래스의 메서드는 DB를 공유하므로 실제 커밋, 별도 스레드, HTTP 요청의 변경까지 매번 초기화해야 하는 Spring 클래스에는 `@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)`를 추가한다. Spring 컨텍스트와 Flyway가 메서드마다 새 DB에서 시작한다. [서비스 테스트 예시](../../src/test/java/org/sopt/hashi/restaurant/service/RestaurantMenuSortMySqlTest.java)

Flyway 버전을 지정하거나 JDBC로 DDL을 실행하는 테스트는 메서드에 `@MySqlSchema DataSource`를 받는다. 파라미터 테스트의 각 케이스도 빈 DB에서 시작한다. 같은 케이스의 `@BeforeEach`와 테스트 메서드는 같은 DB를 받고, JUnit이 종료 처리에서 DB와 계정을 삭제한다. 작성자가 테이블명에 접두사를 붙이거나 `Flyway.clean()`을 호출할 필요가 없다. [버전별 마이그레이션 예시](../../src/test/java/org/sopt/hashi/migration/FlywayMigrationTest.java)

```java
@Test
void V15에서_미디어_설정이_생성된다(@MySqlSchema DataSource database) {
    Flyway.configure().dataSource(database).target("15").load().migrate();
    var jdbc = new JdbcTemplate(database);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM media_pipeline_config", Integer.class)).isOne();
}
```

잠금 경합을 검증하는 Spring 테스트에서는 `@Autowired MySqlLockWaits lockWaits`를 주입하고 `lockWaits.awaitOn("image_asset")`를 호출한다. 두 트랜잭션이 모두 대기해야 하면 두 번째 인자로 `2`를 전달한다. 관찰 범위는 현재 DB의 해당 테이블이다. [잠금 경합 예시](../../src/test/java/org/sopt/hashi/media/service/MediaPortIntegrationTest.java)

기존 테스트를 옮길 때는 MySQL `@Container` 필드와 그 필드의 `@ServiceConnection` 또는 MySQL 접속 정보를 등록하던 `@DynamicPropertySource`를 제거한다. 서버 전역 설정(`SET GLOBAL`), 기동 옵션 또는 특정 버전 자체를 검증하는 기존 테스트와 별도 라이브·부하 테스트만 전용 MySQL을 사용한다. 새 전용 서버가 필요하면 공통 픽스처로 재현할 수 없는 이유와 대상 클래스를 CI 허용 목록에서 함께 검토한다. Redis처럼 함께 사용하는 컨테이너도 기존 설정을 유지한다. [전역 로그 설정 예시](../../src/test/java/org/sopt/hashi/restaurant/migration/LocationMaintenanceMySqlTest.java)

---

## 3. 이벤트 테스트

- **MUST**: 이벤트 발행/구독은 `Scenario` API로 검증한다(발행 → 리스너 처리까지).
- **MUST**: 핸들러 **멱등성**(같은 이벤트 2회 수신 시 결과 동일)을 테스트한다.
- **MUST**: 외부 broker publisher 예외는 고정 listener ID, EPR 미완료 재전송, terminal job의
  no-op 완료와 전용 executor 종료 시 미완료 publication 보존을 통합 테스트한다.

```java
@ApplicationModuleTest
class UserWithdrawTest {
    @Test
    void 탈퇴_시_포인트_잔액이_소멸된다(Scenario scenario) {
        scenario.publish(new UserWithdrawnEvent(1L))
                .andWaitForStateChange(() -> pointService.getBalance(1L), balance -> balance == 0L)
                .andVerify(balance -> assertThat(balance).isZero());
    }
}
```

---

## 4. 단위 테스트 (도메인/서비스)

- **MUST**: 도메인 규칙(예: 포인트 음수 불가, 예약 상태 전이)은 **순수 단위 테스트**로 검증한다(스프링 컨텍스트 없이).
- **MUST**: VO(`Money`)의 검증·연산 규칙을 단위 테스트로 고정한다.
- **SHOULD**: 트랜잭션 경계가 중요한 흐름(리뷰 작성+포인트 적립이 한 트랜잭션)은 통합 테스트로 롤백까지 확인한다.

```java
@Test
void 포인트는_음수가_될_수_없다() {
    assertThatThrownBy(() -> new Money(BigDecimal.valueOf(-1), KRW))
        .isInstanceOf(IllegalArgumentException.class);
}
```

---

## 5. 네이밍 / 구조

- **MUST**: 테스트 메서드명은 **한국어 행위 서술**(`@DisplayName` 또는 메서드명)로 "무엇을 검증하는지" 드러낸다.
- **SHOULD**: given-when-then 구조를 따른다.
- **MUST**: 테스트는 모듈 패키지 구조를 그대로 미러링한다(`org.sopt.hashi.review...`).

---

## 빠른 점검

- [ ] `ApplicationModules.verify()` 테스트가 있는가
- [ ] (shared) ArchUnit 의존 차단 규칙이 있는가
- [ ] 모듈 테스트가 `@ApplicationModuleTest` + 타 모듈 포트 모킹으로 격리됐는가
- [ ] 이벤트 핸들러의 멱등성을 테스트했는가
- [ ] 외부 broker publisher 예외의 EPR 재전송과 terminal no-op 완료를 테스트했는가
- [ ] 도메인 규칙과 VO를 순수 단위 테스트로 고정했는가
- [ ] media의 상태 경쟁, queue 중복과 MySQL migration을 실제 계약에 맞게 검증했는가
- [ ] media bulk 조회의 query 수가 응답 item 수에 따라 증가하지 않는가
