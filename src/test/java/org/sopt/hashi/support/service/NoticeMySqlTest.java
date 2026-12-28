package org.sopt.hashi.support.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.config.TimeConfig;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.NoticeBlock;
import org.sopt.hashi.support.NoticeCommand;
import org.sopt.hashi.support.NoticeInfo;
import org.sopt.hashi.support.NoticeType;
import org.sopt.hashi.support.dto.NoticeListResponse;
import org.sopt.hashi.support.domain.NoticeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({NoticeService.class, NoticeContentCodec.class, ObjectMapper.class, TimeConfig.class, org.sopt.hashi.config.JpaAuditingConfig.class, NoticeMySqlTest.QueryCapture.class})
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NoticeMySqlTest {
    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withCommand("--max-allowed-packet=64M")
            .withDatabaseName("hashi").withUsername("hashi").withPassword("hashi");
    @Autowired NoticeService service;
    @Autowired NoticeRepository repository;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @MockitoBean MediaPort mediaPort;
    @MockitoBean CurrentUserProvider currentUser;
    private static final java.util.List<String> SQL = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final java.util.concurrent.atomic.AtomicBoolean FAIL_PUSH_EVENT =
            new java.util.concurrent.atomic.AtomicBoolean();

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class QueryCapture {
        @org.springframework.context.annotation.Bean
        org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer noticeStatementInspector() {
            return properties -> properties.put("hibernate.session_factory.statement_inspector",
                    (org.hibernate.resource.jdbc.spi.StatementInspector) statement -> {
                        SQL.add(statement);
                        return statement;
                    });
        }

        /** 발송 요청 이벤트 발행이 요청 트랜잭션 안에서 실패하는 상황을 만든다. */
        @org.springframework.context.annotation.Bean
        FailingPushEventListener failingPushEventListener() {
            return new FailingPushEventListener();
        }
    }

    static class FailingPushEventListener {
        @org.springframework.context.event.EventListener
        void on(org.sopt.hashi.support.NoticePushRequestedEvent event) {
            if (FAIL_PUSH_EVENT.get()) {
                throw new IllegalStateException("발송 요청 이벤트 발행 실패");
            }
        }
    }

    @BeforeEach
    void 정리() {
        jdbc.update("DELETE FROM support_notice_read");
        repository.deleteAll();
        reset(mediaPort);
    }

    private NoticeCommand command(String title, List<UUID> ids) {
        return new NoticeCommand(title, List.of(new NoticeBlock(NoticeBlock.Type.PARAGRAPH,
                List.of(List.of(new NoticeBlock.Span("본문", false, null))))), ids);
    }

    @Test
    void 큰_본문도_목록에서는_읽지_않고_상세에서만_반환한다() {
        String href = "/" + "a".repeat(1999);
        var span = new NoticeBlock.Span("가", false, href);
        var block = new NoticeBlock(NoticeBlock.Type.PARAGRAPH,
                List.of(java.util.Collections.nCopies(1000, span)));
        Long id = service.create(new NoticeCommand("긴 본문", java.util.Collections.nCopies(8, block), List.of()))
                .noticeId();
        service.publish(id);
        Long bodyBytes = jdbc.queryForObject("SELECT OCTET_LENGTH(body_json) FROM support_notice WHERE id = ?",
                Long.class, id);
        assertThat(bodyBytes).isGreaterThan(15_000_000L).isLessThanOrEqualTo(16_777_215L);
        SQL.clear();
        reset(mediaPort);

        assertThat(service.list(null).notices()).extracting(n -> n.noticeId()).containsExactly(id);
        var admin = service.adminList(0, 100);
        assertThat(admin.getContent()).extracting(org.sopt.hashi.support.NoticeSummaryInfo::noticeId)
                .containsExactly(id);
        assertThat(admin.getTotalElements()).isEqualTo(1);
        assertThat(SQL).isNotEmpty().allSatisfy(statement ->
                assertThat(statement.toLowerCase(java.util.Locale.ROOT))
                        .doesNotContain("body_json", "support_notice_image"));
        verifyNoInteractions(mediaPort);

        NoticeInfo detail = service.detail(id);
        assertThat(detail.body().size()).isEqualTo(8);
        assertThat(detail.body().stream().flatMap(b -> b.items().stream()).mapToLong(List::size).sum())
                .isEqualTo(8000);
        assertThat(detail.body().stream().flatMap(b -> b.items().stream()).flatMap(List::stream)
                .allMatch(s -> s.text().equals("가") && s.href().equals(href))).isTrue();
    }

    @Test
    void 관리자_목록은_삭제를_제외하고_페이지와_전체_건수를_반환한다() {
        List<Long> ids = java.util.stream.IntStream.range(0, 23)
                .mapToObj(i -> service.create(command("공지 " + i, List.of())).noticeId()).toList();
        service.delete(ids.getFirst());
        var first = service.adminList(0, 20);
        var last = service.adminList(1, 20);
        assertThat(first.getTotalElements()).isEqualTo(22);
        assertThat(first.getTotalPages()).isEqualTo(2);
        assertThat(first.getContent()).hasSize(20);
        assertThat(first.getContent().getFirst().noticeId()).isEqualTo(ids.getLast());
        assertThat(last.getContent()).extracting(org.sopt.hashi.support.NoticeSummaryInfo::noticeId).containsExactly(ids.get(2), ids.get(1));
        assertThat(service.adminList(2, 20).getContent()).isEmpty();
        assertThat(service.adminList(-1, 0).getSize()).isEqualTo(20);
        assertThat(service.adminList(0, 1000).getSize()).isEqualTo(100);
    }

    @Test
    void 초안의_작성과_수정_시각은_게시_시각과_별도로_저장한다() {
        NoticeInfo created = service.create(command("초안", List.of()));
        assertThat(created.createdAt()).isNotNull();
        assertThat(created.updatedAt()).isNotNull();
        assertThat(created.publishedAt()).isNull();
        jdbc.update("UPDATE support_notice SET updated_at = '2000-01-01 00:00:00' WHERE id = ?", created.noticeId());
        NoticeInfo updated = service.update(created.noticeId(), command("변경한 초안", List.of()));
        assertThat(updated.createdAt()).isCloseTo(created.createdAt(), org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MICROS));
        assertThat(updated.updatedAt()).isAfter(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        assertThat(updated.publishedAt()).isNull();
        assertThat(updated.lastModifiedAt()).isNull();
        assertThat(service.adminDetail(created.noticeId()).updatedAt())
                .isCloseTo(updated.updatedAt(), org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MICROS));
    }

    @Test
    void 초안의_이미지만_교체해도_수정_시각을_기록한다() {
        NoticeInfo created = service.create(command("초안", List.of()));
        jdbc.update("UPDATE support_notice SET updated_at = '2000-01-01 00:00:00' WHERE id = ?", created.noticeId());
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        NoticeInfo updated = service.update(created.noticeId(), command("초안", List.of(first, second)));
        assertThat(updated.updatedAt()).isAfter(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        jdbc.update("UPDATE support_notice SET updated_at = '2000-01-01 00:00:00' WHERE id = ?", created.noticeId());
        NoticeInfo reordered = service.update(created.noticeId(), command("초안", List.of(second, first)));
        assertThat(reordered.updatedAt()).isAfter(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        assertThat(service.adminDetail(created.noticeId()).images()).extracting(NoticeInfo.Attachment::assetId)
                .containsExactly(second, first);
    }

    @Test
    void 같은_내용을_다시_저장하면_수정_시각을_바꾸지_않는다() {
        var command = command("초안", List.of(UUID.randomUUID()));
        Long id = service.create(command).noticeId();
        jdbc.update("UPDATE support_notice SET updated_at = '2000-01-01 00:00:00' WHERE id = ?", id);
        assertThat(service.update(id, command).updatedAt()).isEqualTo(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        assertThat(service.adminDetail(id).updatedAt()).isEqualTo(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
    }

    @Test
    void 공개공지_수정은_감사시각과_공개용_수정시각을_함께_기록한다() {
        Long id = service.create(command("게시할 공지", List.of())).noticeId();
        var published = service.publish(id);
        jdbc.update("UPDATE support_notice SET updated_at = '2000-01-01 00:00:00' WHERE id = ?", id);
        var updated = service.update(id, command("수정한 공지", List.of()));
        assertThat(updated.updatedAt()).isAfter(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        assertThat(updated.lastModifiedAt()).isAfterOrEqualTo(published.lastModifiedAt());
        assertThat(updated.publishedAt()).isEqualTo(published.publishedAt());
    }

    @Test
    void 초안은_숨기고_게시와_수정일을_구분하며_삭제를_숨긴다() {
        Long id = service.create(command("초안", List.of())).noticeId();
        assertThat(service.list(null).notices()).isEmpty();
        assertThatThrownBy(() -> service.detail(id)).isInstanceOf(BusinessException.class);
        service.update(id, command("게시 전 수정", List.of()));
        NoticeInfo published = service.publish(id);
        assertThat(published.lastModifiedAt()).isEqualTo(published.publishedAt());
        NoticeInfo unchanged = service.update(id, command("게시 전 수정", List.of()));
        assertThat(unchanged.lastModifiedAt()).isEqualTo(published.publishedAt());
        NoticeInfo updated = service.update(id, command("게시 후 수정", List.of()));
        assertThat(updated.publishedAt()).isEqualTo(published.publishedAt());
        assertThat(updated.lastModifiedAt()).isAfterOrEqualTo(published.publishedAt());
        assertThat(service.publish(id).publishedAt()).isEqualTo(published.publishedAt());
        service.delete(id);
        assertThat(service.list(null).notices()).isEmpty();
        assertThatThrownBy(() -> service.detail(id)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 목록은_10개_cursor로_안정적으로_이어지고_media를_조회하지_않는다() {
        for (int i = 0; i < 23; i++) {
            service.publish(service.create(command("공지" + i, List.of())).noticeId());
        }
        jdbc.update("UPDATE support_notice SET published_at = '2026-10-01 10:00:00.123456'");
        reset(mediaPort);
        var first = service.list(null);
        var second = service.list(first.nextCursor());
        var last = service.list(second.nextCursor());
        assertThat(first.notices()).hasSize(10);
        assertThat(first.notices()).extracting(org.sopt.hashi.support.dto.NoticeListResponse.Item::noticeId)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());
        assertThat(second.notices()).hasSize(10);
        assertThat(last.notices()).hasSize(3);
        assertThat(last.hasNext()).isFalse();
        assertThat(first.notices()).doesNotContainAnyElementsOf(second.notices());
        verifyNoInteractions(mediaPort);
        assertThatThrownBy(() -> service.list("invalid")).isInstanceOf(BusinessException.class);
    }

    @Test
    void 이미지_순서변경은_unique충돌없이_저장하고_실패하면_게시내용을_보존한다() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Long id = service.create(command("원본", List.of(a, b))).noticeId();
        service.publish(id);
        service.update(id, command("순서", List.of(b, a)));
        assertThat(service.detail(id).images()).extracting(NoticeInfo.Attachment::assetId)
                .containsExactly(b, a);
        doThrow(new IllegalStateException("synthetic media failure"))
                .when(mediaPort).reconcileBindings(any(), any());
        assertThatThrownBy(() -> service.update(id, command("실패", List.of(UUID.randomUUID()))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.detail(id).title()).isEqualTo("순서");
        assertThat(service.detail(id).images()).extracting(NoticeInfo.Attachment::assetId)
                .containsExactly(b, a);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(IllegalStateException.class);
        assertThat(service.detail(id).status()).isEqualTo("PUBLISHED");
    }

    private NoticeCommand typed(NoticeType type, String title) {
        return new NoticeCommand(type, title, command(title, List.of()).body(), List.of());
    }

    private void loginAs(long userId) {
        given(currentUser.isAuthenticatedUser()).willReturn(true);
        given(currentUser.currentUserId()).willReturn(userId);
    }

    private void logout() {
        given(currentUser.isAuthenticatedUser()).willReturn(false);
    }

    private long readRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM support_notice_read", Long.class);
    }

    @Test
    void 유형을_생략하면_공지로_등록하고_지정한_유형은_목록_상세_관리자_응답에_내려준다() {
        Long plain = service.create(command("유형 없음", List.of())).noticeId();
        Long event = service.create(typed(NoticeType.EVENT, "이벤트")).noticeId();
        Long update = service.create(typed(NoticeType.UPDATE, "업데이트")).noticeId();
        List.of(plain, event, update).forEach(service::publish);

        assertThat(service.detail(plain).type()).isEqualTo(NoticeType.NOTICE);
        assertThat(service.detail(event).type()).isEqualTo(NoticeType.EVENT);
        assertThat(service.adminDetail(update).type()).isEqualTo(NoticeType.UPDATE);
        assertThat(service.list(null).notices())
                .extracting(NoticeListResponse.Item::noticeId, NoticeListResponse.Item::type)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(plain, NoticeType.NOTICE),
                        org.assertj.core.groups.Tuple.tuple(event, NoticeType.EVENT),
                        org.assertj.core.groups.Tuple.tuple(update, NoticeType.UPDATE));
        assertThat(service.adminList(0, 20).getContent())
                .extracting(org.sopt.hashi.support.NoticeSummaryInfo::type)
                .containsExactly(NoticeType.UPDATE, NoticeType.EVENT, NoticeType.NOTICE);
    }

    @Test
    void 유형이_없던_기존_공지_행은_공지_유형으로_읽는다() {
        jdbc.update("INSERT INTO support_notice (title, body_json, published_at) VALUES ('이전 공지', ?, NOW(6))",
                jdbc.queryForObject("SELECT body_json FROM support_notice WHERE id = ?", String.class,
                        service.create(command("본문 복사용", List.of())).noticeId()));

        assertThat(service.list(null).notices()).singleElement()
                .satisfies(item -> assertThat(item.type()).isEqualTo(NoticeType.NOTICE));
    }

    @Test
    void 수정에서_유형을_생략하면_유지하고_유형만_바꿔도_게시_후_수정으로_기록한다() {
        Long id = service.create(typed(NoticeType.EVENT, "이벤트")).noticeId();
        NoticeInfo published = service.publish(id);

        NoticeInfo kept = service.update(id, command("이벤트", List.of()));
        assertThat(kept.type()).isEqualTo(NoticeType.EVENT);
        assertThat(kept.lastModifiedAt()).isEqualTo(published.publishedAt());

        jdbc.update("UPDATE support_notice SET updated_at = '2000-01-01 00:00:00' WHERE id = ?", id);
        NoticeInfo changed = service.update(id, typed(NoticeType.UPDATE, "이벤트"));
        assertThat(changed.type()).isEqualTo(NoticeType.UPDATE);
        assertThat(changed.updatedAt()).isAfter(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
        assertThat(changed.lastModifiedAt()).as("유형만 바꿔도 게시 후 수정 시각을 남긴다")
                .isAfter(published.publishedAt());
        assertThat(changed.publishedAt()).isEqualTo(published.publishedAt());
        assertThat(service.publish(id).type()).isEqualTo(NoticeType.UPDATE);
    }

    @Test
    void 로그인_회원이_상세를_보면_그_회원의_목록에서만_읽음이_된다() {
        Long seen = service.publish(service.create(command("본 공지", List.of())).noticeId()).noticeId();
        Long unseen = service.publish(service.create(command("안 본 공지", List.of())).noticeId()).noticeId();

        loginAs(7L);
        assertThat(service.list(null).notices()).extracting(NoticeListResponse.Item::read)
                .containsExactly(false, false);
        assertThat(readRows()).as("목록 조회만으로는 읽음 처리하지 않는다").isZero();

        service.detail(seen);
        assertThat(service.list(null).notices())
                .extracting(NoticeListResponse.Item::noticeId, NoticeListResponse.Item::read)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(seen, true),
                        org.assertj.core.groups.Tuple.tuple(unseen, false));

        loginAs(8L);
        assertThat(service.list(null).notices()).extracting(NoticeListResponse.Item::read)
                .containsExactly(false, false);
        logout();
        assertThat(service.list(null).notices()).extracting(NoticeListResponse.Item::read)
                .containsExactly(false, false);
    }

    @Test
    void 비로그인_상세_조회는_읽음으로_저장하지_않는다() {
        Long id = service.publish(service.create(command("공지", List.of())).noticeId()).noticeId();

        logout();
        assertThat(service.detail(id).noticeId()).isEqualTo(id);

        assertThat(readRows()).isZero();
        org.mockito.Mockito.verify(currentUser, org.mockito.Mockito.never()).currentUserId();
    }

    @Test
    void 같은_공지를_다시_보거나_동시에_봐도_읽음은_한_행이고_처음_시각을_유지한다() throws Exception {
        Long id = service.publish(service.create(command("공지", List.of())).noticeId()).noticeId();
        loginAs(7L);

        // 읽음 행이 없는 상태에서 동시에 처음 조회한다.
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<NoticeInfo>> calls = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return service.detail(id);
                }));
            }
            start.countDown();
            for (var call : calls) {
                assertThat(call.get().noticeId()).isEqualTo(id);
            }
        }
        assertThat(readRows()).isEqualTo(1);
        java.sql.Timestamp first = jdbc.queryForObject(
                "SELECT read_at FROM support_notice_read WHERE user_id = 7 AND notice_id = ?",
                java.sql.Timestamp.class, id);

        service.detail(id);

        assertThat(readRows()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT read_at FROM support_notice_read WHERE user_id = 7 AND notice_id = ?",
                java.sql.Timestamp.class, id)).isEqualTo(first);
    }

    @Test
    void 초안과_삭제된_공지는_로그인_회원에게도_404이고_읽음으로_저장하지_않는다() {
        Long draft = service.create(command("초안", List.of())).noticeId();
        Long deleted = service.publish(service.create(command("삭제", List.of())).noticeId()).noticeId();
        service.delete(deleted);
        loginAs(7L);

        assertThatThrownBy(() -> service.detail(draft)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.detail(deleted)).isInstanceOf(BusinessException.class);

        assertThat(readRows()).isZero();
    }

    private Long publishedNotice() {
        return service.publish(service.create(command("공지", List.of())).noticeId()).noticeId();
    }

    private void requestPush(Long id) {
        service.requestPush(id, new org.sopt.hashi.support.NoticePushCommand("지금 확인해 보세요", false));
    }

    private void assertPushRecentlyRequested(Long id) {
        assertThatThrownBy(() -> requestPush(id)).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(org.sopt.hashi.support.code.SupportErrorCode.NOTICE_PUSH_RECENTLY_REQUESTED);
    }

    @Test
    void 같은_공지의_푸시는_1분_안에_다시_요청할_수_없고_1분이_지나면_다시_요청할_수_있다() {
        Long id = publishedNotice();
        Long other = publishedNotice();

        requestPush(id);
        assertPushRecentlyRequested(id);
        // 다른 공지의 요청은 막지 않는다.
        requestPush(other);

        jdbc.update("UPDATE support_notice SET last_push_requested_at = "
                + "DATE_SUB(last_push_requested_at, INTERVAL 30 SECOND) WHERE id = ?", id);
        assertPushRecentlyRequested(id);
        jdbc.update("UPDATE support_notice SET last_push_requested_at = "
                + "DATE_SUB(last_push_requested_at, INTERVAL 31 SECOND) WHERE id = ?", id);
        requestPush(id);
        assertPushRecentlyRequested(id);
    }

    @Test
    void 같은_공지의_푸시를_동시에_요청해도_한_번만_받아들인다() throws Exception {
        Long id = publishedNotice();

        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        int accepted = 0;
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<Boolean>> calls = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    try {
                        requestPush(id);
                        return true;
                    } catch (BusinessException e) {
                        assertThat(e.getErrorCode()).isEqualTo(
                                org.sopt.hashi.support.code.SupportErrorCode.NOTICE_PUSH_RECENTLY_REQUESTED);
                        return false;
                    }
                }));
            }
            start.countDown();
            for (var call : calls) {
                accepted += call.get() ? 1 : 0;
            }
        }

        assertThat(accepted).isEqualTo(1);
    }

    @Test
    void 푸시_요청은_공지_수정_시각을_바꾸지_않고_공지_수정은_푸시_요청_시각을_되돌리지_않는다() {
        Long id = publishedNotice();
        java.sql.Timestamp updatedAt = jdbc.queryForObject(
                "SELECT updated_at FROM support_notice WHERE id = ?", java.sql.Timestamp.class, id);

        requestPush(id);

        assertThat(jdbc.queryForObject("SELECT updated_at FROM support_notice WHERE id = ?",
                java.sql.Timestamp.class, id)).isEqualTo(updatedAt);
        java.sql.Timestamp requestedAt = jdbc.queryForObject(
                "SELECT last_push_requested_at FROM support_notice WHERE id = ?", java.sql.Timestamp.class, id);
        assertThat(requestedAt).isNotNull();

        SQL.clear();
        service.update(id, command("수정한 공지", List.of()));

        // 공지 저장 문장은 푸시 요청 시각 컬럼을 쓰지 않는다.
        assertThat(SQL).anySatisfy(statement -> assertThat(statement).startsWith("update support_notice"));
        assertThat(SQL).filteredOn(statement -> statement.startsWith("update support_notice"))
                .noneSatisfy(statement -> assertThat(statement).contains("last_push_requested_at"));

        assertThat(jdbc.queryForObject("SELECT last_push_requested_at FROM support_notice WHERE id = ?",
                java.sql.Timestamp.class, id)).isEqualTo(requestedAt);
        assertPushRecentlyRequested(id);
    }

    @Test
    void 받아들이지_않은_푸시_요청은_재발송_간격에_남지_않는다() {
        Long draft = service.create(command("초안", List.of())).noticeId();

        assertThatThrownBy(() -> requestPush(draft)).isInstanceOf(BusinessException.class);

        assertThat(jdbc.queryForObject("SELECT last_push_requested_at FROM support_notice WHERE id = ?",
                java.sql.Timestamp.class, draft)).isNull();
    }
    @Test
    void 푸시_요청이_기록된_뒤_실패하면_재발송_간격에_남지_않아_바로_다시_요청할_수_있다() {
        Long id = publishedNotice();
        FAIL_PUSH_EVENT.set(true);
        try {
            assertThatThrownBy(() -> requestPush(id)).isInstanceOf(IllegalStateException.class);
        } finally {
            FAIL_PUSH_EVENT.set(false);
        }

        assertThat(jdbc.queryForObject("SELECT last_push_requested_at FROM support_notice WHERE id = ?",
                java.sql.Timestamp.class, id)).isNull();
        requestPush(id);
    }
}
