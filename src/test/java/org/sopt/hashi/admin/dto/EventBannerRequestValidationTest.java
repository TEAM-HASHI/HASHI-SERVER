package org.sopt.hashi.admin.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

class EventBannerRequestValidationTest {
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final UUID IMAGE = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @AfterAll
    static void 검증기를_닫는다() {
        FACTORY.close();
    }

    @Test
    void 배너_저장은_이미지가_필수이고_이동_주소는_생략할_수_있다() {
        assertThat(messages(new SaveEventBannerRequest(null, "https://hashi.example"))).containsExactly("이미지는 필수입니다");
        assertThat(messages(new SaveEventBannerRequest(IMAGE, null))).isEmpty();
        assertThat(new SaveEventBannerRequest(IMAGE, null).toCommand().linkUrl()).isNull();
    }

    @Test
    void 이동_주소는_2000자를_넘을_수_없다() {
        assertThat(messages(new SaveEventBannerRequest(IMAGE, "https://hashi.example/" + "a".repeat(1979))))
                .containsExactly("이동 주소는 2000자 이하여야 합니다");
    }

    @Test
    void 순서_변경은_활성_배너_ID를_1개_이상_5개_이하로_빠짐없이_받는다() {
        assertThat(messages(new ReorderEventBannersRequest(null))).containsExactly("배너 순서 목록은 필수입니다");
        assertThat(messages(new ReorderEventBannersRequest(List.of()))).contains("배너 순서 목록은 필수입니다");
        assertThat(messages(new ReorderEventBannersRequest(List.of(1L, 2L, 3L, 4L, 5L, 6L))))
                .containsExactly("활성 배너는 5개 이하여야 합니다");
        assertThat(messages(new ReorderEventBannersRequest(Arrays.asList(1L, null))))
                .containsExactly("배너 ID는 비어 있을 수 없습니다");
        assertThat(messages(new ReorderEventBannersRequest(List.of(3L, 1L, 2L)))).isEmpty();
    }

    private static List<String> messages(Object request) {
        Set<ConstraintViolation<Object>> violations = VALIDATOR.validate(request);
        return violations.stream().map(ConstraintViolation::getMessage).toList();
    }
}
