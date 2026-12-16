package org.sopt.hashi.auth;

/** 심사 전용 회원. 자동 증가 회원 번호와 겹치지 않으며 요청이나 설정에서 ID를 받지 않는다. */
public interface StoreReviewAccount {
    long USER_ID = -9_000_001L;

    /** 첫 로그인에 가입·전화 인증과 예시 데이터를 준비하고 식별자가 다른 회원과 충돌하면 false를 반환한다. */
    default boolean prepare() { return false; }

    default long prepare(Long linkedUserId) {
        return prepare() ? USER_ID : 0;
    }
}
