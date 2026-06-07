package com.wuxx.api;

public record DocumentChunk(int index, String content, int characterCount, int estimatedTokenCount) {
    public DocumentChunk(int index, String content, int characterCount) {
        this(index, content, characterCount, 0);
    }
}
