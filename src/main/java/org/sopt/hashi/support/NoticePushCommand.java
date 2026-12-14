package org.sopt.hashi.support;

/**
 * 게시된 공지의 푸시 발송 요청(NOTIFICATION_NOTICE §4.3). 푸시 제목은 공지 제목을 그대로 쓰고 본문은 운영자가 입력한다.
 *
 * @param body        푸시 본문
 * @param advertising 광고성 정보 여부. 광고성이면 광고성 정보 수신에 동의한 기기에만 보낸다
 */
public record NoticePushCommand(String body, boolean advertising) {
}
