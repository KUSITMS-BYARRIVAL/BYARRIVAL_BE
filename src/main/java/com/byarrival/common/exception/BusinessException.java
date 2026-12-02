package com.byarrival.common.exception;

import lombok.Getter;

/**
 * 비즈니스 로직 예외. 예: throw new BusinessException(UserErrorCode.USER_NOT_FOUND)
 */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    /**
     * 오류 응답의 data로 함께 내려줄 값. 앱이 화면에 쓸 정보(예: 남은 로그인 시도 횟수)가 있을 때만 넣는다.
     */
    private final Object data;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getMessage(), null);
    }

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, null);
    }

    public BusinessException(ErrorCode errorCode, Object data) {
        this(errorCode, errorCode.getMessage(), data);
    }

    private BusinessException(ErrorCode errorCode, String message, Object data) {
        super(message);
        this.errorCode = errorCode;
        this.data = data;
    }
}
