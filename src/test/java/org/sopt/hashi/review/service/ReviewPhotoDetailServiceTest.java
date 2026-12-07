package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImage.Candidate;
import org.sopt.hashi.media.MediaImage.Source;
import org.sopt.hashi.media.MediaImage.SourceSet;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageStatus;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewImage;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.ReviewPhotoDetailResponse.PhotoResponse;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.ErrorCode;
import org.sopt.hashi.shared.storage.FileStorage;
import org.sopt.hashi.user.UserPort;
import org.sopt.hashi.user.UserProfileInfo;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ReviewPhotoDetailServiceTest {

    private static final long RESTAURANT_ID = 1L;
    private static final long REVIEW_ID = 55L;
    private static final long AUTHOR_ID = 9L;
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 11, 1, 12, 0);

    @Mock private ReviewRepository reviewRepository;
    @Mock private RestaurantPort restaurantPort;
    @Mock private UserPort userPort;
    @Mock private MediaPort mediaPort;
    @Mock private FileStorage fileStorage;
    @Mock private ReviewViewerScope viewerScope;

    private ReviewPhotoDetailService service;

    @BeforeEach
    void setUp() {
        service = new ReviewPhotoDetailService(reviewRepository, restaurantPort, userPort, mediaPort, fileStorage,
                viewerScope);
        lenient().when(restaurantPort.existsActiveById(RESTAURANT_ID)).thenReturn(true);
        lenient().when(viewerScope.current()).thenReturn(ReviewViewerScope.Viewer.ANONYMOUS);
        lenient().when(fileStorage.resolveFileUrl(anyString()))
                .thenAnswer(invocation -> "https://cdn.test/" + invocation.getArgument(0));
    }

    @Test
    void 선택한_사진의_위치와_같은_리뷰의_사진_전체와_리뷰_정보를_돌려준다() {
        UUID assetId = UUID.randomUUID();
        Review review = review(List.of(
                ReviewImage.create("legacy-0.jpg", 0),
                ReviewImage.createAsset(assetId, 1),
                ReviewImage.create("legacy-2.jpg", 2)), List.of(501L, 502L, 503L));
        given(reviewRepository.findByIdAndRestaurantIdAndDeletedFalse(REVIEW_ID, RESTAURANT_ID))
                .willReturn(Optional.of(review));
        given(userPort.findProfiles(List.of(AUTHOR_ID)))
                .willReturn(List.of(new UserProfileInfo(AUTHOR_ID, "하루", ImageReference.legacy("https://p/1.jpg"))));
        MediaImageRequest detail = new MediaImageRequest(assetId, MediaImageRole.REVIEW_DETAIL);
        MediaImage ready = readyImage(assetId);
        given(mediaPort.findImages(anyCollection())).willReturn(Map.of(detail, ready));

        var response = service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, 502L);

        assertThat(response.reviewId()).isEqualTo(REVIEW_ID);
        assertThat(response.reviewerNickname()).isEqualTo("하루");
        assertThat(response.reviewerProfileImageUrl()).isEqualTo("https://p/1.jpg");
        assertThat(response.rating()).isEqualTo(4);
        assertThat(response.content()).isEqualTo("사진 상세 리뷰 본문입니다.");
        assertThat(response.keywords()).containsExactly("친절해요");
        assertThat(response.createdAt()).isEqualTo(CREATED_AT);
        assertThat(response.selectedIndex()).isEqualTo(1);
        assertThat(response.photos()).extracting(PhotoResponse::reviewImageId).containsExactly(501L, 502L, 503L);
        assertThat(response.photos()).extracting(PhotoResponse::imageUrl).containsExactly(
                "https://cdn.test/legacy-0.jpg", ready.defaultSource().url(), "https://cdn.test/legacy-2.jpg");
        assertThat(response.photos().get(1).image()).isEqualTo(ready);
        // 사진 수와 무관하게 media 조회는 한 번이다
        verify(mediaPort, times(1)).findImages(anyCollection());
    }

    @Test
    @SuppressWarnings("unchecked")
    void asset_사진이_여러_장이어도_프로필과_함께_media를_한_번에_조회한다() {
        UUID profileAsset = UUID.randomUUID();
        List<UUID> photoAssets = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        givenReview(review(List.of(
                ReviewImage.createAsset(photoAssets.get(0), 0),
                ReviewImage.createAsset(photoAssets.get(1), 1),
                ReviewImage.createAsset(photoAssets.get(2), 2)), List.of(501L, 502L, 503L)));
        given(userPort.findProfiles(List.of(AUTHOR_ID)))
                .willReturn(List.of(new UserProfileInfo(AUTHOR_ID, "하루", ImageReference.asset(profileAsset))));
        given(mediaPort.findImages(anyCollection())).willReturn(Map.of());

        var response = service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, null);

        assertThat(response.photos()).hasSize(3);
        ArgumentCaptor<Collection<MediaImageRequest>> requests = ArgumentCaptor.forClass(Collection.class);
        verify(mediaPort, times(1)).findImages(requests.capture());
        assertThat(requests.getValue()).containsExactlyInAnyOrder(
                new MediaImageRequest(profileAsset, MediaImageRole.PROFILE_AVATAR),
                new MediaImageRequest(photoAssets.get(0), MediaImageRole.REVIEW_DETAIL),
                new MediaImageRequest(photoAssets.get(1), MediaImageRole.REVIEW_DETAIL),
                new MediaImageRequest(photoAssets.get(2), MediaImageRole.REVIEW_DETAIL));
    }

    @Test
    void 선택한_사진이_없으면_첫_사진부터_보여준다() {
        givenReview(review(List.of(ReviewImage.create("a.jpg", 0)), List.of(501L)));
        given(userPort.findProfiles(List.of(AUTHOR_ID))).willReturn(List.of());

        var response = service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, null);

        assertThat(response.selectedIndex()).isZero();
        assertThat(response.reviewerNickname()).isEqualTo("탈퇴한 회원");
        assertThat(response.reviewerProfileImageUrl()).isNull();
        verifyNoInteractions(mediaPort);
    }

    @Test
    void 이_리뷰에_없는_사진을_선택하면_상세보기를_열지_않는다() {
        givenReview(review(List.of(ReviewImage.create("a.jpg", 0)), List.of(501L)));

        assertError(() -> service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, 999L), ReviewErrorCode.REVIEW_PHOTO_NOT_FOUND);
    }

    @Test
    void 사진이_없는_리뷰는_상세보기를_열지_않는다() {
        givenReview(review(List.of(), List.of()));

        assertError(() -> service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, null), ReviewErrorCode.REVIEW_PHOTO_NOT_FOUND);
    }

    @Test
    void 다른_식당이거나_삭제된_리뷰는_404다() {
        given(reviewRepository.findByIdAndRestaurantIdAndDeletedFalse(REVIEW_ID, RESTAURANT_ID))
                .willReturn(Optional.empty());

        assertError(() -> service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, null), ReviewErrorCode.NOT_FOUND);
        verifyNoInteractions(userPort, mediaPort);
    }

    @Test
    void 차단_관계_작성자의_리뷰는_404다() {
        givenReview(review(List.of(ReviewImage.create("a.jpg", 0)), List.of(501L)));
        given(viewerScope.current()).willReturn(new ReviewViewerScope.Viewer(7L, Set.of(AUTHOR_ID)));

        assertError(() -> service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, null), ReviewErrorCode.NOT_FOUND);
        verifyNoInteractions(userPort, mediaPort);
    }

    @Test
    void 없거나_삭제된_식당은_404다() {
        given(restaurantPort.existsActiveById(RESTAURANT_ID)).willReturn(false);

        assertError(() -> service.getReviewPhotos(RESTAURANT_ID, REVIEW_ID, null), ReviewErrorCode.RESTAURANT_NOT_FOUND);
        verifyNoInteractions(reviewRepository);
    }

    private void givenReview(Review review) {
        given(reviewRepository.findByIdAndRestaurantIdAndDeletedFalse(REVIEW_ID, RESTAURANT_ID))
                .willReturn(Optional.of(review));
    }

    private Review review(List<ReviewImage> images, List<Long> imageIds) {
        Review review = Review.create(1L, RESTAURANT_ID, AUTHOR_ID, 4, "사진 상세 리뷰 본문입니다.");
        review.replaceKeywords(List.of("STAFF_IS_KIND"));
        review.replaceImages(images);
        for (int i = 0; i < images.size(); i++) {
            ReflectionTestUtils.setField(images.get(i), "id", imageIds.get(i));
        }
        ReflectionTestUtils.setField(review, "id", REVIEW_ID);
        ReflectionTestUtils.setField(review, "createdAt", CREATED_AT);
        return review;
    }

    private MediaImage readyImage(UUID assetId) {
        String url = "https://cdn.test/review/detail.webp";
        return new MediaImage(assetId, MediaImageRole.REVIEW_DETAIL, MediaImageStatus.READY,
                new Source(url, 1080, 1080, "image/webp"),
                List.of(new SourceSet("image/webp", List.of(new Candidate(url, 1080, 1080)))));
    }

    private void assertError(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(expected));
    }
}
