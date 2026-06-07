package com.wuxx.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wuxx.api.RetrievalRequest;
import com.wuxx.api.RetrievalResponse;
import com.wuxx.api.RetrievedChunk;
import com.wuxx.config.QwenApiKeyGuard;
import com.wuxx.config.RagProperties;

@Service
public class RetrievalService {

    private static final String QUERY_REWRITE_SYSTEM_PROMPT = """
            你是 RAG 检索查询改写器。
            目标是把用户问题改写成更适合向量检索和关键词检索的独立查询。
            只补全必要的指代、省略和上下文，不要回答问题，不要添加背景中没有的信息。
            只输出一行改写后的查询文本。
            """;

    private static final String RERANK_SYSTEM_PROMPT = """
            你是 RAG 检索结果重排序器。
            根据用户问题判断候选分块的相关性，只返回最相关候选的 id 数组。
            输出必须是 JSON 字符串数组，不要解释，不要使用 Markdown。
            """;

    private static final int RERANK_SNIPPET_LIMIT = 520;

    private final SimpleVectorStore vectorStore;
    private final DocumentCatalog documentCatalog;
    private final RagProperties properties;
    private final QwenApiKeyGuard apiKeyGuard;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public RetrievalService(
            SimpleVectorStore vectorStore,
            DocumentCatalog documentCatalog,
            RagProperties properties,
            QwenApiKeyGuard apiKeyGuard,
            ChatClient.Builder chatClientBuilder
    ) {
        this.vectorStore = vectorStore;
        this.documentCatalog = documentCatalog;
        this.properties = properties;
        this.apiKeyGuard = apiKeyGuard;
        this.chatClient = chatClientBuilder.build();
    }

    public RetrievalResponse search(RetrievalRequest request) {
        apiKeyGuard.ensureConfigured();
        RetrievalOptions options = RetrievalOptions.from(request, properties);
        List<String> trace = new ArrayList<>();

        String originalQuery = request.query();
        String retrievalQuery = originalQuery;
        if (options.rewriteQuery()) {
            retrievalQuery = rewriteQuery(originalQuery, request.rewriteContext());
            trace.add("Query Rewrite：%s -> %s".formatted(originalQuery, retrievalQuery));
        }
        else {
            trace.add("Query Rewrite：关闭，直接使用原始问题。");
        }
        trace.add("向量召回：TopK=%d，阈值=%.2f。".formatted(
                options.candidateTopK(),
                options.similarityThreshold()
        ));

        List<RetrievedChunk> vectorMatches = vectorSearch(request, retrievalQuery, options);
        Map<String, Candidate> candidateMap = new LinkedHashMap<>();
        vectorMatches.forEach(chunk -> candidateMap.put(chunk.id(), Candidate.fromVector(chunk)));

        if (options.hybridSearch()) {
            trace.add("Hybrid Search：启用关键词召回，使用 BM25 风格打分后和向量分融合。");
            keywordSearch(retrievalQuery, request, options).forEach(match -> candidateMap.merge(
                    match.id(),
                    Candidate.fromKeyword(match),
                    Candidate::merge
            ));
        }
        else {
            trace.add("Hybrid Search：关闭，仅使用向量候选。");
        }

        List<Candidate> fusedCandidates = candidateMap.values().stream()
                .map(candidate -> candidate.withFusedScore(fusedScore(candidate, options)))
                .sorted(Candidate.byFusedScore())
                .limit(options.candidateTopK())
                .toList();
        trace.add("候选融合：得到 %d 个候选，最终最多取 %d 个进入 Prompt。".formatted(
                fusedCandidates.size(),
                options.finalTopK()
        ));

        List<Candidate> rankedCandidates = fusedCandidates;
        if (options.rerank() && !fusedCandidates.isEmpty()) {
            RerankResult rerankResult = rerank(originalQuery, retrievalQuery, fusedCandidates);
            rankedCandidates = rerankResult.candidates();
            trace.add(rerankResult.traceMessage());
        }
        else if (options.rerank()) {
            trace.add("Rerank：没有候选分块，跳过重排。");
        }
        else {
            trace.add("Rerank：关闭，按融合分排序。");
        }

        List<RetrievedChunk> candidates = fusedCandidates.stream()
                .map(Candidate::toChunk)
                .toList();
        List<RetrievedChunk> results = rankedCandidates.stream()
                .limit(options.finalTopK())
                .map(Candidate::toChunk)
                .toList();

        return new RetrievalResponse(
                originalQuery,
                retrievalQuery,
                !Objects.equals(originalQuery, retrievalQuery),
                options.hybridSearch(),
                options.rerank(),
                options.candidateTopK(),
                options.finalTopK(),
                candidates,
                results,
                trace
        );
    }

