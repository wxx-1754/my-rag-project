package com.wuxx.config;

import java.io.File;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.wuxx.service.DocumentCatalog;

@Configuration
public class VectorStoreConfig {

    @Bean
    SimpleVectorStore simpleVectorStore(
            EmbeddingModel embeddingModel,
            RagProperties properties,
            DocumentCatalog documentCatalog
    ) {
        SimpleVectorStore vectorStore = SimpleVectorStore.builder(embeddingModel).build();
        File storeFile = new File(properties.vectorStoreFile());
        if (storeFile.isFile() && storeFile.length() > 0) {
            vectorStore.load(storeFile);
            documentCatalog.load(storeFile);
        }
        return vectorStore;
    }
}
