package com.wuxx.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FileContentExtractor {

    public ExtractedFile extract(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的文件");
        }
        String fileName = file.getOriginalFilename() == null ? "uploaded-document" : file.getOriginalFilename();
        String extension = extension(fileName);
        try {
            if ("txt".equals(extension) || "md".equals(extension)) {
                return new ExtractedFile(fileName, contentType(file, extension), new String(file.getBytes(), StandardCharsets.UTF_8));
            }
            if ("pdf".equals(extension)) {
                return new ExtractedFile(fileName, contentType(file, extension), extractPdf(file.getBytes()));
            }
        }
        catch (IOException exception) {
            throw new IllegalArgumentException("文件读取失败：" + exception.getMessage(), exception);
        }
        throw new IllegalArgumentException("仅支持 .txt、.md 和 .pdf 文件");
    }

    private String extractPdf(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String contentType(MultipartFile file, String extension) {
        String contentType = file.getContentType();
        if (contentType != null && !contentType.isBlank()) {
            return contentType;
        }
        return switch (extension) {
            case "md" -> "text/markdown";
            case "txt" -> "text/plain";
            case "pdf" -> "application/pdf";
            default -> "application/octet-stream";
        };
    }

    public record ExtractedFile(String fileName, String mediaType, String content) {
    }
}
