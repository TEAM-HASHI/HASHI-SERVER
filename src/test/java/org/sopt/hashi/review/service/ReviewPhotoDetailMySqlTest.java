package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.restaurant.domain.PriceCurrency;
import org.sopt.hashi.restaurant.domain.Restaurant;
import org.sopt.hashi.restaurant.domain.RestaurantGenre;
import org.sopt.hashi.restaurant.domain.RestaurantPlaceType;
import org.sopt.hashi.restaurant.domain.RestaurantRepository;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.RestaurantPhotoFilter;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewImage;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.RestaurantPhotosResponse;
import org.sopt.hashi.review.dto.ReviewPhotoDetailResponse.PhotoResponse;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.ErrorCode;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 실제 MySQL에서 사진 탭의 리뷰 사진이 리뷰 사진 상세로 이어지고, 삭제·차단·다른 식당을 막는지 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "kakao.client-id=test-client-id", "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "org.sopt.hashi.review.service.ReviewPhotoDetailMySqlTest$CallerThreadSqlCounter"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReviewPhotoDetailMySqlTest {

    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry registry) throws SQLException {
        SharedMySql.registerDatabase(registry);
    }

    @Autowired ReviewPhotoDetailService details;
    @Autowired RestaurantPhotoService photos;
    @Autowired ReviewAuthorBlockService blocks;
    @Autowired ReviewRepository reviews;
    @Autowired RestaurantRepository restaurants;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    private static long sequence = 0;
    private long restaurantId;
    private long otherRestaurantId;

    @BeforeEach
    void setUp() {
        restaurantId = restaurant();
        otherRestaurantId = restaurant();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 사진_탭의_리뷰_사진에서_같은_리뷰의_사진_전체와_리뷰_정보를_연다() {
        long author = member();
        long reviewId = review(restaurantId, author, List.of("open-c", "open-a", "open-b"));
        review(restaurantId, author, List.of("open-other"));
        // 이미지 ID 순서와 다른 표시 순서로 바꿔, 응답이 ID가 아니라 displayOrder를 따르는지 확인한다
        // (review_id, display_order) 유니크와 0~9 CHECK 때문에 먼저 겹치지 않는 범위(5~7)로 옮긴다
        jdbc.update("update review_image set display_order = display_order + 5 where review_id = ?", reviewId);
        jdbc.update("""
                update review_image set display_order = case file_key
                    when 'open-b' then 0 when 'open-c' then 1 when 'open-a' then 2 end
                where review_id = ?
                """, reviewId);

        RestaurantPhotosResponse tab = photos.getPhotos(restaurantId, RestaurantPhotoFilter.REVIEW, null);
        RestaurantPhotosResponse.Photo selected = tab.photos().stream()
                .filter(photo -> photo.reviewId() == reviewId && photo.imageUrl().endsWith("/open-a"))
                .findFirst().orElseThrow();

        var detail = details.getReviewPhotos(restaurantId, selected.reviewId(), selected.reviewImageId());

        assertThat(detail.reviewId()).isEqualTo(reviewId);
        assertThat(detail.reviewerNickname()).startsWith("detail");
        assertThat(detail.content()).isEqualTo("사진 상세 검증 리뷰 내용입니다.");
        assertThat(detail.keywords()).containsExactly("친절해요");
        assertThat(detail.photos()).extracting(PhotoResponse::displayOrder).containsExactly(0, 1, 2);
        assertThat(detail.photos()).extracting(PhotoResponse::imageUrl)
                .allSatisfy(url -> assertThat(url).startsWith("https://cdn.hashi.test/"))
                .extracting(url -> url.substring(url.lastIndexOf('/') + 1))
                .containsExactly("open-b", "open-c", "open-a");
        assertThat(detail.selectedIndex()).isEqualTo(2);
        assertThat(detail.photos().get(detail.selectedIndex()).reviewImageId()).isEqualTo(selected.reviewImageId());
    }

    @Test
    void 다른_식당_삭제된_리뷰_다른_리뷰의_사진_사진_없는_리뷰는_열지_않는다() {
        long author = member();
        long reviewId = review(restaurantId, author, List.of("guard-a"));
        long anotherReviewId = review(restaurantId, author, List.of("guard-b"));
        long noPhotoReview = review(restaurantId, author, List.of());
        long deletedReview = review(restaurantId, author, List.of("guard-d"));
        Review deleted = reviews.findById(deletedReview).orElseThrow();
        deleted.softDelete();
        reviews.saveAndFlush(deleted);
        Long anotherImageId = jdbc.queryForObject("select id from review_image where review_id = ?", Long.class,
                anotherReviewId);

        assertError(() -> details.getReviewPhotos(otherRestaurantId, reviewId, null), ReviewErrorCode.NOT_FOUND);
        assertError(() -> details.getReviewPhotos(restaurantId, deletedReview, null), ReviewErrorCode.NOT_FOUND);
        assertError(() -> details.getReviewPhotos(restaurantId, reviewId, anotherImageId),
                ReviewErrorCode.REVIEW_PHOTO_NOT_FOUND);
        assertError(() -> details.getReviewPhotos(restaurantId, noPhotoReview, null),
                ReviewErrorCode.REVIEW_PHOTO_NOT_FOUND);
    }

    @Test
    void 차단_관계면_양쪽_모두_상세보기를_열_수_없고_제3자는_연다() {
        long viewer = member();
        long author = member();
        long third = member();
        long authorReview = review(restaurantId, author, List.of("block-x"));
        long viewerReview = review(restaurantId, viewer, List.of("block-y"));

        authenticate(viewer);
        blocks.blockAuthor(authorReview);
        assertError(() -> details.getReviewPhotos(restaurantId, authorReview, null), ReviewErrorCode.NOT_FOUND);

        authenticate(author);
        assertError(() -> details.getReviewPhotos(restaurantId, viewerReview, null), ReviewErrorCode.NOT_FOUND);

        authenticate(third);
        assertThat(details.getReviewPhotos(restaurantId, authorReview, null).photos()).hasSize(1);
        SecurityContextHolder.clearContext();
        assertThat(details.getReviewPhotos(restaurantId, viewerReview, null).photos()).hasSize(1);
    }

    @Test
    void 상세보기_SQL_수는_사진_수와_무관하게_고정된다() {
        // 식당 확인 1, 리뷰 1, 차단 관계 2(내가 차단·나를 차단), 사진 1, 키워드 1, 작성자 프로필 1 = 7개로 고정되어야 한다.
        // (테스트 사진은 media asset이 없어 media 조회가 생략된다. media 조회 1회는 단위 테스트가 고정한다)
        long viewer = member();
        long onePhotoReview = review(restaurantId, member(), List.of("count-1"));
        long manyPhotoReview = review(restaurantId, member(),
                List.of("count-a", "count-b", "count-c", "count-d", "count-e"));
        authenticate(viewer);

        long onePhotoSql = sqlCount(() -> details.getReviewPhotos(restaurantId, onePhotoReview, null));
        long manyPhotoSql = sqlCount(() -> details.getReviewPhotos(restaurantId, manyPhotoReview, null));

        assertThat(manyPhotoSql).isEqualTo(onePhotoSql);
        assertThat(onePhotoSql).isEqualTo(7);
    }

    private long restaurant() {
        return restaurants.saveAndFlush(Restaurant.create("detail fixture", "fixture", "fixture", "fixture",
                "synthetic address", "Tokyo", RestaurantGenre.NOODLE, "fixture", RestaurantPlaceType.RESTAURANT,
                PriceCurrency.JPY, BigDecimal.ONE, BigDecimal.TEN)).getId();
    }

    private long review(long restaurant, long author, List<String> imageKeys) {
        long id = ++sequence;
        Review review = Review.create(700_000L + id, restaurant, author, 4, "사진 상세 검증 리뷰 내용입니다.");
        review.replaceKeywords(List.of("STAFF_IS_KIND"));
        List<ReviewImage> images = new ArrayList<>();
        for (int i = 0; i < imageKeys.size(); i++) {
            images.add(ReviewImage.create(imageKeys.get(i), i));
        }
        review.replaceImages(images);
        return reviews.saveAndFlush(review).getId();
    }

    private long member() {
        long id = ++sequence;
        return users.saveAndFlush(User.onboard("detail" + id, null, LocalDate.of(2000, 1, 1),
                "0107%07d".formatted(id), "detail" + id + "@example.test", null)).getId();
    }

    private void authenticate(long userId) {
        var authentication = new UsernamePasswordAuthenticationToken(new MemberPrincipal(userId), null,
                List.of(new SimpleGrantedAuthority(AuthRoles.USER)));
        authentication.setDetails(java.util.UUID.randomUUID().toString());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    /** 백그라운드 스케줄러의 SQL이 섞이지 않도록, 측정 중인 호출 스레드가 실행한 SQL만 센다. */
    private long sqlCount(Runnable call) {
        CallerThreadSqlCounter.start();
        try {
            call.run();
            return CallerThreadSqlCounter.count();
        } finally {
            CallerThreadSqlCounter.stop();
        }
    }

    public static class CallerThreadSqlCounter implements StatementInspector {

        private static final ThreadLocal<long[]> COUNTER = new ThreadLocal<>();

        static void start() {
            COUNTER.set(new long[1]);
        }

        static long count() {
            return COUNTER.get()[0];
        }

        static void stop() {
            COUNTER.remove();
        }

        @Override
        public String inspect(String sql) {
            long[] counter = COUNTER.get();
            if (counter != null) {
                counter[0]++;
            }
            return sql;
        }
    }

    private void assertError(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(expected));
    }
}
