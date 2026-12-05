package org.sopt.hashi.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import org.sopt.hashi.media.MediaImage;

/** 리뷰 사진 상세보기. 선택한 사진이 속한 리뷰의 정보와 그 리뷰의 모든 사진을 표시 순서대로 담는다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReviewPhotoDetailResponse(
        Long reviewId,
        Long restaurantId,
        @Schema(description = "작성자 닉네임. 탈퇴 회원은 익명 닉네임(프로필 이미지 없음)") String reviewerNickname,
        @Schema(description = "작성자 프로필 URL. 없으면 생략", nullable = true) String reviewerProfileImageUrl,
        @Schema(description = "작성자 프로필 asset 상태·반응형 후보. 없으면 생략", nullable = true)
        MediaImage reviewerProfileImage,
        int rating,
        String content,
        @Schema(description = "리뷰 키워드 표시 문구") List<String> keywords,
        LocalDateTime createdAt,
        @Schema(description = "photos에서 처음 보여줄 사진의 위치(0부터). selectedReviewImageId를 생략하면 0", example = "1")
        int selectedIndex,
        @Schema(description = "같은 리뷰의 사진 전체. 리뷰에 등록한 순서") List<PhotoResponse> photos
) {
    public ReviewPhotoDetailResponse {
        keywords = List.copyOf(keywords);
        photos = List.copyOf(photos);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PhotoResponse(
            Long reviewImageId,
            int displayOrder,
            @Schema(description = "표시 URL. 처리 중·실패·조회 결과가 없는 asset은 null이며 기본 이미지를 표시합니다",
                    nullable = true)
            String imageUrl,
            @Schema(description = "asset의 상태·반응형 후보(REVIEW_DETAIL). legacy 사진은 null", nullable = true)
            MediaImage image
    ) {
    }
}
