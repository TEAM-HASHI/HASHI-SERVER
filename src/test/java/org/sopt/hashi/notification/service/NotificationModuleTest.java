package org.sopt.hashi.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.notification.code.NotificationErrorCode;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.domain.NotificationRepository;
import org.sopt.hashi.notification.domain.NotificationType;
import org.sopt.hashi.notification.dto.NotificationListResponse;
import org.sopt.hashi.notification.dto.NotificationResponse;
import org.sopt.hashi.notification.internal.push.PushDeliveryException;
import org.sopt.hashi.notification.internal.push.PushMessage;
import org.sopt.hashi.notification.internal.push.PushResult;
import org.sopt.hashi.notification.internal.push.PushSender;
import org.sopt.hashi.notification.internal.reminder.NotificationReminderScheduler;
import org.sopt.hashi.notification.internal.retention.NotificationRetentionScheduler;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.sopt.hashi.reservation.ReservationPort;
import org.sopt.hashi.reservation.ReservationProgressEvent;
import org.sopt.hashi.reservation.ReservationProgressEvent.Step;
import org.sopt.hashi.reservation.ReservationReminderInfo;
import org.sopt.hashi.review.ReviewPort;
import org.sopt.hashi.review.ReviewRewardedEvent;
import org.sopt.hashi.user.UserPort;
import org.sopt.hashi.user.UserWithdrawnEvent;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.Scenario;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * notification 모듈만 부트스트랩해 소식 알림의 생성·알림함 조회·읽음 처리와 푸시 발송 흐름을 실제 MySQL에서
 * 검증한다(testing.md §2·§3). 푸시 제공자는 {@link PushSender}를 모킹해 대신한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@ApplicationModuleTest
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "kakao.client-id=test-client-id",
        "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test",
        "hashi.notification.push.enabled=true"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SharedMySql
class NotificationModuleTest {

    private static final Long USER_ID = 7L;
    private static final Long OTHER_USER_ID = 8L;
    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationRetentionScheduler retentionScheduler;

    @Autowired
    private NotificationReminderScheduler reminderScheduler;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private IncompleteEventPublications incompletePublications;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private PushSender pushSender;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private UserPort userPort;

    // 예정된 안내 스케줄러가 요구한다 — 대상 예약 조회는 테스트가 정한다
    @MockitoBean
    private ReservationPort reservationPort;

    @MockitoBean
    private ReviewPort reviewPort;

    // 공유 모듈 auth의 토큰 저장소가 요구한다 — 이 테스트는 Redis를 쓰지 않는다
    @MockitoBean
    private RedisTemplate<String, Object> redisTemplate;

    private final AtomicInteger deviceSequence = new AtomicInteger();

    /** 모듈 테스트는 base 패키지의 config를 싣지 않아, japanClock과 비동기 실행을 직접 켠다. */
    @TestConfiguration
    @EnableAsync
    static class ModuleTestConfig {

        @Bean("japanClock")
        Clock japanClock() {
            return Clock.system(ZoneId.of("Asia/Tokyo"));
        }
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM event_publication");
        jdbcTemplate.update("DELETE FROM notification");
        jdbcTemplate.update("DELETE FROM notification_device");
        jdbcTemplate.update("DELETE FROM notification_notice_push");
        given(userPort.lockActiveUser(anyLong())).willReturn(true);
        given(currentUserProvider.currentUserId()).willReturn(USER_ID);
        given(pushSender.send(any(), anyList()))
                .willAnswer(invocation -> PushResult.delivered(invocation.<List<String>>getArgument(1).size()));
    }

    /** 비동기 발송이 다음 테스트로 넘어가지 않게, 처리 중인 발송 요청이 끝날 때까지 기다린다. */
    @AfterEach
    void waitForPushDeliveries() {
        Awaitility.await().atMost(WAIT).until(() -> incompletePublicationCount() <= expectedIncompletePublications);
    }

    private int expectedIncompletePublications = 0;

    @Test
    void 소식_알림을_저장하면_알림함에_최신순으로_보이고_읽지_않은_상태다() {
        send(NotificationType.RESERVATION_REQUESTED, "예약 요청 접수", "reservation:1:requested", 1L);
        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        NotificationListResponse response = notificationService.getNotifications(null, null);

        assertThat(response.notifications()).extracting(NotificationResponse::title)
                .containsExactly("예약 확정", "예약 요청 접수");
        NotificationResponse latest = response.notifications().getFirst();
        assertThat(latest.type()).isEqualTo(NotificationType.RESERVATION_CONFIRMED);
        assertThat(latest.body()).isEqualTo("예약 확정 본문");
        assertThat(latest.targetId()).isEqualTo(1L);
        assertThat(latest.read()).isFalse();
        assertThat(latest.createdAt()).isNotNull();
        assertThat(response.hasNext()).isFalse();
        assertThat(response.nextCursor()).isNull();
    }

