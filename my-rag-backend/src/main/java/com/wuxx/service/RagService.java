package com.wuxx.service;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.wuxx.api.GenerationDiagnostics;
import com.wuxx.api.RagChatResponse;
import com.wuxx.api.RetrievalRequest;
import com.wuxx.api.RetrievalResponse;
import com.wuxx.api.RetrievedChunk;
import com.wuxx.config.QwenApiKeyGuard;

@Service
public class RagService {

    private static final String SYSTEM_PROMPT = """
            你是一个严谨的知识库问答助手。
            只能根据用户消息中提供的“参考资料”回答问题，不要使用未出现在资料中的事实。
            如果资料不足，请明确回答“根据当前知识库无法确定”。
            回答时使用 [1]、[2] 这样的编号标注依据。
            """;

    private static final String UNKNOWN_ANSWER = "根据当前知识库无法确定。";
    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[(\\d+)]");

    private final ChatClient chatClient;
    private final RetrievalService retrievalService;
    private final DocumentCatalog documentCatalog;
    private final QwenApiKeyGuard apiKeyGuard;

    public RagService(
            ChatClient.Builder chatClientBuilder,
            RetrievalService retrievalService,
            DocumentCatalog documentCatalog,
            QwenApiKeyGuard apiKeyGuard
    ) {
        this.chatClient = chatClientBuilder.build();
        this.retrievalService = retrievalService;
        this.documentCatalog = documentCatalog;
        this.apiKeyGuard = apiKeyGuard;
    }

    public String chat(String message) {
        apiKeyGuard.ensureConfigured();
        return chatClient.prompt()
                .system("你是一个简洁、准确的中文助手。")
                .user(message)
                .call()
                .content();
    }

    public RagChatResponse ragChat(RetrievalRequest request) {
        RagGenerationPlan plan = buildGenerationPlan(request);
        if (plan.readyResponse() != null) {
            return plan.readyResponse();
        }
        String answer = chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(plan.userPrompt())
                .call()
                .content();
        return buildResponse(answer, plan);
    }

    public SseEmitter ragChatStream(RetrievalRequest request) {
        SseEmitter emitter = new SseEmitter(0L);
        CompletableFuture.runAsync(() -> {
            try {
                RagGenerationPlan plan = buildGenerationPlan(request);
                if (plan.readyResponse() != null) {
                    sendEvent(emitter, "done", plan.readyResponse());
                    emitter.complete();
                    return;
                }
                sendEvent(emitter, "meta", buildResponse("", plan));
                StringBuilder answer = new StringBuilder();
                chatClient.prompt()
                        .system(SYSTEM_PROMPT)
                        .user(plan.userPrompt())
                        .stream()
                        .content()
                        .doOnNext(token -> {
                            String text = token == null ? "" : token;
                            answer.append(text);
                            sendEvent(emitter, "token", Map.of("text", text));
                        })
                        .blockLast();
                sendEvent(emitter, "done", buildResponse(answer.toString(), plan));
                emitter.complete();
            }
            catch (Exception exception) {
                emitter.completeWithError(exception);
            }
        });
        return emitter;
    }

    private String buildContext(List<RetrievedChunk> references) {
        if (references.isEmpty()) {
            return "（没有检索到满足相似度阈值的资料）";
        }
        return IntStream.range(0, references.size())
                .mapToObj(index -> {
                    RetrievedChunk chunk = references.get(index);
                    return "[%d] 来源：%s，分块：%d\n%s".formatted(
                            index + 1,
                            chunk.source(),
                            chunk.chunkIndex(),
                            chunk.content()
                    );
                })
                .reduce((left, right) -> left + "\n\n" + right)
                .orElse("");
    }

    private RagGenerationPlan buildGenerationPlan(RetrievalRequest request) {
        RetrievalResponse retrieval = retrievalService.search(request);
        List<RetrievedChunk> references = retrieval.results();
        if (references.isEmpty()) {
            GenerationDiagnostics diagnostics = emptyRetrievalDiagnostics(request, retrieval);
            return new RagGenerationPlan(
                    retrieval,
                    references,
                    "",
                    "未调用答案生成模型：%s".formatted(diagnostics.failureMessage()),
                    new RagChatResponse(
                            UNKNOWN_ANSWER,
                            List.of(),
                            "未调用答案生成模型：%s".formatted(diagnostics.failureMessage()),
                            retrieval,
                            diagnostics
                    )
            );
        }
        String context = buildContext(references);
        String userPrompt = """
                参考资料：
                %s

                检索查询：%s
                用户问题：%s
                """.formatted(context, retrieval.rewrittenQuery(), retrieval.originalQuery());
        return new RagGenerationPlan(
                retrieval,
                references,
                userPrompt,
                buildPromptPreview(userPrompt, retrieval),
                null
        );
    }

    private RagChatResponse buildResponse(String answer, RagGenerationPlan plan) {
        return new RagChatResponse(
                answer,
                plan.references(),
                plan.promptPreview(),
                plan.retrieval(),
                diagnostics(answer, plan)
        );
    }

