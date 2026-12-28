package org.sopt.hashi.support.domain;

import java.net.URI;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.code.SupportErrorCode;

/**
 * 배너 선택 시 이동할 주소. 입력하지 않으면 주소 없는 배너다.
 * 앱이 그대로 여는 값이므로 host가 있는 http(s) 절대 주소만 받는다.
 * 공백·제어 문자와 ASCII가 아닌 문자는 받지 않는다. 한글 등은 퍼센트 인코딩한 주소로 입력한다.
 */
public record EventBannerLink(String url) {
    public static final int MAX_LENGTH = 2000;

    private static final EventBannerLink NONE = new EventBannerLink(null);

    public EventBannerLink {
        if (url != null) {
            requireWebUrl(url);
        }
    }

    /** 비어 있거나 공백뿐인 입력은 주소 없음으로 본다. */
    public static EventBannerLink of(String input) {
        return input == null || input.isBlank() ? NONE : new EventBannerLink(input);
    }

    private static void requireWebUrl(String url) {
        if (url.length() > MAX_LENGTH || url.contains("\\") || url.chars().anyMatch(c -> c <= 32 || c >= 127)) {
            throw invalid();
        }
        try {
            URI uri = URI.create(url);
            boolean web = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
            if (!web || uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() > 65535) {
                throw invalid();
            }
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(SupportErrorCode.INVALID_EVENT_BANNER);
    }
}
