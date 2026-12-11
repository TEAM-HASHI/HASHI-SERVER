package org.sopt.hashi.support.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.config.JpaAuditingConfig;
import org.sopt.hashi.config.TimeConfig;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.EventBannerCommand;
import org.sopt.hashi.support.EventBannerInfo;
import org.sopt.hashi.support.code.SupportErrorCode;
import org.sopt.hashi.support.domain.EventBannerRepository;
import org.sopt.hashi.support.dto.EventBannerListResponse;
import org.sopt.testsupport.MySqlLockWaits;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 실제 MySQL의 제약·잠금으로 배너 순서 저장과 동시 요청의 활성 개수 규칙을 검증한다. */
@DataJpaTest(properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({EventBannerService.class, JpaAuditingConfig.class, TimeConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@SharedMySql
class EventBannerMySqlTest {
    private static final String TABLE = "support_event_banner";

    @Autowired EventBannerService service;
    @Autowired EventBannerRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired MySqlLockWaits lockWaits;
    @MockitoBean MediaPort mediaPort;

    private ExecutorService executor;

    @BeforeEach
    void 배너를_비우고_시작한다() {
        jdbc.update("DELETE FROM " + TABLE);
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void 실행기를_정리한다() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void 빈_DB에서_첫_배너를_등록하고_활성화하면_앱_목록에_노출된다() {
        assertThat(service.list().banners()).isEmpty();

        EventBannerInfo created = service.create(new EventBannerCommand(UUID.randomUUID(), null));
        assertThat(created.active()).isFalse();
        assertThat(created.createdAt()).isNotNull();
        assertThat(service.list().banners()).isEmpty();

        EventBannerInfo activated = service.activate(created.bannerId());

        assertThat(activated.displayOrder()).isEqualTo(1);
        assertThat(service.list().banners()).extracting(EventBannerListResponse.Item::bannerId)
                .containsExactly(created.bannerId());
        assertThat(service.list().banners().getFirst().linkUrl()).isNull();
    }

    @Test
    void 순서를_맞바꾸거나_가운데_배너를_내려도_순서가_빈틈없이_저장된다() {
        List<Long> ids = banners(4);
        ids.forEach(service::activate);

        List<EventBannerInfo> reordered = service.reorder(List.of(ids.get(3), ids.get(0), ids.get(2), ids.get(1)));

        assertThat(reordered).extracting(EventBannerInfo::bannerId)
                .containsExactly(ids.get(3), ids.get(0), ids.get(2), ids.get(1));
        assertThat(activeIdsInOrder()).containsExactly(ids.get(3), ids.get(0), ids.get(2), ids.get(1));

        service.deactivate(ids.get(0));

        assertThat(activeIdsInOrder()).containsExactly(ids.get(3), ids.get(2), ids.get(1));
        assertThat(jdbc.queryForList("SELECT display_order FROM " + TABLE
                + " WHERE display_order IS NOT NULL ORDER BY display_order", Integer.class)).containsExactly(1, 2, 3);
        Long newest = service.create(new EventBannerCommand(UUID.randomUUID(), null)).bannerId();
        assertThat(service.adminList(0, 20).getContent()).extracting(EventBannerInfo::bannerId)
                .containsExactly(ids.get(3), ids.get(2), ids.get(1), newest, ids.get(0));
        assertThat(service.adminList(1, 2).getContent()).extracting(EventBannerInfo::bannerId)
                .containsExactly(ids.get(1), newest);
        assertThat(service.adminList(1, 2).getTotalElements()).isEqualTo(5);
    }

    @Test
    void DB는_같은_순서의_두_배너와_5를_넘는_순서와_같은_이미지의_두_배너를_거절한다() {
        String image = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO " + TABLE + " (image_asset_id, display_order) VALUES (?, 1)", image);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO " + TABLE + " (image_asset_id, display_order) VALUES (?, 1)",
                UUID.randomUUID().toString())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO " + TABLE + " (image_asset_id, display_order) VALUES (?, 6)",
                UUID.randomUUID().toString())).hasMessageContaining("ck_support_event_banner_order");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO " + TABLE + " (image_asset_id, display_order) VALUES (?, 0)",
                UUID.randomUUID().toString())).hasMessageContaining("ck_support_event_banner_order");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO " + TABLE + " (image_asset_id) VALUES (?)", image))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("INSERT INTO " + TABLE + " (image_asset_id) VALUES (?)", UUID.randomUUID().toString());
        jdbc.update("INSERT INTO " + TABLE + " (image_asset_id) VALUES (?)", UUID.randomUUID().toString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE + " WHERE display_order IS NULL", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void 활성_배너가_4개일_때_두_관리자가_동시에_서로_다른_배너를_활성화하면_하나만_성공해_5개가_된다() throws Exception {
        List<Long> ids = banners(6);
        ids.subList(0, 4).forEach(service::activate);

        List<Outcome> outcomes = raceAfterBothWait(
                () -> service.activate(ids.get(4)), () -> service.activate(ids.get(5)));

        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded()).extracting(Outcome::error)
                .containsExactly(SupportErrorCode.EVENT_BANNER_ACTIVE_LIMIT);
        assertThat(jdbc.queryForList("SELECT display_order FROM " + TABLE
                + " WHERE display_order IS NOT NULL ORDER BY display_order", Integer.class))
                .containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void 활성_배너가_2개일_때_두_관리자가_동시에_하나씩_비활성화하면_하나만_성공해_1개가_남는다() throws Exception {
        List<Long> ids = banners(2);
        ids.forEach(service::activate);

        List<Outcome> outcomes = raceAfterBothWait(
                () -> service.deactivate(ids.get(0)), () -> service.deactivate(ids.get(1)));

        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded()).extracting(Outcome::error)
                .containsExactly(SupportErrorCode.LAST_ACTIVE_EVENT_BANNER);
        assertThat(jdbc.queryForList("SELECT display_order FROM " + TABLE
                + " WHERE display_order IS NOT NULL", Integer.class)).containsExactly(1);
    }

    /** 배너 잠금을 쥔 채 두 요청이 모두 잠금을 기다리게 한 뒤 놓는다. 잠금 없이 판단하면 둘 다 이전 상태를 보고 통과한다. */
    private List<Outcome> raceAfterBothWait(Callable<EventBannerInfo> first, Callable<EventBannerInfo> second)
            throws Exception {
        List<Future<EventBannerInfo>> attempts = transactions.execute(status -> {
            repository.findAllForUpdate();
            List<Future<EventBannerInfo>> submitted = List.of(executor.submit(first), executor.submit(second));
            lockWaits.awaitOn(TABLE, 2);
            return submitted;
        });
        List<Outcome> outcomes = new ArrayList<>();
        for (Future<EventBannerInfo> attempt : attempts) {
            try {
                attempt.get(20, TimeUnit.SECONDS);
                outcomes.add(new Outcome(null));
            } catch (ExecutionException exception) {
                assertThat(exception.getCause()).isInstanceOf(BusinessException.class);
                outcomes.add(new Outcome(((BusinessException) exception.getCause()).getErrorCode()));
            }
        }
        return outcomes;
    }

    private record Outcome(Object error) {
        boolean succeeded() {
            return error == null;
        }
    }

    private List<Long> banners(int count) {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(service.create(new EventBannerCommand(UUID.randomUUID(), null)).bannerId());
        }
        return ids;
    }

    private List<Long> activeIdsInOrder() {
        return jdbc.queryForList("SELECT id FROM " + TABLE
                + " WHERE display_order IS NOT NULL ORDER BY display_order", Long.class);
    }
}
