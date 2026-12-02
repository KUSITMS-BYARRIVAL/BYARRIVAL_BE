package com.byarrival.domain.article.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 어드민 처리 이력에 쓰는 요약 시각·노출 시각 기록 규칙.
 */
class ArticleStepTimeTest {

    private static final LocalDateTime SUMMARIZED = LocalDateTime.of(2026, 12, 1, 23, 50);
    private static final LocalDateTime REGENERATED = LocalDateTime.of(2026, 12, 2, 10, 0);

    @Test
    void 요약을_저장하면_요약_시각을_남기고_처음_추천_후보가_된_시각을_노출_시각으로_남긴다() {
        Article article = cleanedArticle(1L);

        summarize(article, SUMMARIZED);

        assertThat(article.isRecommendable()).isTrue();
        assertThat(article.getSummarizedAt()).isEqualTo(SUMMARIZED);
        assertThat(article.getExposedAt()).isEqualTo(SUMMARIZED);
    }

    @Test
    void 요약을_다시_만들면_요약_시각만_바뀌고_노출_시각은_처음_그대로다() {
        Article article = cleanedArticle(1L);
        summarize(article, SUMMARIZED);

        summarize(article, REGENERATED);

        assertThat(article.getSummarizedAt()).isEqualTo(REGENERATED);
        assertThat(article.getExposedAt()).isEqualTo(SUMMARIZED);
    }

    @Test
    void 카테고리가_없어_추천_후보가_되지_못하면_노출_시각을_남기지_않는다() {
        Article article = cleanedArticle(null);

        summarize(article, SUMMARIZED);

        assertThat(article.isRecommendable()).isFalse();
        assertThat(article.getSummarizedAt()).isEqualTo(SUMMARIZED);
        assertThat(article.getExposedAt()).isNull();
    }

    @Test
    void 같은_사건으로_뺀_기사는_요약을_다시_만들어도_노출_시각을_남기지_않는다() {
        Article article = cleanedArticle(1L);
        article.markDuplicateOf(99L);

        summarize(article, REGENERATED);

        assertThat(article.isRecommendable()).isFalse();
        assertThat(article.getExposedAt()).isNull();
    }

    private Article cleanedArticle(Long categoryId) {
        Article article = Article.collected()
            .feedId(1L)
            .categoryId(categoryId)
            .originalUrl("https://news.example.com/1")
            .title("제목")
            .pressName("언론사")
            .publishedAt(LocalDateTime.of(2026, 12, 1, 20, 0))
            .serviceDate(LocalDate.of(2026, 12, 2))
            .build();
        article.markCleaned("https://press.example.com/1", new BigDecimal("1.500"));
        return article;
    }

    private void summarize(Article article, LocalDateTime now) {
        article.markSummarized(ArticleDifficulty.EASY, "한 줄 요약", List.of("첫 문장", "둘째 문장", "셋째 문장"),
            List.of("키워드"), now);
    }
}
