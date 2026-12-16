package org.sopt.hashi.auth;

/** 심사 신원 연결과 같은 트랜잭션에서 회원을 준비하기 위해 user가 구현하는 계약. */
public interface StoreReviewAccount {

    /** 연결이 없으면 새 회원을 만든다. 기존 연결의 회원 정보가 일치하지 않으면 0을 반환한다. */
    long prepare(Long linkedUserId);
}
