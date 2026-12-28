package org.sopt.hashi.user.service;

import org.hibernate.exception.ConstraintViolationException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 사전 중복 검사 뒤 다른 요청이 먼저 커밋해 users 유일 제약에 걸렸을 때, 제약 이름으로 입력 필드의 오류를 고른다.
 * 번호 중복 문구는 가입과 수정이 달라 호출하는 쪽이 넘긴다.
 */
final class UserUniqueConflict {
    private UserUniqueConflict() {
    }

    static UserErrorCode codeOf(DataIntegrityViolationException error, UserErrorCode duplicatePhone) {
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                String name = violation.getConstraintName();
                return switch (name.substring(name.lastIndexOf('.') + 1)) {
                    case "uk_users_phone" -> duplicatePhone;
                    case "uk_users_nickname" -> UserErrorCode.DUPLICATE_NICKNAME;
                    case "uk_users_email" -> UserErrorCode.DUPLICATE_EMAIL;
                    default -> UserErrorCode.DUPLICATE_USER_INFO;
                };
            }
        }
        return UserErrorCode.DUPLICATE_USER_INFO;
    }
}
