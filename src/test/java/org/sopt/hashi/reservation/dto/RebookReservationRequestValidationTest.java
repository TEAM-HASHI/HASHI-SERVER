package org.sopt.hashi.reservation.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

class RebookReservationRequestValidationTest {

    private static final LocalDateTime FUTURE = LocalDateTime.of(2090, 4, 2, 19, 0);
    private static jakarta.validation.ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static RebookReservationRequest request(LocalDateTime at, Long usedPoint, Long amount, String name,
                                                    Integer adult, Integer teen, Integer child, String note) {
        return new RebookReservationRequest(at, usedPoint, amount, name, adult, teen, child, note);
    }

    private boolean valid(RebookReservationRequest request) {
        return validator.validate(request).isEmpty();
    }

    @Test
    void 이전_버전_요청과_전체_입력_요청을_받는다() {
        assertThat(valid(new RebookReservationRequest(FUTURE, 0L))).isTrue();
        assertThat(valid(request(FUTURE, 500L, 3500L, "예약자", 1, 0, 0, null))).isTrue();
        assertThat(valid(request(FUTURE, 4000L, 0L, "예약자", 0, 0, 1, "창가"))).isTrue();
    }

    @Test
    void 예약자명_인원_요청사항은_함께_보내거나_함께_생략한다() {
        assertThat(valid(request(FUTURE, 0L, null, "예약자", null, null, null, null))).isFalse();
        assertThat(valid(request(FUTURE, 0L, null, null, 1, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, 0L, null, null, null, null, null, "요청사항만"))).isFalse();
    }

    @Test
    void 입력값_경계를_검증한다() {
        assertThat(valid(request(FUTURE, 0L, null, "  ", 1, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, 0L, null, "예약자", 0, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, 0L, null, "예약자", 101, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, 4001L, null, "예약자", 1, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, -1L, null, "예약자", 1, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, 0L, -1L, "예약자", 1, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, null, null, "예약자", 1, 0, 0, null))).isFalse();
        // 지난 일시는 형식 검증이 아니라 서비스에서 판단한다 — 같은 내용 재전송은 기존 예약을 돌려줘야 한다
        assertThat(valid(request(LocalDateTime.of(2000, 1, 1, 0, 0), 0L, null, "예약자", 1, 0, 0, null))).isTrue();
        assertThat(valid(request(null, 0L, null, "예약자", 1, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, 0L, null, "가".repeat(51), 1, 0, 0, null))).isFalse();
        assertThat(valid(request(FUTURE, 0L, null, "예약자", 1, 0, 0, "가".repeat(1001)))).isFalse();
    }

    @Test
    void 이전_버전_앱의_두_필드_JSON을_역직렬화한다() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        RebookReservationRequest parsed = mapper.readValue(
                "{\"reservedAt\":\"2090-04-02T19:00:00\",\"usedPoint\":500}", RebookReservationRequest.class);
        assertThat(parsed.reservedAt()).isEqualTo(FUTURE);
        assertThat(parsed.usedPoint()).isEqualTo(500L);
        assertThat(parsed.hasReservationInfo()).isFalse();
        assertThat(valid(parsed)).isTrue();
    }
}
