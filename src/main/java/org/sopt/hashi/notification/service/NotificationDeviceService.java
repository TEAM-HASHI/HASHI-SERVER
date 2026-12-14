package org.sopt.hashi.notification.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.notification.code.NotificationErrorCode;
import org.sopt.hashi.notification.domain.NotificationDevice;
import org.sopt.hashi.notification.domain.NotificationDeviceRepository;
import org.sopt.hashi.notification.dto.NotificationSettingsResponse;
import org.sopt.hashi.notification.dto.RegisterNotificationDeviceRequest;
import org.sopt.hashi.notification.dto.UpdateNotificationSettingsRequest;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.UserPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 기기별 알림 수신 상태의 등록·조회·변경. 로그인 여부와 무관하게 쓰는 기능이라 요청 주체를 설치 ID로 식별하고,
 * 로그인 사용자는 {@link CurrentUserProvider}로 확인해 기기에 연결한다.
 *
 * <p>설치 ID는 클라이언트가 보내는 값이라 서버가 소유를 검증할 수 없다. 추측 불가능한 UUID만 받고,
 * 로그·응답에 남기지 않는다.
 */
@Slf4j
@Service
public class NotificationDeviceService {

    /**
     * 무작위로 생성한 UUID v4만 받는다. 설치 ID가 기기 설정에 접근하는 유일한 식별자라 추측할 수 없어야 하고,
     * 클라이언트 버그로 nil UUID 같은 고정값이 오면 여러 기기가 한 행을 공유하게 된다.
     * ({@link UUID#fromString}은 자릿수가 모자란 값도 받아들여 형식 검사에 쓸 수 없다.)
     */
    private static final Pattern INSTALLATION_ID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$");

    private static final int CREATE_MAX_ATTEMPTS = 3;

