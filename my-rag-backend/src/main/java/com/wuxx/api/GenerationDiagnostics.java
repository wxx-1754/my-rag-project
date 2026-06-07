package com.wuxx.api;

import java.util.List;

public record GenerationDiagnostics(
        String answerStatus,
        String failureMessage,
        List<Integer> citedReferenceNumbers,
        List<Integer> invalidReferenceNumbers,
        List<Integer> uncitedReferenceNumbers,
        boolean citationsValid,
        String citationMessage
) {
}