    private List<RetrievedChunk> vectorSearch(
            RetrievalRequest request,
            String retrievalQuery,
            RetrievalOptions options
    ) {
        double threshold = request.similarityThreshold() == null
                ? properties.defaultSimilarityThreshold()
                : request.similarityThreshold();

        SearchRequest.Builder searchRequestBuilder = SearchRequest.builder()
                .query(retrievalQuery)
                .topK(options.candidateTopK())
                .similarityThreshold(threshold);
        Filter.Expression filterExpression = buildFilterExpression(request);
        if (filterExpression != null) {
            searchRequestBuilder.filterExpression(filterExpression);
        }

        return vectorStore.similaritySearch(searchRequestBuilder.build()).stream()
                .map(this::toRetrievedChunk)
                .toList();
    }

    private List<RetrievedChunk> keywordSearch(
            String retrievalQuery,
            RetrievalRequest request,
            RetrievalOptions options
    ) {
        return documentCatalog.keywordSearch(
                        retrievalQuery,
                        options.candidateTopK(),
                        normalized(request.source()),
                        normalized(request.documentId())
                ).stream()
                .map(match -> toKeywordChunk(match.document(), match.score()))
                .toList();
    }

    private String rewriteQuery(String originalQuery, String rewriteContext) {
        String userPrompt = """
                可选背景：
                %s

                用户问题：
                %s
                """.formatted(displayBlank(rewriteContext), originalQuery);
        String rewritten = chatClient.prompt()
                .system(QUERY_REWRITE_SYSTEM_PROMPT)
                .user(userPrompt)
                .call()
                .content();
        String normalized = collapseWhitespace(stripWrappingQuotes(rewritten));
        return normalized.isBlank() ? originalQuery : normalized;
    }

