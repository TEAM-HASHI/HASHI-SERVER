package org.sopt.hashi.review.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ReviewReportTest {

    @Test
    void 신고_사유는_기획의_7개_항목만_제공하고_기타는_없다() {
        assertThat(ReviewReportReason.values()).hasSize(7);
        assertThat(ReviewReportReason.values()).extracting(ReviewReportReason::getLabel).containsExactly(
                "근거 없이 악의적인 내용",
                "음란성 또는 욕설 등 부적절한 내용",
                "명예훼손 및 저작권 침해",
                "다른 매장 리뷰",
                "초상권 침해 또는 개인정보 노출",
                "서비스나 메뉴 등 대가를 목적으로 작성된 리뷰",
                "리뷰 작성 대행 업체를 통해 게재된 허위 리뷰");
        assertThat(ReviewReportReason.fromCode("ETC")).isEmpty();
        assertThat(ReviewReportReason.fromCode("paid_review")).isEmpty();
        assertThat(ReviewReportReason.fromCode(null)).isEmpty();
        assertThat(ReviewReportReason.fromCode("PAID_REVIEW")).contains(ReviewReportReason.PAID_REVIEW);
    }

    @Test
    void 상세_내용은_선택이며_공백만_입력하면_비운다() {
        assertThat(ReviewReport.create(1L, 2L, ReviewReportReason.PAID_REVIEW, null).getDetail()).isNull();
        assertThat(ReviewReport.create(1L, 2L, ReviewReportReason.PAID_REVIEW, " \n ").getDetail()).isNull();
        assertThat(ReviewReport.create(1L, 2L, ReviewReportReason.PAID_REVIEW, " 내용 ").getDetail())
                .isEqualTo(" 내용 ");
    }

    @Test
    void 상세_내용은_1000자까지_허용한다() {
        assertThat(ReviewReport.create(1L, 2L, ReviewReportReason.PAID_REVIEW, "가".repeat(1000)).getDetail())
                .hasSize(1000);
        assertThatThrownBy(() -> ReviewReport.create(1L, 2L, ReviewReportReason.PAID_REVIEW, "가".repeat(1001)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
