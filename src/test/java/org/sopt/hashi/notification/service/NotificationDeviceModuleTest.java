package org.sopt.hashi.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AppDeviceLoggedOutEvent;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.AppSessionPort.AppSession;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.auth.UserLoggedOutEvent;
import org.sopt.hashi.auth.internal.LogoutEventPublisher;
import org.sopt.hashi.notification.code.NotificationErrorCode;
import org.sopt.hashi.notification.domain.NotificationDevice;
import org.sopt.hashi.notification.domain.NotificationDeviceRepository;
import org.sopt.hashi.notification.domain.NotificationPlatform;
import org.sopt.hashi.notification.dto.NotificationSettingsResponse;
import org.sopt.hashi.notification.dto.RegisterNotificationDeviceRequest;
import org.sopt.hashi.notification.dto.UpdateNotificationSettingsRequest;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.reservation.ReservationPort;
import org.sopt.hashi.review.ReviewPort;
import org.sopt.hashi.user.UserPort;
import org.sopt.hashi.user.UserWithdrawnEvent;
import org.sopt.testsupport.MySqlLockWaits;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.modulith.test.Scenario;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * notification 모듈만 부트스트랩해 기기 등록·설정 변경과 탈퇴 이벤트 처리를 실제 MySQL(Flyway migration,
 * {@code INSERT IGNORE}, unique 제약)에서 검증한다(testing.md §2·§3).
 */
@Testcontainers(disabledWithoutDocker = true)
@ApplicationModuleTest
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "kakao.client-id=test-client-id",
        "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SharedMySql
class NotificationDeviceModuleTest {

    private static final Long USER_ID = 7L;
    private static final String PHONE = "11111111-1111-4111-8111-111111111111";
    private static final String TABLET = "22222222-2222-4222-8222-222222222222";

    @Autowired
    private NotificationDeviceService deviceService;

    @Autowired
    private NotificationDeviceRepository deviceRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private LogoutEventPublisher logoutEventPublisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private MySqlLockWaits lockWaits;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private AppSessionPort appSessions;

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

    /** 모듈 테스트는 base 패키지의 config를 싣지 않아, 서비스가 쓰는 japanClock을 직접 제공한다. */
    @TestConfiguration
    static class ClockConfig {

        @Bean("japanClock")
        Clock japanClock() {
            return Clock.system(ZoneId.of("Asia/Tokyo"));
        }
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM event_publication");
        jdbcTemplate.update("DELETE FROM notification_device");
        asAnonymous();
    }

    @Test
    void 처음_등록한_기기는_전체_알림이_켜지고_광고성_수신에는_동의하지_않은_상태다() {
        NotificationSettingsResponse response = deviceService.register(PHONE, registration("token-a", null));

        assertThat(response.pushEnabled()).isTrue();
        assertThat(response.marketingConsent()).isFalse();
        assertThat(response.marketingConsentChangedAt()).isNull();
        assertThat(device(PHONE).getPushToken()).isEqualTo("token-a");
        assertThat(device(PHONE).getUserId()).isNull();
    }

    @Test
    void 최초_안내에서_동의한_광고성_수신은_푸시_토큰이_없어도_저장한다() {
        NotificationSettingsResponse response = deviceService.register(PHONE, registration(null, true));

        assertThat(response.marketingConsent()).isTrue();
        assertThat(response.marketingConsentChangedAt()).isNotNull();
        assertThat(device(PHONE).getPushToken()).isNull();
    }

    @Test
    void 같은_기기를_다시_등록해도_행은_하나이고_바꾼_설정을_초기화하지_않는다() {
        deviceService.register(PHONE, registration("token-a", null));
        deviceService.updateSettings(PHONE, new UpdateNotificationSettingsRequest(false, true));

        NotificationSettingsResponse response = deviceService.register(PHONE, registration("token-b", null));

        assertThat(deviceRepository.count()).isEqualTo(1);
        assertThat(response.pushEnabled()).isFalse();
        assertThat(response.marketingConsent()).isTrue();
        assertThat(device(PHONE).getPushToken()).isEqualTo("token-b");
    }

    @Test
    void 전체_알림과_광고성_수신_동의는_서로_독립적으로_바뀐다() {
        deviceService.register(PHONE, registration("token-a", true));

        NotificationSettingsResponse pushOff =
                deviceService.updateSettings(PHONE, new UpdateNotificationSettingsRequest(false, true));
        NotificationSettingsResponse consentOff =
                deviceService.updateSettings(PHONE, new UpdateNotificationSettingsRequest(false, false));

        assertThat(pushOff.pushEnabled()).isFalse();
        assertThat(pushOff.marketingConsent()).isTrue();
        assertThat(consentOff.pushEnabled()).isFalse();
        assertThat(consentOff.marketingConsent()).isFalse();
        assertThat(deviceService.getSettings(PHONE)).isEqualTo(consentOff);
    }

