package com.wuxx.service;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wuxx.api.ChunkingStrategy;
import com.wuxx.api.DocumentChunk;
import com.wuxx.api.DocumentSummary;

@Service
public class DocumentCatalog {

    private static final double BM25_K1 = 1.2;
    private static final double BM25_B = 0.75;

    private final Map<String, Document> documents = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public void add(List<Document> newDocuments) {
        newDocuments.forEach(document -> documents.put(document.getId(), document));
    }

    public List<DocumentSummary> listDocuments() {
        return groupedDocuments().values().stream()
                .map(this::toSummary)
                .sorted((left, right) -> nullSafe(right.ingestedAt()).compareTo(nullSafe(left.ingestedAt())))
                .toList();
    }

    public DocumentSummary summary(String documentId) {
        return groupedDocuments().values().stream()
                .filter(group -> documentId.equals(group.documentId()))
                .findFirst()
                .map(this::toSummary)
                .orElse(null);
    }

    public DocumentSummary findByContentHash(String contentHash) {
        if (contentHash == null || contentHash.isBlank()) {
            return null;
        }
        return groupedDocuments().values().stream()
                .filter(group -> contentHash.equals(group.metadata().stringValue("contentHash", "")))
                .findFirst()
                .map(this::toSummary)
                .orElse(null);
    }

    public List<String> documentIdsBySource(String source) {
        if (source == null || source.isBlank()) {
            return List.of();
        }
        return groupedDocuments().values().stream()
                .filter(group -> source.equals(group.metadata().stringValue("source", "")))
                .map(DocumentGroup::documentId)
                .toList();
    }

    public List<DocumentChunk> chunks(String documentId) {
        return documents.values().stream()
                .filter(document -> documentId.equals(new MapReader(document.getMetadata()).stringValue("documentId", "")))
                .sorted(Comparator.comparingInt(document -> new MapReader(document.getMetadata()).intValue("chunkIndex", 0)))
                .map(document -> {
                    MapReader metadata = new MapReader(document.getMetadata());
                    return new DocumentChunk(
                            metadata.intValue("chunkIndex", 0),
                            document.getText(),
                            metadata.intValue("characterCount", document.getText().length()),
                            metadata.intValue("estimatedTokenCount", 0)
                    );
                })
                .toList();
    }

    public int removeDocument(String documentId) {
        List<String> ids = documents.values().stream()
                .filter(document -> documentId.equals(new MapReader(document.getMetadata()).stringValue("documentId", "")))
                .map(Document::getId)
                .toList();
        ids.forEach(documents::remove);
        return ids.size();
    }

    public void clear() {
        documents.clear();
    }

    public boolean isEmpty() {
        return documents.isEmpty();
    }

