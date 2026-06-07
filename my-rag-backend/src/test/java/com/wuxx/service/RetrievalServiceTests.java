package com.wuxx.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;

import com.wuxx.api.RetrievalRequest;
import com.wuxx.api.RetrievalResponse;
import com.wuxx.api.RetrievedChunk;
import com.wuxx.config.QwenApiKeyGuard;
import com.wuxx.config.RagProperties;

class RetrievalServiceTests {

    @Test
    void searchAppliesMetadataFiltersAndReturnsDocumentId() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                Document.builder()
                        .id("doc-1-0")
                        .text("RAG 测试内容")
                        .metadata(Map.of(
                                "documentId", "doc-1",
                                "source", "rag-notes.md",
                                "chunkIndex", 0
                        ))
                        .build()
        ));
        RetrievalService service = new RetrievalService(
                vectorStore,
                new DocumentCatalog(),
                new RagProperties("unused.json", 500, 100, 5, 0.5),
                mock(QwenApiKeyGuard.class),
                chatClientBuilder()
        );

        RetrievalResponse response = service.search(
                new RetrievalRequest("RAG 步骤", 3, 0.2, " rag-notes.md ", " doc-1 ")
        );

        ArgumentCaptor<SearchRequest> requestCaptor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(requestCaptor.capture());
        SearchRequest searchRequest = requestCaptor.getValue();
        assertThat(searchRequest.getTopK()).isEqualTo(3);
        assertThat(searchRequest.getSimilarityThreshold()).isEqualTo(0.2);
        assertThat(searchRequest.hasFilterExpression()).isTrue();
        assertThat(response.results()).singleElement().satisfies(chunk -> {
            assertThat(chunk.documentId()).isEqualTo("doc-1");
            assertThat(chunk.source()).isEqualTo("rag-notes.md");
            assertThat(chunk.chunkIndex()).isZero();
        });
    }

    @Test
    void searchUsesRewrittenQueryForVectorRetrieval() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(chatClient);
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("基础 RAG 流程包括哪些步骤");
        RetrievalService service = new RetrievalService(
                vectorStore,
                new DocumentCatalog(),
                new RagProperties("unused.json", 500, 100, 5, 0.5),
                mock(QwenApiKeyGuard.class),
                builder
        );

        RetrievalResponse response = service.search(new RetrievalRequest(
                "它包括哪些步骤？",
                3,
                0.2,
                null,
                null,
                true,
                "当前讨论对象是基础 RAG 流程。",
                false,
                false,
                null,
                null
        ));

        ArgumentCaptor<SearchRequest> requestCaptor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(requestCaptor.capture());
        assertThat(requestCaptor.getValue().getQuery()).isEqualTo("基础 RAG 流程包括哪些步骤");
        assertThat(response.originalQuery()).isEqualTo("它包括哪些步骤？");
        assertThat(response.rewrittenQuery()).isEqualTo("基础 RAG 流程包括哪些步骤");
        assertThat(response.queryRewritten()).isTrue();
    }

    @Test
    void hybridSearchAddsKeywordCandidatesAndFusesScores() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                document("doc-vector-0", "向量召回内容", "doc-vector", "vector.md", 0).mutate()
                        .score(0.8)
                        .build()
        ));
        DocumentCatalog documentCatalog = new DocumentCatalog();
        documentCatalog.add(List.of(
                document("doc-keyword-0", "基础 RAG 流程包括文档加载、文本分块和答案生成。", "doc-keyword", "keyword.md", 0)
        ));
        RetrievalService service = new RetrievalService(
                vectorStore,
                documentCatalog,
                new RagProperties("unused.json", 500, 100, 5, 0.5),
                mock(QwenApiKeyGuard.class),
                chatClientBuilder()
        );

        RetrievalResponse response = service.search(new RetrievalRequest(
                "基础 RAG 流程步骤",
                3,
                0.2,
                null,
                null,
                false,
                null,
                true,
                false,
                10,
                3
        ));

        assertThat(response.candidates()).extracting(RetrievedChunk::id)
                .contains("doc-vector-0", "doc-keyword-0");
        assertThat(response.candidates())
                .filteredOn(chunk -> chunk.id().equals("doc-keyword-0"))
                .singleElement()
                .satisfies(chunk -> {
                    assertThat(chunk.vectorScore()).isNull();
                    assertThat(chunk.keywordScore()).isGreaterThan(0);
                    assertThat(chunk.fusedScore()).isGreaterThan(0);
                });
        assertThat(response.trace()).anySatisfy(line -> assertThat(line).contains("Hybrid Search"));
    }

    @Test
    void rerankUsesModelOrderForFinalResults() {
        SimpleVectorStore vectorStore = mock(SimpleVectorStore.class);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                document("doc-1-0", "普通说明", "doc-1", "notes.md", 0).mutate()
                        .score(0.7)
                        .build(),
                document("doc-2-0", "基础 RAG 流程包括检索和生成。", "doc-2", "notes.md", 1).mutate()
                        .score(0.6)
                        .build()
        ));
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(chatClient);
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("[\"doc-2-0\", \"doc-1-0\"]");
        RetrievalService service = new RetrievalService(
                vectorStore,
                new DocumentCatalog(),
                new RagProperties("unused.json", 500, 100, 5, 0.5),
                mock(QwenApiKeyGuard.class),
                builder
        );

        RetrievalResponse response = service.search(new RetrievalRequest(
                "基础 RAG 流程",
                2,
                0.2,
                null,
                null,
                false,
                null,
                false,
                true,
                2,
                2
        ));

        assertThat(response.results()).extracting(RetrievedChunk::id)
                .containsExactly("doc-2-0", "doc-1-0");
        assertThat(response.results().getFirst().rerankScore()).isEqualTo(1.0);
        assertThat(response.trace()).anySatisfy(line -> assertThat(line).contains("模型已重排"));
    }

    private ChatClient.Builder chatClientBuilder() {
        ChatClient chatClient = mock(ChatClient.class);
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(chatClient);
        return builder;
    }

    private Document document(String id, String text, String documentId, String source, int chunkIndex) {
        return Document.builder()
                .id(id)
                .text(text)
                .metadata(Map.of(
                        "documentId", documentId,
                        "source", source,
                        "chunkIndex", chunkIndex
                ))
                .build();
    }
}
