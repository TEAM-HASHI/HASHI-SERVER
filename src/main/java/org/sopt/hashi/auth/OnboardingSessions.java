package org.sopt.hashi.auth;

import jakarta.servlet.http.HttpServletResponse;

/** 회원 생성 트랜잭션 커밋 후 인증 채널에 맞는 세션을 발급한다. */
public interface OnboardingSessions {
    AppTokenResponse complete(long userId, HttpServletResponse response);
}
