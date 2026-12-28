package org.sopt.hashi.notification.internal.push;

import java.util.List;

/**
 * 푸시 발송 결과.
 *
 * @param deliveredCount 제공자가 받아들인 기기 수
 * @param invalidTokens  앱 삭제 등으로 더는 쓸 수 없다고 제공자가 알려 준 토큰 — 호출한 쪽이 기기에서 지운다
 * @param retryable      어느 기기에도 전달하지 못했고 제공자의 일시 장애로 실패한 기기가 있어 다시 시도할 만한지
 */
public record PushResult(int deliveredCount, List<String> invalidTokens, boolean retryable) {

    public PushResult {
        invalidTokens = List.copyOf(invalidTokens);
    }

    public static PushResult delivered(int deliveredCount) {
        return new PushResult(deliveredCount, List.of(), false);
    }
}
