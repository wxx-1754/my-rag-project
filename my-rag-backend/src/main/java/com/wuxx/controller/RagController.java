package com.wuxx.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.wuxx.api.RagChatResponse;
import com.wuxx.api.RetrievalEvaluationRequest;
import com.wuxx.api.RetrievalEvaluationResponse;
import com.wuxx.api.RetrievalRequest;
import com.wuxx.api.RetrievalResponse;
import com.wuxx.service.RagService;
import com.wuxx.service.RetrievalEvaluationService;
import com.wuxx.service.RetrievalService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api")
public class RagController {

    private final RetrievalService retrievalService;
    private final RetrievalEvaluationService retrievalEvaluationService;
    private final RagService ragService;

    public RagController(
            RetrievalService retrievalService,
            RetrievalEvaluationService retrievalEvaluationService,
            RagService ragService
    ) {
        this.retrievalService = retrievalService;
        this.retrievalEvaluationService = retrievalEvaluationService;
        this.ragService = ragService;
    }

    @PostMapping("/retrieval/search")
    RetrievalResponse search(@Valid @RequestBody RetrievalRequest request) {
        return retrievalService.search(request);
    }

    @PostMapping("/retrieval/evaluate")
    RetrievalEvaluationResponse evaluate(@Valid @RequestBody RetrievalEvaluationRequest request) {
        return retrievalEvaluationService.evaluate(request);
    }

    @PostMapping("/rag/chat")
    RagChatResponse chat(@Valid @RequestBody RetrievalRequest request) {
        return ragService.ragChat(request);
    }

    @PostMapping(value = "/rag/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter chatStream(@Valid @RequestBody RetrievalRequest request) {
        return ragService.ragChatStream(request);
    }
}