    @Test
    void 같은_사건으로_다시_보내면_알림을_새로_만들지_않고_푸시도_다시_보내지_않는다() {
        insertDevice(USER_ID, "token-a", true);

        boolean first = send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);
        boolean second = send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(notificationRepository.count()).isEqualTo(1);
        verify(pushSender, timeout(WAIT.toMillis())).send(any(), anyList());
        awaitNoIncompletePublications();
        verify(pushSender, times(1)).send(any(), anyList());
    }

    @RepeatedTest(20)
    void 같은_사건의_알림_요청이_동시에_와도_알림은_한_건만_생긴다() throws Exception {
        // 운영에서는 UserPort.lockActiveUser가 회원 행을 잠가 같은 회원의 알림 생성을 한 줄로 세운다.
        // 포트를 모킹하면 그 잠금이 사라지므로, 같은 트랜잭션에서 행 하나를 잠가 같은 조건을 만든다
        insertDevice(USER_ID, null, true);
        Long lockRowId = jdbcTemplate.queryForObject("SELECT MIN(id) FROM notification_device", Long.class);
        given(userPort.lockActiveUser(USER_ID)).willAnswer(invocation -> {
            jdbcTemplate.queryForList("SELECT id FROM notification_device WHERE id = ? FOR UPDATE", lockRowId);
            return true;
        });

        List<Boolean> results = new CopyOnWriteArrayList<>();
        List<Throwable> failures = runConcurrently(8, () -> results.add(
                send(NotificationType.RESERVATION_REQUESTED, "예약 요청 접수", "reservation:1:requested", 1L)));

        assertThat(failures).isEmpty();
        assertThat(results).filteredOn(created -> created).hasSize(1);
        assertThat(notificationRepository.count()).isEqualTo(1);
    }

    @Test
    void 같은_사건_키라도_회원이_다르면_각자_알림을_받는다() {
        send(USER_ID, NotificationType.POINT_REWARDED, "포인트 지급", "review:5:rewarded", null);
        send(OTHER_USER_ID, NotificationType.POINT_REWARDED, "포인트 지급", "review:5:rewarded", null);

        assertThat(notificationRepository.count()).isEqualTo(2);
        assertThat(notificationService.getNotifications(null, null).notifications()).hasSize(1);
    }

    @Test
    void 탈퇴한_회원에게는_알림을_만들지_않는다() {
        given(userPort.lockActiveUser(USER_ID)).willReturn(false);
        insertDevice(USER_ID, "token-a", true);

        boolean created = send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        assertThat(created).isFalse();
        assertThat(notificationRepository.count()).isZero();
        verifyNoInteractions(pushSender);
    }

    @Test
    void 알림함은_10개씩_내려주고_커서로_다음_묶음을_이어서_조회한다() {
        for (int index = 1; index <= 23; index++) {
            send(NotificationType.RESERVATION_REQUESTED, "알림 " + index, "event:" + index, (long) index);
        }

        NotificationListResponse first = notificationService.getNotifications(null, null);
        NotificationListResponse second = notificationService.getNotifications(first.nextCursor(), null);
        NotificationListResponse third = notificationService.getNotifications(second.nextCursor(), null);

        assertThat(first.notifications()).hasSize(10);
        assertThat(first.notifications().getFirst().title()).isEqualTo("알림 23");
        assertThat(first.hasNext()).isTrue();
        assertThat(second.notifications()).hasSize(10);
        assertThat(second.notifications().getFirst().title()).isEqualTo("알림 13");
        assertThat(third.notifications()).extracting(NotificationResponse::title)
                .containsExactly("알림 3", "알림 2", "알림 1");
        assertThat(third.hasNext()).isFalse();
        assertThat(third.nextCursor()).isNull();
    }

    @Test
    void 알림함_조회_크기는_1에서_50_사이로_맞춘다() {
        for (int index = 1; index <= 55; index++) {
            send(NotificationType.RESERVATION_REQUESTED, "알림 " + index, "event:" + index, null);
        }

        assertThat(notificationService.getNotifications(null, 3).notifications()).hasSize(3);
        assertThat(notificationService.getNotifications(null, 0).notifications()).hasSize(10);
        assertThat(notificationService.getNotifications(null, 1000).notifications()).hasSize(50);
    }

    @Test
    void 남의_알림은_알림함에_보이지_않고_읽지_않은_알림_여부에도_반영되지_않는다() {
        send(OTHER_USER_ID, NotificationType.RESERVATION_REQUESTED, "남의 알림", "reservation:9:requested", 9L);

        assertThat(notificationService.getNotifications(null, null).notifications()).isEmpty();
        assertThat(notificationService.getUnreadStatus().hasUnread()).isFalse();
    }

    @Test
    void 목록을_조회해도_읽음_처리되지_않고_모든_알림을_읽어야_읽지_않은_알림이_없어진다() {
        send(NotificationType.RESERVATION_REQUESTED, "첫 알림", "event:1", null);
        send(NotificationType.RESERVATION_REQUESTED, "둘째 알림", "event:2", null);

        List<NotificationResponse> listed = notificationService.getNotifications(null, null).notifications();
        assertThat(notificationService.getUnreadStatus().hasUnread()).isTrue();

        notificationService.read(listed.get(0).notificationId());
        assertThat(notificationService.getUnreadStatus().hasUnread()).isTrue();

        notificationService.read(listed.get(1).notificationId());
        assertThat(notificationService.getUnreadStatus().hasUnread()).isFalse();
        assertThat(notificationService.getNotifications(null, null).notifications())
                .allMatch(NotificationResponse::read);
    }

    @Test
    void 이미_읽은_알림을_다시_읽어도_성공하고_처음_읽은_시각을_유지한다() {
        send(NotificationType.RESERVATION_REQUESTED, "알림", "event:1", null);
        Long notificationId = notificationService.getNotifications(null, null).notifications().getFirst()
                .notificationId();

        notificationService.read(notificationId);
        LocalDateTime firstReadAt = notificationRepository.findById(notificationId).orElseThrow().getReadAt();
        notificationService.read(notificationId);

        assertThat(firstReadAt).isNotNull();
        assertThat(notificationRepository.findById(notificationId).orElseThrow().getReadAt())
                .isEqualTo(firstReadAt);
    }

    @Test
    void 남의_알림이나_없는_알림은_읽을_수_없고_남의_알림은_읽지_않은_채로_남는다() {
        send(OTHER_USER_ID, NotificationType.RESERVATION_REQUESTED, "남의 알림", "event:1", null);
        Long othersNotificationId = notificationRepository.findByUserIdAndDedupKey(OTHER_USER_ID, "event:1")
                .orElseThrow().getId();

        for (Long notificationId : List.of(othersNotificationId, 999_999L)) {
            assertThatThrownBy(() -> notificationService.read(notificationId))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(NotificationErrorCode.NOTIFICATION_NOT_FOUND);
        }
        assertThat(notificationRepository.findById(othersNotificationId).orElseThrow().isRead()).isFalse();
    }

    @Test
    void 푸시는_전체_알림을_켠_기기에만_보내고_같은_토큰은_한_번만_보낸다() {
        insertDevice(USER_ID, "token-phone", true);
        insertDevice(USER_ID, "token-tablet", true);
        insertDevice(USER_ID, "token-muted", false);
        insertDevice(USER_ID, null, true);
        insertDevice(OTHER_USER_ID, "token-other", true);

        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        ArgumentCaptor<PushMessage> message = ArgumentCaptor.forClass(PushMessage.class);
        ArgumentCaptor<List<String>> tokens = ArgumentCaptor.captor();
        verify(pushSender, timeout(WAIT.toMillis())).send(message.capture(), tokens.capture());
        assertThat(tokens.getValue()).containsExactlyInAnyOrder("token-phone", "token-tablet");
        assertThat(message.getValue().title()).isEqualTo("예약 확정");
        assertThat(message.getValue().body()).isEqualTo("예약 확정 본문");
        assertThat(message.getValue().type()).isEqualTo(NotificationType.RESERVATION_CONFIRMED.name());
        assertThat(message.getValue().targetId()).isEqualTo(1L);
        assertThat(message.getValue().notificationId()).isEqualTo(
                notificationRepository.findByUserIdAndDedupKey(USER_ID, "reservation:1:confirmed")
                        .orElseThrow().getId());
    }

    @Test
    void 공지_푸시는_로그인_여부와_관계없이_전체_알림을_켠_기기에_한_번만_보내고_알림함에는_남기지_않는다(Scenario scenario) {
        insertDevice(USER_ID, "token-member", true);
        insertDevice(null, "token-guest", true);
        insertDevice(OTHER_USER_ID, "token-muted", false);
        insertDevice(null, null, true);
        // 같은 토큰이 더 최근에 갱신된 기기 행에 있으면 그 기기의 설정을 따른다 — 지금은 전체 알림을 껐다
        insertDevice(USER_ID, "token-moved", true, LocalDateTime.now().minusDays(1));
        insertDevice(OTHER_USER_ID, "token-moved", false);
        NoticePushRequestedEvent request = noticePush(false);

        scenario.publish(request)
                .andWaitForStateChange(this::noticePushCount, count -> count == 1)
                .andVerify(count -> assertThat(count).isEqualTo(1));
        scenario.publish(request)
                .andWaitForStateChange(this::incompletePublicationCount, count -> count == 0)
                .andVerify(count -> assertThat(count).isZero());

        ArgumentCaptor<PushMessage> message = ArgumentCaptor.forClass(PushMessage.class);
        ArgumentCaptor<List<String>> tokens = ArgumentCaptor.captor();
        verify(pushSender, timeout(WAIT.toMillis()).times(1)).send(message.capture(), tokens.capture());
        assertThat(tokens.getValue()).containsExactlyInAnyOrder("token-member", "token-guest");
        assertThat(message.getValue())
                .isEqualTo(new PushMessage(null, PushMessage.SERVICE_NOTICE, "연말 이벤트", "지금 확인해 보세요", 5L));
        assertThat(notificationRepository.count()).isZero();
    }

    @Test
    void 광고성_공지_푸시는_전체_알림을_켜고_광고성_수신에_동의한_기기에만_보낸다(Scenario scenario) {
        insertDevice(USER_ID, "token-consented", true);
        insertDevice(null, "token-guest-consented", true);
        insertDevice(OTHER_USER_ID, "token-not-consented", true);
        insertDevice(OTHER_USER_ID, "token-consented-muted", false);
        jdbcTemplate.update("UPDATE notification_device SET marketing_consent = TRUE WHERE push_token IN (?, ?, ?)",
                "token-consented", "token-guest-consented", "token-consented-muted");

        scenario.publish(noticePush(true))
                .andWaitForStateChange(this::noticePushCount, count -> count == 1)
                .andVerify(count -> assertThat(count).isEqualTo(1));

        ArgumentCaptor<List<String>> tokens = ArgumentCaptor.captor();
        verify(pushSender, timeout(WAIT.toMillis())).send(any(), tokens.capture());
        assertThat(tokens.getValue()).containsExactlyInAnyOrder("token-consented", "token-guest-consented");
    }

    @Test
    void 전체_알림을_꺼도_알림은_저장되고_읽지_않은_알림으로_남는다() {
        insertDevice(USER_ID, "token-muted", false);

        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        assertThat(notificationService.getUnreadStatus().hasUnread()).isTrue();
        awaitNoIncompletePublications();
        verifyNoInteractions(pushSender);
    }

    @Test
    void 예약_요청_접수는_앱_내_알림만_만들고_푸시를_보내지_않는다() {
        insertDevice(USER_ID, "token-a", true);

        send(NotificationType.RESERVATION_REQUESTED, "예약 요청 접수", "reservation:1:requested", 1L);

        assertThat(notificationRepository.count()).isEqualTo(1);
        assertThat(incompletePublicationCount()).isZero();
        verifyNoInteractions(pushSender);
    }

    @Test
    void 같은_토큰이_더_최근에_갱신된_다른_기기에_있으면_옛_기기의_회원에게는_보내지_않는다() {
        LocalDateTime now = LocalDateTime.now();
        insertDevice(USER_ID, "token-moved", true, now.minusDays(30));
        insertDevice(OTHER_USER_ID, "token-moved", true, now);
        insertDevice(USER_ID, "token-mine", true, now.minusDays(30));

        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        ArgumentCaptor<List<String>> tokens = ArgumentCaptor.captor();
        verify(pushSender, timeout(WAIT.toMillis())).send(any(), tokens.capture());
        assertThat(tokens.getValue()).containsExactly("token-mine");
    }

    @Test
    void 제공자가_무효라고_알린_토큰은_기기에서_지우고_다른_기기의_토큰은_그대로_둔다() {
        insertDevice(USER_ID, "token-gone", true);
        insertDevice(USER_ID, "token-alive", true);
        given(pushSender.send(any(), anyList())).willReturn(new PushResult(1, List.of("token-gone"), false));

        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        Awaitility.await().atMost(WAIT).untilAsserted(() ->
                assertThat(pushTokens()).containsExactlyInAnyOrder("token-alive", null));
    }

    @Test
    void 푸시_발송이_실패해도_알림은_남고_다시_제출하면_한_번_더_보낸다() {
        insertDevice(USER_ID, "token-a", true);
        given(pushSender.send(any(), anyList())).willThrow(new PushDeliveryException("제공자 장애"));
        expectedIncompletePublications = 1;

        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        verify(pushSender, timeout(WAIT.toMillis())).send(any(), anyList());
        assertThat(notificationService.getNotifications(null, null).notifications()).hasSize(1);
        Awaitility.await().atMost(WAIT).untilAsserted(() ->
                assertThat(incompletePublicationCount()).isEqualTo(1));

        willReturn(PushResult.delivered(1)).given(pushSender).send(any(), anyList());
        expectedIncompletePublications = 0;
        incompletePublications.resubmitIncompletePublications(publication -> true);

        verify(pushSender, timeout(WAIT.toMillis()).times(2)).send(any(), anyList());
        awaitNoIncompletePublications();
    }

    @Test
    void 발송_기한이_지난_알림은_다시_제출돼도_푸시를_보내지_않고_요청을_끝낸다() {
        insertDevice(USER_ID, "token-a", true);
        given(pushSender.send(any(), anyList())).willThrow(new PushDeliveryException("제공자 장애"));
        expectedIncompletePublications = 1;
        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);
        verify(pushSender, timeout(WAIT.toMillis())).send(any(), anyList());
        Awaitility.await().atMost(WAIT).untilAsserted(() ->
                assertThat(incompletePublicationCount()).isEqualTo(1));

        jdbcTemplate.update("UPDATE notification SET created_at = created_at - INTERVAL 11 MINUTE");
        expectedIncompletePublications = 0;
        incompletePublications.resubmitIncompletePublications(publication -> true);

        awaitNoIncompletePublications();
        verify(pushSender, times(1)).send(any(), anyList());
    }

    @Test
    void 탈퇴_이벤트를_받아_그_회원의_알림만_지우고_같은_이벤트를_다시_받아도_결과가_같다(Scenario scenario) {
        send(USER_ID, NotificationType.RESERVATION_REQUESTED, "내 알림", "event:1", null);
        send(USER_ID, NotificationType.RESERVATION_REQUESTED, "내 알림 2", "event:2", null);
        send(OTHER_USER_ID, NotificationType.RESERVATION_REQUESTED, "남의 알림", "event:1", null);

        scenario.publish(new UserWithdrawnEvent(USER_ID))
                .andWaitForStateChange(() -> notificationRepository.count(), count -> count == 1)
                .andVerify(count -> assertThat(count).isEqualTo(1));
        scenario.publish(new UserWithdrawnEvent(USER_ID))
                .andWaitForStateChange(this::incompletePublicationCount, count -> count == 0)
                .andVerify(count -> assertThat(count).isZero());

        assertThat(notificationRepository.findByUserIdAndDedupKey(OTHER_USER_ID, "event:1")).isPresent();
    }

    @Test
    void 일시_장애로_전달하지_못했으면_무효_토큰은_지우고_발송_요청을_남겨_다시_보낸다() {
        insertDevice(USER_ID, "token-gone", true);
        insertDevice(USER_ID, "token-alive", true);
        given(pushSender.send(any(), anyList())).willReturn(new PushResult(0, List.of("token-gone"), true));
        expectedIncompletePublications = 1;

        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);

        Awaitility.await().atMost(WAIT).untilAsserted(() -> {
            assertThat(pushTokens()).containsExactlyInAnyOrder("token-alive", null);
            assertThat(incompletePublicationCount()).isEqualTo(1);
            assertThat(pushSentCount()).isZero();
        });

        willReturn(PushResult.delivered(1)).given(pushSender).send(any(), anyList());
        expectedIncompletePublications = 0;
        incompletePublications.resubmitIncompletePublications(publication -> true);

        awaitNoIncompletePublications();
        ArgumentCaptor<List<String>> tokens = ArgumentCaptor.captor();
        verify(pushSender, times(2)).send(any(), tokens.capture());
        assertThat(tokens.getValue()).containsExactly("token-alive");
        assertThat(pushSentCount()).isEqualTo(1);
    }

    @Test
    void 이미_발송을_맡은_알림은_발송_요청이_다시_와도_푸시를_또_보내지_않는다() {
        insertDevice(USER_ID, "token-a", true);
        // 발송 중에 같은 요청이 다시 제출된 상황 — 첫 발송이 끝나기 전에 재제출해 두 실행을 겹친다
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch resubmitted = new CountDownLatch(1);
        given(pushSender.send(any(), anyList())).willAnswer(invocation -> {
            sending.countDown();
            resubmitted.await(5, TimeUnit.SECONDS);
            return PushResult.delivered(1);
        });

        send(NotificationType.RESERVATION_CONFIRMED, "예약 확정", "reservation:1:confirmed", 1L);
        Awaitility.await().atMost(WAIT).until(() -> sending.getCount() == 0);
        incompletePublications.resubmitIncompletePublications(publication -> true);
        Awaitility.await().atMost(WAIT).pollDelay(Duration.ofMillis(300)).until(() -> true);
        resubmitted.countDown();

        awaitNoIncompletePublications();
        verify(pushSender, times(1)).send(any(), anyList());
    }

    @Test
    void 탈퇴_정리_도중_다른_트랜잭션이_알림을_먼저_지워도_삭제가_끝난다() {
        for (int index = 1; index <= 3; index++) {
            send(NotificationType.RESERVATION_REQUESTED, "알림 " + index, "event:" + index, null);
        }
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        TransactionTemplate separate = new TransactionTemplate(transactionManager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        // 리스너 트랜잭션이 스냅샷을 잡은 뒤 다른 트랜잭션이 같은 알림을 지우면, 지워진 행이 스냅샷에는 계속 보인다
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> outer.executeWithoutResult(status -> {
            assertThat(notificationRepository.count()).isEqualTo(3);
            separate.executeWithoutResult(inner -> jdbcTemplate.update("DELETE FROM notification"));
            notificationService.deleteWithdrawnUserNotifications(USER_ID);
        }));

        assertThat(notificationRepository.count()).isZero();
    }

    @Test
    void 생성한_지_2년이_지난_알림만_지운다() {
        send(NotificationType.RESERVATION_REQUESTED, "오래된 알림", "event:old", null);
        send(NotificationType.RESERVATION_REQUESTED, "2년 직전 알림", "event:edge", null);
        send(NotificationType.RESERVATION_REQUESTED, "최근 알림", "event:new", null);
        jdbcTemplate.update("UPDATE notification SET created_at = created_at - INTERVAL 2 YEAR - INTERVAL 1 DAY "
                + "WHERE dedup_key = 'event:old'");
        jdbcTemplate.update("UPDATE notification SET created_at = created_at - INTERVAL 2 YEAR + INTERVAL 1 DAY "
                + "WHERE dedup_key = 'event:edge'");

        retentionScheduler.deleteExpiredNotifications();
        retentionScheduler.deleteExpiredNotifications();

        assertThat(notificationService.getNotifications(null, null).notifications())
                .extracting(NotificationResponse::title)
                .containsExactly("최근 알림", "2년 직전 알림");
    }

    @Test
    void 모든_유형의_문구는_가장_긴_식당명으로도_저장되고_알림함에_그대로_내려간다() {
        long reservationId = Long.MAX_VALUE;
        // 어디든 예약 식당명 입력 상한(200자, 작업 08)이 가장 긴 식당명이다
        String restaurant = "가".repeat(200);
        LocalDateTime visitAt = LocalDateTime.of(2026, 11, 12, 19, 30);
        Instant deadline = Instant.parse("2026-12-03T05:00:00Z");
        List<NotificationContent> contents = List.of(
                NotificationContent.reservationRequested(reservationId),
                NotificationContent.reservationRerequested(reservationId, restaurant, visitAt),
                NotificationContent.reservationContacting(reservationId, restaurant),
                NotificationContent.paymentRequested(reservationId, restaurant, deadline),
                NotificationContent.paymentDeadlineReminder(reservationId, restaurant, deadline),
                NotificationContent.refundCompleted(reservationId, 4_000, 0),
                NotificationContent.reservationConfirmed(reservationId, restaurant, visitAt),
                NotificationContent.reservationUnavailable(reservationId),
                NotificationContent.alternativeReservationFailed(reservationId, restaurant),
                NotificationContent.visitReminder(reservationId),
                NotificationContent.reservationCanceledByUser(reservationId),
                NotificationContent.reservationCanceledByRestaurant(reservationId),
                NotificationContent.reservationPaymentExpired(reservationId),
                NotificationContent.reviewRequested(reservationId),
                NotificationContent.pointRewarded(Long.MAX_VALUE));
        assertThat(contents).extracting(NotificationContent::type)
                .containsExactlyInAnyOrder(NotificationType.values());

        assertThat(contents).allSatisfy(content ->
                assertThat(notificationService.send(USER_ID, content)).isTrue());

        assertThat(notificationService.getNotifications(null, 50).notifications())
                .extracting(NotificationResponse::type, NotificationResponse::title, NotificationResponse::body,
                        NotificationResponse::targetId)
                .containsExactlyInAnyOrderElementsOf(contents.stream()
                        .map(content -> tuple(content.type(), content.title(), content.body(), content.targetId()))
                        .toList());
        assertThat(contents).allSatisfy(content ->
                assertThat(notificationService.send(USER_ID, content)).isFalse());
    }

    @Test
    void 예약_진행_이벤트를_받아_예약자에게_알림을_만들고_같은_이벤트를_다시_받아도_한_건이다(Scenario scenario) {
        // 이벤트에는 입금 대기 전환 시각 기준의 임시 기한이 실리고, 알림을 저장하며 확정한 기한은 5분 늦다
        Instant provisional = Instant.parse("2026-12-03T05:00:00Z");
        given(reservationPort.recordPaymentNotice(12L)).willReturn(Optional.of(provisional.plusSeconds(300)));
        ReservationProgressEvent event = new ReservationProgressEvent(12L, USER_ID, Step.PAYMENT_REQUESTED,
                "하시 스시", LocalDateTime.of(2026, 12, 20, 19, 0), provisional, 0L);

        scenario.publish(event)
                .andWaitForStateChange(() -> notificationRepository.count(), count -> count == 1)
                .andVerify(count -> assertThat(count).isEqualTo(1));
        scenario.publish(event)
                .andWaitForStateChange(this::incompletePublicationCount, count -> count == 0)
                .andVerify(count -> assertThat(count).isZero());

        assertThat(notificationService.getNotifications(null, null).notifications())
                .extracting(NotificationResponse::type, NotificationResponse::title, NotificationResponse::body,
                        NotificationResponse::targetId)
                .containsExactly(tuple(NotificationType.PAYMENT_REQUESTED, "예약이 가능해요. 수수료를 입금해 주세요",
                        "[하시 스시] 12월 3일 오후 2시 5분까지 입금해 주세요.", 12L));
        // 같은 이벤트를 다시 받으면 이미 보낸 안내가 있어 기한을 다시 확정하지 않는다
        verify(reservationPort, times(1)).recordPaymentNotice(12L);
    }

    @Test
    void 기한을_확정한_뒤_입금_안내를_저장하지_못하면_예외로_되돌린다() {
        // 기한 확정과 저장 사이에 같은 사건 키의 알림이 먼저 들어온 경우
        given(reservationPort.recordPaymentNotice(12L)).willAnswer(invocation -> {
            CompletableFuture.runAsync(() -> send(NotificationType.PAYMENT_REQUESTED, "먼저 저장된 안내",
                    NotificationContent.paymentRequestedKey(12L), 12L)).join();
            return Optional.of(Instant.parse("2026-12-03T05:05:00Z"));
        });

        assertThatThrownBy(() -> notificationService.sendPaymentRequested(USER_ID, 12L, "하시 스시"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(notificationService.getNotifications(null, null).notifications())
                .extracting(NotificationResponse::title).containsExactly("먼저 저장된 안내");
    }

    @Test
    void 포인트를_되돌린_취소_이벤트는_취소_알림과_포인트_반환_알림을_함께_만든다(Scenario scenario) {
        scenario.publish(new ReservationProgressEvent(12L, USER_ID, Step.CANCELED_BY_USER, "하시 스시",
                        LocalDateTime.of(2026, 12, 20, 19, 0), null, 4_000L))
                .andWaitForStateChange(() -> notificationRepository.count(), count -> count == 2)
                .andVerify(count -> assertThat(count).isEqualTo(2));

        assertThat(notificationService.getNotifications(null, null).notifications())
                .extracting(NotificationResponse::type, NotificationResponse::title, NotificationResponse::body)
                .containsExactly(
                        tuple(NotificationType.REFUND_COMPLETED, "사용한 포인트가 반환됐어요",
                                "예약에 사용한 4,000P를 돌려드렸어요."),
                        tuple(NotificationType.RESERVATION_CANCELED_BY_USER, "요청하신 예약이 취소되었어요",
                                "취소 내역은 내 예약에서 확인할 수 있어요."));
    }

    @Test
    void 포인트_반환_알림이_나간_예약도_환불_완료_이벤트를_받으면_입력된_금액으로_환불_알림을_만들고_다시_받아도_한_건이다(
            Scenario scenario) {
        LocalDateTime visitAt = LocalDateTime.of(2026, 12, 20, 19, 0);
        scenario.publish(new ReservationProgressEvent(12L, USER_ID, Step.CANCELED_BY_USER, "하시 스시",
                        visitAt, null, 1_000L))
                .andWaitForStateChange(() -> notificationRepository.count(), count -> count == 2)
                .andVerify(count -> assertThat(count).isEqualTo(2));
        ReservationProgressEvent refund = new ReservationProgressEvent(12L, USER_ID, Step.REFUND_COMPLETED,
                "하시 스시", visitAt, null, 0L, 3_000L);

        scenario.publish(refund)
                .andWaitForStateChange(() -> notificationRepository.count(), count -> count == 3)
                .andVerify(count -> assertThat(count).isEqualTo(3));
        scenario.publish(refund)
                .andWaitForStateChange(this::incompletePublicationCount, count -> count == 0)
                .andVerify(count -> assertThat(count).isZero());

        assertThat(notificationRepository.count()).isEqualTo(3);
        assertThat(notificationRepository.findByUserIdAndDedupKey(USER_ID, "REFUND_COMPLETED:12:CASH"))
                .hasValueSatisfying(notification -> {
                    assertThat(notification.getType()).isEqualTo(NotificationType.REFUND_COMPLETED);
                    assertThat(notification.getTitle()).isEqualTo("예약 수수료 3,000원이 환불됐어요");
                    assertThat(notification.getBody()).isEqualTo("입금하신 계좌로 보내드렸어요.");
                    assertThat(notification.getTargetId()).isEqualTo(12L);
                });
        assertThat(notificationRepository.findByUserIdAndDedupKey(USER_ID, "REFUND_COMPLETED:12"))
                .hasValueSatisfying(notification ->
                        assertThat(notification.getTitle()).isEqualTo("사용한 포인트가 반환됐어요"));
    }

    @Test
    void 리뷰_보상_지급_이벤트를_받아_포인트_지급_알림을_만든다(Scenario scenario) {
        scenario.publish(new ReviewRewardedEvent(USER_ID, 5L, 12L, 500L))
                .andWaitForStateChange(() -> notificationRepository.count(), count -> count == 1)
                .andVerify(count -> assertThat(count).isEqualTo(1));

        assertThat(notificationRepository.findByUserIdAndDedupKey(USER_ID, "POINT_REWARDED:5"))
                .hasValueSatisfying(notification -> {
                    assertThat(notification.getTitle()).isEqualTo("포인트 지급이 완료되었어요");
                    assertThat(notification.getTargetId()).isNull();
                });
    }

    @Test
    void 탈퇴한_예약자의_예약_진행_이벤트는_알림_없이_끝난다(Scenario scenario) {
        given(userPort.lockActiveUser(USER_ID)).willReturn(false);

        scenario.publish(new ReservationProgressEvent(12L, USER_ID, Step.REQUESTED, "하시 스시",
                        LocalDateTime.of(2026, 12, 20, 19, 0), null, 0L))
                .andWaitForStateChange(this::incompletePublicationCount, count -> count == 0)
                .andVerify(count -> assertThat(count).isZero());

        assertThat(notificationRepository.count()).isZero();
    }

    @Test
    void 예정된_안내는_대상_예약의_예약자에게_알림을_만들고_다시_실행해도_한_건이다() {
        ReservationReminderInfo reservation = new ReservationReminderInfo(12L, USER_ID, "하시 스시",
                LocalDateTime.of(2026, 12, 20, 19, 0), null);
        given(reservationPort.findConfirmedByVisit(any(), any())).willReturn(List.of(reservation));
        given(reservationPort.findVisitedStandardByVisit(any(), any())).willReturn(List.of(reservation));

        reminderScheduler.sendVisitReminders();
        reminderScheduler.sendVisitReminders();
        reminderScheduler.sendReviewRequests();

        assertThat(notificationService.getNotifications(null, null).notifications())
                .extracting(NotificationResponse::type, NotificationResponse::targetId)
                .containsExactly(tuple(NotificationType.REVIEW_REQUESTED, 12L),
                        tuple(NotificationType.VISIT_REMINDER, 12L));
    }

    private boolean send(NotificationType type, String title, String dedupKey, Long targetId) {
        return send(USER_ID, type, title, dedupKey, targetId);
    }

    private boolean send(Long userId, NotificationType type, String title, String dedupKey, Long targetId) {
        return notificationService.send(userId,
                new NotificationContent(type, title, title + " 본문", targetId, dedupKey));
    }

    private NoticePushRequestedEvent noticePush(boolean advertising) {
        return new NoticePushRequestedEvent(UUID.randomUUID(), 5L, "연말 이벤트", "지금 확인해 보세요", advertising,
                Instant.now());
    }

    private Integer noticePushCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification_notice_push", Integer.class);
    }

    private void insertDevice(Long userId, String pushToken, boolean pushEnabled) {
        insertDevice(userId, pushToken, pushEnabled, LocalDateTime.now());
    }

    private void insertDevice(Long userId, String pushToken, boolean pushEnabled, LocalDateTime updatedAt) {
        String installationId = "44444444-4444-4444-8444-%012d".formatted(deviceSequence.incrementAndGet());
        jdbcTemplate.update("""
                INSERT INTO notification_device
                    (installation_id, user_id, platform, push_token, push_enabled, marketing_consent,
                     created_at, updated_at)
                VALUES (?, ?, 'ANDROID', ?, ?, FALSE, ?, ?)
                """, installationId, userId, pushToken, pushEnabled, updatedAt, updatedAt);
    }

    private List<String> pushTokens() {
        return jdbcTemplate.queryForList("SELECT push_token FROM notification_device", String.class);
    }

    private Integer pushSentCount() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification WHERE push_sent_at IS NOT NULL", Integer.class);
    }

    private void awaitNoIncompletePublications() {
        Awaitility.await().atMost(WAIT).untilAsserted(() -> assertThat(incompletePublicationCount()).isZero());
    }

    private Integer incompletePublicationCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM event_publication", Integer.class);
    }

    /** 모든 작업을 동시에 출발시키고, 실패한 작업의 예외를 모아 돌려준다. */
    private List<Throwable> runConcurrently(int tasks, Runnable task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(tasks);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = new CopyOnWriteArrayList<>();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < tasks; index++) {
                futures.add(executor.submit(() -> {
                    try {
                        start.await();
                        task.run();
                    } catch (Throwable e) {
                        failures.add(e);
                    }
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
        return failures;
    }
}
