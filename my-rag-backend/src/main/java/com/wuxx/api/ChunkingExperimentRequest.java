package com.wuxx.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record ChunkingExperimentRequest(
        @NotBlank(message = "source must not be blank") String source,
        @NotBlank(message = "content must not be blank") String content,
        @NotBlank(message = "query must not be blank") String query,
        @Min(value = 1, message = "topK must be at least 1")
        @Max(value = 20, message = "topK must not exceed 20")
        Integer topK,
        @Min(value = 0, message = "similarityThreshold must be at least 0")
        @Max(value = 1, message = "similarityThreshold must not exceed 1")
        Double similarityThreshold,
        Boolean generateAnswer
) {
}
