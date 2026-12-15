package com.byarrival.domain.article.dto.request;

import com.byarrival.domain.ai.service.ClaudeThinking;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 로컬 토큰 실험 요청. 같은 기사·같은 본문으로 요약 호출 종류별 생각 설정만 바꿔 비교한다.
 *
 * @param variant    호출 종류(첫 호출·수선·다시 쓰기)별 생각 설정 묶음
 * @param articleIds 실험할 기사 ID. 먼저 기사 고르기(/articles)로 본문을 준비한 기사여야 한다. 최대 50건
 */
public record ArticleSummaryThinkingExperimentRequest(
    @NotNull Variant variant,
    @NotEmpty @Size(max = 50) List<@NotNull Long> articleIds
) {

    /**
     * BEFORE: 지금 배치(모두 생각 켬), HYBRID: 첫 호출·수선 끔, 다시 쓰기만 켬,
     * REPAIR_OFF: 수선만 끔, ALL_OFF: 모두 끔(참고용)
     */
    public enum Variant {
        BEFORE(ClaudeThinking.ADAPTIVE, ClaudeThinking.ADAPTIVE, ClaudeThinking.ADAPTIVE),
        HYBRID(ClaudeThinking.DISABLED, ClaudeThinking.DISABLED, ClaudeThinking.ADAPTIVE),
        REPAIR_OFF(ClaudeThinking.ADAPTIVE, ClaudeThinking.DISABLED, ClaudeThinking.ADAPTIVE),
        ALL_OFF(ClaudeThinking.DISABLED, ClaudeThinking.DISABLED, ClaudeThinking.DISABLED);

        private final ClaudeThinking first;
        private final ClaudeThinking repair;
        private final ClaudeThinking regenerate;

        Variant(ClaudeThinking first, ClaudeThinking repair, ClaudeThinking regenerate) {
            this.first = first;
            this.repair = repair;
            this.regenerate = regenerate;
        }

        public ClaudeThinking first() {
            return first;
        }

        public ClaudeThinking repair() {
            return repair;
        }

        public ClaudeThinking regenerate() {
            return regenerate;
        }
    }
}
