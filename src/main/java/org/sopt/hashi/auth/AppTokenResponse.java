package org.sopt.hashi.auth;

public record AppTokenResponse(String accessToken, String refreshToken, long accessExpiresIn, long refreshExpiresIn) {
    @Override public String toString() { return "AppTokenResponse[redacted]"; }
}
