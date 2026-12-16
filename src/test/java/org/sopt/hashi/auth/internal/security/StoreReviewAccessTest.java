package org.sopt.hashi.auth.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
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
    void 예약은_테스트_신청과_취소만_허용한다() {
        for (String route : List.of("", "/anywhere", "/1/cancel")) {
            assertThat(StoreReviewAccess.allows("POST", "/api/v1/reservations" + route)).isTrue();
        }
        for (String route : List.of("/1/rebook", "/1/rebook/start", "/1/payment", "/1/cancel/extra")) {
            assertThat(StoreReviewAccess.allows("POST", "/api/v1/reservations" + route)).isFalse();
        }
    }

    @Test
    void 컬렉션_변경은_식당_저장과_해제만_허용한다() {
        String path = "/api/v1/collections/7/restaurants";
        for (String method : List.of("POST", "DELETE")) {
            assertThat(StoreReviewAccess.allows(method, path)).isTrue();
            assertThat(StoreReviewAccess.allows(method, "/api/v1/collections")).isFalse();
            assertThat(StoreReviewAccess.allows(method, "/api/v1/collections/7")).isFalse();
            assertThat(StoreReviewAccess.allows(method, path + "/move")).isFalse();
            assertThat(StoreReviewAccess.allows(method, "/api/v1/users/me/recent-restaurants")).isFalse();
        }
    }

    @Test
    void 기기등록과_결제_등_실제_변경은_거부한다() {
        assertThat(StoreReviewAccess.allows("PUT", "/api/v1/notification-devices/me")).isFalse();
        assertThat(StoreReviewAccess.allows("PATCH", "/api/v1/users/me")).isFalse();
        assertThat(StoreReviewAccess.allows("POST", "/api/v1/payments")).isFalse();
        assertThat(StoreReviewAccess.allows("POST", "/api/v1/auth/app/other")).isFalse();
        assertThat(StoreReviewAccess.allows("POST", "/api/v1/auth/webview/code")).isTrue();
    }
}
