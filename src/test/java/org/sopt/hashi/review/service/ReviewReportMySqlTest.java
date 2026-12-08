package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewReport;
import org.sopt.hashi.review.domain.ReviewReportReason;
import org.sopt.hashi.review.domain.ReviewReportRepository;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.ReportReviewRequest;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Flyway V58 스키마와 실제 MySQL 유니크 제약·잠금으로 리뷰 신고의 중복 방지를 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "kakao.client-id=test-client-id", "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReviewReportMySqlTest {

    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry registry) throws SQLException {
        SharedMySql.registerDatabase(registry);
    }

    @Autowired ReviewReportService reports;
    @Autowired ReviewRepository reviews;
    @Autowired ReviewReportRepository reportRepository;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    private static long sequence = 0;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 같은_회원의_동시_신고는_한_건만_저장하고_나머지는_이미_신고함으로_응답한다() throws Exception {
        long author = member();
        long reporter = member();
        long reviewId = review(author);
        int attempts = 4;
        var start = new CyclicBarrier(attempts);
        var pool = Executors.newFixedThreadPool(attempts);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(reportAs(reporter, reviewId, start)));
            }
            int succeeded = 0;
            int duplicated = 0;
            for (Future<?> future : futures) {
                try {
                    future.get(30, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException exception) {
                    assertThat(exception.getCause()).isInstanceOfSatisfying(BusinessException.class, error ->
                            assertThat(error.getErrorCode()).isEqualTo(ReviewErrorCode.ALREADY_REPORTED));
                    duplicated++;
                }
            }
            assertThat(succeeded).isEqualTo(1);
            assertThat(duplicated).isEqualTo(attempts - 1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(countReports(reviewId, reporter)).isEqualTo(1);
    }

    @Test
    void 다른_회원은_같은_리뷰를_각각_신고하고_리뷰는_그대로_유지된다() {
        long author = member();
        long first = member();
        long second = member();
        long reviewId = review(author);

        reportNow(first, reviewId, "PAID_REVIEW", null);
        reportNow(second, reviewId, "OTHER_STORE_REVIEW", "a".repeat(1000));

        assertThat(countReports(reviewId, first)).isEqualTo(1);
        assertThat(countReports(reviewId, second)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select char_length(detail) from review_report where reporter_user_id = ?",
                Integer.class, second)).isEqualTo(1000);
        assertThat(reviews.findByIdAndDeletedFalse(reviewId)).isPresent();
    }

    @Test
    void DB_유니크_제약이_같은_회원과_리뷰_조합의_직접_삽입도_막는다() {
        long author = member();
        long reporter = member();
        long reviewId = review(author);
        reportNow(reporter, reviewId, "FAKE_REVIEW_AGENCY", "   ");
        assertThat(jdbc.queryForObject("select detail from review_report where reporter_user_id = ?",
                String.class, reporter)).isNull();

        assertThatThrownBy(() -> jdbc.update("""
                insert into review_report (review_id, reporter_user_id, reason, created_at, updated_at)
                values (?, ?, 'PAID_REVIEW', now(6), now(6))
                """, reviewId, reporter)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void JPA_저장의_중복_예외는_MySQL_중복키_오류코드를_원인으로_가진다() {
        long author = member();
        long reporter = member();
        long reviewId = review(author);
        reportNow(reporter, reviewId, "PAID_REVIEW", null);

        // 서비스는 이 오류코드(1062)일 때만 이미 신고함으로 바꾼다. 실제 드라이버 예외 체인이 그 가정과 맞는지 확인한다.
        assertThatThrownBy(() -> reportRepository.saveAndFlush(
                ReviewReport.create(reviewId, reporter, ReviewReportReason.PAID_REVIEW, null)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(error -> assertThat(sqlErrorCodes(error)).contains(1062));
    }

    @Test
    void 신고한_리뷰_조회는_조회자_본인의_신고만_돌려준다() {
        long author = member();
        long reporter = member();
        long other = member();
        long reported = review(author);
        long notReported = review(author);
        long reportedByOther = review(author);
        reportNow(reporter, reported, "PAID_REVIEW", null);
        reportNow(other, reportedByOther, "PAID_REVIEW", null);
        List<Long> page = List.of(reported, notReported, reportedByOther);

        assertThat(reportRepository.findReportedReviewIds(reporter, page)).containsExactly(reported);
        assertThat(reportRepository.findReportedReviewIds(other, page)).containsExactly(reportedByOther);
    }

    private static List<Integer> sqlErrorCodes(Throwable error) {
        List<Integer> codes = new ArrayList<>();
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException) {
                codes.add(sqlException.getErrorCode());
            }
        }
        return codes;
    }

    @Test
    void 본인_리뷰와_삭제된_리뷰는_신고할_수_없다() {
        long author = member();
        long reporter = member();
        long own = review(author);
        long deleted = review(author);
        Review deletedReview = reviews.findById(deleted).orElseThrow();
        deletedReview.softDelete();
        reviews.saveAndFlush(deletedReview);

        assertThatThrownBy(() -> reportNow(author, own, "PAID_REVIEW", null))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ReviewErrorCode.CANNOT_REPORT_OWN_REVIEW));
        assertThatThrownBy(() -> reportNow(reporter, deleted, "PAID_REVIEW", null))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ReviewErrorCode.NOT_FOUND));
        assertThat(jdbc.queryForObject("select count(*) from review_report where review_id in (?, ?)",
                Integer.class, own, deleted)).isZero();
    }

    private Callable<Void> reportAs(long reporter, long reviewId, CyclicBarrier start) {
        return () -> {
            authenticate(reporter);
            try {
                start.await(10, TimeUnit.SECONDS);
                reports.report(reviewId, new ReportReviewRequest("GROUNDLESS_MALICIOUS", "동시 요청"));
                return null;
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private void reportNow(long reporter, long reviewId, String reason, String detail) {
        authenticate(reporter);
        reports.report(reviewId, new ReportReviewRequest(reason, detail));
    }

    private int countReports(long reviewId, long reporter) {
        return jdbc.queryForObject("select count(*) from review_report where review_id = ? and reporter_user_id = ?",
                Integer.class, reviewId, reporter);
    }

    private long review(long author) {
        long id = ++sequence;
        return reviews.saveAndFlush(Review.create(900_000L + id, 1L, author, 4, "신고 대상 리뷰 내용입니다.")).getId();
    }

    private long member() {
        long id = ++sequence;
        return users.saveAndFlush(User.onboard("report" + id, null, LocalDate.of(2000, 1, 1),
                "0109%07d".formatted(id), "report" + id + "@example.test", null)).getId();
    }

    private void authenticate(long userId) {
        var authentication = new UsernamePasswordAuthenticationToken(new MemberPrincipal(userId), null,
                List.of(new SimpleGrantedAuthority(AuthRoles.USER)));
        authentication.setDetails(java.util.UUID.randomUUID().toString());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
