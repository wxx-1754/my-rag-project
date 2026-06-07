package com.wuxx.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.File;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.filter.Filter;

import com.wuxx.api.DocumentDeleteResponse;
import com.wuxx.api.DocumentSummary;
import com.wuxx.api.IngestResponse;
import com.wuxx.api.KnowledgeBaseClearResponse;
import com.wuxx.api.TextDocumentRequest;
import com.wuxx.config.QwenApiKeyGuard;
import com.wuxx.config.RagProperties;

class KnowledgeBaseServiceTests {

    @Test
    void repeatedContentReturnsExistingDocumentWithoutAddingDuplicateChunks() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        KnowledgeBaseService service = service(vectorStore, new DocumentCatalog(), "./target/test-data/dedupe-vector-store.json");
        TextDocumentRequest request = new TextDocumentRequest(
                "rag-notes.md",
                "RAG 知识库重复入库测试。".repeat(30),
                100,
                0
        );

        IngestResponse first = service.ingest(request);
        IngestResponse second = service.ingest(request);

        assertThat(second.duplicate()).isTrue();
        assertThat(second.documentId()).isEqualTo(first.documentId());
        assertThat(second.chunkCount()).isEqualTo(first.chunkCount());
        verify(vectorStore, times(1)).add(any());
    }

    @Test
    void listsAndDeletesSingleDocumentByDocumentId() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        DocumentCatalog catalog = new DocumentCatalog();
        KnowledgeBaseService service = service(vectorStore, catalog, "./target/test-data/delete-one-vector-store.json");

        IngestResponse first = service.ingest(new TextDocumentRequest(
                "first.md",
                "第一篇知识库文档。".repeat(30),
                100,
                0
        ));
        service.ingest(new TextDocumentRequest(
                "second.md",
                "第二篇知识库文档。".repeat(30),
                100,
                0
        ));

        List<DocumentSummary> beforeDelete = service.listDocuments();
        DocumentDeleteResponse response = service.deleteDocument(first.documentId());

        assertThat(beforeDelete).hasSize(2);
        assertThat(response.deletedChunkCount()).isEqualTo(first.chunkCount());
        assertThat(service.listDocuments())
                .extracting(DocumentSummary::documentId)
                .doesNotContain(first.documentId());
        verify(vectorStore).delete(any(Filter.Expression.class));
    }

    @Test
    void replaceExistingRemovesDocumentsWithSameSourceBeforeIngestingNewVersion() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        KnowledgeBaseService service = service(vectorStore, new DocumentCatalog(), "./target/test-data/replace-vector-store.json");
        IngestResponse first = service.ingest(new TextDocumentRequest(
                "guide.md",
                "旧版本 RAG 指南。".repeat(30),
                100,
                0
        ));

        IngestResponse replacement = service.ingest(new TextDocumentRequest(
                "guide.md",
                "新版本 RAG 指南，增加文档覆盖机制。".repeat(30),
                null,
                null,
                100,
                0,
                true
        ));

        assertThat(replacement.duplicate()).isFalse();
        assertThat(replacement.replacedDocumentIds()).containsExactly(first.documentId());
        assertThat(service.listDocuments())
                .extracting(DocumentSummary::documentId)
                .containsExactly(replacement.documentId());
        verify(vectorStore).delete(any(Filter.Expression.class));
    }

    @Test
    void clearDeletesInMemoryDocumentsAndPersistsEmptyStore() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        RagProperties properties = new RagProperties(
                "./target/test-data/clear-vector-store.json",
                500,
                100,
                5,
                0.5
        );
        KnowledgeBaseService service = new KnowledgeBaseService(
                new TextChunker(properties),
                vectorStore,
                new DocumentCatalog(),
                properties,
                mock(QwenApiKeyGuard.class)
        );

        KnowledgeBaseClearResponse response = service.clear();

        assertThat(response.message()).contains("知识库已清空");
        verify(vectorStore).delete(any(Filter.Expression.class));
        verify(vectorStore).save(any(File.class));
    }

    @Test
    void clearActuallyRemovesDocumentsFromSimpleVectorStore() {
        EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
        org.mockito.Mockito.when(embeddingModel.embed(any(Document.class)))
                .thenReturn(new float[] { 1.0f, 0.0f });
        org.mockito.Mockito.when(embeddingModel.dimensions()).thenReturn(2);

        SimpleVectorStore vectorStore = SimpleVectorStore.builder(embeddingModel).build();
        vectorStore.add(List.of(Document.builder()
                .id("doc-0")
                .text("测试知识")
                .metadata(Map.of("documentId", "doc"))
                .build()));

        RagProperties properties = new RagProperties(
                "./target/test-data/real-clear-vector-store.json",
                500,
                100,
                5,
                0.0
        );
        KnowledgeBaseService service = new KnowledgeBaseService(
                new TextChunker(properties),
                vectorStore,
                new DocumentCatalog(),
                properties,
                mock(QwenApiKeyGuard.class)
        );

        service.clear();

        List<Document> remaining = vectorStore.similaritySearch(SearchRequest.builder()
                .query("测试")
                .topK(5)
                .similarityThreshold(0.0)
                .build());
        assertThat(remaining).isEmpty();
    }

    private KnowledgeBaseService service(SimpleVectorStore vectorStore, DocumentCatalog catalog, String storeFile) {
        RagProperties properties = new RagProperties(
                storeFile,
                500,
                100,
                5,
                0.5
        );
        return new KnowledgeBaseService(
                new TextChunker(properties),
                vectorStore,
                catalog,
                properties,
                mock(QwenApiKeyGuard.class)
        );
    }
}