    private RerankResult rerank(
            String originalQuery,
            String retrievalQuery,
            List<Candidate> candidates
    ) {
        String userPrompt = """
                原始问题：%s
                检索查询：%s

                候选分块：
                %s
                """.formatted(originalQuery, retrievalQuery, buildCandidateList(candidates));
        String response = chatClient.prompt()
                .system(RERANK_SYSTEM_PROMPT)
                .user(userPrompt)
                .call()
                .content();
        List<String> orderedIds = parseRerankIds(response);
        if (orderedIds.isEmpty()) {
            return new RerankResult(
                    candidates,
                    "Rerank：模型输出无法解析为 id 数组，已回退到融合分排序。"
            );
        }

        Map<String, Candidate> byId = new LinkedHashMap<>();
        candidates.forEach(candidate -> byId.put(candidate.id(), candidate));
        List<Candidate> reranked = new ArrayList<>();
        for (String id : orderedIds) {
            Candidate candidate = byId.remove(id);
            if (candidate != null) {
                reranked.add(candidate);
            }
        }
        reranked.addAll(byId.values());
        int size = reranked.size();
        List<Candidate> scored = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            double rerankScore = (double) (size - index) / size;
            scored.add(reranked.get(index).withRerankScore(round(rerankScore)));
        }
        return new RerankResult(scored, "Rerank：模型已重排 %d 个候选。".formatted(scored.size()));
    }

    private String buildCandidateList(List<Candidate> candidates) {
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < candidates.size(); index++) {
            Candidate candidate = candidates.get(index);
            if (index > 0) {
                builder.append("\n\n");
            }
            builder.append("id: ").append(candidate.id()).append('\n')
                    .append("source: ").append(candidate.source()).append('\n')
                    .append("chunkIndex: ").append(candidate.chunkIndex()).append('\n')
                    .append("content: ").append(snippet(candidate.content()));
        }
        return builder.toString();
    }

    private List<String> parseRerankIds(String response) {
        String json = extractJsonArray(response);
        if (json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        }
        catch (Exception exception) {
            return List.of();
        }
    }

    private String extractJsonArray(String response) {
        if (response == null) {
            return "";
        }
        int start = response.indexOf('[');
        int end = response.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return "";
        }
        return response.substring(start, end + 1);
    }

    private Filter.Expression buildFilterExpression(RetrievalRequest request) {
        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op expression = null;
        String source = normalized(request.source());
        if (source != null) {
            expression = builder.eq("source", source);
        }
        String documentId = normalized(request.documentId());
        if (documentId != null) {
            FilterExpressionBuilder.Op documentExpression = builder.eq("documentId", documentId);
            expression = expression == null ? documentExpression : builder.and(expression, documentExpression);
        }
        return expression == null ? null : expression.build();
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

    private RetrievedChunk toKeywordChunk(Document document, double keywordScore) {
        MapReader metadata = new MapReader(document.getMetadata());
        return new RetrievedChunk(
                document.getId(),
                document.getText(),
                metadata.stringValue("documentId", "unknown"),
                metadata.stringValue("source", "unknown"),
                metadata.intValue("chunkIndex", 0),
                keywordScore,
                null,
                keywordScore,
                keywordScore,
                null
        );
    }

    private double fusedScore(Candidate candidate, RetrievalOptions options) {
        if (!options.hybridSearch()) {
            return valueOrZero(candidate.vectorScore());
        }
        double vectorWeight = properties.hybridVectorWeight();
        double keywordWeight = 1 - vectorWeight;
        return round(vectorWeight * valueOrZero(candidate.vectorScore())
                + keywordWeight * valueOrZero(candidate.keywordScore()));
    }

    private double valueOrZero(Double value) {
        return value == null ? 0.0 : value;
    }

    private String normalized(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private String displayBlank(String value) {
        String normalized = normalized(value);
        return normalized == null ? "（无）" : normalized;
    }

    private String collapseWhitespace(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
    }

    private String stripWrappingQuotes(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.length() < 2) {
            return normalized;
        }
        char first = normalized.charAt(0);
        char last = normalized.charAt(normalized.length() - 1);
        if ((first == '"' && last == '"')
                || (first == '\'' && last == '\'')
                || (first == '“' && last == '”')
                || (first == '‘' && last == '’')) {
            return normalized.substring(1, normalized.length() - 1);
        }
        return normalized;
    }

    private String snippet(String value) {
        if (value == null || value.length() <= RERANK_SNIPPET_LIMIT) {
            return value == null ? "" : value;
        }
        return value.substring(0, RERANK_SNIPPET_LIMIT) + "...";
    }

    private double round(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }

    private record MapReader(java.util.Map<String, Object> values) {
        String stringValue(String key, String fallback) {
            Object value = values.get(key);
            return value == null ? fallback : value.toString();
        }

        int intValue(String key, int fallback) {
            Object value = values.get(key);
            return value instanceof Number number ? number.intValue() : fallback;
        }
    }

    private record RetrievalOptions(
            boolean rewriteQuery,
            boolean hybridSearch,
            boolean rerank,
            int candidateTopK,
            int finalTopK,
            double similarityThreshold
    ) {
        static RetrievalOptions from(RetrievalRequest request, RagProperties properties) {
            boolean rewriteQuery = Boolean.TRUE.equals(request.rewriteQuery());
            boolean hybridSearch = Boolean.TRUE.equals(request.hybridSearch());
            boolean rerank = Boolean.TRUE.equals(request.rerank());
            boolean advanced = rewriteQuery || hybridSearch || rerank
                    || request.candidateTopK() != null
                    || request.finalTopK() != null;
            int legacyTopK = request.topK() == null ? properties.defaultTopK() : request.topK();
            int candidateTopK = request.candidateTopK() == null
                    ? (advanced ? properties.defaultCandidateTopK() : legacyTopK)
                    : request.candidateTopK();
            int finalTopK = request.finalTopK() == null
                    ? (advanced ? properties.defaultFinalTopK() : legacyTopK)
                    : request.finalTopK();
            if (finalTopK > candidateTopK) {
                throw new IllegalArgumentException("finalTopK must not exceed candidateTopK");
            }
            double threshold = request.similarityThreshold() == null
                    ? properties.defaultSimilarityThreshold()
                    : request.similarityThreshold();
            return new RetrievalOptions(
                    rewriteQuery,
                    hybridSearch,
                    rerank,
                    candidateTopK,
                    finalTopK,
                    threshold
            );
        }
    }

    private record Candidate(
            String id,
            String content,
            String documentId,
            String source,
            int chunkIndex,
            Double vectorScore,
            Double keywordScore,
            Double fusedScore,
            Double rerankScore
    ) {
        static Candidate fromVector(RetrievedChunk chunk) {
            return new Candidate(
                    chunk.id(),
                    chunk.content(),
                    chunk.documentId(),
                    chunk.source(),
                    chunk.chunkIndex(),
                    chunk.vectorScore(),
                    null,
                    chunk.vectorScore(),
                    null
            );
        }

        static Candidate fromKeyword(RetrievedChunk chunk) {
            return new Candidate(
                    chunk.id(),
                    chunk.content(),
                    chunk.documentId(),
                    chunk.source(),
                    chunk.chunkIndex(),
                    null,
                    chunk.keywordScore(),
                    chunk.keywordScore(),
                    null
            );
        }

        static Candidate merge(Candidate left, Candidate right) {
            return new Candidate(
                    left.id(),
                    left.content(),
                    left.documentId(),
                    left.source(),
                    left.chunkIndex(),
                    firstNonNull(left.vectorScore(), right.vectorScore()),
                    firstNonNull(left.keywordScore(), right.keywordScore()),
                    firstNonNull(left.fusedScore(), right.fusedScore()),
                    firstNonNull(left.rerankScore(), right.rerankScore())
            );
        }

        Candidate withFusedScore(Double score) {
            return new Candidate(
                    id,
                    content,
                    documentId,
                    source,
                    chunkIndex,
                    vectorScore,
                    keywordScore,
                    score,
                    rerankScore
            );
        }

        Candidate withRerankScore(Double score) {
            return new Candidate(
                    id,
                    content,
                    documentId,
                    source,
                    chunkIndex,
                    vectorScore,
                    keywordScore,
                    fusedScore,
                    score
            );
        }

        RetrievedChunk toChunk() {
            Double finalScore = rerankScore == null ? fusedScore : rerankScore;
            return new RetrievedChunk(
                    id,
                    content,
                    documentId,
                    source,
                    chunkIndex,
                    finalScore,
                    vectorScore,
                    keywordScore,
                    fusedScore,
                    rerankScore
            );
        }

        static Comparator<Candidate> byFusedScore() {
            return Comparator
                    .comparing((Candidate candidate) -> candidate.fusedScore() == null ? 0.0 : candidate.fusedScore())
                    .reversed()
                    .thenComparing(Candidate::id);
        }

        private static Double firstNonNull(Double left, Double right) {
            return left == null ? right : left;
        }
    }

    private record RerankResult(List<Candidate> candidates, String traceMessage) {
    }
}
