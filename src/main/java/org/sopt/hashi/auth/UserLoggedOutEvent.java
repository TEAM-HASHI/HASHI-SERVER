package org.sopt.hashi.auth;

/**
 * 회원 로그아웃 이벤트 — 로그아웃한 기기에 묶인 후속 정리(알림 기기 연결 해제 등)를 구독 모듈이 각자 처리한다.
 * auth는 도메인 모듈을 되참조하지 않으므로 직접 호출하지 않고 이벤트로만 알린다(auth.md §1).
 *
 * <p>로그아웃 요청이 UUID v4 형식의 설치 ID로 기기를 밝힌 경우에만 발행한다. 설치 ID는 클라이언트가 보낸 값이며
 * auth는 그 기기가 누구 것인지 검증하지 않는다 — 구독 모듈은 그 기기가 이 회원에 연결돼 있을 때만 처리해야 한다.
 *
 * @param userId         로그아웃한 회원
 * @param installationId 로그아웃 요청의 {@code X-Installation-Id} 헤더 값
 * @param appSessionId   WebView의 부모 앱 세션 ID
 */
public record UserLoggedOutEvent(Long userId, String installationId, String appSessionId) {

    public UserLoggedOutEvent(Long userId, String installationId) {
        this(userId, installationId, null);
    }

    /** 설치 ID는 기기 설정에 접근하는 유일한 식별자라, 리스너 실패 로그 등에 이벤트가 찍혀도 드러나지 않게 가린다. */
    @Override
    public String toString() {
        return "UserLoggedOutEvent[userId=" + userId + ", installationId=***]";
    }
}
