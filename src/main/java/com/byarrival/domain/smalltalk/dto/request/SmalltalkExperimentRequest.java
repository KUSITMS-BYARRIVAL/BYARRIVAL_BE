package com.byarrival.domain.smalltalk.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 로컬 토큰 실험 요청. 같은 기사로 이전 기준과 바꾼 기준을 각각 돌려 비교한다.
 *
 * @param variant    BEFORE: hook 30자 초과면 다시 요청(이전 기준), AFTER: 40자 초과만 다시 요청(바꾼 기준)
 * @param articleIds 실험할 기사 ID. 실제 API를 호출하므로 한 번에 최대 50건
 */
public record SmalltalkExperimentRequest(
    @NotNull Variant variant,
    @NotEmpty @Size(max = 50) List<@NotNull Long> articleIds
) {

    public enum Variant {
        BEFORE, AFTER
    }
}
