package com.wuxx.service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Service;

import com.wuxx.api.IngestResponse;
import com.wuxx.api.ChunkPreviewResponse;
import com.wuxx.api.DocumentDeleteResponse;
import com.wuxx.api.DocumentChunk;
import com.wuxx.api.DocumentSummary;
import com.wuxx.api.KnowledgeBaseClearResponse;
import com.wuxx.api.TextDocumentRequest;
import com.wuxx.config.QwenApiKeyGuard;
import com.wuxx.config.RagProperties;

@Service
public class KnowledgeBaseService {

    private final TextChunker textChunker;
    private final SimpleVectorStore vectorStore;
    private final DocumentCatalog documentCatalog;
    private final RagProperties properties;
    private final QwenApiKeyGuard apiKeyGuard;

    public KnowledgeBaseService(
            TextChunker textChunker,
            SimpleVectorStore vectorStore,
            DocumentCatalog documentCatalog,
            RagProperties properties,
            QwenApiKeyGuard apiKeyGuard
    ) {
        this.textChunker = textChunker;
        this.vectorStore = vectorStore;
        this.documentCatalog = documentCatalog;
        this.properties = properties;
        this.apiKeyGuard = apiKeyGuard;
    }

    public synchronized IngestResponse ingest(TextDocumentRequest request) {
        return ingest(request, "", "");
    }

    public synchronized IngestResponse ingest(TextDocumentRequest request, String fileName, String mediaType) {
        apiKeyGuard.ensureConfigured();
        validateIngestRequest(request);
        String contentHash = contentHash(request.content());
        boolean replaceExisting = Boolean.TRUE.equals(request.replaceExisting());
        if (!replaceExisting) {
            DocumentSummary existingDocument = documentCatalog.findByContentHash(contentHash);
            if (existingDocument != null) {
                return duplicateResponse(existingDocument);
            }
        }

        List<String> replacedDocumentIds = replaceExisting
                ? documentCatalog.documentIdsBySource(request.source())
                : List.of();
        replacedDocumentIds.forEach(this::deleteDocumentData);

        String documentId = UUID.randomUUID().toString();
        String ingestedAt = Instant.now().toString();
        TextChunker.ChunkingResult result = textChunker.split(
                request.content(),
                request.chunkingStrategy(),
                request.chunkSeparator(),
                request.chunkSize(),
                request.chunkOverlap()
        );
        List<String> chunks = result.chunks();
        List<Document> documents = new ArrayList<>(chunks.size());

        for (int index = 0; index < chunks.size(); index++) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("documentId", documentId);
            metadata.put("source", request.source());
            metadata.put("chunkIndex", index);
            metadata.put("chunkingStrategy", result.chunkingStrategy().name());
            metadata.put("chunkUnit", result.chunkUnit());
            metadata.put("chunkSeparator", result.chunkSeparator() == null ? "" : result.chunkSeparator());
            metadata.put("chunkSize", result.chunkSize());
            metadata.put("chunkOverlap", result.chunkOverlap());
            metadata.put("characterCount", chunks.get(index).length());
            metadata.put("estimatedTokenCount", textChunker.estimateTokens(chunks.get(index)));
            metadata.put("contentHash", contentHash);
            metadata.put("ingestedAt", ingestedAt);
            metadata.put("fileName", fileName == null ? "" : fileName);
            metadata.put("mediaType", mediaType == null ? "" : mediaType);
            documents.add(Document.builder()
                    .id(documentId + "-" + index)
                    .text(chunks.get(index))
                    .metadata(metadata)
                    .build());
        }

        vectorStore.add(documents);
        documentCatalog.add(documents);
        persist();
        return new IngestResponse(
                documentId,
                chunks.size(),
                result.chunkingStrategy(),
                result.chunkUnit(),
                result.chunkSeparator(),
                result.chunkSize(),
                result.chunkOverlap(),
                toDocumentChunks(chunks),
                request.source(),
                contentHash,
                false,
                replacedDocumentIds
        );
    }

    public ChunkPreviewResponse preview(TextDocumentRequest request) {
        TextChunker.ChunkingResult result = textChunker.split(
                request.content(),
                request.chunkingStrategy(),
                request.chunkSeparator(),
                request.chunkSize(),
                request.chunkOverlap()
        );
        return new ChunkPreviewResponse(
                result.chunkingStrategy(),
                result.chunkUnit(),
                result.chunkSeparator(),
                result.chunkSize(),
                result.chunkOverlap(),
                request.content().trim().length(),
                textChunker.estimateTokens(request.content()),
                toDocumentChunks(result.chunks())
        );
    }

    public synchronized KnowledgeBaseClearResponse clear() {
        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        vectorStore.delete(builder.isNotNull("documentId").build());
        documentCatalog.clear();
        persist();
        return new KnowledgeBaseClearResponse("知识库已清空，内存和持久化文件均已同步");
    }

    public List<DocumentSummary> listDocuments() {
        return documentCatalog.listDocuments();
    }

    public synchronized DocumentDeleteResponse deleteDocument(String documentId) {
        DocumentSummary summary = documentCatalog.summary(documentId);
        if (summary == null) {
            throw new IllegalArgumentException("未找到文档：" + documentId);
        }
        deleteDocumentData(documentId);
        persist();
        return new DocumentDeleteResponse(
                documentId,
                summary.source(),
                summary.chunkCount(),
                "已删除文档 %s，共移除 %d 个分块".formatted(summary.source(), summary.chunkCount())
        );
    }

    private void deleteDocumentData(String documentId) {
        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        vectorStore.delete(builder.eq("documentId", documentId).build());
        documentCatalog.removeDocument(documentId);
    }

    private IngestResponse duplicateResponse(DocumentSummary existingDocument) {
        List<DocumentChunk> chunks = documentCatalog.chunks(existingDocument.documentId());
        return new IngestResponse(
                existingDocument.documentId(),
                existingDocument.chunkCount(),
                existingDocument.chunkingStrategy(),
                "characters",
                null,
                existingDocument.chunkSize(),
                existingDocument.chunkOverlap(),
                chunks,
                existingDocument.source(),
                existingDocument.contentHash(),
                true,
                List.of()
        );
    }

    private void validateIngestRequest(TextDocumentRequest request) {
        if (request.source() == null || request.source().isBlank()) {
            throw new IllegalArgumentException("source must not be blank");
        }
        if (request.content() == null || request.content().isBlank()) {
            throw new IllegalArgumentException("content must not be blank");
        }
    }

    private String contentHash(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalizedContent(content).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        }
        catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private String normalizedContent(String content) {
        return content.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    private List<DocumentChunk> toDocumentChunks(List<String> chunks) {
        return java.util.stream.IntStream.range(0, chunks.size())
                .mapToObj(index -> new DocumentChunk(
                        index,
                        chunks.get(index),
                        chunks.get(index).length(),
                        textChunker.estimateTokens(chunks.get(index))
                ))
                .toList();
    }

    private void persist() {
        File storeFile = new File(properties.vectorStoreFile());
        File parent = storeFile.getAbsoluteFile().getParentFile();
        try {
            if (parent != null) {
                Files.createDirectories(parent.toPath());
            }
            vectorStore.save(storeFile);
        }
        catch (IOException exception) {
            throw new IllegalStateException("Failed to persist vector store", exception);
        }
    }
}
