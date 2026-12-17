package org.sopt.hashi.auth;

import java.util.Optional;

/** 알림 기기 등록이 사용하는 현재 앱 세션 조회 계약. */
public interface AppSessionPort {

    Optional<AppSession> currentAppSession();

    boolean isActive(AppSession session);

    record AppSession(Long userId, String sid) { }
}
