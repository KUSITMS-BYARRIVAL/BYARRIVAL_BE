package com.byarrival.domain.article.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SummaryExperimentServiceTest {

    @Test
    void 실패_사유는_모드와_첫_사유만_남기고_숫자를_지워_같은_규칙끼리_묶는다() {
        assertThat(SummaryExperimentService.problemKey("full: summary[1]이 34자입니다. | keywords가 2개입니다."))
            .isEqualTo("full: summary[#]이 #자입니다.");
        assertThat(SummaryExperimentService.problemKey("repair: 호출 실패 AI_RESPONSE_INVALID"))
            .isEqualTo("repair: 호출 실패 AI_RESPONSE_INVALID");
    }

    @Test
    void 기본_변형은_현재_생각_끔_수선만_생각_끔_세_가지다() {
        assertThat(SummaryExperimentService.defaultVariants())
            .extracting(SummaryExperimentService.Variant::thinking, SummaryExperimentService.Variant::repairThinking)
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("adaptive", "adaptive"),
                org.assertj.core.groups.Tuple.tuple("disabled", "disabled"),
                org.assertj.core.groups.Tuple.tuple("adaptive", "disabled"));
    }

    @Test
    void 수정_전_프롬프트만_AI에게_제목을_옮기게_한다() throws Exception {
        String current = new org.springframework.core.io.ClassPathResource(ArticleSummaryGenerator.SYSTEM_PROMPT_PATH)
            .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String before = new org.springframework.core.io.ClassPathResource(ArticleSummaryGenerator.BEFORE_PROMPT_PATH)
            .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        assertThat(current).doesNotContain("- title:");
        assertThat(before).contains("- title:");
    }
}
