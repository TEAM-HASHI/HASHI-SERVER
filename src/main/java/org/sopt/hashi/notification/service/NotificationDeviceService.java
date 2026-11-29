package org.sopt.hashi.notification.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.notification.code.NotificationErrorCode;
import org.sopt.hashi.notification.domain.NotificationDevice;
import org.sopt.hashi.notification.domain.NotificationDeviceRepository;
import org.sopt.hashi.notification.dto.NotificationSettingsResponse;
import org.sopt.hashi.notification.dto.RegisterNotificationDeviceRequest;
import org.sopt.hashi.notification.dto.UpdateNotificationSettingsRequest;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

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

    private final NotificationDeviceRepository deviceRepository;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;

    public NotificationDeviceService(NotificationDeviceRepository deviceRepository,
                                     CurrentUserProvider currentUserProvider,
                                     @Qualifier("japanClock") Clock clock) {
        this.deviceRepository = deviceRepository;
        this.currentUserProvider = currentUserProvider;
        this.clock = clock;
    }

    /**
     * 기기를 등록하거나 최신 정보로 갱신한다. 처음 보는 설치 ID면 전체 알림 ON·광고성 동의 OFF로 만든다.
     *
     * <p>로그인 상태로 호출하면 기기를 그 사용자에 연결한다. 비로그인 호출은 기존 연결을 건드리지 않는다 —
     * 만료된 액세스 토큰도 이 공개 경로에서는 비로그인으로 보이므로, 그때마다 연결을 끊으면 로그인한 기기가
     * 예약 알림을 놓친다. 연결 해제는 로그아웃·탈퇴 이벤트로만 한다.
     *
     * <p>READ_COMMITTED로 실행한다. 기본 격리 수준(REPEATABLE READ)에서는 다른 기기의 같은 토큰을 지우는 UPDATE가
     * 일치하는 행이 없을 때 토큰 인덱스에 갭 락을 걸어, 새 토큰을 동시에 등록하는 두 기기가 서로를 기다리다
     * 한쪽이 데드락으로 실패한다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public NotificationSettingsResponse register(String rawInstallationId,
                                                 RegisterNotificationDeviceRequest request) {
        UUID installationId = parseInstallationId(rawInstallationId);
        LocalDateTime now = now();
        boolean created = deviceRepository.insertIfAbsent(
                installationId.toString(), request.platform().name(),
                NotificationDevice.DEFAULT_PUSH_ENABLED, NotificationDevice.DEFAULT_MARKETING_CONSENT, now) > 0;
        if (request.pushToken() != null) {
            deviceRepository.clearPushTokenFromOtherDevices(request.pushToken(), installationId);
        }

        NotificationDevice device = findDevice(installationId);
        device.changePlatform(request.platform());
        if (request.pushToken() != null) {
            device.registerPushToken(request.pushToken());
        }
        if (request.marketingConsent() != null) {
            device.changeMarketingConsent(request.marketingConsent(), now);
        }
        if (currentUserProvider.isAuthenticatedUser()) {
            device.linkUser(currentUserProvider.currentUserId());
        }
        if (created) {
            log.info("알림 기기 등록. deviceId={}, platform={}", device.getId(), device.getPlatform());
        }
        return NotificationSettingsResponse.from(device);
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

    /**
     * 로그아웃한 기기와 사용자의 연결을 끊는다 — 끊지 않으면 이전 사용자의 예약 알림이 이 기기로 계속 간다.
     * 설정 값은 기기에 속하므로 유지한다.
     *
     * <p>설치 ID는 로그아웃 요청이 보낸 검증되지 않은 값이다. 그 기기가 로그아웃한 회원에 연결돼 있을 때만 끊어,
     * 남의 설치 ID를 보내도 다른 회원의 연결은 건드리지 못하게 한다. 형식이 틀렸거나 등록되지 않은 기기면
     * 끊을 연결이 없으므로 그대로 끝낸다(다시 실행해도 결과가 같다).
     */
    @Transactional
    public void unlinkLoggedOutUser(Long userId, String rawInstallationId) {
        boolean isValid = rawInstallationId != null
                && INSTALLATION_ID_PATTERN.matcher(rawInstallationId).matches();
        if (!isValid) {
            return;
        }
        deviceRepository.findByInstallationId(UUID.fromString(rawInstallationId))
                .filter(device -> userId.equals(device.getUserId()))
                .ifPresent(NotificationDevice::unlinkUser);
    }

    /** 탈퇴한 회원의 모든 기기에서 연결을 끊는다. 다시 실행해도 결과가 같다(멱등). */
    @Transactional
    public void unlinkWithdrawnUser(Long userId) {
        int unlinked = deviceRepository.unlinkAllByUserId(userId);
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
        boolean isValid = rawInstallationId != null
                && INSTALLATION_ID_PATTERN.matcher(rawInstallationId).matches();
        if (!isValid) {
            throw new BusinessException(NotificationErrorCode.INVALID_INSTALLATION_ID);
        }
        return UUID.fromString(rawInstallationId);
    }
}