    private final NotificationDeviceRepository deviceRepository;
    private final CurrentUserProvider currentUserProvider;
    private final AppSessionPort appSessions;
    private final UserPort userPort;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public NotificationDeviceService(NotificationDeviceRepository deviceRepository,
                                     CurrentUserProvider currentUserProvider,
                                     AppSessionPort appSessions,
                                     UserPort userPort,
                                     @Qualifier("japanClock") Clock clock,
                                     PlatformTransactionManager transactionManager) {
        this.deviceRepository = deviceRepository;
        this.currentUserProvider = currentUserProvider;
        this.appSessions = appSessions;
        this.userPort = userPort;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * 기기를 등록하거나 최신 정보로 갱신한다. 처음 보는 설치 ID면 전체 알림 ON·광고성 동의 OFF로 만든다.
     *
     * <p>로그인 상태로 호출하면 기기를 그 사용자에 연결한다. 비로그인 호출은 기존 연결을 건드리지 않는다 —
     * 만료된 액세스 토큰도 이 공개 경로에서는 비로그인으로 보이므로, 그때마다 연결을 끊으면 로그인한 기기가
     * 예약 알림을 놓친다. 연결은 로그아웃이나 탈퇴로 해제한다.
     *
     * <p>행 생성과 기기 갱신을 따로 커밋한다. 토큰이 실제로 등록된 뒤에만 다른 기기의 이전 토큰을 정리한다.
     * 정리 중 더 최근에 등록한 기기는 보존하며, 각 트랜잭션은 기기 행 하나만 잠근다.
     */
    public NotificationSettingsResponse register(String rawInstallationId,
                                                 RegisterNotificationDeviceRequest request) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("기기 등록은 트랜잭션 밖에서 호출해야 한다");
        }
        UUID installationId = parseInstallationId(rawInstallationId);
        LocalDateTime now = now();
        boolean created = createIfAbsent(installationId, request, now);
        Registration registration = transaction.execute(status -> applyRegistration(installationId, request, now, created));
        if (registration.token() != null) {
            clearOlderPushTokens(registration.token());
        }
        return registration.settings();
    }

    private void clearOlderPushTokens(PushTokenRegistration registration) {
        var owners = deviceRepository.findPushTokenOwners(registration.token());
        if (owners.isEmpty()) {
            return;
        }
        var newest = owners.getFirst();
        PushTokenRegistration cutoff = registration;
        if (newest.getRegisteredAt() != null && registration.precedes(newest.getRegisteredAt(), newest.getId())) {
            cutoff = new PushTokenRegistration(newest.getId(), registration.token(), newest.getRegisteredAt());
        }
        for (var owner : owners) {
            if (!owner.getId().equals(cutoff.deviceId())) {
                deviceRepository.clearOlderPushToken(owner.getId(), cutoff.token(), cutoff.registeredAt(), cutoff.deviceId());
            }
        }
    }

    /**
     * 앱을 켤 때마다 오는 재등록이 대부분이라 행이 이미 있으면 INSERT를 건너뛴다. 처음 등록하는 요청이 겹치면
     * unique 인덱스의 중복 검사 락끼리 데드락이 날 수 있는데, 문장 하나짜리 트랜잭션이라 그대로 다시 실행해도
     * 안전하다 — 다시 시도할 때는 먼저 성공한 요청의 행이 있어 중복으로 끝난다.
     */
    private boolean createIfAbsent(UUID installationId, RegisterNotificationDeviceRequest request,
                                   LocalDateTime now) {
        if (deviceRepository.existsByInstallationId(installationId)) {
            return false;
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return deviceRepository.insertIfAbsent(
                        installationId.toString(), request.platform().name(),
                        NotificationDevice.DEFAULT_PUSH_ENABLED, NotificationDevice.DEFAULT_MARKETING_CONSENT,
                        now) > 0;
            } catch (PessimisticLockingFailureException e) {
                if (attempt == CREATE_MAX_ATTEMPTS) {
                    throw e;
                }
            }
        }
    }

    private Registration applyRegistration(UUID installationId, RegisterNotificationDeviceRequest request,
                                           LocalDateTime now, boolean created) {
        var appSession = appSessions.currentAppSession().orElse(null);
        Long userId = appSession != null ? appSession.userId()
                : currentUserProvider.isAuthenticatedUser() ? currentUserProvider.currentUserId() : null;
        // 회원 행 다음에 기기 행을 잠근다. 앱 세션 확인은 로그아웃과 같은 기기 락으로 순서를 맞춘다.
        boolean activeUser = userId != null && userPort.lockActiveUser(userId);
        NotificationDevice device = findDeviceForUpdate(installationId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.DEVICE_NOT_FOUND));
        if (appSession != null && (!activeUser || !appSessions.isActive(appSession))) {
            return new Registration(NotificationSettingsResponse.from(device), null);
        }

        device.changePlatform(request.platform());
        if (request.marketingConsent() != null) {
            device.changeMarketingConsent(request.marketingConsent(), now);
        }
        if (activeUser && (appSession != null || !userId.equals(device.getUserId()))) {
            device.linkUser(userId, appSession == null ? null : appSession.sid());
        }

        String token = activeUser || device.getUserId() == null ? request.pushToken() : null;
        PushTokenRegistration pushToken = null;
        if (token != null) {
            LocalDateTime registeredAt = deviceRepository.currentDatabaseTime();
            device.registerPushToken(token, registeredAt);
            pushToken = new PushTokenRegistration(device.getId(), token, registeredAt);
        }
        if (created) {
            log.info("알림 기기 등록. deviceId={}, platform={}", device.getId(), device.getPlatform());
        }
        return new Registration(NotificationSettingsResponse.from(device), pushToken);
    }

    private record Registration(NotificationSettingsResponse settings, PushTokenRegistration token) { }

    private record PushTokenRegistration(Long deviceId, String token, LocalDateTime registeredAt) {
        private boolean precedes(LocalDateTime otherTime, Long otherDeviceId) {
            int order = registeredAt.compareTo(otherTime);
            return order < 0 || (order == 0 && deviceId < otherDeviceId);
        }
    }

    @Transactional(readOnly = true)
    public NotificationSettingsResponse getSettings(String rawInstallationId) {
        return NotificationSettingsResponse.from(findDevice(parseInstallationId(rawInstallationId)));
    }

    /**
     * 두 설정을 요청 값으로 맞춘다. 광고성 수신 동의의 변경 시각은 값이 실제로 바뀔 때만 기록하므로,
     * 전체 알림만 바꾸려고 기존 동의 값을 그대로 다시 보내도 동의 시점이 밀리지 않는다.
     */
    @Transactional
    public NotificationSettingsResponse updateSettings(String rawInstallationId,
                                                       UpdateNotificationSettingsRequest request) {
        NotificationDevice device = findDevice(parseInstallationId(rawInstallationId));
        device.changePushEnabled(request.pushEnabled());
        device.changeMarketingConsent(request.marketingConsent(), now());
        // 광고성 수신 동의·철회는 처리 근거를 남겨야 하는 변경이라 결과 상태를 기록한다.
        log.info("알림 설정 변경. deviceId={}, pushEnabled={}, marketingConsent={}",
                device.getId(), device.isPushEnabled(), device.isMarketingConsent());
        return NotificationSettingsResponse.from(device);
    }

    @Transactional
    public void unlinkLoggedOutApp(Long userId, UUID installationId, String appSessionId) {
        unlinkDevice(installationId, userId, appSessionId);
    }

    @Transactional
    public void unlinkLoggedOutUser(Long userId, String rawInstallationId, String appSessionId) {
        UUID installationId = installationIdOrNull(rawInstallationId);
        if (installationId != null) {
            unlinkDevice(installationId, userId, appSessionId);
        }
    }

    private void unlinkDevice(UUID installationId, Long userId, String appSessionId) {
        findDeviceForUpdate(installationId)
                .filter(device -> device.isLinkedTo(userId, appSessionId))
                .ifPresent(device -> deviceRepository.unlinkUser(device.getId(), userId));
    }

    private Optional<NotificationDevice> findDeviceForUpdate(UUID installationId) {
        return deviceRepository.findIdByInstallationId(installationId).flatMap(deviceRepository::findByIdForUpdate);
    }

    /** 탈퇴한 회원의 모든 기기에서 연결을 끊는다. 다시 실행해도 결과가 같다(멱등). */
    @Transactional
    public void unlinkWithdrawnUser(Long userId) {
        int unlinked = 0;
        for (Long deviceId : deviceRepository.findIdsByUserId(userId)) {
            unlinked += deviceRepository.unlinkUser(deviceId, userId);
        }
        if (unlinked > 0) {
            log.info("탈퇴 회원 알림 기기 연결 해제. userId={}, devices={}", userId, unlinked);
        }
    }

    /** DB 컬럼(DATETIME(6)) 정밀도에 맞춘다 — 변경 직후 응답과 이후 조회 응답의 시각이 같아야 한다. */
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private NotificationDevice findDevice(UUID installationId) {
        return deviceRepository.findByInstallationId(installationId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.DEVICE_NOT_FOUND));
    }

    private UUID parseInstallationId(String rawInstallationId) {
        UUID installationId = installationIdOrNull(rawInstallationId);
        if (installationId == null) {
            throw new BusinessException(NotificationErrorCode.INVALID_INSTALLATION_ID);
        }
        return installationId;
    }

    private UUID installationIdOrNull(String rawInstallationId) {
        return rawInstallationId != null && INSTALLATION_ID_PATTERN.matcher(rawInstallationId).matches()
                ? UUID.fromString(rawInstallationId) : null;
    }
}
