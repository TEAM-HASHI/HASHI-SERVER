package org.sopt.hashi.notification.internal.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.notification.domain.NotificationType;

/**
 * 실제 FCM을 호출해 서비스 계정 키와 프로젝트 설정을 확인한다. 일반 빌드에서는 제외되고 {@code pushLiveTest} 태스크로만
 * 실행한다. 키와 토큰은 환경변수로만 받는다.
 *
 * <ul>
 *   <li>{@code HASHI_NOTIFICATION_PUSH_FCM_CREDENTIALS_BASE64}: 서비스 계정 키(필수)
 *   <li>{@code HASHI_NOTIFICATION_PUSH_LIVE_TOKEN}: 실제 기기의 FCM 등록 토큰(있으면 실제 수신까지 확인)
 * </ul>
 */
@Tag("push-live")
class FcmPushLiveTest {

    private static final String CREDENTIALS_ENV = "HASHI_NOTIFICATION_PUSH_FCM_CREDENTIALS_BASE64";
    private static final String DEVICE_TOKEN_ENV = "HASHI_NOTIFICATION_PUSH_LIVE_TOKEN";

    private static final PushMessage MESSAGE = new PushMessage(
            1L, NotificationType.RESERVATION_CONFIRMED.name(), "HASHI 푸시 연동 확인", "이 알림이 보이면 연동이 된 것입니다", 1L);

    @Test
    void 없는_토큰으로_보내면_FCM이_인증을_통과시킨_뒤_토큰을_거부한다() {
        PushResult result = sender().send(MESSAGE, List.of("push-live-not-a-real-token"));

        assertThat(result.deliveredCount()).isZero();
        assertThat(result.retryable())
                .as("인증·프로젝트 설정 실패는 일시 실패로 분류된다 — WARN 로그의 firstError를 확인한다")
                .isFalse();
    }

    @Test
    void 실제_기기_토큰으로_보내면_전달된다() {
        String deviceToken = System.getenv(DEVICE_TOKEN_ENV);
        assumeTrue(deviceToken != null && !deviceToken.isBlank(), DEVICE_TOKEN_ENV + "이 없어 건너뛴다");

        PushResult result = sender().send(MESSAGE, List.of(deviceToken.strip()));

        assertThat(result.invalidTokens()).isEmpty();
        assertThat(result.deliveredCount()).isEqualTo(1);
    }

    private PushSender sender() {
        String credentials = System.getenv(CREDENTIALS_ENV);
        assumeTrue(credentials != null && !credentials.isBlank(), CREDENTIALS_ENV + "이 없어 건너뛴다");
        return new NotificationPushConfig().fcmPushSender(credentials);
    }
}
