package com.wuxx.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "rag")
public record RagProperties(
        String vectorStoreFile,
        int chunkSize,
        int chunkOverlap,
        int defaultTopK,
        double defaultSimilarityThreshold,
        int defaultCandidateTopK,
        int defaultFinalTopK,
        double hybridVectorWeight
) {
    @ConstructorBinding
    public RagProperties {
        if (defaultCandidateTopK <= 0) {
            defaultCandidateTopK = Math.max(defaultTopK, 10);
        }
        if (defaultFinalTopK <= 0) {
            defaultFinalTopK = Math.min(defaultTopK, defaultCandidateTopK);
        }
        if (hybridVectorWeight <= 0 || hybridVectorWeight >= 1) {
            hybridVectorWeight = 0.7;
        }
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("rag.chunk-size must be greater than 0");
        }
        if (chunkOverlap < 0 || chunkOverlap >= chunkSize) {
            throw new IllegalArgumentException("rag.chunk-overlap must be between 0 and chunk-size - 1");
        }
        if (defaultTopK <= 0 || defaultTopK > 20) {
            throw new IllegalArgumentException("rag.default-top-k must be between 1 and 20");
        }
        if (defaultCandidateTopK <= 0 || defaultCandidateTopK > 20) {
            throw new IllegalArgumentException("rag.default-candidate-top-k must be between 1 and 20");
        }
        if (defaultFinalTopK <= 0 || defaultFinalTopK > 20) {
            throw new IllegalArgumentException("rag.default-final-top-k must be between 1 and 20");
        }
        if (defaultSimilarityThreshold < 0 || defaultSimilarityThreshold > 1) {
            throw new IllegalArgumentException("rag.default-similarity-threshold must be between 0 and 1");
        }
    }

    public RagProperties(
            String vectorStoreFile,
            int chunkSize,
            int chunkOverlap,
            int defaultTopK,
            double defaultSimilarityThreshold
    ) {
        this(
                vectorStoreFile,
                chunkSize,
                chunkOverlap,
                defaultTopK,
                defaultSimilarityThreshold,
                Math.max(defaultTopK, 10),
                Math.min(defaultTopK, Math.max(defaultTopK, 10)),
                0.7
        );
    }
}
