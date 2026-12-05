package org.sopt.hashi.review.domain;

import java.util.Arrays;
import java.util.Optional;
import lombok.Getter;

/** 리뷰 신고 사유. 기획(REVIEW_REPORT)의 7개 항목만 제공하며 `기타`는 두지 않는다. */
@Getter
public enum ReviewReportReason {

    GROUNDLESS_MALICIOUS("근거 없이 악의적인 내용"),
    OBSCENE_OR_ABUSIVE("음란성 또는 욕설 등 부적절한 내용"),
    DEFAMATION_OR_COPYRIGHT("명예훼손 및 저작권 침해"),
    OTHER_STORE_REVIEW("다른 매장 리뷰"),
    PORTRAIT_OR_PRIVACY("초상권 침해 또는 개인정보 노출"),
    PAID_REVIEW("서비스나 메뉴 등 대가를 목적으로 작성된 리뷰"),
    FAKE_REVIEW_AGENCY("리뷰 작성 대행 업체를 통해 게재된 허위 리뷰");

    private final String label;

    ReviewReportReason(String label) {
        this.label = label;
    }

    public static Optional<ReviewReportReason> fromCode(String code) {
        if (code == null) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(reason -> reason.name().equals(code))
                .findFirst();
    }
}
