package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AuthAccountPort;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.restaurant.domain.PriceCurrency;
import org.sopt.hashi.restaurant.domain.Restaurant;
import org.sopt.hashi.restaurant.domain.RestaurantGenre;
import org.sopt.hashi.restaurant.domain.RestaurantPlaceType;
import org.sopt.hashi.restaurant.domain.RestaurantRepository;
import org.sopt.hashi.review.domain.RestaurantPhotoFilter;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewImage;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.RestaurantReviewResponse;
import org.sopt.hashi.user.block.service.UserBlockService;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.service.UserWithdrawalService;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Flyway V59 스키마와 실제 MySQL에서 작성자 차단의 멱등성·양방향 노출 제한·페이지 연속성을 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "kakao.client-id=test-client-id", "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReviewAuthorBlockMySqlTest {

    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry registry) throws SQLException {
        SharedMySql.registerDatabase(registry);
    }

    @Autowired ReviewAuthorBlockService blocks;
    @Autowired ReviewService reviewService;
    @Autowired RestaurantPhotoService photoService;
    @Autowired ReviewRepository reviews;
    @Autowired RestaurantRepository restaurants;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserBlockService userBlocks;
    @Autowired TransactionTemplate transactions;
    @Autowired UserWithdrawalService withdrawals;
    // 탈퇴 시 인증 계정·토큰 정리(Redis)는 이 테스트 범위가 아니다
    @MockitoBean AuthAccountPort authAccounts;

    private static long sequence = 0;
    private long restaurantId;

    @BeforeEach
    void setUp() {
        restaurantId = restaurants.saveAndFlush(Restaurant.create("block fixture", "fixture", "fixture", "fixture",
                "synthetic address", "Tokyo", RestaurantGenre.NOODLE, "fixture", RestaurantPlaceType.RESTAURANT,
                PriceCurrency.JPY, BigDecimal.ONE, BigDecimal.TEN)).getId();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 같은_작성자_동시_차단은_모두_성공하고_한_건만_남는다() throws Exception {
        long viewer = member();
        long author = member();
        long reviewId = review(author, List.of());
        int attempts = 4;
        var start = new CyclicBarrier(attempts);
        var pool = Executors.newFixedThreadPool(attempts);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(blockAs(viewer, reviewId, start)));
            }
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject(
                "select count(*) from user_block where blocker_user_id = ? and blocked_user_id = ?",
                Integer.class, viewer, author)).isEqualTo(1);
    }

    @Test
    void 서로_동시에_차단해도_교착_없이_두_관계가_모두_저장된다() throws Exception {
        for (int round = 0; round < 5; round++) {
            long first = member();
            long second = member();
            long firstReview = review(first, List.of());
            long secondReview = review(second, List.of());
            var start = new CyclicBarrier(2);
            var pool = Executors.newFixedThreadPool(2);
            try {
                var a = pool.submit(blockAs(first, secondReview, start));
                var b = pool.submit(blockAs(second, firstReview, start));
                a.get(30, TimeUnit.SECONDS);
                b.get(30, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }
            assertThat(jdbc.queryForObject("select count(*) from user_block where blocker_user_id in (?, ?)",
                    Integer.class, first, second)).isEqualTo(2);
        }
    }

    @Test
    void 회원이_겹치지_않는_차단은_같은_인덱스_갭이어도_서로_기다리지_않는다() throws Exception {
        // 새 회원은 기존 차단 관계보다 ID가 커서 두 관계 모두 유니크 인덱스의 같은 마지막 갭에 들어간다.
        // 존재 확인을 잠금 읽기로 하면 첫 트랜잭션의 갭 잠금 때문에 두 번째 INSERT가 기다리거나 교착된다.
        long a = member();
        long b = member();
        long c = member();
        long d = member();
        var firstInserted = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> transactions.executeWithoutResult(status -> {
                assertThat(userBlocks.block(a, b)).isTrue();
                firstInserted.countDown();
                await(releaseFirst);
            }));
            assertThat(firstInserted.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> second = pool.submit(() -> transactions.executeWithoutResult(status ->
                    assertThat(userBlocks.block(c, d)).isTrue()));
            second.get(5, TimeUnit.SECONDS);
            releaseFirst.countDown();
            first.get(10, TimeUnit.SECONDS);
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from user_block where blocker_user_id in (?, ?)",
                Integer.class, a, c)).isEqualTo(2);
    }

    @Test
    void 차단은_양방향으로_리뷰를_숨기고_제3자와_비회원에게는_영향이_없다() {
        long viewer = member();
        long blocked = member();
        long other = member();
        long third = member();
        List<Long> blockedReviews = new ArrayList<>();
        List<Long> otherReviews = new ArrayList<>();
        // 차단 대상과 다른 작성자의 리뷰를 번갈아 만들어 페이지 경계마다 제외 대상이 걸리게 한다
        for (int i = 0; i < 9; i++) {
            blockedReviews.add(review(blocked, List.of()));
            otherReviews.add(review(other, List.of()));
        }
        long viewerReview = review(viewer, List.of());

        authenticate(viewer);
        var hidden = blocks.blockAuthor(blockedReviews.getFirst());
        assertThat(hidden.hiddenReviewIds()).containsExactlyInAnyOrderElementsOf(blockedReviews);

        // 차단한 회원: 차단 대상 리뷰가 없고, 5개씩 넘겨도 누락·중복이 없다
        List<Long> seenByViewer = readAll(null);
        assertThat(seenByViewer).doesNotContainAnyElementsOf(blockedReviews)
                .containsAll(otherReviews).contains(viewerReview).doesNotHaveDuplicates()
                .hasSize(otherReviews.size() + 1);
        for (String sort : List.of("rating-high", "rating-low")) {
            assertThat(readAll(sort)).doesNotContainAnyElementsOf(blockedReviews).doesNotHaveDuplicates()
                    .hasSize(otherReviews.size() + 1);
        }

        // 차단당한 회원: 차단한 회원의 리뷰도 보이지 않는다
        authenticate(blocked);
        assertThat(readAll(null)).doesNotContain(viewerReview).containsAll(blockedReviews);

        // 제3자와 비회원은 모두 본다. 평점·리뷰 수 집계는 차단과 무관하다
        authenticate(third);
        assertThat(readAll(null)).hasSize(19);
        SecurityContextHolder.clearContext();
        assertThat(readAll(null)).hasSize(19);
        authenticate(viewer);
        assertThat(reviewService.getRestaurantReviews(restaurantId, null, null, 5).reviewCount()).isEqualTo(19);
    }

    @Test
    void 차단한_회원이_탈퇴해도_차단은_유지되어_상대에게_탈퇴_회원의_리뷰가_보이지_않는다() {
        long blocker = member();
        long blocked = member();
        long blockerReview = review(blocker, List.of());
        long blockedReview = review(blocked, List.of());
        authenticate(blocker);
        blocks.blockAuthor(blockedReview);

        // 실제 탈퇴 경로를 탄다. 탈퇴 회원 리뷰는 익명으로 남으므로 차단 행을 지우면 상대에게 다시 보인다(해제 불가 정책 위반)
        withdrawals.withdraw();

        assertThat(jdbc.queryForObject("select count(*) from user_block where blocker_user_id = ? and blocked_user_id = ?",
                Integer.class, blocker, blocked)).isEqualTo(1);
        // 네이티브 INSERT라 Auditing 대신 앱 시각을 직접 넣는다. 비어 있으면 안 된다
        assertThat(jdbc.queryForObject("select count(*) from user_block where blocker_user_id = ? "
                + "and created_at is not null and created_at = updated_at", Integer.class, blocker)).isEqualTo(1);
        authenticate(blocked);
        assertThat(readAll(null)).doesNotContain(blockerReview).contains(blockedReview);
        SecurityContextHolder.clearContext();
        assertThat(readAll(null)).contains(blockerReview, blockedReview);
    }

    @Test
    void 페이지_사이에_차단해도_다음_페이지를_이어서_읽는다() {
        long viewer = member();
        long blocked = member();
        long other = member();
        for (int i = 0; i < 6; i++) {
            review(i % 2 == 0 ? blocked : other, List.of());
        }
        authenticate(viewer);
        RestaurantReviewResponse first = reviewService.getRestaurantReviews(restaurantId, null, null, 2);
        long cursorAuthorReview = first.content().getLast().reviewId();
        blocks.blockAuthor(first.content().stream()
                .map(RestaurantReviewResponse.ReviewSummaryResponse::reviewId)
                .filter(id -> reviews.findById(id).orElseThrow().getUserId() == blocked)
                .findFirst().orElseThrow());

        RestaurantReviewResponse second = reviewService.getRestaurantReviews(restaurantId, null,
                first.nextCursor(), 10);

        assertThat(second.content()).extracting(RestaurantReviewResponse.ReviewSummaryResponse::reviewId)
                .doesNotContain(cursorAuthorReview)
                .hasSize(2)
                .allSatisfy(id -> assertThat(reviews.findById(id).orElseThrow().getUserId()).isEqualTo(other));
    }

    @Test
    void 사진_탭은_차단_관계_작성자의_리뷰_사진을_개수와_목록에서_제외한다() {
        long viewer = member();
        long blocked = member();
        long other = member();
        long blockedReview = review(blocked, List.of("blocked-1", "blocked-2"));
        review(other, List.of("other-1"));

        authenticate(viewer);
        assertThat(photoService.getPhotos(restaurantId, RestaurantPhotoFilter.REVIEW, null).totalCount()).isEqualTo(3);
        blocks.blockAuthor(blockedReview);

        var afterBlock = photoService.getPhotos(restaurantId, RestaurantPhotoFilter.REVIEW, null);
        assertThat(afterBlock.totalCount()).isEqualTo(1);
        assertThat(afterBlock.counts().all()).isEqualTo(1);
        assertThat(afterBlock.photos()).hasSize(1);
        // ALL(중복 제거 순위·대표/메뉴 키 제외 경로)도 같은 기준으로 차단 작성자 사진을 뺀다
        var allAfterBlock = photoService.getPhotos(restaurantId, RestaurantPhotoFilter.ALL, null);
        assertThat(allAfterBlock.photos()).filteredOn(photo -> photo.type() == RestaurantPhotoFilter.REVIEW)
                .hasSize(1);
        assertThat(allAfterBlock.photos()).hasSize((int) allAfterBlock.totalCount());

        SecurityContextHolder.clearContext();
        assertThat(photoService.getPhotos(restaurantId, RestaurantPhotoFilter.REVIEW, null).totalCount()).isEqualTo(3);
    }

    @Test
    void DB가_본인_차단과_중복_차단을_막는다() {
        long viewer = member();
        long author = member();
        // CHECK 위반(3819)은 Spring이 무결성 예외로 분류하지 않으므로 원인 오류 코드로 확인한다
        assertThatThrownBy(() -> jdbc.update("insert into user_block (blocker_user_id, blocked_user_id) values (?, ?)",
                viewer, viewer)).isInstanceOfSatisfying(DataAccessException.class, exception ->
                assertThat(exception.getMostSpecificCause()).isInstanceOfSatisfying(SQLException.class, sql -> {
                    assertThat(sql.getErrorCode()).isEqualTo(3819);
                    assertThat(sql.getMessage()).contains("ck_user_block_not_self");
                }));
        jdbc.update("insert into user_block (blocker_user_id, blocked_user_id) values (?, ?)", viewer, author);
        assertThatThrownBy(() -> jdbc.update("insert into user_block (blocker_user_id, blocked_user_id) values (?, ?)",
                viewer, author)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private List<Long> readAll(String sort) {
        List<Long> ids = new ArrayList<>();
        Long cursor = null;
        for (int page = 0; page < 20; page++) {
            RestaurantReviewResponse response = reviewService.getRestaurantReviews(restaurantId, sort, cursor, 5);
            response.content().forEach(review -> ids.add(review.reviewId()));
            if (!response.hasNext()) {
                return ids;
            }
            cursor = response.nextCursor();
        }
        throw new AssertionError("pagination did not finish");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("latch timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private Callable<Void> blockAs(long viewer, long reviewId, CyclicBarrier start) {
        return () -> {
            authenticate(viewer);
            try {
                start.await(10, TimeUnit.SECONDS);
                blocks.blockAuthor(reviewId);
                return null;
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private long review(long author, List<String> imageKeys) {
        long id = ++sequence;
        Review review = Review.create(800_000L + id, restaurantId, author, (int) (id % 5) + 1, "차단 검증 리뷰 내용입니다.");
        List<ReviewImage> images = new ArrayList<>();
        for (int i = 0; i < imageKeys.size(); i++) {
            images.add(ReviewImage.create(imageKeys.get(i) + "-" + id, i));
        }
        review.replaceImages(images);
        return reviews.saveAndFlush(review).getId();
    }

    private long member() {
        long id = ++sequence;
        return users.saveAndFlush(User.onboard("block" + id, null, LocalDate.of(2000, 1, 1),
                "0108%07d".formatted(id), "block" + id + "@example.test", null)).getId();
    }

    private void authenticate(long userId) {
        var authentication = new UsernamePasswordAuthenticationToken(new MemberPrincipal(userId), null,
                List.of(new SimpleGrantedAuthority(AuthRoles.USER)));
        authentication.setDetails(java.util.UUID.randomUUID().toString());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
