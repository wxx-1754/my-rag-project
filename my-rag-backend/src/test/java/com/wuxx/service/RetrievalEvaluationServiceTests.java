package com.wuxx.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.wuxx.api.ExpectedChunk;
import com.wuxx.api.RetrievalEvaluationCase;
import com.wuxx.api.RetrievalEvaluationRequest;
import com.wuxx.api.RetrievalEvaluationResponse;
import com.wuxx.api.RetrievalRequest;
import com.wuxx.api.RetrievalResponse;
import com.wuxx.api.RetrievedChunk;

class RetrievalEvaluationServiceTests {

    @Test
    void evaluateComputesRecallAndPassesFiltersThrough() {
        RetrievalService retrievalService = mock(RetrievalService.class);
        RetrievedChunk retrievedChunk = new RetrievedChunk(
                "doc-1-0",
                "RAG 包含检索和生成",
                "doc-1",
                "rag-notes.md",
                0,
                0.92
        );
        when(retrievalService.search(any(RetrievalRequest.class))).thenReturn(new RetrievalResponse(
                "基础 RAG 包含哪些步骤？",
                "基础 RAG 包含哪些步骤？",
                false,
                false,
                false,
                4,
                4,
                List.of(retrievedChunk),
                List.of(retrievedChunk),
                List.of()
        ));
        RetrievalEvaluationService service = new RetrievalEvaluationService(retrievalService);
        RetrievalEvaluationRequest request = new RetrievalEvaluationRequest(
                List.of(new RetrievalEvaluationCase(
                        "基础流程",
                        "基础 RAG 包含哪些步骤？",
                        List.of(
                                new ExpectedChunk("rag-notes.md", null, 0),
                                new ExpectedChunk("missing.md", null, 0)
                        )
                )),
                4,
                0.3,
                "rag-notes.md",
                "doc-1"
        );

        RetrievalEvaluationResponse response = service.evaluate(request);

        assertThat(response.totalCases()).isEqualTo(1);
        assertThat(response.passedCases()).isZero();
        assertThat(response.averageRecall()).isEqualTo(0.5);
        assertThat(response.results()).singleElement().satisfies(result -> {
            assertThat(result.matchedCount()).isEqualTo(1);
            assertThat(result.expectedCount()).isEqualTo(2);
            assertThat(result.recall()).isEqualTo(0.5);
            assertThat(result.matchedExpectations()).hasSize(1);
            assertThat(result.missingExpectations()).hasSize(1);
        });
        ArgumentCaptor<RetrievalRequest> requestCaptor = ArgumentCaptor.forClass(RetrievalRequest.class);
        verify(retrievalService).search(requestCaptor.capture());
        assertThat(requestCaptor.getValue().source()).isEqualTo("rag-notes.md");
        assertThat(requestCaptor.getValue().documentId()).isEqualTo("doc-1");
    }

    @Test
    void evaluateRejectsExpectedChunksWithoutAnyMatchCriteria() {
        RetrievalEvaluationService service = new RetrievalEvaluationService(mock(RetrievalService.class));
        RetrievalEvaluationRequest request = new RetrievalEvaluationRequest(
                List.of(new RetrievalEvaluationCase(
                        "无效用例",
                        "任意问题",
                        List.of(new ExpectedChunk(" ", null, null))
                )),
                3,
                0.2,
                null,
                null
        );

        assertThatThrownBy(() -> service.evaluate(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected chunk");
    }
}
