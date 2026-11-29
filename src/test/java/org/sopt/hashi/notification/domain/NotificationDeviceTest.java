package org.sopt.hashi.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class NotificationDeviceTest {

    private static final LocalDateTime FIRST = LocalDateTime.of(2026, 11, 28, 10, 0);
    private static final LocalDateTime LATER = FIRST.plusDays(1);

    @Test
    void 새_기기는_전체_알림이_켜져_있고_광고성_수신에는_동의하지_않은_상태다() {
        NotificationDevice device = new NotificationDevice();

        assertThat(device.isPushEnabled()).isTrue();
        assertThat(device.isMarketingConsent()).isFalse();
        assertThat(device.getMarketingConsentChangedAt()).isNull();
    }

    @Test
    void 전체_알림을_꺼도_광고성_수신_동의는_그대로_남는다() {
        NotificationDevice device = new NotificationDevice();
        device.changeMarketingConsent(true, FIRST);

        device.changePushEnabled(false);

        assertThat(device.isPushEnabled()).isFalse();
        assertThat(device.isMarketingConsent()).isTrue();
    }

    @Test
    void 전체_알림이_꺼진_상태에서도_광고성_수신_동의를_바꿀_수_있다() {
        NotificationDevice device = new NotificationDevice();
        device.changePushEnabled(false);

        device.changeMarketingConsent(true, FIRST);

        assertThat(device.isPushEnabled()).isFalse();
        assertThat(device.isMarketingConsent()).isTrue();
    }

    @Test
    void 광고성_수신_동의가_바뀌면_변경_시각을_기록한다() {
        NotificationDevice device = new NotificationDevice();

        device.changeMarketingConsent(true, FIRST);
        device.changeMarketingConsent(false, LATER);

        assertThat(device.isMarketingConsent()).isFalse();
        assertThat(device.getMarketingConsentChangedAt()).isEqualTo(LATER);
    }

    @Test
    void 같은_값을_다시_보내면_광고성_수신_동의_변경_시각이_밀리지_않는다() {
        NotificationDevice device = new NotificationDevice();
        device.changeMarketingConsent(true, FIRST);

        device.changeMarketingConsent(true, LATER);

        assertThat(device.getMarketingConsentChangedAt()).isEqualTo(FIRST);
    }

    @Test
    void 사용자_연결을_끊어도_알림_설정은_유지한다() {
        NotificationDevice device = new NotificationDevice();
        device.linkUser(7L);
        device.changePushEnabled(false);
        device.changeMarketingConsent(true, FIRST);

        device.unlinkUser();

        assertThat(device.getUserId()).isNull();
        assertThat(device.isPushEnabled()).isFalse();
        assertThat(device.isMarketingConsent()).isTrue();
    }
}
