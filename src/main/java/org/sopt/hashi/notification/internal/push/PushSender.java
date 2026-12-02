package org.sopt.hashi.notification.internal.push;

import java.util.List;

/**
 * 푸시 제공자(FCM)로 메시지를 보내는 출구. 발송 흐름은 제공자를 모르고 이 계약에만 의존한다.
 */
public interface PushSender {

    /**
     * 한 메시지를 여러 기기 토큰으로 보낸다.
     *
     * @return 기기별 결과를 모은 발송 결과. 무효 토큰 정리와 재시도 여부 판단은 호출한 쪽이 한다
     * @throws PushDeliveryException 제공자에 요청 자체를 보내지 못했을 때
     */
    PushResult send(PushMessage message, List<String> tokens);
}
