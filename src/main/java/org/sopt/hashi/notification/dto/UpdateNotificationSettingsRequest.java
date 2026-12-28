package org.sopt.hashi.notification.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 알림 설정 변경 요청. 설정 화면의 현재 상태를 통째로 보낸다 — 두 값은 서로 독립적이라 전체 알림이 꺼져 있어도
 * 광고성 수신 동의를 켜 둘 수 있다.
 *
 * @param pushEnabled      앱 내 전체 알림
 * @param marketingConsent 광고성 정보 수신 동의
 */
public record UpdateNotificationSettingsRequest(
        @NotNull(message = "전체 알림 여부는 필수입니다") Boolean pushEnabled,
        @NotNull(message = "광고성 정보 수신 동의 여부는 필수입니다") Boolean marketingConsent) {
}
