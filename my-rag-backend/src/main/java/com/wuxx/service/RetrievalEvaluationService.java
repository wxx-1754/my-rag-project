package com.wuxx.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.wuxx.api.ExpectedChunk;
import com.wuxx.api.RetrievalEvaluationCase;
import com.wuxx.api.RetrievalEvaluationCaseResult;
import com.wuxx.api.RetrievalEvaluationRequest;
import com.wuxx.api.RetrievalEvaluationResponse;
import com.wuxx.api.RetrievalRequest;
import com.wuxx.api.RetrievedChunk;

@Service
public class RetrievalEvaluationService {

    private final RetrievalService retrievalService;

    public RetrievalEvaluationService(RetrievalService retrievalService) {
        this.retrievalService = retrievalService;
    }

    public RetrievalEvaluationResponse evaluate(RetrievalEvaluationRequest request) {
        List<RetrievalEvaluationCaseResult> results = request.cases().stream()
                .map(testCase -> evaluateCase(request, testCase))
                .toList();
        int passedCases = (int) results.stream()
                .filter(RetrievalEvaluationCaseResult::passed)
                .count();
        double averageRecall = results.stream()
                .mapToDouble(RetrievalEvaluationCaseResult::recall)
                .average()
                .orElse(0.0);
        return new RetrievalEvaluationResponse(
                results.size(),
                passedCases,
                roundMetric(averageRecall),
                results
        );
    }

    private RetrievalEvaluationCaseResult evaluateCase(
            RetrievalEvaluationRequest request,
            RetrievalEvaluationCase testCase
    ) {
        testCase.expectedChunks().forEach(this::validateExpectedChunk);
        RetrievalRequest retrievalRequest = new RetrievalRequest(
                testCase.query(),
                request.topK(),
                request.similarityThreshold(),
                request.source(),
                request.documentId(),
                request.rewriteQuery(),
                request.rewriteContext(),
                request.hybridSearch(),
                request.rerank(),
                request.candidateTopK(),
                request.finalTopK()
        );
        List<RetrievedChunk> retrievedChunks = retrievalService.search(retrievalRequest).results();
        List<String> matchedExpectations = testCase.expectedChunks().stream()
                .filter(expected -> matchesAny(expected, retrievedChunks))
                .map(this::describe)
                .toList();
        List<String> missingExpectations = testCase.expectedChunks().stream()
                .filter(expected -> !matchesAny(expected, retrievedChunks))
                .map(this::describe)
                .toList();
        int expectedCount = testCase.expectedChunks().size();
        int matchedCount = matchedExpectations.size();
        double recall = expectedCount == 0 ? 0.0 : (double) matchedCount / expectedCount;
        return new RetrievalEvaluationCaseResult(
                testCase.name(),
                testCase.query(),
                missingExpectations.isEmpty(),
                expectedCount,
                matchedCount,
                roundMetric(recall),
                matchedExpectations,
                missingExpectations,
                retrievedChunks
        );
    }

    private boolean matchesAny(ExpectedChunk expected, List<RetrievedChunk> retrievedChunks) {
        return retrievedChunks.stream().anyMatch(chunk -> matches(expected, chunk));
    }

    private boolean matches(ExpectedChunk expected, RetrievedChunk chunk) {
        String source = normalized(expected.source());
        if (source != null && !source.equals(chunk.source())) {
            return false;
        }
        String documentId = normalized(expected.documentId());
        if (documentId != null && !documentId.equals(chunk.documentId())) {
            return false;
        }
        return expected.chunkIndex() == null || expected.chunkIndex() == chunk.chunkIndex();
    }

    private void validateExpectedChunk(ExpectedChunk expected) {
        if (normalized(expected.source()) == null
                && normalized(expected.documentId()) == null
                && expected.chunkIndex() == null) {
            throw new IllegalArgumentException(
                    "expected chunk must include source, documentId, or chunkIndex"
            );
        }
    }

    private String describe(ExpectedChunk expected) {
        return "source=%s, documentId=%s, chunkIndex=%s".formatted(
                display(expected.source()),
                display(expected.documentId()),
                expected.chunkIndex() == null ? "*" : expected.chunkIndex()
        );
    }

    private String display(String value) {
        String normalized = normalized(value);
        return normalized == null ? "*" : normalized;
    }

    private String normalized(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private double roundMetric(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }
}
