package org.sopt.hashi.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class NotificationTypeTest {

    @Test
    void 예약_요청_접수만_푸시_없이_앱_내_알림으로_끝낸다() {
        assertThat(Arrays.stream(NotificationType.values()).filter(type -> !type.sendsPush()))
                .containsExactly(NotificationType.RESERVATION_REQUESTED);
    }

    @Test
    void 유형_이름은_저장_컬럼_길이를_넘지_않는다() {
        assertThat(NotificationType.values()).allSatisfy(type ->
                assertThat(type.name()).hasSizeLessThanOrEqualTo(40));
    }
}
