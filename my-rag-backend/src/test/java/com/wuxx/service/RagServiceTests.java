package com.wuxx.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import com.wuxx.api.RagChatResponse;
import com.wuxx.api.RetrievalRequest;
import com.wuxx.api.RetrievalResponse;
import com.wuxx.api.RetrievedChunk;
import com.wuxx.config.QwenApiKeyGuard;

class RagServiceTests {

    @Test
    void emptyRetrievalReturnsFixedAnswerWithoutCallingChatModel() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient chatClient = mock(ChatClient.class);
        RetrievalService retrievalService = mock(RetrievalService.class);
        DocumentCatalog documentCatalog = mock(DocumentCatalog.class);
        when(builder.build()).thenReturn(chatClient);
        when(documentCatalog.isEmpty()).thenReturn(true);

        RetrievalRequest request = new RetrievalRequest("不存在的问题", 5, 0.5);
        when(retrievalService.search(request)).thenReturn(new RetrievalResponse(
                "不存在的问题",
                "不存在的问题",
                false,
                false,
                false,
                5,
                5,
                List.of(),
                List.of(),
                List.of("向量召回：TopK=5，阈值=0.50。")
        ));

        RagService service = new RagService(builder, retrievalService, documentCatalog, mock(QwenApiKeyGuard.class));
        RagChatResponse response = service.ragChat(request);

        assertThat(response.answer()).isEqualTo("根据当前知识库无法确定。");
        assertThat(response.references()).isEmpty();
        assertThat(response.promptPreview()).contains("未调用答案生成模型");
        assertThat(response.diagnostics().answerStatus()).isEqualTo("KNOWLEDGE_BASE_EMPTY");
        assertThat(response.diagnostics().failureMessage()).contains("知识库为空");
        verifyNoInteractions(chatClient);
    }

    @Test
    void ragChatReturnsPromptPreviewWithReferences() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        RetrievalService retrievalService = mock(RetrievalService.class);
        DocumentCatalog documentCatalog = mock(DocumentCatalog.class);
        when(builder.build()).thenReturn(chatClient);
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("RAG 包含检索和生成。[1]");

        RetrievalRequest request = new RetrievalRequest("基础 RAG 包含哪些步骤？", 5, 0.5);
        RetrievedChunk retrievedChunk = new RetrievedChunk(
                "doc-1-0",
                "基础 RAG 包含文档加载、文本分块、向量化、检索和生成。",
                "doc-1",
                "rag-notes.md",
                0,
                0.91
        );
        when(retrievalService.search(request)).thenReturn(new RetrievalResponse(
                "基础 RAG 包含哪些步骤？",
                "基础 RAG 包含哪些步骤？",
                false,
                true,
                true,
                10,
                3,
                List.of(retrievedChunk),
                List.of(retrievedChunk),
                List.of(
                        "Query Rewrite：关闭，直接使用原始问题。",
                        "Hybrid Search：启用关键词召回，使用 BM25 风格打分后和向量分融合。",
                        "Rerank：模型已重排 1 个候选。"
                )
        ));

        RagService service = new RagService(builder, retrievalService, documentCatalog, mock(QwenApiKeyGuard.class));
        RagChatResponse response = service.ragChat(request);

        assertThat(response.answer()).contains("[1]");
        assertThat(response.references()).hasSize(1);
        assertThat(response.promptPreview())
                .contains("检索链路")
                .contains("系统消息")
                .contains("只能根据用户消息中提供的“参考资料”回答问题")
                .contains("[1] 来源：rag-notes.md，分块：0")
                .contains("检索查询：基础 RAG 包含哪些步骤？")
                .contains("基础 RAG 包含哪些步骤？");
        assertThat(response.retrieval().results()).hasSize(1);
        assertThat(response.diagnostics().citationsValid()).isTrue();
        assertThat(response.diagnostics().citedReferenceNumbers()).containsExactly(1);
    }

    @Test
    void ragChatReportsInvalidReferenceNumbers() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        RetrievalService retrievalService = mock(RetrievalService.class);
        DocumentCatalog documentCatalog = mock(DocumentCatalog.class);
        when(builder.build()).thenReturn(chatClient);
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("RAG 包含检索和生成。[2]");

        RetrievalRequest request = new RetrievalRequest("基础 RAG 包含哪些步骤？", 5, 0.5);
        RetrievedChunk retrievedChunk = new RetrievedChunk(
                "doc-1-0",
                "基础 RAG 包含文档加载、文本分块、向量化、检索和生成。",
                "doc-1",
                "rag-notes.md",
                0,
                0.91
        );
        when(retrievalService.search(request)).thenReturn(new RetrievalResponse(
                "基础 RAG 包含哪些步骤？",
                "基础 RAG 包含哪些步骤？",
                false,
                false,
                false,
                5,
                5,
                List.of(retrievedChunk),
                List.of(retrievedChunk),
                List.of("Query Rewrite：关闭，直接使用原始问题。")
        ));

        RagService service = new RagService(builder, retrievalService, documentCatalog, mock(QwenApiKeyGuard.class));
        RagChatResponse response = service.ragChat(request);

        assertThat(response.diagnostics().citationsValid()).isFalse();
        assertThat(response.diagnostics().invalidReferenceNumbers()).containsExactly(2);
        assertThat(response.diagnostics().citationMessage()).contains("不存在的参考编号");
    }
}
