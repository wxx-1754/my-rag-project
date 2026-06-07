package com.wuxx.api;

import java.util.List;

public record RetrievalEvaluationResponse(
        int totalCases,
        int passedCases,
        double averageRecall,
        List<RetrievalEvaluationCaseResult> results
) {
}
