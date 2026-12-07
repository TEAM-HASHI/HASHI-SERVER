package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImage.Candidate;
import org.sopt.hashi.media.MediaImage.Source;
import org.sopt.hashi.media.MediaImage.SourceSet;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageStatus;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewImage;
import org.sopt.hashi.review.domain.ReviewReportRepository;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.domain.ReviewRepository.RatingCount;
import org.sopt.hashi.review.dto.RestaurantReviewResponse;
import org.sopt.hashi.review.dto.RestaurantReviewResponse.ReviewSummaryResponse;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.storage.FileStorage;
import org.sopt.hashi.user.UserPort;
import org.sopt.hashi.user.UserProfileInfo;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ReviewServiceTest {

    private static final Long RESTAURANT_ID = 1L;
    private static final List<Long> NONE = ReviewRepository.NO_EXCLUDED_USER;

    @Mock
    private ReviewRepository reviewRepository;

    @Mock
    private RestaurantPort restaurantPort;

    @Mock
    private UserPort userPort;

    @Mock
    private FileStorage fileStorage;

    @Mock
    private MediaPort mediaPort;

    @Mock
    private ReviewReportRepository reviewReportRepository;

    @Mock
    private ReviewViewerScope viewerScope;

    private ReviewService reviewService;

    @BeforeEach
    void setUp() {
        reviewService = new ReviewService(
                reviewRepository,
                restaurantPort,
                userPort,
                fileStorage,
                mediaPort,
                reviewReportRepository,
                viewerScope);
        lenient().when(viewerScope.current()).thenReturn(ReviewViewerScope.Viewer.ANONYMOUS);
    }

    @Test
    void 식당_리뷰_목록을_조회하면_리뷰와_다음_커서를_반환한다() {
        List<Review> reviews = LongStream.rangeClosed(1, 6)
                .mapToObj(id -> createReview(id, id, 5, LocalDateTime.of(2026, 7, (int) id, 12, 0)))
                .toList();

        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findLatestPage(RESTAURANT_ID, NONE, null, null, PageRequest.of(0, 6)))
                .willReturn(reviews);
        given(reviewRepository.averageRatingByRestaurantId(RESTAURANT_ID)).willReturn(3.75);
        given(reviewRepository.countByRestaurantIdAndDeletedFalse(RESTAURANT_ID)).willReturn(6L);
        given(reviewRepository.countByRating(RESTAURANT_ID)).willReturn(List.of(
                ratingCount(5, 2L),
                ratingCount(4, 3L),
                ratingCount(3, 1L)
        ));
        UUID profileAssetId = UUID.randomUUID();
        MediaImage profileImage = readyProfileImage(profileAssetId);
        MediaImageRequest profileRequest = new MediaImageRequest(
                profileAssetId, MediaImageRole.PROFILE_AVATAR);
        given(userPort.findProfiles(List.of(1L, 2L, 3L, 4L, 5L))).willReturn(List.of(
                userProfile(1L, "하루", ImageReference.asset(profileAssetId)),
                userProfile(2L, "소라", null),
                userProfile(4L, "민", ImageReference.legacy(
                        "https://cdn.example.com/users/4/profile.jpg")),
                userProfile(5L, "유나", ImageReference.legacy(
                        "https://cdn.example.com/users/5/profile.jpg"))
        ));
        given(mediaPort.findImages(List.of(profileRequest)))
                .willReturn(Map.of(profileRequest, profileImage));
        given(fileStorage.resolveFileUrl(anyString()))
                .willAnswer(invocation -> "https://cdn.example.com/" + invocation.getArgument(0));

        RestaurantReviewResponse response = reviewService.getRestaurantReviews(
                RESTAURANT_ID,
                null,
                null,
                null
        );

        assertThat(response.restaurantId()).isEqualTo(RESTAURANT_ID);
        assertThat(response.averageRating()).isEqualTo(3.8);
        assertThat(response.reviewCount()).isEqualTo(6L);
        assertThat(response.ratingDistribution().five()).isEqualTo(2L);
        assertThat(response.ratingDistribution().four()).isEqualTo(3L);
        assertThat(response.ratingDistribution().three()).isEqualTo(1L);
        assertThat(response.ratingDistribution().two()).isZero();
        assertThat(response.ratingDistribution().one()).isZero();
        assertThat(response.content()).hasSize(5);
        assertThat(response.content().getFirst().reviewerNickname()).isEqualTo("하루");
        assertThat(response.content().getFirst().reviewerProfileImageUrl())
                .isEqualTo(profileImage.defaultSource().url());
        assertThat(response.content().getFirst().reviewerProfileImage())
                .isEqualTo(profileImage);
        assertThat(response.content().get(1).reviewerProfileImageUrl()).isNull();
        assertThat(response.content().get(2).reviewerNickname()).isEqualTo("탈퇴한 회원");
        assertThat(response.content().get(2).reviewerProfileImageUrl()).isNull();
        assertThat(response.content().getFirst().keywords()).containsExactly("친절해요", "음식이 빨리 나와요");
        assertThat(response.content().getFirst().previewImageUrls())
                .containsExactly(
                        "https://cdn.example.com/uploads/reviews/1/1.jpg",
                        "https://cdn.example.com/uploads/reviews/1/2.jpg",
                        "https://cdn.example.com/uploads/reviews/1/3.jpg",
                        "https://cdn.example.com/uploads/reviews/1/4.jpg");
        assertThat(response.content().getFirst().imageCount()).isEqualTo(4);
        assertThat(response.nextCursor()).isEqualTo(5L);
        assertThat(response.hasNext()).isTrue();
        verify(userPort).findProfiles(List.of(1L, 2L, 3L, 4L, 5L));
        verify(mediaPort).findImages(List.of(profileRequest));
        verify(userPort, never()).findById(anyLong());
    }

    @Test
    void 리뷰_목록은_전체_첨부슬롯을_PREVIEW로_한번에_조회한다() {
        Review review = createReview(10L, 7L, 5, LocalDateTime.now());
        UUID assetId = UUID.randomUUID();
        ReviewImage image = ReviewImage.createAsset(assetId, 0);
        ReflectionTestUtils.setField(image, "id", 90L);
        review.replaceImages(List.of(image));
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findLatestPage(RESTAURANT_ID, NONE, null, null, PageRequest.of(0, 6)))
                .willReturn(List.of(review));
        var request = new MediaImageRequest(assetId, MediaImageRole.REVIEW_PREVIEW);
        given(mediaPort.findImages(List.of(request))).willReturn(Map.of(request,
                new MediaImage(assetId, request.role(), MediaImageStatus.PROCESSING, null, List.of())));
        var result = reviewService.getRestaurantReviews(RESTAURANT_ID, null, null, null).content().getFirst();
        assertThat(result.imageCount()).isOne();
        assertThat(result.previewImageUrls()).isEmpty();
        assertThat(result.previewImages().getFirst().reviewImageId()).isEqualTo(90L);
        assertThat(result.previewImages().getFirst().image().status()).isEqualTo(MediaImageStatus.PROCESSING);
        verify(mediaPort).findImages(List.of(request));
        verifyNoInteractions(fileStorage);
    }

    @Test
    void 높은_평점순으로_조회하면_커서_평점과_ID로_다음_페이지를_조회한다() {
        Review cursorReview = createReview(10L, 1L, 4, LocalDateTime.of(2026, 7, 1, 12, 0));

        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findByIdAndRestaurantIdAndDeletedFalse(10L, RESTAURANT_ID))
                .willReturn(Optional.of(cursorReview));
        given(reviewRepository.findRatingHighPage(RESTAURANT_ID, NONE, 4, 10L, PageRequest.of(0, 4)))
                .willReturn(List.of());
        given(reviewRepository.averageRatingByRestaurantId(RESTAURANT_ID)).willReturn(null);
        given(reviewRepository.countByRestaurantIdAndDeletedFalse(RESTAURANT_ID)).willReturn(0L);
        given(reviewRepository.countByRating(RESTAURANT_ID)).willReturn(List.of());

        RestaurantReviewResponse response = reviewService.getRestaurantReviews(
                RESTAURANT_ID,
                "rating-high",
                10L,
                3
        );

        assertThat(response.content()).isEmpty();
        assertThat(response.averageRating()).isZero();
        assertThat(response.nextCursor()).isNull();
        assertThat(response.hasNext()).isFalse();
        verify(reviewRepository).findRatingHighPage(RESTAURANT_ID, NONE, 4, 10L, PageRequest.of(0, 4));
    }

    @Test
    void 낮은_평점순으로_조회하면_커서_평점과_ID로_다음_페이지를_조회한다() {
        Review cursorReview = createReview(10L, 1L, 2, LocalDateTime.of(2026, 7, 1, 12, 0));

        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findByIdAndRestaurantIdAndDeletedFalse(10L, RESTAURANT_ID))
                .willReturn(Optional.of(cursorReview));
        given(reviewRepository.findRatingLowPage(RESTAURANT_ID, NONE, 2, 10L, PageRequest.of(0, 4)))
                .willReturn(List.of());
        given(reviewRepository.averageRatingByRestaurantId(RESTAURANT_ID)).willReturn(null);
        given(reviewRepository.countByRestaurantIdAndDeletedFalse(RESTAURANT_ID)).willReturn(0L);
        given(reviewRepository.countByRating(RESTAURANT_ID)).willReturn(List.of());

        RestaurantReviewResponse response = reviewService.getRestaurantReviews(
                RESTAURANT_ID,
                "rating-low",
                10L,
                3
        );

        assertThat(response.content()).isEmpty();
        assertThat(response.averageRating()).isZero();
        assertThat(response.nextCursor()).isNull();
        assertThat(response.hasNext()).isFalse();
        verify(reviewRepository).findRatingLowPage(RESTAURANT_ID, NONE, 2, 10L, PageRequest.of(0, 4));
    }

    @Test
    void 존재하지_않는_식당의_리뷰를_조회하면_예외가_발생한다() {
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(false);

        assertThatThrownBy(() -> reviewService.getRestaurantReviews(RESTAURANT_ID, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ReviewErrorCode.RESTAURANT_NOT_FOUND));

        verifyNoInteractions(reviewRepository);
    }

    @Test
    void 지원하지_않는_정렬값으로_조회하면_예외가_발생한다() {
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);

        assertThatThrownBy(() -> reviewService.getRestaurantReviews(RESTAURANT_ID, "invalid", null, null))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ReviewErrorCode.UNSUPPORTED_SORT));

        verifyNoInteractions(reviewRepository);
    }

    @Test
    void 유효하지_않은_커서로_조회하면_예외가_발생한다() {
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findByIdAndRestaurantIdAndDeletedFalse(99L, RESTAURANT_ID))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> reviewService.getRestaurantReviews(RESTAURANT_ID, "latest", 99L, 5))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = MediaImageStatus.class, names = {"PROCESSING", "FAILED"})
    void 준비되지_않거나_조회되지_않은_작성자_asset은_기존_URL로_우회하지_않는다(MediaImageStatus status) {
        UUID firstAssetId = UUID.randomUUID();
        UUID secondAssetId = UUID.randomUUID();
        MediaImageRequest firstRequest = new MediaImageRequest(firstAssetId, MediaImageRole.PROFILE_AVATAR);
        MediaImageRequest secondRequest = new MediaImageRequest(secondAssetId, MediaImageRole.PROFILE_AVATAR);
        MediaImage firstImage = status == null ? null
                : new MediaImage(firstAssetId, MediaImageRole.PROFILE_AVATAR, status, null, List.of());
        MediaImage secondImage = status == null ? null
                : new MediaImage(secondAssetId, MediaImageRole.PROFILE_AVATAR, status, null, List.of());
        LocalDateTime createdAt = LocalDateTime.of(2026, 7, 1, 12, 0);
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findLatestPage(RESTAURANT_ID, NONE, null, null, PageRequest.of(0, 5)))
                .willReturn(List.of(
                        createReview(1L, 1L, 5, createdAt),
                        createReview(2L, 1L, 4, createdAt),
                        createReview(3L, 2L, 3, createdAt),
                        createReview(4L, 3L, 2, createdAt)));
        given(userPort.findProfiles(List.of(1L, 2L, 3L))).willReturn(List.of(
                userProfile(1L, "첫작성자", new ImageReference(firstAssetId, "https://legacy/first.jpg")),
                userProfile(2L, "둘째작성자", new ImageReference(secondAssetId, "https://legacy/second.jpg")),
                userProfile(3L, "기존작성자", ImageReference.legacy("https://legacy/third.jpg"))));
        given(mediaPort.findImages(anyCollection())).willReturn(status == null
                ? Map.of() : Map.of(firstRequest, firstImage, secondRequest, secondImage));
        given(fileStorage.resolveFileUrl(anyString()))
                .willAnswer(invocation -> "https://cdn.example.com/" + invocation.getArgument(0));

        var response = reviewService.getRestaurantReviews(RESTAURANT_ID, null, null, 4);

        assertThat(response.content()).hasSize(4);
        assertThat(response.content().get(0).reviewerProfileImageUrl()).isNull();
        assertThat(response.content().get(0).reviewerProfileImage()).isEqualTo(firstImage);
        assertThat(response.content().get(1).reviewerProfileImageUrl()).isNull();
        assertThat(response.content().get(1).reviewerProfileImage()).isEqualTo(firstImage);
        assertThat(response.content().get(2).reviewerProfileImageUrl()).isNull();
        assertThat(response.content().get(2).reviewerProfileImage()).isEqualTo(secondImage);
        assertThat(response.content().get(3).reviewerProfileImageUrl()).isEqualTo("https://legacy/third.jpg");
        assertThat(response.content().get(3).reviewerProfileImage()).isNull();
        verify(userPort).findProfiles(List.of(1L, 2L, 3L));
        verifyNoMoreInteractions(userPort);
        verify(mediaPort).findImages(argThat(requests -> requests.size() == 2
                && requests.containsAll(List.of(firstRequest, secondRequest))));
        verifyNoMoreInteractions(mediaPort);
    }

    @Test
    void 로그인_회원에게는_본인_리뷰와_신고한_리뷰를_표시한다() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 7, 1, 12, 0);
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findLatestPage(RESTAURANT_ID, NONE, null, null, PageRequest.of(0, 6)))
                .willReturn(List.of(
                        createReview(1L, 7L, 5, createdAt),
                        createReview(2L, 8L, 4, createdAt),
                        createReview(3L, 9L, 3, createdAt)));
        given(userPort.findProfiles(anyCollection())).willReturn(List.of());
        given(fileStorage.resolveFileUrl(anyString())).willAnswer(invocation -> invocation.getArgument(0));
        given(viewerScope.current()).willReturn(new ReviewViewerScope.Viewer(7L, java.util.Set.of()));
        given(reviewReportRepository.findReportedReviewIds(7L, List.of(1L, 2L, 3L))).willReturn(List.of(2L));

        var response = reviewService.getRestaurantReviews(RESTAURANT_ID, null, null, null);

        assertThat(response.content()).extracting(ReviewSummaryResponse::mine)
                .containsExactly(true, false, false);
        assertThat(response.content()).extracting(ReviewSummaryResponse::reported)
                .containsExactly(false, true, false);
        verify(reviewReportRepository).findReportedReviewIds(7L, List.of(1L, 2L, 3L));
    }

    @Test
    void 비회원에게는_조회자_기준_값을_계산하지_않는다() {
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(reviewRepository.findLatestPage(RESTAURANT_ID, NONE, null, null, PageRequest.of(0, 6)))
                .willReturn(List.of(createReview(1L, 7L, 5, LocalDateTime.of(2026, 7, 1, 12, 0))));
        given(userPort.findProfiles(anyCollection())).willReturn(List.of());
        given(fileStorage.resolveFileUrl(anyString())).willAnswer(invocation -> invocation.getArgument(0));
        var response = reviewService.getRestaurantReviews(RESTAURANT_ID, null, null, null);

        assertThat(response.content().getFirst().mine()).isFalse();
        assertThat(response.content().getFirst().reported()).isFalse();
        verifyNoInteractions(reviewReportRepository);
    }

    @Test
    void 차단_관계의_작성자는_페이지_조회_전에_제외한다() {
        given(restaurantPort.existsById(RESTAURANT_ID)).willReturn(true);
        given(viewerScope.current()).willReturn(new ReviewViewerScope.Viewer(7L, java.util.Set.of(8L, 9L)));
        given(reviewRepository.findLatestPage(
                argThat(id -> id.equals(RESTAURANT_ID)),
                argThat(ids -> ids.size() == 2 && ids.containsAll(List.of(8L, 9L))),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(PageRequest.of(0, 6))))
                .willReturn(List.of(createReview(1L, 10L, 5, LocalDateTime.of(2026, 7, 1, 12, 0))));
        given(userPort.findProfiles(anyCollection())).willReturn(List.of());
        given(fileStorage.resolveFileUrl(anyString())).willAnswer(invocation -> invocation.getArgument(0));

        var response = reviewService.getRestaurantReviews(RESTAURANT_ID, null, null, null);

        assertThat(response.content()).extracting(ReviewSummaryResponse::reviewId).containsExactly(1L);
        // 평점·리뷰 수 집계는 차단과 무관하게 전체 기준을 유지한다
        verify(reviewRepository).countByRestaurantIdAndDeletedFalse(RESTAURANT_ID);
        verify(reviewRepository).averageRatingByRestaurantId(RESTAURANT_ID);
    }

    private Review createReview(Long id, Long reviewerId, int rating, LocalDateTime createdAt) {
        Review review = Review.create(id, RESTAURANT_ID, reviewerId, rating, "리뷰 내용입니다.");
        review.replaceKeywords(List.of("친절해요", "음식이 빨리 나와요"));
        review.replaceImages(List.of(
                ReviewImage.create("uploads/reviews/%d/1.jpg".formatted(id), 0),
                ReviewImage.create("uploads/reviews/%d/2.jpg".formatted(id), 1),
                ReviewImage.create("uploads/reviews/%d/3.jpg".formatted(id), 2),
                ReviewImage.create("uploads/reviews/%d/4.jpg".formatted(id), 3)));
        ReflectionTestUtils.setField(review, "id", id);
        ReflectionTestUtils.setField(review, "createdAt", createdAt);
        return review;
    }

    private UserProfileInfo userProfile(Long id, String nickname, ImageReference imageReference) {
        return new UserProfileInfo(id, nickname, imageReference);
    }

    private MediaImage readyProfileImage(UUID assetId) {
        String url = "https://cdn.example.com/users/profile/96.webp";
        return new MediaImage(
                assetId,
                MediaImageRole.PROFILE_AVATAR,
                MediaImageStatus.READY,
                new Source(url, 96, 96, "image/webp"),
                List.of(new SourceSet(
                        "image/webp",
                        List.of(new Candidate(url, 96, 96)))));
    }

    private RatingCount ratingCount(Integer rating, Long count) {
        return new RatingCount() {
            @Override
            public Integer getRating() {
                return rating;
            }

            @Override
            public Long getCount() {
                return count;
            }
        };
    }
}
