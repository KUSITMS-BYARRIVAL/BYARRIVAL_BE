package com.byarrival.domain.admin.dto.response;

import com.byarrival.domain.admin.entity.AdminArticleState;
import com.byarrival.domain.admin.entity.RegenerateStep;
import com.byarrival.domain.admin.entity.AdminStepStatus;
import com.byarrival.domain.admin.entity.ArticleHideReason;
import com.byarrival.domain.admin.entity.ArticleVisibilityAction;
import com.byarrival.domain.admin.repository.AdminArticleRepository.ArticleRow;
import com.byarrival.domain.admin.repository.AdminArticleRepository.HistoryRow;
import com.byarrival.domain.article.entity.ArticleDifficulty;
import com.byarrival.domain.article.entity.ArticleProcessStatus;
import com.byarrival.domain.quiz.entity.QuizChoice;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 어드민 기사 API 응답 모음.
 */
public final class AdminArticleResponses {

    private AdminArticleResponses() {
    }

    /**
     * @param counts        현재 검색 조건의 탭별 건수
     * @param page          현재 페이지(1부터)
     * @param totalElements 선택한 탭의 전체 건수
     */
    @Schema(name = "AdminArticlePage")
    public record Page(TabCounts counts, List<Item> articles, int page, int size, long totalElements, int totalPages,
                       boolean hasNext) {
    }

    @Schema(name = "AdminArticleTabCounts")
    public record TabCounts(long all, long exposed, long hidden, long error) {
    }

    /**
     * 목록의 조회수는 "viewCount (readCount)"로 표시한다. 예: 53 (45)
     *
     * @param viewCount 이 기사를 담은 사용자 수
     * @param readCount 이 기사를 [기사 보러가기]로 연 사용자 수(원문 조회 수)
     */
    @Schema(name = "AdminArticleItem")
    public record Item(Long articleId, String title, String pressName, Long categoryId, String categoryName,
                       ArticleDifficulty difficulty, LocalDateTime collectedAt, Steps steps,
                       ArticleProcessStatus processStatus, AdminArticleState state, long viewCount, long readCount) {

        public static Item of(ArticleRow row, Steps steps) {
            return new Item(row.id(), row.title(), row.pressName(), row.categoryId(), row.categoryName(),
                row.difficulty(), row.collectedAt(), steps, row.processStatus(), row.state(), row.viewCount(),
                row.readCount());
        }
    }

    @Schema(name = "AdminArticleSteps")
    public record Steps(AdminStepStatus collect, AdminStepStatus summary, AdminStepStatus quiz) {

        public static Steps from(ArticleRow row) {
            return new Steps(AdminStepStatus.SUCCESS, summaryStep(row), quizStep(row));
        }

        private static AdminStepStatus summaryStep(ArticleRow row) {
            if (row.hasSummary()) {
                return AdminStepStatus.SUCCESS;
            }
            return switch (row.state()) {
                case PROCESSING -> AdminStepStatus.WAITING;
                case HIDDEN, DUPLICATE -> AdminStepStatus.SKIPPED;
                case ERROR, EXPOSED -> AdminStepStatus.FAILED;
            };
        }

        private static AdminStepStatus quizStep(ArticleRow row) {
            if (row.hasQuiz()) {
                return AdminStepStatus.SUCCESS;
            }
            if (!row.hasSummary() && row.state() == AdminArticleState.ERROR) {
                return AdminStepStatus.WAITING;
            }
            return switch (row.state()) {
                case PROCESSING -> AdminStepStatus.WAITING;
                case HIDDEN, DUPLICATE -> AdminStepStatus.SKIPPED;
                case ERROR, EXPOSED -> AdminStepStatus.FAILED;
            };
        }
    }

    @Schema(name = "AdminArticleFilters")
    public record Filters(List<String> pressNames, List<Category> categories) {
    }

    @Schema(name = "AdminArticleCategory")
    public record Category(Long categoryId, String name) {
    }

    /**
     * @param originalUrl    수집한 주소
     * @param sourceUrl      크롤링한 언론사 원문 주소. 없으면 null
     * @param readingMinutes 예상 읽기 시간(올림). 계산 전이면 null
     * @param viewCount      이 기사를 담은 사용자 수
     * @param readCount      이 기사를 [기사 보러가기]로 연 사용자 수(원문 조회 수)
     * @param quiz           활성 퀴즈. 없으면 null
     */
    @Schema(name = "AdminArticleDetail")
    public record Detail(Long articleId, AdminArticleState state, String title, String pressName, Long categoryId,
                         String categoryName, ArticleDifficulty difficulty, String originalUrl, String sourceUrl,
                         LocalDateTime publishedAt, LocalDateTime collectedAt, LocalDate serviceDate,
                         String summaryOneLine, List<String> summary, List<String> keywords, Integer readingMinutes,
                         long viewCount, long readCount, Steps steps, StepTimes stepTimes, Quiz quiz,
                         List<History> histories) {
    }

    /**
     * 처리 이력의 단계별 시각(ARTICLE-07). 아직 거치지 않았거나 기록하기 전에 처리된 단계는 null이다.
     *
     * @param collectedAt    수집 시각
     * @param summarizedAt   AI 요약을 저장한 시각. 재생성하면 새 시각
     * @param quizCreatedAt  지금 쓰는 퀴즈를 만든 시각
     * @param exposedAt      처음 추천 후보(노출 대상)가 된 시각. 앱에는 그 서비스일 04:00부터 보인다
     */
    @Schema(name = "AdminArticleStepTimes")
    public record StepTimes(LocalDateTime collectedAt, LocalDateTime summarizedAt, LocalDateTime quizCreatedAt,
                            LocalDateTime exposedAt) {
    }

    @Schema(name = "AdminArticleQuiz")
    public record Quiz(String question, List<QuizChoice> choices, int answerSeq, String explanation) {
    }

    @Schema(name = "AdminArticleHistory")
    public record History(ArticleVisibilityAction action, ArticleHideReason reason, String memo, String adminEmail,
                          LocalDateTime createdAt) {

        public static History from(HistoryRow row) {
            return new History(row.action(), row.reason(), row.memo(), row.adminEmail(), row.createdAt());
        }
    }

    @Schema(name = "AdminArticleVisibilityResult")
    public record VisibilityResult(Long articleId, AdminArticleState state) {
    }

    /**
     * 재생성 결과(ARTICLE-06).
     *
     * @param summary       요약 재생성 결과. 퀴즈만 재생성했으면 SKIPPED
     * @param quiz          퀴즈 재생성 결과. 요약이 실패해 하지 않았으면 SKIPPED
     * @param failureReason 실패한 단계가 있으면 안내 문구. 모두 성공했으면 null
     * @param article       재생성 뒤 기사 상세
     */
    @Schema(name = "AdminArticleRegenerateResult")
    public record RegenerateResult(Long articleId, RegenerateStep summary, RegenerateStep quiz, String failureReason,
                                   Detail article) {
    }

    /**
     * @param changedIds 실제로 바뀐 기사
     * @param skippedIds 없는 기사이거나 이미 그 상태라 제외한 기사
     */
    @Schema(name = "AdminArticleBulkResult")
    public record BulkResult(List<Long> changedIds, List<Long> skippedIds) {
    }
}
