package com.wuxx.api;

public record RetrievedChunk(
        String id,
        String content,
        String documentId,
        String source,
        int chunkIndex,
        Double score,
        Double vectorScore,
        Double keywordScore,
        Double fusedScore,
        Double rerankScore
) {
    public RetrievedChunk(
            String id,
            String content,
            String documentId,
            String source,
            int chunkIndex,
            Double score
    ) {
        this(id, content, documentId, source, chunkIndex, score, score, null, score, null);
    }
}
