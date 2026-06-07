package com.wuxx.api;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

public record RetrievalEvaluationCase(
        @NotBlank(message = "case name must not be blank") String name,
        @NotBlank(message = "case query must not be blank") String query,
        @Valid
        @NotEmpty(message = "expectedChunks must not be empty")
        List<ExpectedChunk> expectedChunks
) {
}
