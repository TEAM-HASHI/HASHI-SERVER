package org.sopt.hashi.notification.domain;

/** 공지 푸시를 받을 기기 한 대 — 기기 ID는 다음 묶음을 이어 읽는 기준이다. */
public record NoticePushTarget(Long deviceId, String pushToken) {
}
