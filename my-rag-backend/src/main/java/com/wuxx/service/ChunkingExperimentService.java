package com.wuxx.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.stereotype.Service;

import com.wuxx.api.ChunkingExperimentRequest;
import com.wuxx.api.ChunkingExperimentResponse;
import com.wuxx.api.ChunkingExperimentVariant;
import com.wuxx.api.ChunkingStrategy;
import com.wuxx.api.DocumentChunk;
import com.wuxx.api.RetrievedChunk;
import com.wuxx.config.QwenApiKeyGuard;
import com.wuxx.config.RagProperties;

@Service
public class ChunkingExperimentService {

    private static final String SYSTEM_PROMPT = """
            你是一个严谨的知识库问答助手。
            只能根据用户消息中提供的“参考资料”回答问题，不要使用未出现在资料中的事实。
            如果资料不足，请明确回答“根据当前知识库无法确定”。
            回答时使用 [1]、[2] 这样的编号标注依据。
            """;

    private final TextChunker textChunker;
    private final EmbeddingModel embeddingModel;
    private final QwenApiKeyGuard apiKeyGuard;
    private final RagProperties properties;
    private final ChatClient chatClient;

    public ChunkingExperimentService(
            TextChunker textChunker,
            EmbeddingModel embeddingModel,
            QwenApiKeyGuard apiKeyGuard,
            RagProperties properties,
            ChatClient.Builder chatClientBuilder
    ) {
        this.textChunker = textChunker;
        this.embeddingModel = embeddingModel;
        this.apiKeyGuard = apiKeyGuard;
        this.properties = properties;
        this.chatClient = chatClientBuilder.build();
    }

    public ChunkingExperimentResponse compare(ChunkingExperimentRequest request) {
        apiKeyGuard.ensureConfigured();
        int topK = request.topK() == null ? properties.defaultTopK() : request.topK();
        double threshold = request.similarityThreshold() == null
                ? properties.defaultSimilarityThreshold()
                : request.similarityThreshold();
        boolean generateAnswer = request.generateAnswer() == null || request.generateAnswer();
        List<ChunkingExperimentVariant> variants = variantPlans().stream()
                .map(plan -> runVariant(request, plan, topK, threshold, generateAnswer))
                .toList();
        return new ChunkingExperimentResponse(
                request.query(),
                topK,
                threshold,
                request.content().trim().length(),
                textChunker.estimateTokens(request.content()),
                variants
        );
    }

    private ChunkingExperimentVariant runVariant(
            ChunkingExperimentRequest request,
            VariantPlan plan,
            int topK,
            double threshold,
            boolean generateAnswer
    ) {
        TextChunker.ChunkingResult result = textChunker.split(
                request.content(),
                plan.strategy(),
                plan.separator(),
                plan.chunkSize(),
                plan.chunkOverlap()
        );
        List<String> chunks = result.chunks();
        SimpleVectorStore experimentStore = SimpleVectorStore.builder(embeddingModel).build();
        List<Document> documents = documents(request.source(), plan.name(), result, chunks);
        if (!documents.isEmpty()) {
            experimentStore.add(documents);
        }
        List<RetrievedChunk> retrievedChunks = experimentStore.similaritySearch(SearchRequest.builder()
                        .query(request.query())
                        .topK(topK)
                        .similarityThreshold(threshold)
                        .build())
                .stream()
                .map(this::toRetrievedChunk)
                .toList();
        String answer = "";
        String promptPreview = "";
        if (generateAnswer) {
            if (retrievedChunks.isEmpty()) {
                answer = "根据当前知识库无法确定。";
                promptPreview = "未调用答案生成模型：该分块策略没有检索到满足阈值的参考分块。";
            }
            else {
                String userPrompt = """
                        参考资料：
                        %s

                        检索查询：%s
                        用户问题：%s
                        """.formatted(buildContext(retrievedChunks), request.query(), request.query());
                answer = chatClient.prompt()
                        .system(SYSTEM_PROMPT)
                        .user(userPrompt)
                        .call()
                        .content();
                promptPreview = buildPromptPreview(userPrompt, plan, topK, threshold);
            }
        }
        return new ChunkingExperimentVariant(
                plan.name(),
                plan.description(),
                result.chunkingStrategy(),
                result.chunkUnit(),
                result.chunkSeparator(),
                result.chunkSize(),
                result.chunkOverlap(),
                chunks.size(),
                averageCharacters(chunks),
                averageEstimatedTokens(chunks),
                toDocumentChunks(chunks),
                retrievedChunks,
                answer,
                promptPreview
        );
    }

