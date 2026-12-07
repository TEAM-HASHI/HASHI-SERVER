package org.sopt.hashi.restaurant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.restaurant.domain.Restaurant;
import org.sopt.hashi.restaurant.domain.RestaurantCursor;
import org.sopt.hashi.restaurant.domain.RestaurantGenre;
import org.sopt.hashi.restaurant.domain.RestaurantPlaceType;
import org.sopt.hashi.restaurant.domain.RestaurantImage;
import org.sopt.hashi.restaurant.domain.RestaurantSort;
import org.sopt.hashi.restaurant.domain.PriceCurrency;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.springframework.test.util.ReflectionTestUtils;

class RestaurantCursorCodecTest {

    @Test
    void 기본순_커서를_인코딩하고_디코딩한다() {
        Restaurant restaurant = createRestaurant(20L, 4.8, 100L);

        String encoded = RestaurantCursorCodec.encode(restaurant, RestaurantSort.BASIC);
        RestaurantCursor decoded = RestaurantCursorCodec.decode(encoded, RestaurantSort.BASIC);

        assertThat(decoded.sort()).isEqualTo(RestaurantSort.BASIC);
        assertThat(decoded.id()).isEqualTo(20L);
        assertThat(decoded.rating()).isNull();
        assertThat(decoded.reviewCount()).isNull();
    }

    @Test
    void 인기순_커서를_인코딩하고_디코딩한다() {
        Restaurant restaurant = createRestaurant(20L, 4.8, 100L);

        String encoded = RestaurantCursorCodec.encode(restaurant, RestaurantSort.POPULAR);
        RestaurantCursor decoded = RestaurantCursorCodec.decode(encoded, RestaurantSort.POPULAR);

        assertThat(decoded.sort()).isEqualTo(RestaurantSort.POPULAR);
        assertThat(decoded.id()).isEqualTo(20L);
        assertThat(decoded.reviewCount()).isEqualTo(100L);
        assertThat(decoded.rating()).isEqualByComparingTo("4.8");
    }

    @Test
    void 별점순_커서를_인코딩하고_디코딩한다() {
        Restaurant restaurant = createRestaurant(20L, 4.8, 100L);

        String encoded = RestaurantCursorCodec.encode(restaurant, RestaurantSort.RATING);
        RestaurantCursor decoded = RestaurantCursorCodec.decode(encoded, RestaurantSort.RATING);

        assertThat(decoded.sort()).isEqualTo(RestaurantSort.RATING);
        assertThat(decoded.id()).isEqualTo(20L);
        assertThat(decoded.rating()).isEqualByComparingTo("4.8");
        assertThat(decoded.reviewCount()).isEqualTo(100L);
    }

    @Test
    void 리뷰수가_없는_이전_별점순_커서는_기준_식당의_리뷰수로_복원한다() {
        String legacy = raw("RATING||4.8|20");

        RestaurantCursor decoded = RestaurantCursorCodec.decode(
                legacy, RestaurantSort.RATING, id -> id == 20L ? Optional.of(77L) : Optional.empty());

        assertThat(decoded.rating()).isEqualByComparingTo("4.8");
        assertThat(decoded.reviewCount()).isEqualTo(77L);
        assertThat(decoded.id()).isEqualTo(20L);
    }

    @Test
    void 이전_별점순_커서의_기준_식당이_없으면_예외가_발생한다() {
        String legacy = raw("RATING||4.8|20");

        assertThatThrownBy(() -> RestaurantCursorCodec.decode(
                legacy, RestaurantSort.RATING, id -> Optional.empty()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }

    @Test
    void 커서_리뷰수가_음수이면_예외가_발생한다() {
        assertThatThrownBy(() -> RestaurantCursorCodec.decode(raw("RATING|-1|4.8|20"), RestaurantSort.RATING))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> RestaurantCursorCodec.decode(raw("POPULAR|-1|4.8|20"), RestaurantSort.POPULAR))
                .isInstanceOf(BusinessException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "RATING|0|1E+999999999|5", "RATING|0|-0.1|5", "RATING|0|5.1|5", "RATING|0|4.55|5",
            "POPULAR|1|1E+999999999|5", "RATING||9.9|5",
            "RATING|0|0E-999999999|5", "POPULAR|1|0E-999999999|5", "RATING|0|0E-80000000|5",
            "RATING|0|4.50|5", "RATING|0|+4.5|5", "RATING|0|45E-1|5", "RATING|0|.5|5", "RATING|0| 4.5|5",
            "RATING|0|٤.٥|5"})
    void 평점_형식이나_범위를_벗어난_커서는_조회_전에_거절한다(String value) {
        assertThatThrownBy(() -> RestaurantCursorCodec.decode(
                raw(value), RestaurantSort.from(value.startsWith("RATING") ? "rating" : "popular").orElseThrow(),
                id -> Optional.of(1L)))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }

    @Test
    void 평점_경계값_커서는_허용한다() {
        assertThat(RestaurantCursorCodec.decode(raw("RATING|0|0.0|5"), RestaurantSort.RATING).rating())
                .isEqualByComparingTo("0");
        assertThat(RestaurantCursorCodec.decode(raw("RATING|3|5.0|5"), RestaurantSort.RATING).rating())
                .isEqualByComparingTo("5");
        assertThat(RestaurantCursorCodec.decode(raw("RATING|3|4|5"), RestaurantSort.RATING).rating())
                .isEqualByComparingTo("4");
        assertThat(RestaurantCursorCodec.decode(raw("RATING|3|0|5"), RestaurantSort.RATING).rating())
                .isEqualByComparingTo("0");
        assertThat(RestaurantCursorCodec.decode(raw("RATING|3|5|5"), RestaurantSort.RATING).rating())
                .isEqualByComparingTo("5");
    }

    private static String raw(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void 요청_정렬과_커서_정렬이_다르면_예외가_발생한다() {
        Restaurant restaurant = createRestaurant(20L, 4.8, 100L);
        String encoded = RestaurantCursorCodec.encode(restaurant, RestaurantSort.RATING);

        assertThatThrownBy(() -> RestaurantCursorCodec.decode(encoded, RestaurantSort.POPULAR))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }

    @Test
    void 커서_형식이_잘못되면_예외가_발생한다() {
        assertThatThrownBy(() -> RestaurantCursorCodec.decode("not-a-valid-cursor", RestaurantSort.BASIC))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }

    private Restaurant createRestaurant(Long id, double rating, long reviewCount) {
        Restaurant restaurant = Restaurant.create(
                "Himawari Sushi",
                "Himawari Sushi",
                "Sample restaurant",
                "Detailed restaurant description",
                "Tokyo",
                "Tokyo",
                RestaurantGenre.SUSHI,
                "초밥",
                RestaurantPlaceType.RESTAURANT,
                PriceCurrency.JPY,
                BigDecimal.valueOf(1000),
                BigDecimal.valueOf(3000)
        );
        restaurant.replaceImages(List.of(
                RestaurantImage.create("restaurants/%d/thumbnail.jpg".formatted(id), 1)));
        ReflectionTestUtils.setField(restaurant, "id", id);
        ReflectionTestUtils.setField(restaurant, "rating", BigDecimal.valueOf(rating));
        ReflectionTestUtils.setField(restaurant, "reviewCount", reviewCount);
        return restaurant;
    }
}
