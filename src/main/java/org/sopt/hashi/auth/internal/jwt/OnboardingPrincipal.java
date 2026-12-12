package org.sopt.hashi.auth.internal.jwt;

/** 카카오 actorId는 양수 카카오 ID, Apple은 auth_account 행 ID의 음수다. */
public record OnboardingPrincipal(Long actorId, boolean app) {
    public OnboardingPrincipal(Long kakaoId) {
        this(kakaoId, false);
    }

    public OnboardingPrincipal {
        if (actorId == null || actorId == 0 || (!app && actorId < 0)) {
            throw new IllegalArgumentException("Invalid onboarding actor");
        }
    }

    public boolean isApple() {
        return actorId < 0;
    }
}
