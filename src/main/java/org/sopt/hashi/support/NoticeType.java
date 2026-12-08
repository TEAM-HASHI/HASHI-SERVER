package org.sopt.hashi.support;

/** 서비스 공지 유형(NOTIFICATION_NOTICE §4.1). 목록·상세에 유형으로 표시한다. */
public enum NoticeType {
    NOTICE("공지"),
    EVENT("이벤트"),
    UPDATE("업데이트");

    private final String label;
    NoticeType(String label) { this.label = label; }
    public String label() { return label; }
}
