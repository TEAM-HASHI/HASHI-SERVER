package org.sopt.hashi.notification.dto;

import java.time.LocalDateTime;
import org.sopt.hashi.notification.domain.NotificationDevice;

/**
 * 기기의 알림 수신 설정 응답. 휴대폰 OS의 알림 권한은 서버가 알 수 없어 포함하지 않는다(클라이언트가 직접 확인).
 *
 * @param pushEnabled               앱 내 전체 알림
 * @param marketingConsent          광고성 정보 수신 동의
 * @param marketingConsentChangedAt 광고성 수신 동의·철회가 마지막으로 바뀐 시각. 한 번도 바꾸지 않았으면 null
 */
public record NotificationSettingsResponse(
        boolean pushEnabled,
        boolean marketingConsent,
        LocalDateTime marketingConsentChangedAt) {

    public static NotificationSettingsResponse from(NotificationDevice device) {
        return new NotificationSettingsResponse(
                device.isPushEnabled(),
                device.isMarketingConsent(),
                device.getMarketingConsentChangedAt());
    }
}
