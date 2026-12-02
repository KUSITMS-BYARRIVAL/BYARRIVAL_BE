package com.byarrival.domain.batch.dto.response;

import com.byarrival.domain.batch.entity.BatchRun;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 다음 서비스일 배치 상태. 어드민 새로고침 버튼의 비활성화와 결과 안내에 쓴다.
 */
public record BatchRefreshResponse(
    @Schema(description = "새로고침 대상 서비스일(다음 서비스일)") LocalDate serviceDate,
    @Schema(description = "NONE(아직 배치 없음), RUNNING(실행 중, 버튼 비활성화), COMPLETED, FAILED") State status,
    @Schema(description = "가장 최근 실행의 시작 시각. NONE이면 null") LocalDateTime startedAt,
    @Schema(description = "가장 최근 실행의 종료 시각. 실행 중이거나 NONE이면 null") LocalDateTime finishedAt,
    @Schema(description = "추천 대상 기사 수. COMPLETED일 때만 값이 있다") Long recommendableCount,
    @Schema(description = "실패 사유. FAILED일 때만 값이 있다") String failureReason,
    @Schema(description = "마지막 수집 시각. 서비스일과 상관없이 가장 최근에 성공한 배치의 시작 시각이며, 성공한 배치가 없으면 null")
    LocalDateTime lastCollectedAt
) {

    public enum State {
        NONE,
        RUNNING,
        COMPLETED,
        FAILED
    }

    public static BatchRefreshResponse none(LocalDate serviceDate, LocalDateTime lastCollectedAt) {
        return new BatchRefreshResponse(serviceDate, State.NONE, null, null, null, null, lastCollectedAt);
    }

    public static BatchRefreshResponse of(BatchRun batchRun, Long recommendableCount,
        LocalDateTime lastCollectedAt) {
        State state = switch (batchRun.getStatus()) {
            case RUNNING -> State.RUNNING;
            // 대체된 실행은 최신 실행이 될 수 없지만, 그렇더라도 완료됐던 실행이다
            case COMPLETED, REPLACED -> State.COMPLETED;
            case FAILED -> State.FAILED;
        };
        return new BatchRefreshResponse(batchRun.getServiceDate(), state, batchRun.getStartedAt(),
            batchRun.getFinishedAt(), state == State.COMPLETED ? recommendableCount : null,
            state == State.FAILED ? batchRun.getErrorMessage() : null, lastCollectedAt);
    }
}
