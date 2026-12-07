package org.sopt.hashi.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 리뷰 신고 요청. 신고자는 인증 컨텍스트에서 확인하므로 요청에 포함하지 않는다. */
public record ReportReviewRequest(
        @Schema(description = """
                신고 사유 코드(필수, 하나만 선택).
                GROUNDLESS_MALICIOUS=근거 없이 악의적인 내용,
                OBSCENE_OR_ABUSIVE=음란성 또는 욕설 등 부적절한 내용,
                DEFAMATION_OR_COPYRIGHT=명예훼손 및 저작권 침해,
                OTHER_STORE_REVIEW=다른 매장 리뷰,
                PORTRAIT_OR_PRIVACY=초상권 침해 또는 개인정보 노출,
                PAID_REVIEW=서비스나 메뉴 등 대가를 목적으로 작성된 리뷰,
                FAKE_REVIEW_AGENCY=리뷰 작성 대행 업체를 통해 게재된 허위 리뷰
                """, example = "GROUNDLESS_MALICIOUS", allowableValues = {"GROUNDLESS_MALICIOUS",
                "OBSCENE_OR_ABUSIVE", "DEFAMATION_OR_COPYRIGHT", "OTHER_STORE_REVIEW", "PORTRAIT_OR_PRIVACY",
                "PAID_REVIEW", "FAKE_REVIEW_AGENCY"})
        @NotBlank(message = "신고 사유는 필수입니다")
        String reason,

        @Schema(description = "상세 내용(선택, 최대 1000자). 공백만 입력하면 입력하지 않은 것으로 처리합니다",
                example = "사실과 다른 내용으로 매장을 비방하고 있어요.", nullable = true)
        @Size(max = 1000, message = "상세 내용은 1000자 이하여야 합니다")
        String detail
) {
}
