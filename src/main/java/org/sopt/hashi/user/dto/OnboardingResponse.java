package org.sopt.hashi.user.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.sopt.hashi.auth.AppTokenResponse;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OnboardingResponse(Long userId, AppTokenResponse tokens) {
    public OnboardingResponse(Long userId) {
        this(userId, null);
    }
}
