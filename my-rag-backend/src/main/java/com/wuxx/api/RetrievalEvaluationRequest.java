package com.wuxx.api;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;

public record RetrievalEvaluationRequest(
        @Valid
        @NotEmpty(message = "cases must not be empty")
        List<RetrievalEvaluationCase> cases,
        @Min(value = 1, message = "topK must be at least 1")
        @Max(value = 20, message = "topK must not exceed 20")
        Integer topK,
        @Min(value = 0, message = "similarityThreshold must be at least 0")
        @Max(value = 1, message = "similarityThreshold must not exceed 1")
        Double similarityThreshold,
        String source,
        String documentId,
        Boolean rewriteQuery,
        String rewriteContext,
        Boolean hybridSearch,
        Boolean rerank,
        @Min(value = 1, message = "candidateTopK must be at least 1")
        @Max(value = 20, message = "candidateTopK must not exceed 20")
        Integer candidateTopK,
        @Min(value = 1, message = "finalTopK must be at least 1")
        @Max(value = 20, message = "finalTopK must not exceed 20")
        Integer finalTopK
) {
    public RetrievalEvaluationRequest(
            List<RetrievalEvaluationCase> cases,
            Integer topK,
            Double similarityThreshold,
            String source,
            String documentId
    ) {
        this(cases, topK, similarityThreshold, source, documentId, null, null, null, null, null, null);
    }
}
