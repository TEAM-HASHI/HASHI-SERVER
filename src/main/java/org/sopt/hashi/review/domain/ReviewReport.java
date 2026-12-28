package org.sopt.hashi.review.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.sopt.hashi.BaseTimeEntity;

/** 회원이 다른 회원의 리뷰를 신고한 기록. 신고는 리뷰의 노출 상태를 바꾸지 않는다. */
@Getter
@Entity
@Table(name = "review_report", uniqueConstraints = @UniqueConstraint(
        name = "uk_review_report_reporter_review", columnNames = {"reporter_user_id", "review_id"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReviewReport extends BaseTimeEntity {

    public static final int MAX_DETAIL_LENGTH = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "review_id", nullable = false)
    private Long reviewId;

    @Column(name = "reporter_user_id", nullable = false)
    private Long reporterUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 40, nullable = false)
    private ReviewReportReason reason;

    @Column(name = "detail", length = MAX_DETAIL_LENGTH)
    private String detail;

    private ReviewReport(Long reviewId, Long reporterUserId, ReviewReportReason reason, String detail) {
        this.reviewId = Objects.requireNonNull(reviewId);
        this.reporterUserId = Objects.requireNonNull(reporterUserId);
        this.reason = Objects.requireNonNull(reason);
        this.detail = normalizeDetail(detail);
    }

    public static ReviewReport create(Long reviewId, Long reporterUserId, ReviewReportReason reason, String detail) {
        return new ReviewReport(reviewId, reporterUserId, reason, detail);
    }

    /** 공백만 입력한 상세 내용은 입력하지 않은 것으로 본다. 입력한 내용은 그대로 보관한다. */
    private static String normalizeDetail(String detail) {
        if (detail == null || detail.isBlank()) {
            return null;
        }
        if (detail.length() > MAX_DETAIL_LENGTH) {
            throw new IllegalArgumentException("review report detail must be at most 1000 characters");
        }
        return detail;
    }
}
