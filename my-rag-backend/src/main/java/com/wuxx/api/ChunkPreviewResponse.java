package com.wuxx.api;

import java.util.List;

public record ChunkPreviewResponse(
        ChunkingStrategy chunkingStrategy,
        String chunkUnit,
        String chunkSeparator,
        int chunkSize,
        int chunkOverlap,
        int originalCharacterCount,
        int estimatedTokenCount,
        List<DocumentChunk> chunks
) {
    public ChunkPreviewResponse(
            int chunkSize,
            int chunkOverlap,
            int originalCharacterCount,
            List<DocumentChunk> chunks
    ) {
        this(ChunkingStrategy.SENTENCE, "characters", null, chunkSize, chunkOverlap, originalCharacterCount, 0, chunks);
    }
}
