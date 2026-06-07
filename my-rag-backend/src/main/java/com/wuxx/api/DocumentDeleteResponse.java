package com.wuxx.api;

public record DocumentDeleteResponse(
        String documentId,
        String source,
        int deletedChunkCount,
        String message
) {
}
