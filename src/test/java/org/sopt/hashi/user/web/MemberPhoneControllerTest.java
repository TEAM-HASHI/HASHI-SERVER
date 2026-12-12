package org.sopt.hashi.user.web;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.shared.exception.GlobalExceptionHandler;
import org.sopt.hashi.user.service.MemberPhoneService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(
        controllers = MemberPhoneController.class,
        excludeFilters = @Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = {OnboardingJwtIssuer.class, JwtAuthenticationFilter.class}))
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class MemberPhoneControllerTest {
    @Autowired MockMvc mockMvc;
    @MockitoBean MemberPhoneService phone;

    @Test
    void 본문이_없거나_비어_있는_기존_호출은_저장된_번호를_인증하고_phone을_보내면_그_번호로_전달한다() throws Exception {
        UUID challengeId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/users/me/phone/challenges")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/me/phone/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"challengeId\":\"" + challengeId + "\"}")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/me/phone/challenges").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/me/phone/challenges").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        // 본문 없이 JSON이 아닌 Content-Type만 붙여 보내던 호출도 이전처럼 받는다.
        mockMvc.perform(post("/api/v1/users/me/phone/challenges").contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/me/phone/challenges").contentType(MediaType.TEXT_PLAIN))
                .andExpect(status().isOk());
        verify(phone, org.mockito.Mockito.times(5)).issue(null);
        verify(phone).confirm(challengeId, null);

        mockMvc.perform(post("/api/v1/users/me/phone/challenges").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"01022223333\"}")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/me/phone/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"challengeId\":\"" + challengeId + "\",\"phone\":\"01022223333\"}")).andExpect(status().isOk());
        verify(phone).issue("01022223333");
        verify(phone).confirm(challengeId, "01022223333");
    }

    @Test
    void 형식이_맞지_않는_번호와_JSON이_아닌_본문은_서비스를_호출하지_않고_거절한다() throws Exception {
        // 새 번호를 보내려던 요청을 저장된 번호 발급으로 처리하면 앞서 받은 새 번호 인증까지 지워진다.
        mockMvc.perform(post("/api/v1/users/me/phone/challenges").contentType(MediaType.TEXT_PLAIN)
                .content("{\"phone\":\"01022223333\"}")).andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(post("/api/v1/users/me/phone/challenges").content("{\"phone\":\"01022223333\"}"))
                .andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(post("/api/v1/users/me/phone/challenges").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"0212345678\"}")).andExpect(status().isBadRequest());
        verifyNoInteractions(phone);
    }
}
