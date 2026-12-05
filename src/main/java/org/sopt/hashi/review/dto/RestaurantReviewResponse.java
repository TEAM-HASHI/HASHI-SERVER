package org.sopt.hashi.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDateTime;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.sopt.hashi.media.MediaImage;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record RestaurantReviewResponse(
        Long restaurantId,
        double averageRating,
        long reviewCount,
        RatingDistributionResponse ratingDistribution,
        List<ReviewSummaryResponse> content,
        Long nextCursor,
        boolean hasNext
) {

    public record RatingDistributionResponse(
            long five,
            long four,
            long three,
            long two,
            long one
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReviewSummaryResponse(
            Long reviewId,
            String reviewerNickname,
            String reviewerProfileImageUrl,
            MediaImage reviewerProfileImage,
            int rating,
            String content,
            List<String> keywords,
            List<String> previewImageUrls,
            List<ReviewImageResponse> previewImages,
            int imageCount,
            LocalDateTime createdAt,
            @Schema(description = "조회자 본인이 작성한 리뷰인지. 비회원은 항상 false. true면 차단·신고 메뉴를 표시하지 않습니다")
            boolean mine,
            @Schema(description = "조회자가 이미 신고한 리뷰인지. 비회원은 항상 false. true면 신고하기 선택 시 안내 토스트를 표시합니다")
            boolean reported
    ) {
    }
}
