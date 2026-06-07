package com.wuxx.api;

import java.util.List;

public record RetrievalResponse(
        String originalQuery,
        String rewrittenQuery,
        boolean queryRewritten,
        boolean hybridSearch,
        boolean rerank,
        int candidateTopK,
        int finalTopK,
        List<RetrievedChunk> candidates,
        List<RetrievedChunk> results,
        List<String> trace
) {
}
