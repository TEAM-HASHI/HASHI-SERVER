# 테스트를 작성하거나 수정할 때

- 먼저 [테스트 컨벤션](docs/conventions/testing.md)을 읽고 검증할 동작을 정한다. 도메인 규칙은 객체의 공개 메서드를 직접 호출해 검증한다. spy로 내부 메서드를 가로채거나 static·생성자 모킹으로 호출 순서를 재현해야 하면 역할과 책임이 잘못 나뉜 코드 스멜이다. 규칙을 소유할 객체와 협력 경계를 먼저 점검한다.
- DB가 필요한 Spring 테스트는 `@SharedMySql`, 독립적인 JDBC/Flyway 테스트는 `@MySqlSchema DataSource`를 사용한다. 자동으로 분류할 수 없는 수동 통합 테스트에는 `@Tag("integration")`를 붙인다.
- 작성 전후에 저장소 루트에서 **`./scripts/ci/test-pyramid`**를 실행한다(JDK 21). 현재 작업 트리와 `HEAD`의 단위·통합 메서드 수 및 변경 클래스별 증감을 확인할 수 있다. 이미 커밋한 변경은 `./scripts/ci/test-pyramid origin/develop`으로 PR 전체를 확인한다.
- 70% 단위 테스트를 향해 실제 도메인 규칙을 분리한다. 숫자를 맞추기 위한 중복 테스트나 태그 변경은 피하고, DB 제약·트랜잭션·HTTP 연동을 검증하는 통합 테스트는 보존한다. 집계 후 변경한 테스트도 Gradle로 실행한다.
