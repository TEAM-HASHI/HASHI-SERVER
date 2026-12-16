package org.sopt.hashi.auth.internal.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.regex.Pattern;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;

/** 앱과 WebView 모두 동일한 회원으로 판정한다. 공개 API도 포함해 허용한 조회·세션·테스트 예약과 식당 저장 동작만 통과시킨다. */
final class StoreReviewAccess {
    private static final Set<String> SESSION_PATHS = Set.of(
            "/api/v1/auth/app/review/login", "/api/v1/auth/app/reissue", "/api/v1/auth/app/logout",
            "/api/v1/auth/webview/code", "/api/v1/auth/webview/exchange",
            "/api/v1/auth/reissue", "/api/v1/auth/logout");
    private static final Pattern REVIEW_RESERVATIONS =
            Pattern.compile("/api/v1/reservations(?:/anywhere|/[0-9]+/cancel)?");
    private static final Pattern COLLECTION_RESTAURANTS =
            Pattern.compile("/api/v1/collections/[0-9]+/restaurants");
    private static final Pattern READ_PATHS = Pattern.compile("/api/v1/(?:"
            + "auth/me|users/me(?:/profile-summary|/recent-restaurants|/restaurant-saves|/saved-restaurants/count)?"
            + "|reservations/(?:me|[0-9]+)|collections(?:/[0-9]+(?:/restaurants|/map-markers)?)?"
            + "|restaurants(?:/save-counts|/map(?:/regions)?|/search-suggestions|/search-keyword-recommendations"
            + "|/recommendations/random|/[0-9]+/(?:summary|store-information|menus(?:/[0-9]+)?|map-location"
            + "|photos|reviews(?:/[0-9]+/photos)?))?"
            + "|magazines(?:/banners|/[0-9]+)?"
            + "|reviews/(?:me(?:/count)?|visited-reservations)|points/me|notifications(?:/unread)?"
            + "|event-banners|terms(?:/[0-9]+)?|notices(?:/[0-9]+)?)");

    private StoreReviewAccess() { }

    static boolean denied(HttpServletRequest request) {
        return CurrentMember.find().filter(MemberPrincipal::storeReview).isPresent()
                && !allows(request.getMethod(), request.getRequestURI());
    }

    static boolean allows(String method, String path) {
        return switch (method) {
            case "GET", "HEAD" -> READ_PATHS.matcher(path).matches();
            case "POST" -> SESSION_PATHS.contains(path) || REVIEW_RESERVATIONS.matcher(path).matches()
                    || COLLECTION_RESTAURANTS.matcher(path).matches();
            case "DELETE" -> COLLECTION_RESTAURANTS.matcher(path).matches();
            default -> false;
        };
    }
}
