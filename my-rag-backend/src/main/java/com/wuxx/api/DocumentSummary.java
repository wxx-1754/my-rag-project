package com.wuxx.api;

public record DocumentSummary(
        String documentId,
        String source,
        String fileName,
        String mediaType,
        String contentHash,
        String ingestedAt,
        int chunkCount,
        int characterCount,
        int estimatedTokenCount,
        ChunkingStrategy chunkingStrategy,
        int chunkSize,
        int chunkOverlap
) {
}
