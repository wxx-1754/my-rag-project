package com.wuxx.api;

import java.util.List;

public record RetrievalEvaluationCaseResult(
        String name,
        String query,
        boolean passed,
        int expectedCount,
        int matchedCount,
        double recall,
        List<String> matchedExpectations,
        List<String> missingExpectations,
        List<RetrievedChunk> retrievedChunks
) {
}
