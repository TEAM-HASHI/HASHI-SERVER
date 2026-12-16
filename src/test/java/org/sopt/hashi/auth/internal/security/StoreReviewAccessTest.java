package org.sopt.hashi.auth.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StoreReviewAccessTest {
    @Test
    void 회원_정보와_예약_저장_최근_조회만_읽고_초대코드는_발급하지_않는다() {
        for (String path : new String[]{"users/me", "users/me/recent-restaurants", "reservations/me",
                "reservations/1", "collections/123/restaurants", "restaurants/99/summary"}) {
            assertThat(StoreReviewAccess.allows("GET", "/api/v1/" + path)).as(path).isTrue();
        }
        assertThat(StoreReviewAccess.allows("GET", "/api/v1/restaurants/99/future")).isFalse();
        assertThat(StoreReviewAccess.allows("GET", "/api/v1/users/me/invite")).isFalse();
        assertThat(StoreReviewAccess.allows("GET", "/api/v1/admin/users")).isFalse();
    }

    @Test
    void 공개_경로와_새_경로도_세션_외_변경은_거부한다() {
        assertThat(StoreReviewAccess.allows("PUT", "/api/v1/notification-devices/me")).isFalse();
        assertThat(StoreReviewAccess.allows("POST", "/api/v1/reservations/1/cancel")).isFalse();
        assertThat(StoreReviewAccess.allows("PATCH", "/api/v1/users/me")).isFalse();
        assertThat(StoreReviewAccess.allows("POST", "/api/v1/payments")).isFalse();
        assertThat(StoreReviewAccess.allows("POST", "/api/v1/auth/app/other")).isFalse();
        assertThat(StoreReviewAccess.allows("POST", "/api/v1/auth/webview/code")).isTrue();
    }
}
