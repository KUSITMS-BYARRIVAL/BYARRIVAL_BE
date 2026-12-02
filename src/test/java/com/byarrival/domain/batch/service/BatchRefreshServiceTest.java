package com.byarrival.domain.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.article.service.ArticleCollectService;
import com.byarrival.domain.article.service.ArticleCollectService.CategoryFill;
import com.byarrival.domain.article.service.ArticleSaveService;
import com.byarrival.domain.batch.dto.response.BatchRefreshResponse;
import com.byarrival.domain.batch.entity.BatchRun;
import com.byarrival.domain.batch.exception.BatchErrorCode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class BatchRefreshServiceTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2031, 4, 9);
    private static final LocalDate NEXT = TODAY.plusDays(1);

    private final BatchRunService batchRunService = mock(BatchRunService.class);
    private final ArticleSaveService articleSaveService = mock(ArticleSaveService.class);
    private final ArticleCollectService articleCollectService = mock(ArticleCollectService.class);
    private final DailyBatchService dailyBatchService = mock(DailyBatchService.class);
    private final BatchMonitor batchMonitor = mock(BatchMonitor.class);
    private final TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
    private final Executor executor = mock(Executor.class);

    private BatchRefreshService batchRefreshService;

    @BeforeEach
    void setUp() {
        // 트랜잭션 없이 콜백만 실행한다
        given(transactionTemplate.execute(any())).willAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        given(batchRunService.findLastCollectedAt()).willReturn(Optional.empty());
        Clock clock = Clock.fixed(TODAY.atTime(14, 0).atZone(KST).toInstant(), KST);
        batchRefreshService = new BatchRefreshService(batchRunService, articleSaveService, articleCollectService,
            dailyBatchService, batchMonitor, transactionTemplate, executor, clock);
    }

    @Test
    void 실행_기록_제약에_걸리면_실행_중_충돌로_응답한다() {
        given(batchRunService.startReplacing(NEXT)).willThrow(new DataIntegrityViolationException("uk"));

        assertThatThrownBy(() -> batchRefreshService.refresh(1L))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(BatchErrorCode.BATCH_RUNNING);
        verify(articleSaveService, never()).deleteByServiceDate(any());
    }

    @Test
    void 기사_삭제의_무결성_오류는_실행_중_충돌로_바꾸지_않는다() {
        given(batchRunService.startReplacing(NEXT)).willReturn(10L);
        DataIntegrityViolationException fkError = new DataIntegrityViolationException("fk_route_card_article");
        given(articleSaveService.deleteByServiceDate(NEXT)).willThrow(fkError);

        assertThatThrownBy(() -> batchRefreshService.refresh(1L)).isSameAs(fkError);
        verify(executor, never()).execute(any());
    }

    @Test
    void 새로고침_직후_완료된_실행이면_추천_기사_수를_함께_응답한다() {
        BatchRun completed = BatchRun.start(NEXT, TODAY.atTime(14, 0));
        completed.complete(TODAY.atTime(14, 0, 1));
        given(batchRunService.startReplacing(NEXT)).willReturn(10L);
        given(batchRunService.get(10L)).willReturn(completed);
        given(articleCollectService.checkRecommendableFill(NEXT))
            .willReturn(new CategoryFill(List.of(), Map.of(), Map.of(1L, 3L, 2L, 4L)));

        BatchRefreshResponse response = batchRefreshService.refresh(1L);

        assertThat(response.status()).isEqualTo(BatchRefreshResponse.State.COMPLETED);
        assertThat(response.recommendableCount()).isEqualTo(7L);
    }

    @Test
    void 새로고침_직후_실행_중이면_추천_기사_수는_없다() {
        given(batchRunService.startReplacing(NEXT)).willReturn(10L);
        given(batchRunService.get(10L)).willReturn(BatchRun.start(NEXT, TODAY.atTime(14, 0)));

        BatchRefreshResponse response = batchRefreshService.refresh(1L);

        assertThat(response.status()).isEqualTo(BatchRefreshResponse.State.RUNNING);
        assertThat(response.recommendableCount()).isNull();
        verify(articleCollectService, never()).checkRecommendableFill(any());
    }
}