    public void load(File storeFile) {
        if (!storeFile.isFile() || storeFile.length() == 0) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(storeFile);
            if (root == null || !root.isObject()) {
                return;
            }
            Map<String, Document> loaded = new LinkedHashMap<>();
            root.fields().forEachRemaining(entry -> {
                JsonNode value = entry.getValue();
                String id = textValue(value, "id", entry.getKey());
                String text = textValue(value, "text", "");
                Map<String, Object> metadata = metadata(value);
                loaded.put(id, Document.builder()
                        .id(id)
                        .text(text)
                        .metadata(metadata)
                        .build());
            });
            documents.clear();
            documents.putAll(loaded);
        }
        catch (IOException exception) {
            throw new IllegalStateException("Failed to load document catalog", exception);
        }
    }

    public List<KeywordMatch> keywordSearch(
            String query,
            int limit,
            String source,
            String documentId
    ) {
        List<String> queryTerms = tokenize(query);
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        List<DocumentTerms> corpus = documents.values().stream()
                .filter(document -> matchesFilter(document, source, documentId))
                .map(document -> new DocumentTerms(document, tokenize(document.getText())))
                .filter(documentTerms -> !documentTerms.terms().isEmpty())
                .toList();
        if (corpus.isEmpty()) {
            return List.of();
        }

        Map<String, Integer> documentFrequencies = documentFrequencies(corpus, queryTerms);
        double averageLength = corpus.stream()
                .mapToInt(documentTerms -> documentTerms.terms().size())
                .average()
                .orElse(1.0);

        List<RawKeywordMatch> rawMatches = corpus.stream()
                .map(documentTerms -> scoreDocument(documentTerms, queryTerms, documentFrequencies, corpus.size(), averageLength))
                .filter(match -> match.score() > 0)
                .sorted((left, right) -> Double.compare(right.score(), left.score()))
                .limit(limit)
                .toList();
        double maxScore = rawMatches.stream()
                .mapToDouble(RawKeywordMatch::score)
                .max()
                .orElse(1.0);

        return rawMatches.stream()
                .map(match -> new KeywordMatch(match.document(), round(match.score() / maxScore)))
                .toList();
    }

    private RawKeywordMatch scoreDocument(
            DocumentTerms documentTerms,
            List<String> queryTerms,
            Map<String, Integer> documentFrequencies,
            int corpusSize,
            double averageLength
    ) {
        Map<String, Integer> termCounts = termCounts(documentTerms.terms());
        double score = 0;
        double documentLength = documentTerms.terms().size();
        for (String term : queryTerms) {
            int termFrequency = termCounts.getOrDefault(term, 0);
            if (termFrequency == 0) {
                continue;
            }
            int documentFrequency = documentFrequencies.getOrDefault(term, 0);
            double idf = Math.log(1 + (corpusSize - documentFrequency + 0.5) / (documentFrequency + 0.5));
            double denominator = termFrequency + BM25_K1 * (1 - BM25_B + BM25_B * documentLength / averageLength);
            score += idf * (termFrequency * (BM25_K1 + 1)) / denominator;
        }
        return new RawKeywordMatch(documentTerms.document(), score);
    }

    private Map<String, Integer> documentFrequencies(List<DocumentTerms> corpus, List<String> queryTerms) {
        Map<String, Integer> frequencies = new HashMap<>();
        for (String term : queryTerms) {
            int count = (int) corpus.stream()
                    .filter(documentTerms -> documentTerms.terms().contains(term))
                    .count();
            frequencies.put(term, count);
        }
        return frequencies;
    }

    private Map<String, Integer> termCounts(List<String> terms) {
        Map<String, Integer> counts = new HashMap<>();
        for (String term : terms) {
            counts.merge(term, 1, Integer::sum);
        }
        return counts;
    }

    private boolean matchesFilter(Document document, String source, String documentId) {
        MapReader metadata = new MapReader(document.getMetadata());
        if (source != null && !source.equals(metadata.stringValue("source", ""))) {
            return false;
        }
        return documentId == null || documentId.equals(metadata.stringValue("documentId", ""));
    }

    private Map<String, DocumentGroup> groupedDocuments() {
        Map<String, DocumentGroup> groups = new LinkedHashMap<>();
        documents.values().stream()
                .sorted(Comparator.comparing(document -> document.getId() == null ? "" : document.getId()))
                .forEach(document -> {
                    MapReader metadata = new MapReader(document.getMetadata());
                    String documentId = metadata.stringValue("documentId", "");
                    if (documentId.isBlank()) {
                        return;
                    }
                    DocumentGroup group = groups.computeIfAbsent(
                            documentId,
                            id -> new DocumentGroup(id, metadata, new ArrayList<>())
                    );
                    group.documents().add(document);
                });
        return groups;
    }

    private DocumentSummary toSummary(DocumentGroup group) {
        MapReader metadata = group.metadata();
        int characterCount = group.documents().stream()
                .mapToInt(document -> new MapReader(document.getMetadata())
                        .intValue("characterCount", document.getText() == null ? 0 : document.getText().length()))
                .sum();
        int estimatedTokenCount = group.documents().stream()
                .mapToInt(document -> new MapReader(document.getMetadata()).intValue("estimatedTokenCount", 0))
                .sum();
        return new DocumentSummary(
                group.documentId(),
                metadata.stringValue("source", ""),
                metadata.stringValue("fileName", ""),
                metadata.stringValue("mediaType", ""),
                metadata.stringValue("contentHash", ""),
                metadata.stringValue("ingestedAt", ""),
                group.documents().size(),
                characterCount,
                estimatedTokenCount,
                chunkingStrategy(metadata.stringValue("chunkingStrategy", ChunkingStrategy.SENTENCE.name())),
                metadata.intValue("chunkSize", 0),
                metadata.intValue("chunkOverlap", 0)
        );
    }

    private ChunkingStrategy chunkingStrategy(String value) {
        try {
            return ChunkingStrategy.valueOf(value);
        }
        catch (IllegalArgumentException exception) {
            return ChunkingStrategy.SENTENCE;
        }
    }

    private List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> terms = new ArrayList<>();
        StringBuilder ascii = new StringBuilder();
        StringBuilder cjk = new StringBuilder();
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            if (isCjk(codePoint)) {
                flushAscii(terms, ascii);
                cjk.appendCodePoint(codePoint);
            }
            else if (Character.isLetterOrDigit(codePoint)) {
                flushCjk(terms, cjk);
                ascii.appendCodePoint(Character.toLowerCase(codePoint));
            }
            else {
                flushAscii(terms, ascii);
                flushCjk(terms, cjk);
            }
            offset += Character.charCount(codePoint);
        }
        flushAscii(terms, ascii);
        flushCjk(terms, cjk);
        return terms;
    }

    private void flushAscii(List<String> terms, StringBuilder ascii) {
        if (ascii.length() == 0) {
            return;
        }
        terms.add(ascii.toString().toLowerCase(Locale.ROOT));
        ascii.setLength(0);
    }

    private void flushCjk(List<String> terms, StringBuilder cjk) {
        if (cjk.length() == 0) {
            return;
        }
        String value = cjk.toString();
        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            terms.add(new String(Character.toChars(codePoint)));
            offset += Character.charCount(codePoint);
        }
        List<Integer> codePoints = value.codePoints().boxed().toList();
        for (int index = 0; index < codePoints.size() - 1; index++) {
            terms.add(new String(Character.toChars(codePoints.get(index)))
                    + new String(Character.toChars(codePoints.get(index + 1))));
        }
        cjk.setLength(0);
    }

    private boolean isCjk(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }

    private String textValue(JsonNode node, String key, String fallback) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? fallback : value.asText(fallback);
    }

    private Map<String, Object> metadata(JsonNode node) {
        JsonNode metadata = node.get("metadata");
        if (metadata == null || metadata.isNull()) {
            return Map.of();
        }
        return objectMapper.convertValue(metadata, new TypeReference<Map<String, Object>>() {
        });
    }

    private double round(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    public record KeywordMatch(Document document, double score) {
    }

    private record DocumentGroup(String documentId, MapReader metadata, List<Document> documents) {
    }

    private record DocumentTerms(Document document, List<String> terms) {
    }

    private record RawKeywordMatch(Document document, double score) {
    }

    private record MapReader(Map<String, Object> values) {
        String stringValue(String key, String fallback) {
            Object value = values.get(key);
            return value == null ? fallback : value.toString();
        }

        int intValue(String key, int fallback) {
            Object value = values.get(key);
            if (value instanceof Number number) {
                return number.intValue();
            }
            if (value == null) {
                return fallback;
            }
            try {
                return Integer.parseInt(value.toString());
            }
            catch (NumberFormatException exception) {
                return fallback;
            }
        }
    }
}
