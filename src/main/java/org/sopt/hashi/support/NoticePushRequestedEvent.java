package org.sopt.hashi.support;

import java.time.Instant;
import java.util.UUID;

/**
 * 운영자가 게시된 공지의 푸시 발송을 선택했다(NOTIFICATION_NOTICE §4.3). 발송 요청이 커밋되면 알림 모듈이 받아 보낸다.
 *
 * <p>구독 모듈이 공지를 다시 조회하지 않도록 요청 시점의 값을 싣는다. 뒤이어 공지가 바뀌어도 이 요청의 내용은 그대로다.
 *
 * @param requestId   발송 요청 한 건의 식별자 — 같은 요청이 다시 전달돼도 한 번만 보내는 기준
 * @param title       푸시 제목(요청 시점의 공지 제목)
 * @param body        운영자가 입력한 푸시 본문
 * @param advertising 광고성 정보 여부
 * @param requestedAt 발송을 요청한 시각
 */
public record NoticePushRequestedEvent(UUID requestId, long noticeId, String title, String body, boolean advertising,
                                       Instant requestedAt) {
}
