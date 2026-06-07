package com.wuxx.api;

import java.util.List;

public record IngestResponse(
        String documentId,
        int chunkCount,
        ChunkingStrategy chunkingStrategy,
        String chunkUnit,
        String chunkSeparator,
        int chunkSize,
        int chunkOverlap,
        List<DocumentChunk> chunks,
        String source,
        String contentHash,
        boolean duplicate,
        List<String> replacedDocumentIds
) {
    public IngestResponse(
            String documentId,
            int chunkCount,
            int chunkSize,
            int chunkOverlap,
            List<DocumentChunk> chunks
    ) {
        this(documentId, chunkCount, ChunkingStrategy.SENTENCE, "characters", null, chunkSize, chunkOverlap, chunks, "", "", false, List.of());
    }
}
