package com.wuxx.api;

import java.util.List;

public record ChunkingExperimentVariant(
        String name,
        String description,
        ChunkingStrategy chunkingStrategy,
        String chunkUnit,
        String chunkSeparator,
        int chunkSize,
        int chunkOverlap,
        int chunkCount,
        double averageCharacters,
        double averageEstimatedTokens,
        List<DocumentChunk> chunks,
        List<RetrievedChunk> retrievedChunks,
        String answer,
        String promptPreview
) {
}
