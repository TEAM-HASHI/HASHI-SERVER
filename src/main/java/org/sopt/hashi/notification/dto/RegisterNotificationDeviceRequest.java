package org.sopt.hashi.notification.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.sopt.hashi.notification.domain.NotificationPlatform;

/**
 * 기기 등록·갱신 요청. 앱 실행·로그인·푸시 토큰 변경 때마다 같은 요청을 다시 보내도 된다.
 *
 * @param platform         기기 OS
 * @param pushToken        푸시 토큰. 알림 권한이 없어 토큰을 받지 못했으면 생략한다(생략 시 기존 값 유지)
 * @param marketingConsent 광고성 정보 수신 동의. 최초 안내에서 "받을게요"를 고른 경우에만 체크 상태를 보내고,
 *                         그 외에는 생략한다(생략 시 기존 값 유지)
 */
public record RegisterNotificationDeviceRequest(
        @NotNull(message = "기기 OS는 필수입니다") NotificationPlatform platform,
        @Size(min = 1, max = 512, message = "푸시 토큰은 1자 이상 512자 이하여야 합니다")
        @Pattern(regexp = "^[\\x21-\\x7E]*$", message = "푸시 토큰은 공백 없는 ASCII 문자여야 합니다")
        String pushToken,
        Boolean marketingConsent) {
}
