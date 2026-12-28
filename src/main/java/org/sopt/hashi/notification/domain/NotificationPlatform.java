package org.sopt.hashi.notification.domain;

/** 기기 OS — 푸시 전달 경로(APNs/FCM)와 권한 동작이 OS마다 달라 기기와 함께 보관한다. */
public enum NotificationPlatform {
    IOS,
    ANDROID
}
