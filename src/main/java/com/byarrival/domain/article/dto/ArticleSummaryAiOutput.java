package com.byarrival.domain.article.dto;

import com.byarrival.domain.article.entity.ArticleDifficulty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;

/**
 * AI에게 받는 요약 응답 JSON(구조화 출력 스키마). 제목은 서버가 이미 알고 있어 받지 않는다.
 * AI가 제목을 옮기다 문장 부호를 바꾸거나 비워 재요청하던 일을 없애기 위해서다(2026-12-03).
 * 서버는 {@link #withTitle(String)}로 입력 제목을 채워 {@link ArticleSummaryOutput}으로 검증한다.
 */
public record ArticleSummaryAiOutput(
    @JsonPropertyDescription("입력받은 요약 난이도를 그대로")
    ArticleDifficulty difficulty,

    @JsonPropertyDescription("한 줄 요약. 공백 포함 40자 이내")
    String oneLine,

    @JsonPropertyDescription("요약 3문장. 1: 핵심 사건·변화, 2: 배경·원인·수치, 3: 결과·영향·전망. 각 문장 공백 포함 30자 이내")
    List<String> summary,

    @JsonPropertyDescription("요약 3문장 각각의 근거. 기사 본문에서 그 문장의 내용이 나온 구절을 글자 그대로 옮긴 3개, summary와 같은 순서")
    List<String> evidence,

    @JsonPropertyDescription("기사의 핵심 키워드 3개. 각 키워드는 공백 포함 10자 이내, # 없이")
    List<String> keywords
) {

    public ArticleSummaryOutput withTitle(String title) {
        return new ArticleSummaryOutput(title, difficulty, oneLine, summary, evidence, keywords);
    }
}
