package com.wuxx.api;

public record ExpectedChunk(
        String source,
        String documentId,
        Integer chunkIndex
) {
}
