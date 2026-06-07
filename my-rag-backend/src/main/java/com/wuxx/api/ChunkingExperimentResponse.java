package com.wuxx.api;

import java.util.List;

public record ChunkingExperimentResponse(
        String query,
        int topK,
        double similarityThreshold,
        int originalCharacterCount,
        int estimatedTokenCount,
        List<ChunkingExperimentVariant> variants
) {
}
