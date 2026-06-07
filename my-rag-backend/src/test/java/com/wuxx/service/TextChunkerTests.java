package com.wuxx.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.wuxx.api.ChunkingStrategy;
import com.wuxx.config.RagProperties;

class TextChunkerTests {

    private final TextChunker chunker = new TextChunker(
            new RagProperties("unused.json", 100, 20, 5, 0.5)
    );

    @Test
    void splitsTextWithOverlap() {
        String content = "a".repeat(80) + "b".repeat(80) + "c".repeat(90);
        List<String> chunks = chunker.split(content);

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0)).isEqualTo(content.substring(0, 100));
        assertThat(chunks.get(1)).startsWith(content.substring(80, 100));
    }

    @Test
    void prefersSentenceBoundary() {
        String firstSentence = "第一句话" + "很重要".repeat(15) + "。";
        List<String> chunks = chunker.split(firstSentence + "后续内容".repeat(20));

        assertThat(chunks.getFirst()).isEqualTo(firstSentence);
    }

    @Test
    void fixedCharacterStrategyDoesNotSearchForSentenceBoundary() {
        String firstSentence = "第一句话" + "很重要".repeat(15) + "。";
        String content = firstSentence + "后续内容".repeat(20);

        TextChunker.ChunkingResult fixed = chunker.split(
                content,
                ChunkingStrategy.FIXED_CHAR,
                100,
                20
        );
        TextChunker.ChunkingResult sentence = chunker.split(
                content,
                ChunkingStrategy.SENTENCE,
                100,
                20
        );

        assertThat(fixed.chunks().getFirst()).hasSize(100);
        assertThat(sentence.chunks().getFirst()).isEqualTo(firstSentence);
    }

    @Test
    void fixedStringStrategyUsesRequestedSeparator() {
        String content = """
                第一段说明 RAG 的检索阶段。
                ===
                第二段说明 RAG 的生成阶段。
                ===
                第三段说明引用编号。
                """;

        TextChunker.ChunkingResult result = chunker.split(
                content,
                ChunkingStrategy.FIXED_STRING,
                "===",
                120,
                0
        );

        assertThat(result.chunkingStrategy()).isEqualTo(ChunkingStrategy.FIXED_STRING);
        assertThat(result.chunkSeparator()).isEqualTo("===");
        assertThat(result.chunks()).containsExactly(
                "第一段说明 RAG 的检索阶段。",
                "第二段说明 RAG 的生成阶段。",
                "第三段说明引用编号。"
        );
    }

    @Test
    void fixedStringStrategySupportsEscapedNewlineSeparator() {
        String content = "第一段\n\n第二段\n\n第三段";

        TextChunker.ChunkingResult result = chunker.split(
                content,
                ChunkingStrategy.FIXED_STRING,
                "\\n\\n",
                120,
                0
        );

        assertThat(result.chunkSeparator()).isEqualTo("\n\n");
        assertThat(result.chunks()).containsExactly("第一段", "第二段", "第三段");
    }

    @Test
    void fixedStringStrategyDefaultsToBlankLineSeparator() {
        String content = "第一段\n\n第二段\n\n第三段";

        TextChunker.ChunkingResult result = chunker.split(
                content,
                ChunkingStrategy.FIXED_STRING,
                120,
                0
        );

        assertThat(result.chunkSeparator()).isEqualTo("\n\n");
        assertThat(result.chunks()).containsExactly("第一段", "第二段", "第三段");
    }

    @Test
    void markdownStrategyKeepsHeadingContextWithParagraphsAndLists() {
        String markdown = """
                # RAG 流程

                RAG 会先检索资料，再拼接 Prompt，最后生成带引用答案。

                ## 检索参数

                - TopK 控制候选数量
                - 阈值控制最低相似度
                """;

        TextChunker.ChunkingResult result = chunker.split(
                markdown,
                ChunkingStrategy.MARKDOWN,
                120,
                0
        );

        assertThat(result.chunkingStrategy()).isEqualTo(ChunkingStrategy.MARKDOWN);
        assertThat(result.chunks()).anySatisfy(chunk -> assertThat(chunk)
                .contains("# RAG 流程")
                .contains("RAG 会先检索资料"));
        assertThat(result.chunks()).anySatisfy(chunk -> assertThat(chunk)
                .contains("# RAG 流程")
                .contains("## 检索参数")
                .contains("- TopK 控制候选数量"));
    }

    @Test
    void tokenEstimateStrategyUsesEstimatedTokenBudget() {
        String content = "基础 RAG 流程包含文档加载、文本分块、向量化、检索和生成。".repeat(30);

        TextChunker.ChunkingResult result = chunker.split(
                content,
                ChunkingStrategy.TOKEN_ESTIMATE,
                100,
                0
        );

        assertThat(result.chunkUnit()).isEqualTo("estimated_tokens");
        assertThat(result.chunks()).hasSizeGreaterThan(1);
        assertThat(result.chunks()).allSatisfy(chunk -> assertThat(chunker.estimateTokens(chunk))
                .isLessThanOrEqualTo(100));
    }

    @Test
    void supportsRequestSpecificChunkOptions() {
        TextChunker.ChunkingResult result = chunker.split("a".repeat(300), 120, 30);

        assertThat(result.chunkSize()).isEqualTo(120);
        assertThat(result.chunkOverlap()).isEqualTo(30);
        assertThat(result.chunks()).hasSize(3);
    }
}
