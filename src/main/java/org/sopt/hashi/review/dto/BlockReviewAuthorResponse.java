package org.sopt.hashi.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 차단 후 앱이 현재 리뷰 목록에서 바로 제거할 리뷰. 작성자 회원 ID는 노출하지 않는다. */
public record BlockReviewAuthorResponse(
        @Schema(description = "같은 식당에서 차단한 작성자가 쓴 리뷰 ID(최신순). 현재 목록에서 이 ID의 리뷰를 모두 제거합니다",
                example = "[123, 98]")
        List<Long> hiddenReviewIds
) {
    public BlockReviewAuthorResponse {
        hiddenReviewIds = List.copyOf(hiddenReviewIds);
    }
}
