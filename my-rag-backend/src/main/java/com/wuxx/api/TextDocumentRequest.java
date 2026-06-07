package com.wuxx.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record TextDocumentRequest(
        @NotBlank(message = "source must not be blank") String source,
        @NotBlank(message = "content must not be blank") String content,
        ChunkingStrategy chunkingStrategy,
        String chunkSeparator,
        @Min(value = 100, message = "chunkSize must be at least 100")
        @Max(value = 4000, message = "chunkSize must not exceed 4000")
        Integer chunkSize,
        @Min(value = 0, message = "chunkOverlap must be at least 0")
        @Max(value = 1000, message = "chunkOverlap must not exceed 1000")
        Integer chunkOverlap,
        Boolean replaceExisting
) {
    public TextDocumentRequest(
            String source,
            String content,
            Integer chunkSize,
            Integer chunkOverlap
    ) {
        this(source, content, null, null, chunkSize, chunkOverlap, false);
    }
}