    private List<VariantPlan> variantPlans() {
        int baseSize = properties.chunkSize();
        int baseOverlap = properties.chunkOverlap();
        int largeSize = Math.min(4000, Math.max(baseSize + 1, baseSize * 2));
        int smallSize = Math.max(100, baseSize / 2);
        int smallOverlap = Math.min(smallSize - 1, Math.max(baseOverlap, smallSize / 2));
        return List.of(
                new VariantPlan(
                        "固定字符分块",
                        "严格按固定长度截断，用来观察最朴素 baseline。",
                        ChunkingStrategy.FIXED_CHAR,
                        null,
                        baseSize,
                        baseOverlap
                ),
                new VariantPlan(
                        "固定字符串分块",
                        "按自定义分隔符切分，默认使用 Markdown/正文常见的空行。",
                        ChunkingStrategy.FIXED_STRING,
                        "\n\n",
                        baseSize,
                        baseOverlap
                ),
                new VariantPlan(
                        "句子边界分块",
                        "从窗口末端向前寻找换行或句末标点，尽量保留语义完整句。",
                        ChunkingStrategy.SENTENCE,
                        null,
                        baseSize,
                        baseOverlap
                ),
                new VariantPlan(
                        "Markdown 标题分块",
                        "优先按标题层级、段落和列表组织块，并在正文块前保留标题上下文。",
                        ChunkingStrategy.MARKDOWN,
                        null,
                        baseSize,
                        baseOverlap
                ),
                new VariantPlan(
                        "Token 估算分块",
                        "按本地启发式 token 估算打包句子，适合观察字符数和 token 数差异。",
                        ChunkingStrategy.TOKEN_ESTIMATE,
                        null,
                        baseSize,
                        baseOverlap
                ),
                new VariantPlan(
                        "大块小重叠",
                        "提高分块预算并减少重叠，观察上下文完整性与噪声的取舍。",
                        ChunkingStrategy.SENTENCE,
                        null,
                        largeSize,
                        Math.min(50, largeSize - 1)
                ),
                new VariantPlan(
                        "小块大重叠",
                        "降低分块预算并增加重叠，观察细粒度召回和重复上下文。",
                        ChunkingStrategy.SENTENCE,
                        null,
                        smallSize,
                        smallOverlap
                )
        );
    }

    private List<Document> documents(
            String source,
            String variantName,
            TextChunker.ChunkingResult result,
            List<String> chunks
    ) {
        List<Document> documents = new ArrayList<>(chunks.size());
        for (int index = 0; index < chunks.size(); index++) {
            documents.add(Document.builder()
                    .id(safeId(variantName) + "-" + index)
                    .text(chunks.get(index))
                    .metadata(Map.of(
                            "documentId", safeId(variantName),
                            "source", source,
                            "chunkIndex", index,
                            "chunkingStrategy", result.chunkingStrategy().name(),
                            "chunkUnit", result.chunkUnit(),
                            "chunkSeparator", result.chunkSeparator() == null ? "" : result.chunkSeparator(),
                            "chunkSize", result.chunkSize(),
                            "chunkOverlap", result.chunkOverlap(),
                            "characterCount", chunks.get(index).length(),
                            "estimatedTokenCount", textChunker.estimateTokens(chunks.get(index))
                    ))
                    .build());
        }
        return documents;
    }

    private RetrievedChunk toRetrievedChunk(Document document) {
        MapReader metadata = new MapReader(document.getMetadata());
        return new RetrievedChunk(
                document.getId(),
                document.getText(),
                metadata.stringValue("documentId", "unknown"),
                metadata.stringValue("source", "unknown"),
                metadata.intValue("chunkIndex", 0),
                document.getScore(),
                document.getScore(),
                null,
                document.getScore(),
                null
        );
    }

    private String buildContext(List<RetrievedChunk> references) {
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

    private String buildPromptPreview(String userPrompt, VariantPlan plan, int topK, double threshold) {
        return """
                实验策略：%s
                检索参数：TopK=%d，阈值=%.2f

                系统消息：
                %s

                用户消息：
                %s
                """.formatted(plan.name(), topK, threshold, SYSTEM_PROMPT.strip(), userPrompt.strip());
    }

    private List<DocumentChunk> toDocumentChunks(List<String> chunks) {
        return IntStream.range(0, chunks.size())
                .mapToObj(index -> new DocumentChunk(
                        index,
                        chunks.get(index),
                        chunks.get(index).length(),
                        textChunker.estimateTokens(chunks.get(index))
                ))
                .toList();
    }

    private double averageCharacters(List<String> chunks) {
        return round(chunks.stream()
                .mapToInt(String::length)
                .average()
                .orElse(0.0));
    }

    private double averageEstimatedTokens(List<String> chunks) {
        return round(chunks.stream()
                .mapToInt(textChunker::estimateTokens)
                .average()
                .orElse(0.0));
    }

    private String safeId(String value) {
        return value.replaceAll("[^\\p{IsAlphabetic}\\p{IsDigit}]+", "-");
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record VariantPlan(
            String name,
            String description,
            ChunkingStrategy strategy,
            String separator,
            int chunkSize,
            int chunkOverlap
    ) {
    }

    private record MapReader(Map<String, Object> values) {
        String stringValue(String key, String fallback) {
            Object value = values.get(key);
            return value == null ? fallback : value.toString();
        }

        int intValue(String key, int fallback) {
            Object value = values.get(key);
            return value instanceof Number number ? number.intValue() : fallback;
        }
    }
}
