package com.wuxx.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.wuxx.api.ChatRequest;
import com.wuxx.api.ChatResponse;
import com.wuxx.service.RagService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final RagService ragService;

    public ChatController(RagService ragService) {
        this.ragService = ragService;
    }

    @PostMapping("/test")
    ChatResponse test(@Valid @RequestBody ChatRequest request) {
        return new ChatResponse(ragService.chat(request.message()));
    }
}
