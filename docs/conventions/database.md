# DB / Migration Convention

HASHI는 DB schema를 Flyway migration으로 관리한다. Hibernate는 schema를 생성하지 않고, 기동 시 현재 entity와 DB schema가 맞는지 `validate`만 수행한다.

## 1. 기본 원칙

- migration 파일은 `src/main/resources/db/migration`에 둔다.
- 파일명은 `V{version}__{lower_snake_case_description}.sql` 형식을 사용한다.
  - 예: `V1__init_current_schema.sql`
  - 예: `V2__create_restaurant_tables.sql`
- 한 번 merge된 migration은 수정하지 않는다. 변경이 필요하면 다음 version migration을 추가한다.
- PR을 만들 때 붙인 version 번호는 임시로 보고 머지 직전에 확정한다. Flyway는 `out-of-order: false`라서
  더 높은 version이 먼저 적용된 DB에 낮은 version이 들어오면 앱이 기동하지 못한다.
  - 새 migration의 version은 base 브랜치 최신 상태의 최대 version보다 커야 한다. PR마다
    `CI - Flyway Migration Order` 워크플로가 실행 시점의 최신 base와 비교해 검사한다.
  - 다른 migration PR이 먼저 머지되면 남은 PR은 version을 "develop 최대 version + 1"로 바꾸고(파일명과 문서·테스트의
    version 표기 포함) 머지한다. 코드를 바꾸지 않았다면 머지 직전에 이 워크플로만 다시 실행해 통과를 확인한다.
  - migration PR이 여러 개면 하나씩 머지하고, 개발 서버 배포(`cd-dev`) 성공을 확인한 뒤 다음 PR을 머지한다.
  - `cd-dev`도 배포 전에 마지막으로 dev 서버에 배포한 develop 커밋과 비교해 같은 검사를 하고, 머지된 migration의
    수정·삭제도 막는다. 여기서 실패하면 개발 서버는 마지막 배포 상태로 남는다. 순서를 어긴 migration은
    dev DB에 적용되지 않았으므로 그 version만 "develop 최대 version + 1"로 바꾸는 PR을 머지해 복구한다
    (한 번 merge된 migration을 고치지 않는다는 규칙의 유일한 예외).
  - 검사가 잘못 막았다고 판단되면(예: 아직 아무 데도 적용하지 않은 migration을 되돌린 경우) dev DB의
    `flyway_schema_history`를 확인한 뒤 develop에서 `cd-dev`를 수동 실행(`workflow_dispatch`)한다. 수동 실행은 이 검사를 건너뛴다.
  - 비교 기준인 "마지막 배포"에는 성공한 run 외에, 배포 단계까지 갔다가 헬스 체크 등에서 실패한 run과 성공한 뒤
    다시 실행했다가 실패한 run도 포함한다. 이런 run도 dev DB에 migration을 적용했을 수 있기 때문이다.
  - `hotfix/*`에는 migration을 넣지 않는다. main에 들어간 version은 develop의 같은 번호와 겹치거나, 나중에
    release가 낮은 번호를 가져올 때 운영 기동을 막는다. schema 변경이 필요하면 develop을 거쳐 release로 내보낸다.
- `baselineOnMigrate=true`를 상시 설정하지 않는다.
- 운영/개발용 업무 데이터의 초기 적재, 테스트용 샘플 데이터, 어드민 계정 비밀번호 같은 민감 데이터는 migration에 넣지 않는다.
- 개발 확인용 샘플 SQL은 Flyway migration과 분리해서 `docs/dev` 등 별도 위치에 둔다.
- 단, 기능의 필수 초기 상태를 구성하는 **환경 독립적이고 비민감한 제어 데이터**는 versioned
  migration에서 최초 생성할 수 있다. 허용 대상, 필요한 이유와 안전한 초기값을 ADR에 명시한다.
  - 예: [`ADR 0001`](../adr/0001-media-module-and-image-pipeline.md)의 `media_pipeline_config`는
    신규 이미지 작업 발급을 비활성화한 상태로 최초 생성한다. 기능 검증 후 활성화는 별도 운영 절차다.
- 최초 생성과 운영 중 변경을 분리한다. 이 예외로 만든 제어 행의 운영값을 서버 재시작·재배포 시
  초기값으로 덮어쓰지 않는다. 시작 시 초기화 코드나 repeatable migration으로 재초기화하지 않으며,
  이후 변경과 누락 복구는 ADR에 명시한 승인된 운영 절차를 따른다.

## 2. 모듈 경계와 FK

- 다른 aggregate의 테이블에는 FK를 걸지 않는다.
- 다른 aggregate는 ID 값으로만 참조한다.
  - 예: `reservation.user_id`
  - 예: `reservation.restaurant_id`
- 같은 aggregate 내부 테이블끼리는 FK를 사용할 수 있다.
- 모듈 간 조회가 필요하면 Repository 직접 접근이나 DB join이 아니라 공개 Port를 사용한다.

## 3. 기존 DB 적용 정책

- 개발 DB를 비워도 되는 상황이면 schema를 비우고 Flyway migration을 처음부터 적용한다.
- 기존 데이터를 살려야 하면 현재 DB schema와 migration이 일치하는지 먼저 확인하고, 일회성 baseline만 검토한다.
- baseline이 필요한 경우에도 설정값을 상시로 남기지 않는다.

## 4. 작성 체크리스트

- entity의 table/column 이름, 길이, nullable, unique 제약과 일치하는지 확인한다.
- 모듈 경계를 넘는 FK가 없는지 확인한다.
- 금지된 업무·샘플·민감 데이터가 migration에 섞이지 않았는지 확인한다.
- 필수 제어 데이터의 최초 생성은 위 허용 조건과 ADR의 안전한 초기값을 따르고, 운영 중 변경된
  값을 재시작·재배포로 덮어쓰지 않는지 확인한다.
- 새 migration의 version이 base 최신 최대 version보다 큰지 머지 직전에 다시 확인한다.
- migration 추가 후 빈 schema에서 앱 기동과 `ddl-auto=validate` 통과를 확인한다.
