package org.sopt.hashi.restaurant.service;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.sopt.hashi.restaurant.domain.Restaurant;
import org.sopt.hashi.restaurant.domain.RestaurantCursor;
import org.sopt.hashi.restaurant.domain.RestaurantSort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;

final class RestaurantCursorCodec {

    private static final String DELIMITER = "|";
    private static final Pattern RATING_PATTERN = Pattern.compile("[0-5](\\.[0-9])?");
    private static final BigDecimal MAX_RATING = BigDecimal.valueOf(5);

    private RestaurantCursorCodec() {
    }

    static RestaurantCursor decode(String cursor, RestaurantSort requestedSort) {
        return decode(cursor, requestedSort, ignored -> Optional.empty());
    }

    /**
     * 별점순 커서는 리뷰 수 동률 기준이 추가되기 전 형식({@code RATING||평점|ID})으로도 들어올 수 있다.
     * 그 경우 기준 식당의 현재 리뷰 수로 위치를 복원해 다음 페이지를 이어서 조회한다.
     */
    static RestaurantCursor decode(
            String cursor,
            RestaurantSort requestedSort,
            Function<Long, Optional<Long>> legacyRatingReviewCount
    ) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }

        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = decoded.split(Pattern.quote(DELIMITER), -1);
            if (parts.length != 4) {
                throw new IllegalArgumentException("Invalid cursor format");
            }

            RestaurantSort cursorSort = RestaurantSort.valueOf(parts[0]);
            if (cursorSort != requestedSort) {
                throw new IllegalArgumentException("Cursor sort does not match requested sort");
            }

            Long id = parsePositiveLong(parts[3]);
            return switch (cursorSort) {
                case BASIC -> new RestaurantCursor(cursorSort, null, null, id);
                case POPULAR -> new RestaurantCursor(
                        cursorSort,
                        parseDecimal(parts[2]),
                        parseLong(parts[1]),
                        id);
                case RATING -> new RestaurantCursor(
                        cursorSort,
                        parseDecimal(parts[2]),
                        parts[1].isEmpty()
                                ? legacyRatingReviewCount.apply(id).orElseThrow(
                                        () -> new IllegalArgumentException("Cursor restaurant not found"))
                                : parseLong(parts[1]),
                        id);
            };
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, exception);
        }
    }

    static String encode(Restaurant restaurant, RestaurantSort sort) {
        String reviewCount = sort == RestaurantSort.BASIC
                ? ""
                : Long.toString(restaurant.getReviewCount());
        String rating = sort == RestaurantSort.BASIC
                ? ""
                : restaurant.getRating().toPlainString();
        String rawCursor = sort.name() + DELIMITER + reviewCount + DELIMITER + rating
                + DELIMITER + restaurant.getId();

        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(rawCursor.getBytes(StandardCharsets.UTF_8));
    }

    private static Long parseLong(String value) {
        long parsed = Long.parseLong(value);
        if (parsed < 0) {
            throw new IllegalArgumentException("Cursor review count must not be negative");
        }
        return parsed;
    }

    private static Long parsePositiveLong(String value) {
        long parsed = Long.parseLong(value);
        if (parsed <= 0) {
            throw new IllegalArgumentException("Cursor id must be positive");
        }
        return parsed;
    }

    // 평점 컬럼(DECIMAL(2,1)) 형식만 허용한다. 지수 표기(0E-80000000 등)는 드라이버가 문자열로 펼치며
    // 메모리를 크게 쓰므로 BigDecimal로 만들기 전에 정규식으로 거절한다
    private static BigDecimal parseDecimal(String value) {
        if (!RATING_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("Cursor rating is out of range");
        }
        BigDecimal rating = new BigDecimal(value);
        if (rating.compareTo(MAX_RATING) > 0) {
            throw new IllegalArgumentException("Cursor rating is out of range");
        }
        return rating;
    }
}
