package org.sopt.hashi.reservation.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.LocalDateTime;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 어디든 예약 식당명·주소는 각각 최대 200자다(ANYWHERE_RESERVATION). */
class CreateAnywhereReservationRequestValidationTest {

    private static ValidatorFactory factory;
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

    private static CreateAnywhereReservationRequest request(String name, String address) {
        return new CreateAnywhereReservationRequest("예약자", name, address, LocalDateTime.of(2090, 1, 1, 18, 0),
                1, 0, 0, null, 0L, 4000L);
    }

    private static Set<String> invalidFields(CreateAnywhereReservationRequest request) {
        Set<ConstraintViolation<CreateAnywhereReservationRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());
    }

    @ParameterizedTest(name = "{0}자 → 허용 {1}")
    @CsvSource({"1,true", "199,true", "200,true", "201,false", "255,false"})
    void 식당명과_주소는_각각_200자까지_받는다(int length, boolean allowed) {
        String text = "가".repeat(length);
        assertThat(invalidFields(request(text, "도쿄")).contains("restaurantName")).isEqualTo(!allowed);
        assertThat(invalidFields(request("식당", text)).contains("restaurantAddress")).isEqualTo(!allowed);
    }

    @ParameterizedTest
    @CsvSource({"'   '", "''"})
    void 공백만_입력한_식당명과_주소는_거절한다(String blank) {
        assertThat(invalidFields(request(blank, blank))).contains("restaurantName", "restaurantAddress");
    }
}
