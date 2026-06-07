package com.wuxx.controller;

import java.util.List;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.wuxx.api.ChunkingStrategy;
import com.wuxx.api.IngestResponse;
import com.wuxx.api.ChunkingExperimentRequest;
import com.wuxx.api.ChunkingExperimentResponse;
import com.wuxx.api.ChunkPreviewResponse;
import com.wuxx.api.DocumentDeleteResponse;
import com.wuxx.api.DocumentSummary;
import com.wuxx.api.KnowledgeBaseClearResponse;
import com.wuxx.api.TextDocumentRequest;
import com.wuxx.service.ChunkingExperimentService;
import com.wuxx.service.FileContentExtractor;
import com.wuxx.service.KnowledgeBaseService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final ChunkingExperimentService chunkingExperimentService;
    private final FileContentExtractor fileContentExtractor;

    public DocumentController(
            KnowledgeBaseService knowledgeBaseService,
            ChunkingExperimentService chunkingExperimentService,
            FileContentExtractor fileContentExtractor
    ) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.chunkingExperimentService = chunkingExperimentService;
        this.fileContentExtractor = fileContentExtractor;
    }

    @GetMapping
    List<DocumentSummary> listDocuments() {
        return knowledgeBaseService.listDocuments();
    }

    @PostMapping("/text")
    IngestResponse ingestText(@Valid @RequestBody TextDocumentRequest request) {
        return knowledgeBaseService.ingest(request);
    }

    @PostMapping("/file")
    IngestResponse ingestFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "chunkingStrategy", required = false) ChunkingStrategy chunkingStrategy,
            @RequestParam(value = "chunkSeparator", required = false) String chunkSeparator,
            @RequestParam(value = "chunkSize", required = false) Integer chunkSize,
            @RequestParam(value = "chunkOverlap", required = false) Integer chunkOverlap,
            @RequestParam(value = "replaceExisting", required = false) Boolean replaceExisting
    ) {
        FileContentExtractor.ExtractedFile extracted = fileContentExtractor.extract(file);
        String resolvedSource = source == null || source.isBlank() ? extracted.fileName() : source;
        TextDocumentRequest request = new TextDocumentRequest(
                resolvedSource,
                extracted.content(),
                chunkingStrategy,
                chunkSeparator,
                chunkSize,
                chunkOverlap,
                replaceExisting
        );
        return knowledgeBaseService.ingest(request, extracted.fileName(), extracted.mediaType());
    }

    @PostMapping("/preview")
    ChunkPreviewResponse preview(@Valid @RequestBody TextDocumentRequest request) {
        return knowledgeBaseService.preview(request);
    }

    @PostMapping("/chunking/experiment")
    ChunkingExperimentResponse compareChunking(@Valid @RequestBody ChunkingExperimentRequest request) {
        return chunkingExperimentService.compare(request);
    }

    @DeleteMapping
    KnowledgeBaseClearResponse clear() {
        return knowledgeBaseService.clear();
    }

    @DeleteMapping("/{documentId}")
    DocumentDeleteResponse deleteDocument(@PathVariable String documentId) {
        return knowledgeBaseService.deleteDocument(documentId);
    }
}
