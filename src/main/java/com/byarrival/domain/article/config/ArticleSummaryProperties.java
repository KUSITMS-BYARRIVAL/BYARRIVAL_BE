package com.byarrival.domain.article.config;

import com.anthropic.models.messages.OutputConfig;
import com.byarrival.domain.ai.service.ClaudeThinking;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 3줄 요약 호출 설정
 *
 * @param model       요약에 쓰는 Claude 모델 ID
 * @param maxTokens   응답 토큰 상한(생각 토큰 포함). 넘으면 JSON이 잘려 실패한다
 * @param effort      첫 시도의 생각 깊이. low, medium, high, xhigh, max
 * @param regenerateEffort 근거·숫자처럼 본문을 다시 봐야 하는 규칙을 어겨 본문과 함께 다시 쓰게 할 때의 생각 깊이
 * @param repairEffort 형식만 어긴 답을 본문 없이 고칠 때의 생각 깊이. 글자 수·어미만 고치면 되므로 깊게 생각하지 않아도 된다
 * @param concurrency 동시에 요약하는 기사 수
 * @param maxRetries  검증에 실패했을 때 어긴 규칙을 알려 주고 다시 요청하는 횟수. 최초 호출 이후 최대 3회(AI-05)
 * @param thinking    첫 시도의 생각 설정. adaptive(비우면 기본, 모델 기본값으로 생각 켬)·disabled
 * @param repairThinking 형식만 어긴 답을 본문 없이 고칠 때의 생각 설정
 * @param regenerateThinking 근거·숫자를 어겨 본문과 함께 다시 쓰게 할 때의 생각 설정
 */
@ConfigurationProperties(prefix = "ai.summary")
public record ArticleSummaryProperties(
    String model,
    long maxTokens,
    String effort,
    String regenerateEffort,
    String repairEffort,
    int concurrency,
    int maxRetries,
    String thinking,
    String repairThinking,
    String regenerateThinking
) {

    public ArticleSummaryProperties {
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("ai.summary.model은 비어 있을 수 없습니다.");
        }
        if (maxTokens <= 0) {
            throw new IllegalArgumentException("ai.summary.max-tokens는 0보다 커야 합니다.");
        }
        if (effort == null || effort.isBlank()) {
            throw new IllegalArgumentException("ai.summary.effort는 비어 있을 수 없습니다.");
        }
        if (regenerateEffort == null || regenerateEffort.isBlank()) {
            throw new IllegalArgumentException("ai.summary.regenerate-effort는 비어 있을 수 없습니다.");
        }
        if (repairEffort == null || repairEffort.isBlank()) {
            throw new IllegalArgumentException("ai.summary.repair-effort는 비어 있을 수 없습니다.");
        }
        if (concurrency <= 0) {
            throw new IllegalArgumentException("ai.summary.concurrency는 0보다 커야 합니다.");
        }
        if (maxRetries < 0 || maxRetries > 3) {
            throw new IllegalArgumentException("ai.summary.max-retries는 0 이상 3 이하여야 합니다.");
        }
        // 잘못 적은 값은 배치가 돌 때가 아니라 띄울 때 알 수 있게 미리 읽어 본다
        ClaudeThinking.from(thinking);
        ClaudeThinking.from(repairThinking);
        ClaudeThinking.from(regenerateThinking);
    }

    /**
     * 생각 설정만 바꾼 복사본. 로컬 실험에서 같은 설정으로 생각만 달리해 비교할 때 쓴다.
     */
    public ArticleSummaryProperties withThinking(ClaudeThinking first, ClaudeThinking repair,
        ClaudeThinking regenerate) {
        return new ArticleSummaryProperties(model, maxTokens, effort, regenerateEffort, repairEffort, concurrency,
            maxRetries, first.name(), repair.name(), regenerate.name());
    }

    public ClaudeThinking firstThinking() {
        return ClaudeThinking.from(thinking);
    }

    public ClaudeThinking repairThinkingMode() {
        return ClaudeThinking.from(repairThinking);
    }

    public ClaudeThinking regenerateThinkingMode() {
        return ClaudeThinking.from(regenerateThinking);
    }

    public OutputConfig.Effort outputEffort() {
        return OutputConfig.Effort.of(effort.toLowerCase());
    }

    public OutputConfig.Effort outputRegenerateEffort() {
        return OutputConfig.Effort.of(regenerateEffort.toLowerCase());
    }

    public OutputConfig.Effort outputRepairEffort() {
        return OutputConfig.Effort.of(repairEffort.toLowerCase());
    }
}
