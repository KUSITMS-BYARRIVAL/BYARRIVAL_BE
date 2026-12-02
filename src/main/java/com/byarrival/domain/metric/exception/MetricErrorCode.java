package com.byarrival.domain.metric.exception;

import com.byarrival.common.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum MetricErrorCode implements ErrorCode {

    METRIC_INVALID_PERIOD(HttpStatus.BAD_REQUEST, "조회 기간이 올바르지 않습니다. 최대 92일까지 볼 수 있습니다."),
    METRIC_SOURCE_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "지표 데이터 출처가 설정되지 않았습니다."),
    METRIC_SOURCE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "지표 데이터를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요."),
    METRIC_RESULT_TOO_LARGE(HttpStatus.SERVICE_UNAVAILABLE, "지표 데이터가 너무 많아 계산하지 못했습니다. 기간을 줄여 다시 조회해 주세요.");

    private final HttpStatus status;
    private final String message;
}