    @Test
    void 전체_알림만_바꾸려고_기존_동의_값을_다시_보내도_광고성_수신_동의_시각은_그대로다() {
        NotificationSettingsResponse registered = deviceService.register(PHONE, registration("token-a", true));

        NotificationSettingsResponse pushOff =
                deviceService.updateSettings(PHONE, new UpdateNotificationSettingsRequest(false, true));

        assertThat(pushOff.pushEnabled()).isFalse();
        assertThat(pushOff.marketingConsentChangedAt()).isEqualTo(registered.marketingConsentChangedAt());
    }

    @Test
    void 같은_계정으로_로그인한_기기라도_설정은_기기별로_따로_유지한다() {
        asUser(USER_ID);
        deviceService.register(PHONE, registration("token-a", null));
        deviceService.register(TABLET, registration("token-b", null));

        deviceService.updateSettings(PHONE, new UpdateNotificationSettingsRequest(false, true));

        assertThat(device(PHONE).getUserId()).isEqualTo(USER_ID);
        assertThat(device(TABLET).getUserId()).isEqualTo(USER_ID);
        assertThat(deviceService.getSettings(PHONE).pushEnabled()).isFalse();
        assertThat(deviceService.getSettings(TABLET).pushEnabled()).isTrue();
        assertThat(deviceService.getSettings(TABLET).marketingConsent()).isFalse();
    }

    @Test
    void 비로그인_상태에서_바꾼_설정은_같은_기기에서_로그인한_뒤에도_유지한다() {
        deviceService.register(PHONE, registration("token-a", null));
        deviceService.updateSettings(PHONE, new UpdateNotificationSettingsRequest(false, true));

        asUser(USER_ID);
        NotificationSettingsResponse afterLogin = deviceService.register(PHONE, registration("token-a", null));

        assertThat(device(PHONE).getUserId()).isEqualTo(USER_ID);
        assertThat(afterLogin.pushEnabled()).isFalse();
        assertThat(afterLogin.marketingConsent()).isTrue();
    }

    @Test
    void 비로그인으로_다시_등록해도_기존_사용자_연결을_끊지_않는다() {
        asUser(USER_ID);
        deviceService.register(PHONE, registration("token-a", null));

        asAnonymous();
        deviceService.register(PHONE, registration("token-b", null));

        assertThat(device(PHONE).getUserId()).isEqualTo(USER_ID);
        assertThat(device(PHONE).getPushToken()).isEqualTo("token-a");
    }

    @Test
    void 로그아웃_이벤트를_받아_그_기기의_연결만_끊고_설정과_다른_기기는_유지한다(Scenario scenario) {
        asUser(USER_ID);
        deviceService.register(PHONE, registration("token-a", true));
        deviceService.register(TABLET, registration("token-b", null));

        scenario.publish(new UserLoggedOutEvent(USER_ID, PHONE))
                .andWaitForStateChange(() -> device(PHONE).getUserId() == null, unlinked -> unlinked)
                .andVerify(unlinked -> assertThat(unlinked).isTrue());
        scenario.publish(new UserLoggedOutEvent(USER_ID, PHONE))
                .andWaitForStateChange(this::incompletePublicationCount, count -> count == 0)
                .andVerify(count -> assertThat(count).isZero());

        assertThat(device(PHONE).getUserId()).isNull();
        assertThat(deviceService.getSettings(PHONE).marketingConsent()).isTrue();
        assertThat(device(TABLET).getUserId()).isEqualTo(USER_ID);
    }

