package org.sopt.hashi.user.web;

import org.sopt.hashi.auth.OnboardingSessions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.shared.exception.GlobalExceptionHandler;
import org.sopt.hashi.user.service.OnboardingService;
import org.sopt.hashi.user.service.UserProfileService;
import org.sopt.hashi.user.service.UserWithdrawalService;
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
        controllers = UserController.class,
        excludeFilters = @Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = {OnboardingJwtIssuer.class, JwtAuthenticationFilter.class}))
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class UserControllerTest {

    @MockitoBean OnboardingSessions onboardingSessions;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OnboardingService onboardingService;

    @MockitoBean
    private UserProfileService userProfileService;

    @MockitoBean
    private UserWithdrawalService userWithdrawalService;

    @Test
    void 온보딩은_legacy_key와_asset_ID를_함께_받으면_400으로_거부한다() throws Exception {
        mockMvc.perform(post("/api/v1/users/onboarding")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nickname": "하시",
                                  "nameEng": "HASHI",
                                  "birthDate": "1998-01-01",
                                  "phone": "01012345678",
                                  "email": "hashi@example.com",
                                  "profileImageKey": "profiles/legacy.jpg",
                                  "profileImageAssetId": "a3af06f1-4ef2-46f8-a489-2347fb840447"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"));

        verifyNoInteractions(onboardingService);
    }

    @Test
    void 탈퇴는_DELETE_me로_호출되고_USER_204를_내린다() throws Exception {
        mockMvc.perform(delete("/api/v1/users/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("USER-204"));

        verify(userWithdrawalService).withdraw();
    }
}