    private GenerationDiagnostics emptyRetrievalDiagnostics(
            RetrievalRequest request,
            RetrievalResponse retrieval
    ) {
        if (documentCatalog.isEmpty()) {
            return new GenerationDiagnostics(
                    "KNOWLEDGE_BASE_EMPTY",
                    "知识库为空，请先完成文档入库。",
                    List.of(),
                    List.of(),
                    List.of(),
                    true,
                    "没有生成答案，因此不需要引用。"
            );
        }
        if (thresholdMayBeTooHigh(request)) {
            RetrievalResponse relaxedRetrieval = retrievalService.search(withSimilarityThreshold(request, 0.0));
            if (!relaxedRetrieval.results().isEmpty()) {
                return new GenerationDiagnostics(
                        "SIMILARITY_THRESHOLD_TOO_HIGH",
                        "放宽相似度阈值后可以召回分块，当前阈值可能过高。",
                        List.of(),
                        List.of(),
                        List.of(),
                        true,
                        "没有生成答案，因此不需要引用。"
                );
            }
        }
        String filterNote = hasFilter(request)
                ? "当前过滤条件下没有召回分块，可检查来源或 documentId。"
                : "没有召回与问题足够相关的分块。";
        return new GenerationDiagnostics(
                "RETRIEVAL_NO_MATCH",
                filterNote,
                List.of(),
                List.of(),
                List.of(),
                true,
                "没有生成答案，因此不需要引用。"
        );
    }

    private GenerationDiagnostics diagnostics(String answer, RagGenerationPlan plan) {
        CitationCheck citationCheck = checkCitations(answer, plan.references().size());
        boolean unknownAnswer = isUnknownAnswer(answer);
        String answerStatus = "ANSWERED";
        String failureMessage = "";
        if (unknownAnswer) {
            if (plan.retrieval().candidates().size() > plan.retrieval().results().size()) {
                answerStatus = "TOPK_TOO_SMALL";
                failureMessage = "检索阶段还有候选分块没有进入 Prompt，最终 TopN 可能太小。";
            }
            else {
                answerStatus = "RETRIEVED_CONTENT_INSUFFICIENT";
                failureMessage = "检索已命中分块，但进入 Prompt 的内容仍不足以回答问题。";
            }
        }
        return new GenerationDiagnostics(
                answerStatus,
                failureMessage,
                citationCheck.citedReferenceNumbers(),
                citationCheck.invalidReferenceNumbers(),
                citationCheck.uncitedReferenceNumbers(),
                citationCheck.citationsValid(),
                citationCheck.message()
        );
    }

    private CitationCheck checkCitations(String answer, int referenceCount) {
        Set<Integer> citedNumbers = new LinkedHashSet<>();
        Set<Integer> invalidNumbers = new LinkedHashSet<>();
        Matcher matcher = CITATION_PATTERN.matcher(answer == null ? "" : answer);
        while (matcher.find()) {
            int number = Integer.parseInt(matcher.group(1));
            citedNumbers.add(number);
            if (number < 1 || number > referenceCount) {
                invalidNumbers.add(number);
            }
        }
        List<Integer> legalCitations = citedNumbers.stream()
                .filter(number -> number >= 1 && number <= referenceCount)
                .toList();
        List<Integer> uncited = IntStream.rangeClosed(1, referenceCount)
                .filter(number -> !legalCitations.contains(number))
                .boxed()
                .toList();
        boolean unknownAnswer = isUnknownAnswer(answer);
        boolean citationsValid = invalidNumbers.isEmpty() && (unknownAnswer || !legalCitations.isEmpty());
        String message;
        if (!invalidNumbers.isEmpty()) {
            message = "答案引用了不存在的参考编号：" + invalidNumbers;
        }
        else if (!unknownAnswer && legalCitations.isEmpty()) {
            message = "答案没有使用 [1] 这样的来源编号。";
        }
        else if (!uncited.isEmpty()) {
            message = "引用编号合法，未使用的参考编号：" + uncited;
        }
        else {
            message = "引用编号合法，并且至少引用了一个来源。";
        }
        return new CitationCheck(
                List.copyOf(citedNumbers),
                List.copyOf(invalidNumbers),
                uncited,
                citationsValid,
                message
        );
    }

    private boolean isUnknownAnswer(String answer) {
        return answer != null && answer.contains("无法确定");
    }

    private boolean thresholdMayBeTooHigh(RetrievalRequest request) {
        return request.similarityThreshold() != null && request.similarityThreshold() > 0;
    }

    private RetrievalRequest withSimilarityThreshold(RetrievalRequest request, double similarityThreshold) {
        return new RetrievalRequest(
                request.query(),
                request.topK(),
                similarityThreshold,
                request.source(),
                request.documentId(),
                request.rewriteQuery(),
                request.rewriteContext(),
                request.hybridSearch(),
                request.rerank(),
                request.candidateTopK(),
                request.finalTopK()
        );
    }

    private boolean hasFilter(RetrievalRequest request) {
        return (request.source() != null && !request.source().isBlank())
                || (request.documentId() != null && !request.documentId().isBlank());
    }

    private void sendEvent(SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data));
        }
        catch (IOException exception) {
            throw new IllegalStateException("Failed to send SSE event", exception);
        }
    }

    private String buildPromptPreview(String userPrompt, RetrievalResponse retrieval) {
        return """
                检索链路：
                %s

                系统消息：
                %s

                用户消息：
                %s
                """.formatted(
                String.join("\n", retrieval.trace()),
                SYSTEM_PROMPT.strip(),
                userPrompt.strip()
        );
    }

    private record RagGenerationPlan(
            RetrievalResponse retrieval,
            List<RetrievedChunk> references,
            String userPrompt,
            String promptPreview,
            RagChatResponse readyResponse
    ) {
    }

    private record CitationCheck(
            List<Integer> citedReferenceNumbers,
            List<Integer> invalidReferenceNumbers,
            List<Integer> uncitedReferenceNumbers,
            boolean citationsValid,
            String message
    ) {
    }
}