    @Test
    void 로그아웃_발행기로_낸_이벤트가_실제_트랜잭션과_리스너를_거쳐_기기_연결을_끊는다() {
        asUser(USER_ID);
        deviceService.register(PHONE, registration("token-a", null));

        // auth가 로그아웃 때 호출하는 실제 빈 — 발행 트랜잭션이 없으면 리스너가 실행되지 않는다
        logoutEventPublisher.publish(USER_ID, PHONE);

        Awaitility.await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(device(PHONE).getUserId()).isNull());
        Awaitility.await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(incompletePublicationCount()).isZero());
    }

    @Test
    void 앱_로그아웃_이벤트는_기기_연결을_즉시_해제하고_반복돼도_새_로그인_연결을_유지한다() {
        AppSession first = new AppSession(USER_ID, "c4440402-e5bf-4d5a-b620-4fbf7bb92ec9");
        AppSession second = new AppSession(USER_ID, "9baf6861-429f-4246-a5d5-f76b3433504f");
        asUser(USER_ID);
        given(appSessions.currentAppSession()).willReturn(Optional.of(first));
        given(appSessions.isActive(first)).willReturn(true);
        var logout = new AppDeviceLoggedOutEvent(USER_ID, UUID.fromString(PHONE), first.sid());
        deviceService.register(PHONE, registration("token-a", true));
        assertThat(device(PHONE).getAppSessionId()).isEqualTo(first.sid());
        var registeredAt = device(PHONE).getUpdatedAt();

        events.publishEvent(logout);
        events.publishEvent(logout);

        assertThat(device(PHONE).getUserId()).isNull();
        assertThat(device(PHONE).getAppSessionId()).isNull();
        assertThat(device(PHONE).isMarketingConsent()).isTrue();
        assertThat(device(PHONE).getPushToken()).isEqualTo("token-a");
        assertThat(device(PHONE).getUpdatedAt()).isEqualTo(registeredAt);

        given(appSessions.currentAppSession()).willReturn(Optional.of(second));
        given(appSessions.isActive(second)).willReturn(true);
        deviceService.register(PHONE, registration("token-a", null));
        events.publishEvent(logout);

        assertThat(device(PHONE).getUserId()).isEqualTo(USER_ID);
        assertThat(device(PHONE).getAppSessionId()).isEqualTo(second.sid());
    }

    @Test
    void 기기_행을_기다리는_동안_종료된_앱_세션은_회원_연결과_푸시_토큰을_바꾸지_않는다() throws Exception {
        AppSession current = new AppSession(8L, "9baf6861-429f-4246-a5d5-f76b3433504f");
        asUser(8L);
        given(appSessions.currentAppSession()).willReturn(Optional.of(current));
        given(appSessions.isActive(current)).willReturn(true);
        deviceService.register(PHONE, registration("token-a", null));
        deviceService.register(TABLET, registration("token-b", null));
        long deviceId = device(PHONE).getId();
        AppSession session = new AppSession(USER_ID, "c4440402-e5bf-4d5a-b620-4fbf7bb92ec9");
        asUser(USER_ID);
        given(appSessions.currentAppSession()).willReturn(Optional.of(session));
        given(appSessions.isActive(session)).willReturn(true);

        try (ExecutorService executor = Executors.newSingleThreadExecutor();
             Connection blocker = jdbcTemplate.getDataSource().getConnection();
             PreparedStatement lock = blocker.prepareStatement(
                     "SELECT id FROM notification_device WHERE id = ? FOR UPDATE")) {
            blocker.setAutoCommit(false);
            lock.setLong(1, deviceId);
            try (ResultSet rows = lock.executeQuery()) {
                assertThat(rows.next()).isTrue();
            }

            Future<NotificationSettingsResponse> registering = executor.submit(() ->
                    deviceService.register(PHONE, registration("token-b", null)));
            try {
                lockWaits.awaitOn("notification_device");
                given(appSessions.isActive(session)).willReturn(false);
            } finally {
                blocker.commit();
            }
            registering.get(20, TimeUnit.SECONDS);
        }

        assertThat(device(PHONE).getUserId()).isEqualTo(current.userId());
        assertThat(device(PHONE).getAppSessionId()).isEqualTo(current.sid());
        assertThat(device(PHONE).getPushToken()).isEqualTo("token-a");
        assertThat(device(TABLET).getPushToken()).isEqualTo("token-b");
    }

    // 락 경합은 타이밍에 따라 드러나 한 번으로는 놓친다
    @RepeatedTest(20)
    void 같은_기기의_등록_요청이_동시에_와도_행은_하나만_생기고_모두_성공한다() throws Exception {
        List<Throwable> failures = runConcurrently(8, index ->
                deviceService.register(PHONE, registration("token-a", null)));

        assertThat(failures).isEmpty();
        assertThat(deviceRepository.count()).isEqualTo(1);
        assertThat(device(PHONE).getPushToken()).isEqualTo("token-a");
    }

    @RepeatedTest(20)
    void 등록된_기기가_서로_다른_토큰으로_동시에_다시_등록해도_데드락_없이_모두_성공한다() throws Exception {
        deviceService.register(PHONE, registration("token-old", null));

        // 요청마다 토큰이 달라 모두가 같은 행을 UPDATE한다
        int requests = 16;
        List<Throwable> failures = runConcurrently(requests, index ->
                deviceService.register(PHONE, registration("token-" + index, null)));

        assertThat(failures).isEmpty();
        assertThat(deviceRepository.count()).isEqualTo(1);
        assertThat(device(PHONE).getPushToken()).startsWith("token-").isNotEqualTo("token-old");
    }

    @RepeatedTest(20)
    void 여러_기기가_새_푸시_토큰을_동시에_등록해도_데드락_없이_모두_성공한다() throws Exception {
        int devices = 16;
        List<Throwable> failures = runConcurrently(devices, index ->
                deviceService.register(installationId(index), registration("token-" + index, null)));

        assertThat(failures).isEmpty();
        assertThat(deviceRepository.count()).isEqualTo(devices);
        for (int index = 0; index < devices; index++) {
            assertThat(device(installationId(index)).getPushToken()).isEqualTo("token-" + index);
        }
    }

    @RepeatedTest(20)
    void 두_기기가_같은_푸시_토큰을_동시에_등록해도_데드락_없이_모두_성공한다() throws Exception {
        deviceService.register(PHONE, registration("token-shared", null));
        deviceService.register(TABLET, registration("token-other", null));

        List<Throwable> failures = runConcurrently(16, index ->
                deviceService.register(index % 2 == 0 ? PHONE : TABLET, registration("token-shared", null)));

        assertThat(failures).isEmpty();
        assertThat(deviceRepository.findIdsByPushToken("token-shared")).hasSize(1);
    }

    @RepeatedTest(20)
    void 요청_단위_EntityManager가_묶인_웹_요청에서도_동시_등록이_커넥션을_겹쳐_쥐지_않는다() throws Exception {
        deviceService.register(TABLET, registration("token-shared", null));

        // 실제 HTTP 요청은 open-in-view가 스레드에 EntityManager를 묶어 둔 채 서비스를 부른다.
        // 요청 수가 커넥션 풀보다 많아, 한 요청이 커넥션을 둘 쥐면 풀이 말라 서로를 기다린다
        List<Throwable> failures = runConcurrently(16, index -> {
            EntityManager entityManager = entityManagerFactory.createEntityManager();
            TransactionSynchronizationManager.bindResource(
                    entityManagerFactory, new EntityManagerHolder(entityManager));
            try {
                deviceService.register(index % 2 == 0 ? PHONE : installationId(index),
                        registration(index % 4 == 0 ? "token-shared" : "token-" + index, null));
                deviceService.updateSettings(index % 2 == 0 ? PHONE : installationId(index),
                        new UpdateNotificationSettingsRequest(true, index % 3 == 0));
            } finally {
                TransactionSynchronizationManager.unbindResource(entityManagerFactory);
                entityManager.close();
            }
        });

        assertThat(failures).isEmpty();
        assertThat(deviceRepository.count()).isEqualTo(10);
    }

    @RepeatedTest(20)
    void 같은_기기의_등록과_설정_변경과_로그아웃과_탈퇴_처리가_겹쳐도_데드락_없이_모두_성공한다() throws Exception {
        asUser(USER_ID);
        deviceService.register(PHONE, registration("token-a", null));

        List<Throwable> failures = runConcurrently(16, index -> {
            switch (index % 4) {
                case 0 -> deviceService.register(PHONE, registration("token-" + index, null));
                case 1 -> deviceService.updateSettings(PHONE,
                        new UpdateNotificationSettingsRequest(index % 8 == 1, index % 8 == 5));
                case 2 -> deviceService.unlinkLoggedOutUser(USER_ID, PHONE, null);
                default -> deviceService.unlinkWithdrawnUser(USER_ID);
            }
        });

        assertThat(failures).isEmpty();
    }

    @Test
    void 토큰만_갱신하는_등록은_그_사이_바뀐_설정을_옛_값으로_되돌리지_않는다() {
        deviceService.register(PHONE, registration("token-a", null));

        // 등록이 기기를 읽은 뒤 커밋하기 전에 설정 변경이 먼저 커밋된 상황 — 등록은 토큰 컬럼만 써야 한다
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            NotificationDevice stale = device(PHONE);
            runInNewTransaction(() -> jdbcTemplate.update(
                    "UPDATE notification_device SET push_enabled = FALSE WHERE installation_id = ?", PHONE));
            stale.registerPushToken("token-b", deviceRepository.currentDatabaseTime());
        });

        assertThat(device(PHONE).getPushToken()).isEqualTo("token-b");
        assertThat(device(PHONE).isPushEnabled()).isFalse();
    }

    @Test
    void 인증을_통과했어도_이미_탈퇴한_회원이면_기기에_연결하지_않는다() {
        asUser(USER_ID);
        given(userPort.lockActiveUser(USER_ID)).willReturn(false);

        deviceService.register(PHONE, registration("token-a", null));

        assertThat(device(PHONE).getUserId()).isNull();
        assertThat(device(PHONE).getPushToken()).isEqualTo("token-a");
    }

    @Test
    void 다른_회원의_기기나_잘못된_설치_ID로_온_로그아웃은_연결을_건드리지_않는다() {
        asUser(USER_ID);
        deviceService.register(PHONE, registration("token-a", null));

        deviceService.unlinkLoggedOutUser(8L, PHONE, null);
        deviceService.unlinkLoggedOutUser(USER_ID, "not-a-uuid", null);
        deviceService.unlinkLoggedOutUser(USER_ID, TABLET, null);

        assertThat(device(PHONE).getUserId()).isEqualTo(USER_ID);
        assertThat(deviceRepository.count()).isEqualTo(1);
    }

    @Test
    void 다른_기기에_등록돼_있던_푸시_토큰은_새로_등록한_기기로_옮긴다() {
        deviceService.register(PHONE, registration("token-a", null));

        deviceService.register(TABLET, registration("token-a", null));

        assertThat(device(PHONE).getPushToken()).isNull();
        assertThat(device(TABLET).getPushToken()).isEqualTo("token-a");
    }

    @Test
    void 등록하지_않은_기기의_설정은_조회하거나_바꿀_수_없다() {
        assertThatThrownBy(() -> deviceService.getSettings(PHONE))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(NotificationErrorCode.DEVICE_NOT_FOUND);
        assertThatThrownBy(() ->
                deviceService.updateSettings(PHONE, new UpdateNotificationSettingsRequest(false, false)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(NotificationErrorCode.DEVICE_NOT_FOUND);
    }

    @Test
    void 설치_ID가_없거나_UUID_v4_형식이_아니면_거부한다() {
        for (String invalid : new String[] {null, "", "not-a-uuid", "1-1-1-1-1",
                "00000000-0000-0000-0000-000000000000", "11111111-1111-1111-8111-111111111111"}) {
            assertThatThrownBy(() -> deviceService.register(invalid, registration("token-a", null)))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(NotificationErrorCode.INVALID_INSTALLATION_ID);
        }
        assertThat(deviceRepository.count()).isZero();
    }

    @Test
    void 탈퇴_이벤트를_받아_그_회원의_기기_연결을_끊고_같은_이벤트를_다시_받아도_결과가_같다(Scenario scenario) {
        asUser(USER_ID);
        deviceService.register(PHONE, registration("token-a", true));
        asUser(8L);
        deviceService.register(TABLET, registration("token-b", null));

        scenario.publish(new UserWithdrawnEvent(USER_ID))
                .andWaitForStateChange(() -> device(PHONE).getUserId() == null, unlinked -> unlinked)
                .andVerify(unlinked -> assertThat(unlinked).isTrue());
        scenario.publish(new UserWithdrawnEvent(USER_ID))
                .andWaitForStateChange(this::incompletePublicationCount, count -> count == 0)
                .andVerify(count -> assertThat(count).isZero());

        assertThat(device(PHONE).getUserId()).isNull();
        assertThat(device(PHONE).isMarketingConsent()).isTrue();
        assertThat(device(TABLET).getUserId()).isEqualTo(8L);
    }

    private RegisterNotificationDeviceRequest registration(String pushToken, Boolean marketingConsent) {
        return new RegisterNotificationDeviceRequest(NotificationPlatform.ANDROID, pushToken, marketingConsent);
    }

    private NotificationDevice device(String installationId) {
        return deviceRepository.findByInstallationId(UUID.fromString(installationId)).orElseThrow();
    }

    private static String installationId(int index) {
        return "33333333-3333-4333-8333-%012d".formatted(index);
    }

    /** 모든 작업을 동시에 출발시키고, 실패한 작업의 예외를 모아 돌려준다. */
    private List<Throwable> runConcurrently(int tasks, IntConsumer task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(tasks);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = new CopyOnWriteArrayList<>();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < tasks; index++) {
                int taskIndex = index;
                futures.add(executor.submit(() -> {
                    try {
                        start.await();
                        task.accept(taskIndex);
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

    private void runInNewTransaction(Runnable action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> action.run());
    }

    private void asUser(Long userId) {
        given(currentUserProvider.isAuthenticatedUser()).willReturn(true);
        given(currentUserProvider.currentUserId()).willReturn(userId);
        given(userPort.lockActiveUser(userId)).willReturn(true);
    }

    private void asAnonymous() {
        given(currentUserProvider.isAuthenticatedUser()).willReturn(false);
    }

    private Integer incompletePublicationCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM event_publication", Integer.class);
    }
}
