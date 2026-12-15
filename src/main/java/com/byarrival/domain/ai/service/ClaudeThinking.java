package com.byarrival.domain.ai.service;

import java.util.Locale;

/**
 * 생각(thinking) 설정. ADAPTIVE는 요청에 생각 설정을 넣지 않아 모델 기본값(생각 켬)으로 돈다.
 * DISABLED는 생각을 끈다. 출력 토큰에 생각 토큰이 들어가므로 끄면 출력이 크게 줄지만, 근거를 대조하는 일처럼 어려운 호출은 실패가 늘 수 있다.
 */
public enum ClaudeThinking {
    ADAPTIVE,
    DISABLED;

    /**
     * yaml 값(adaptive, disabled)을 읽는다. 비어 있으면 ADAPTIVE다.
     */
    public static ClaudeThinking from(String value) {
        if (value == null || value.isBlank()) {
            return ADAPTIVE;
        }
        return valueOf(value.strip().toUpperCase(Locale.ROOT));
    }
}
