package org.sopt.hashi.auth;

import java.util.Optional;

/** 알림 기기 등록과 심사 데이터 분리에 사용하는 현재 앱 세션 조회 계약. */
public interface AppSessionPort {

    Optional<AppSession> currentAppSession();

    boolean isActive(AppSession session);

    /** 활성 심사 앱과 그 WebView에서만 같은 불투명한 키를 반환한다. 세션이 없거나 해제됐으면 401. */
    String requireStoreReviewScope();

    record AppSession(Long userId, String sid) { }
}
