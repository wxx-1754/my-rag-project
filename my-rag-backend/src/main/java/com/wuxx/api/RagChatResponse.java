package com.wuxx.api;

import java.util.List;

public record RagChatResponse(
        String answer,
        List<RetrievedChunk> references,
        String promptPreview,
        RetrievalResponse retrieval,
        GenerationDiagnostics diagnostics
) {
    public RagChatResponse(String answer, List<RetrievedChunk> references) {
        this(answer, references, "", null, null);
    }

    public RagChatResponse(String answer, List<RetrievedChunk> references, String promptPreview) {
        this(answer, references, promptPreview, null, null);
    }
}
