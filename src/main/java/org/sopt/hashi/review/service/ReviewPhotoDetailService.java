package org.sopt.hashi.review.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageSelection;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewImage;
import org.sopt.hashi.review.domain.ReviewKeyword;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.ReviewImageResponse;
import org.sopt.hashi.review.dto.ReviewPhotoDetailResponse;
import org.sopt.hashi.review.dto.ReviewPhotoDetailResponse.PhotoResponse;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.storage.FileStorage;
import org.sopt.hashi.user.UserPort;
import org.sopt.hashi.user.UserProfileInfo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 리뷰 사진 상세보기. 식당 사진 탭과 리뷰 카드에서 선택한 리뷰 사진을 원본 리뷰 정보와 함께 보여준다.
 * 리뷰 목록과 같은 조회자 기준(삭제·차단 제외)을 적용한다. 식당 대표·메뉴 사진은 이 API의 대상이 아니다.
 */
@Service
@Transactional(readOnly = true)
public class ReviewPhotoDetailService {

    private static final String WITHDRAWN_REVIEWER_NICKNAME = "탈퇴한 회원";

    private final ReviewRepository reviewRepository;
    private final RestaurantPort restaurantPort;
    private final UserPort userPort;
    private final MediaPort mediaPort;
    private final FileStorage fileStorage;
    private final ReviewViewerScope viewerScope;

    public ReviewPhotoDetailService(
            ReviewRepository reviewRepository,
            RestaurantPort restaurantPort,
            UserPort userPort,
            MediaPort mediaPort,
            FileStorage fileStorage,
            ReviewViewerScope viewerScope
    ) {
        this.reviewRepository = reviewRepository;
        this.restaurantPort = restaurantPort;
        this.userPort = userPort;
        this.mediaPort = mediaPort;
        this.fileStorage = fileStorage;
        this.viewerScope = viewerScope;
    }

    public ReviewPhotoDetailResponse getReviewPhotos(Long restaurantId, Long reviewId, Long selectedReviewImageId) {
        if (!restaurantPort.existsActiveById(restaurantId)) {
            throw new BusinessException(ReviewErrorCode.RESTAURANT_NOT_FOUND);
        }
        // 다른 식당의 리뷰, 삭제된 리뷰, 차단 관계 작성자의 리뷰는 존재 여부를 구분하지 않고 404로 응답한다.
        Review review = reviewRepository.findByIdAndRestaurantIdAndDeletedFalse(reviewId, restaurantId)
                .filter(found -> viewerScope.current().canSee(found.getUserId()))
                .orElseThrow(() -> new BusinessException(ReviewErrorCode.NOT_FOUND));
        List<ReviewImage> images = review.getImages();
        if (images.isEmpty()) {
            throw new BusinessException(ReviewErrorCode.REVIEW_PHOTO_NOT_FOUND);
        }
        int selectedIndex = selectedIndex(images, selectedReviewImageId);

        UserProfileInfo reviewer = userPort.findProfiles(List.of(review.getUserId())).stream()
                .findFirst().orElse(null);
        ImageReference profileReference = reviewer == null ? null : reviewer.profileImageReference();
        Map<MediaImageRequest, MediaImage> loaded = loadImages(profileReference, images);
        MediaImageSelection profile = selectProfile(profileReference, loaded);
        List<ReviewImageResponse> projected = ReviewImageProjection.project(
                images, MediaImageRole.REVIEW_DETAIL, loaded, fileStorage);

        return new ReviewPhotoDetailResponse(
                review.getId(),
                review.getRestaurantId(),
                reviewer == null ? WITHDRAWN_REVIEWER_NICKNAME : reviewer.nickname(),
                profile.url(),
                profile.image(),
                review.getRating(),
                review.getContent(),
                review.getKeywords().stream().map(ReviewKeyword::labelOfStoredValue).toList(),
                review.getCreatedAt(),
                selectedIndex,
                projected.stream()
                        .map(image -> new PhotoResponse(image.reviewImageId(), image.displayOrder(),
                                image.displayUrl(), image.image()))
                        .toList());
    }

    private static int selectedIndex(List<ReviewImage> images, Long selectedReviewImageId) {
        if (selectedReviewImageId == null) {
            return 0;
        }
        for (int index = 0; index < images.size(); index++) {
            if (selectedReviewImageId.equals(images.get(index).getId())) {
                return index;
            }
        }
        throw new BusinessException(ReviewErrorCode.REVIEW_PHOTO_NOT_FOUND);
    }

    /** 프로필과 리뷰 사진 asset을 한 번에 조회한다. 사진 수와 무관하게 media 조회는 최대 1회다. */
    private Map<MediaImageRequest, MediaImage> loadImages(ImageReference profile, List<ReviewImage> images) {
        List<MediaImageRequest> requests = new ArrayList<>();
        if (profile != null && profile.assetId() != null) {
            requests.add(new MediaImageRequest(profile.assetId(), MediaImageRole.PROFILE_AVATAR));
        }
        requests.addAll(ReviewImageProjection.requests(images, MediaImageRole.REVIEW_DETAIL));
        return requests.isEmpty() ? Map.of() : mediaPort.findImages(requests);
    }

    private static MediaImageSelection selectProfile(ImageReference reference,
                                                     Map<MediaImageRequest, MediaImage> loaded) {
        if (reference == null) {
            return MediaImageSelection.from(null, null);
        }
        MediaImage image = reference.assetId() == null ? null
                : loaded.get(new MediaImageRequest(reference.assetId(), MediaImageRole.PROFILE_AVATAR));
        return MediaImageSelection.from(reference, image);
    }
}
