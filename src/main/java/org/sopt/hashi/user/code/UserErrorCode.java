package org.sopt.hashi.user.code;

import lombok.Getter;
import org.sopt.hashi.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 회원(가입·프로필·탈퇴)·식당 컬렉션 관련 에러 코드.
 */
@Getter
public enum UserErrorCode implements ErrorCode {

    // 중복 문구는 기능명세(PROFILE_NEW·MYP-002)의 입력창 하단 문구와 같게 둔다 — 중복 확인 API도 이 문구를 그대로 내린다
    DUPLICATE_NICKNAME(HttpStatus.CONFLICT, "USER-001", "중복된 닉네임입니다."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "USER-002", "중복된 이메일입니다."),
    DUPLICATE_PHONE(HttpStatus.CONFLICT, "USER-003", "이미 가입된 휴대폰 번호예요. 기존에 가입한 방법으로 로그인해 주세요."),
    // 내 정보 수정의 번호 중복 — 앱이 같은 입력란 오류로 다루도록 코드는 USER-003을 그대로 쓰고 문구만 수정 화면 것으로 내린다
    DUPLICATE_MEMBER_PHONE(HttpStatus.CONFLICT, "USER-003", "이미 사용 중인 휴대폰 번호예요."),
    // 사전 검사와 저장 사이의 동시 가입 경합에서, 어느 필드인지 특정할 수 없을 때의 폴백(409)
    DUPLICATE_USER_INFO(HttpStatus.CONFLICT, "USER-004", "이미 사용 중인 가입 정보입니다"),
    // 토큰은 유효하나 회원 레코드가 없는 경우(탈퇴 직후 잔여 토큰 등)
    NOT_FOUND(HttpStatus.NOT_FOUND, "USER-005", "회원을 찾을 수 없습니다"),

    // 식당 컬렉션(#216) — 타인의 컬렉션 편집·타인의 비공개 컬렉션 열람도 존재를 숨기기 위해 COLLECTION_NOT_FOUND로 응답한다
    COLLECTION_NOT_FOUND(HttpStatus.NOT_FOUND, "USER-006", "컬렉션을 찾을 수 없습니다"),
    DUPLICATE_COLLECTION_NAME(HttpStatus.CONFLICT, "USER-007", "이미 같은 이름의 컬렉션이 있습니다"),
    UNSUPPORTED_COLLECTION_COLOR(HttpStatus.BAD_REQUEST, "USER-008", "지원하지 않는 컬렉션 색상입니다"),
    UNSUPPORTED_COLLECTION_VISIBILITY(HttpStatus.BAD_REQUEST, "USER-009", "지원하지 않는 공개 범위입니다"),
    COLLECTION_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "USER-010", "만들 수 있는 컬렉션 수를 초과했습니다"),
    SAVED_RESTAURANT_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "USER-011", "컬렉션에 저장할 수 있는 식당 수를 초과했습니다"),
    RESTAURANT_ALREADY_SAVED(HttpStatus.CONFLICT, "USER-012", "이미 컬렉션에 저장된 식당입니다"),
    RESTAURANT_NOT_SAVED(HttpStatus.NOT_FOUND, "USER-013", "컬렉션에 저장되지 않은 식당입니다"),
    SAME_COLLECTION_MOVE(HttpStatus.BAD_REQUEST, "USER-014", "같은 컬렉션으로는 이동할 수 없습니다"),
    RESTAURANT_NOT_FOUND(HttpStatus.NOT_FOUND, "USER-015", "저장할 식당을 찾을 수 없습니다"),
    UNSUPPORTED_SAVED_RESTAURANT_SORT(HttpStatus.BAD_REQUEST, "USER-016", "지원하지 않는 정렬 기준입니다"),
    COLLECTION_MAP_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "USER-017", "컬렉션 지도를 조회할 수 없습니다"),
    INVALID_INVITE_CODE(HttpStatus.BAD_REQUEST, "USER-018", "존재하지 않는 코드 입니다."),
    INVITE_CODE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "USER-019", "초대 코드를 발급하지 못했습니다"),
    PHONE_PROOF_REQUIRED(HttpStatus.BAD_REQUEST, "USER-020", "휴대폰 번호를 다시 인증해주세요"),
    PHONE_PROOF_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "USER-021", "잠시 후 번호 인증을 다시 시도해주세요"),
    PHONE_PROOF_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "USER-022", "현재 번호 인증을 이용할 수 없습니다"),
    INVITE_REWARD_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "USER-023", "현재 친구 초대 보상을 이용할 수 없습니다"),
    UNSUPPORTED_MEMBER_PHONE(HttpStatus.BAD_REQUEST, "USER-024", "연락처를 인증 가능한 010 휴대폰 번호로 변경해주세요"),
    RESERVED_NICKNAME(HttpStatus.BAD_REQUEST, "USER-025", "사용할 수 없는 닉네임입니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;

    UserErrorCode(HttpStatus status, String code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }
}
