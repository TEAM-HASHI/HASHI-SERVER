package org.sopt.hashi.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class NotificationTest {

    private static final NotificationType TYPE = NotificationType.RESERVATION_CONFIRMED;

    @Test
    void 새_알림은_읽지_않은_상태로_넘긴_값을_그대로_가진다() {
        Notification notification =
                Notification.create(7L, TYPE, "제목", "본문", 1L, "reservation:1:confirmed");

        assertThat(notification.getUserId()).isEqualTo(7L);
        assertThat(notification.getType()).isEqualTo(TYPE);
        assertThat(notification.getTitle()).isEqualTo("제목");
        assertThat(notification.getBody()).isEqualTo("본문");
        assertThat(notification.getTargetId()).isEqualTo(1L);
        assertThat(notification.getDedupKey()).isEqualTo("reservation:1:confirmed");
        assertThat(notification.isRead()).isFalse();
    }

    @Test
    void 대상이_없는_유형은_대상_ID_없이_만들_수_있다() {
        assertThatCode(() -> Notification.create(7L, NotificationType.POINT_REWARDED, "제목", "본문", null, "key"))
                .doesNotThrowAnyException();
    }

    @Test
    void 수신_회원이나_유형이_없으면_만들_수_없다() {
        assertThatThrownBy(() -> Notification.create(null, TYPE, "제목", "본문", 1L, "key"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Notification.create(7L, null, "제목", "본문", 1L, "key"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 제목과_본문은_비어_있거나_저장_길이를_넘을_수_없다() {
        for (String invalid : Arrays.asList(null, "", "  ")) {
            assertThatThrownBy(() -> Notification.create(7L, TYPE, invalid, "본문", 1L, "key"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Notification.create(7L, TYPE, "제목", invalid, 1L, "key"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatCode(() -> Notification.create(7L, TYPE, "가".repeat(100), "나".repeat(500), 1L, "key"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> Notification.create(7L, TYPE, "가".repeat(101), "본문", 1L, "key"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Notification.create(7L, TYPE, "제목", "나".repeat(501), 1L, "key"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 사건_키는_공백_없는_ASCII_100자_이하여야_한다() {
        for (String invalid : Arrays.asList(null, "", "has space", "예약:1", "k".repeat(101))) {
            assertThatThrownBy(() -> Notification.create(7L, TYPE, "제목", "본문", 1L, invalid))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
