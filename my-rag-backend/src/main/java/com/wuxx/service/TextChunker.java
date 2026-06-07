package com.wuxx.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.wuxx.api.ChunkingStrategy;
import com.wuxx.config.RagProperties;

@Component
public class TextChunker {

    private static final String DEFAULT_FIXED_STRING_SEPARATOR = "\n\n";
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^(#{1,6})\\s+(.+)$");
    private static final Pattern MARKDOWN_LIST_ITEM = Pattern.compile("^\\s*([-*+] |\\d+\\. ).+");

    private final RagProperties properties;

    public TextChunker(RagProperties properties) {
        this.properties = properties;
    }

    public List<String> split(String content) {
        return split(content, null, null).chunks();
    }

    public ChunkingResult split(String content, Integer requestedChunkSize, Integer requestedChunkOverlap) {
        return split(content, null, null, requestedChunkSize, requestedChunkOverlap);
    }

    public ChunkingResult split(
            String content,
            ChunkingStrategy requestedStrategy,
            Integer requestedChunkSize,
            Integer requestedChunkOverlap
    ) {
        return split(content, requestedStrategy, null, requestedChunkSize, requestedChunkOverlap);
    }

    public ChunkingResult split(
            String content,
            ChunkingStrategy requestedStrategy,
            String requestedChunkSeparator,
            Integer requestedChunkSize,
            Integer requestedChunkOverlap
    ) {
        ChunkingStrategy strategy = requestedStrategy == null ? ChunkingStrategy.SENTENCE : requestedStrategy;
        String chunkSeparator = normalizeSeparator(requestedChunkSeparator);
        if (strategy == ChunkingStrategy.FIXED_STRING && chunkSeparator == null) {
            chunkSeparator = DEFAULT_FIXED_STRING_SEPARATOR;
        }
        int chunkSize = requestedChunkSize == null ? properties.chunkSize() : requestedChunkSize;
        int chunkOverlap = requestedChunkOverlap == null ? properties.chunkOverlap() : requestedChunkOverlap;
        validate(strategy, chunkSeparator, chunkSize, chunkOverlap);

        String normalized = normalize(content);
        if (normalized.isEmpty()) {
            return new ChunkingResult(strategy, unit(strategy), chunkSeparator, chunkSize, chunkOverlap, List.of());
        }

        List<String> chunks = switch (strategy) {
            case FIXED_CHAR -> splitFixedCharacters(normalized, chunkSize, chunkOverlap);
            case FIXED_STRING -> splitByFixedString(normalized, chunkSeparator, chunkSize, chunkOverlap);
            case SENTENCE -> splitByNaturalBoundary(normalized, chunkSize, chunkOverlap);
            case MARKDOWN -> splitMarkdown(normalized, chunkSize, chunkOverlap);
            case TOKEN_ESTIMATE -> splitByEstimatedTokens(normalized, chunkSize, chunkOverlap);
        };
        return new ChunkingResult(strategy, unit(strategy), chunkSeparator, chunkSize, chunkOverlap, List.copyOf(chunks));
    }

    public int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int tokens = 0;
        int asciiRun = 0;
        int punctuationRun = 0;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            if (isCjk(codePoint)) {
                tokens += flushAsciiRun(asciiRun);
                asciiRun = 0;
                tokens += flushPunctuationRun(punctuationRun);
                punctuationRun = 0;
                tokens++;
            }
            else if (Character.isLetterOrDigit(codePoint)) {
                tokens += flushPunctuationRun(punctuationRun);
                punctuationRun = 0;
                asciiRun++;
            }
            else if (Character.isWhitespace(codePoint)) {
                tokens += flushAsciiRun(asciiRun);
                asciiRun = 0;
                tokens += flushPunctuationRun(punctuationRun);
                punctuationRun = 0;
            }
            else {
                tokens += flushAsciiRun(asciiRun);
                asciiRun = 0;
                punctuationRun++;
            }
            offset += Character.charCount(codePoint);
        }
        tokens += flushAsciiRun(asciiRun);
        tokens += flushPunctuationRun(punctuationRun);
        return Math.max(1, tokens);
    }

    private List<String> splitFixedCharacters(String text, int chunkSize, int chunkOverlap) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + chunkSize, text.length());
            addTrimmed(chunks, text.substring(start, end));
            if (end == text.length()) {
                break;
            }
            start = Math.max(start + 1, end - chunkOverlap);
        }
        return chunks;
    }

    private List<String> splitByNaturalBoundary(String text, int chunkSize, int chunkOverlap) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + chunkSize, text.length());
            if (end < text.length()) {
                end = findNaturalBoundary(text, start, end, chunkSize);
            }
            addTrimmed(chunks, text.substring(start, end));
            if (end == text.length()) {
                break;
            }
            start = Math.max(start + 1, end - chunkOverlap);
        }
        return chunks;
    }

    private List<String> splitByFixedString(
            String text,
            String chunkSeparator,
            int chunkSize,
            int chunkOverlap
    ) {
        List<String> units = new ArrayList<>();
        int start = 0;
        int separatorLength = chunkSeparator.length();
        while (start <= text.length()) {
            int separatorIndex = text.indexOf(chunkSeparator, start);
            if (separatorIndex < 0) {
                addTrimmed(units, text.substring(start));
                break;
            }
            addTrimmed(units, text.substring(start, separatorIndex));
            start = separatorIndex + separatorLength;
        }
        List<String> chunks = new ArrayList<>();
        for (String unit : units.isEmpty() ? List.of(text) : units) {
            if (unit.length() > chunkSize) {
                chunks.addAll(splitByNaturalBoundary(unit, chunkSize, 0));
            }
            else {
                addTrimmed(chunks, unit);
            }
        }
        return withCharacterOverlap(chunks, chunkOverlap, chunkSize);
    }

    private List<String> splitMarkdown(String text, int chunkSize, int chunkOverlap) {
        List<String> units = markdownUnits(text);
        List<String> chunks = packCharacterUnits(units, chunkSize);
        return withCharacterOverlap(chunks, chunkOverlap, chunkSize);
    }

    private List<String> splitByEstimatedTokens(String text, int tokenBudget, int tokenOverlap) {
        List<String> sentenceUnits = sentenceUnits(text);
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String unit : sentenceUnits) {
            if (estimateTokens(unit) > tokenBudget) {
                flushCurrent(chunks, current);
                chunks.addAll(splitLongTextByEstimatedTokens(unit, tokenBudget, tokenOverlap));
                continue;
            }
            String candidate = current.length() == 0 ? unit : current + " " + unit;
            if (current.length() > 0 && estimateTokens(candidate) > tokenBudget) {
                flushCurrent(chunks, current);
            }
            if (current.length() > 0) {
                current.append(' ');
            }
            current.append(unit);
        }
        flushCurrent(chunks, current);
        return withTokenOverlap(chunks, tokenOverlap, tokenBudget);
    }

    private List<String> splitLongTextByEstimatedTokens(String text, int tokenBudget, int tokenOverlap) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = findEstimatedTokenEnd(text, start, tokenBudget);
            addTrimmed(chunks, text.substring(start, end));
            if (end == text.length()) {
                break;
            }
            int overlapStart = findEstimatedTokenStart(text, end, tokenOverlap);
            start = Math.max(start + 1, overlapStart);
        }
        return chunks;
    }

    private List<String> packCharacterUnits(List<String> units, int chunkSize) {
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String unit : units) {
            if (unit.length() > chunkSize) {
                flushCurrent(chunks, current);
                chunks.addAll(splitByNaturalBoundary(unit, chunkSize, 0));
                continue;
            }
            String candidate = current.length() == 0 ? unit : current + "\n\n" + unit;
            if (current.length() > 0 && candidate.length() > chunkSize) {
                flushCurrent(chunks, current);
            }
            if (current.length() > 0) {
                current.append("\n\n");
            }
            current.append(unit);
        }
        flushCurrent(chunks, current);
        return chunks;
    }

    private List<String> withCharacterOverlap(List<String> chunks, int chunkOverlap, int chunkSize) {
        if (chunkOverlap == 0 || chunks.size() <= 1) {
            return chunks;
        }
        List<String> overlapped = new ArrayList<>(chunks.size());
        overlapped.add(chunks.getFirst());
        for (int index = 1; index < chunks.size(); index++) {
            String previous = chunks.get(index - 1);
            String prefix = tailByCharacters(previous, chunkOverlap);
            String combined = (prefix + "\n\n" + chunks.get(index)).trim();
            if (combined.length() > chunkSize) {
                combined = combined.substring(combined.length() - chunkSize).trim();
            }
            overlapped.add(combined);
        }
        return overlapped;
    }

    private List<String> withTokenOverlap(List<String> chunks, int tokenOverlap, int tokenBudget) {
        if (tokenOverlap == 0 || chunks.size() <= 1) {
            return chunks;
        }
        List<String> overlapped = new ArrayList<>(chunks.size());
        overlapped.add(chunks.getFirst());
        for (int index = 1; index < chunks.size(); index++) {
            String prefix = tailByEstimatedTokens(chunks.get(index - 1), tokenOverlap);
            String combined = (prefix + " " + chunks.get(index)).trim();
            while (estimateTokens(combined) > tokenBudget && combined.contains(" ")) {
                combined = combined.substring(combined.indexOf(' ') + 1).trim();
            }
            overlapped.add(combined);
        }
        return overlapped;
    }

    private List<String> markdownUnits(String text) {
        List<String> units = new ArrayList<>();
        List<String> headings = new ArrayList<>();
        StringBuilder block = new StringBuilder();
        boolean inCodeBlock = false;
        boolean listBlock = false;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock;
                appendLine(block, line);
                continue;
            }
            java.util.regex.Matcher headingMatcher = MARKDOWN_HEADING.matcher(trimmed);
            if (!inCodeBlock && headingMatcher.matches()) {
                flushMarkdownBlock(units, headings, block);
                int level = headingMatcher.group(1).length();
                while (headings.size() >= level) {
                    headings.removeLast();
                }
                headings.add(trimmed);
                units.add(String.join("\n", headings));
                listBlock = false;
                continue;
            }
            if (!inCodeBlock && trimmed.isBlank()) {
                flushMarkdownBlock(units, headings, block);
                listBlock = false;
                continue;
            }
            boolean currentIsList = !inCodeBlock && MARKDOWN_LIST_ITEM.matcher(line).matches();
            if (block.length() > 0 && currentIsList != listBlock) {
                flushMarkdownBlock(units, headings, block);
            }
            listBlock = currentIsList;
            appendLine(block, line);
        }
        flushMarkdownBlock(units, headings, block);
        return units.isEmpty() ? List.of(text) : units;
    }

    private void flushMarkdownBlock(List<String> units, List<String> headings, StringBuilder block) {
        String value = block.toString().trim();
        block.setLength(0);
        if (value.isBlank()) {
            return;
        }
        if (headings.isEmpty()) {
            units.add(value);
            return;
        }
        String headingContext = String.join("\n", headings);
        if (value.equals(headingContext) || value.startsWith(headingContext + "\n")) {
            units.add(value);
        }
        else {
            units.add(headingContext + "\n\n" + value);
        }
    }

    private List<String> sentenceUnits(String text) {
        List<String> units = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (isBoundary(current)) {
                addTrimmed(units, text.substring(start, index + 1));
                start = index + 1;
            }
        }
        if (start < text.length()) {
            addTrimmed(units, text.substring(start));
        }
        return units.isEmpty() ? List.of(text) : units;
    }

    private void validate(ChunkingStrategy strategy, String chunkSeparator, int chunkSize, int chunkOverlap) {
        if (chunkSize < 100 || chunkSize > 4000) {
            throw new IllegalArgumentException("chunkSize must be between 100 and 4000");
        }
        if (chunkOverlap < 0 || chunkOverlap >= chunkSize) {
            throw new IllegalArgumentException("chunkOverlap must be between 0 and chunkSize - 1");
        }
    }

    private int findNaturalBoundary(String text, int start, int preferredEnd, int chunkSize) {
        int minimumEnd = start + chunkSize / 2;
        for (int index = preferredEnd; index >= minimumEnd; index--) {
            char current = text.charAt(index - 1);
            if (current == '\n' || isBoundary(current)) {
                return index;
            }
        }
        return preferredEnd;
    }

    private int findEstimatedTokenEnd(String text, int start, int tokenBudget) {
        int end = start;
        while (end < text.length() && estimateTokens(text.substring(start, end + 1)) <= tokenBudget) {
            end++;
        }
        return Math.max(start + 1, end);
    }

    private int findEstimatedTokenStart(String text, int end, int tokenOverlap) {
        if (tokenOverlap <= 0) {
            return end;
        }
        int start = end;
        while (start > 0 && estimateTokens(text.substring(start - 1, end)) <= tokenOverlap) {
            start--;
        }
        return start;
    }

    private String tailByCharacters(String value, int characterCount) {
        if (value.length() <= characterCount) {
            return value;
        }
        return value.substring(value.length() - characterCount).trim();
    }

    private String tailByEstimatedTokens(String value, int tokenCount) {
        if (estimateTokens(value) <= tokenCount) {
            return value;
        }
        int start = findEstimatedTokenStart(value, value.length(), tokenCount);
        return value.substring(start).trim();
    }

    private boolean isBoundary(char current) {
        return current == '。' || current == '！' || current == '？'
                || current == '.' || current == '!' || current == '?';
    }

    private boolean isCjk(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }

    private int flushAsciiRun(int length) {
        return length == 0 ? 0 : Math.max(1, (int) Math.ceil(length / 4.0));
    }

    private int flushPunctuationRun(int length) {
        return length == 0 ? 0 : Math.max(1, (int) Math.ceil(length / 4.0));
    }

    private void flushCurrent(List<String> chunks, StringBuilder current) {
        addTrimmed(chunks, current.toString());
        current.setLength(0);
    }

    private void addTrimmed(List<String> chunks, String value) {
        String chunk = value.trim();
        if (!chunk.isEmpty()) {
            chunks.add(chunk);
        }
    }

    private void appendLine(StringBuilder builder, String line) {
        if (builder.length() > 0) {
            builder.append('\n');
        }
        builder.append(line);
    }

    private String normalize(String content) {
        return content == null ? "" : content.replace("\r\n", "\n").trim();
    }

    private String normalizeSeparator(String separator) {
        if (separator == null || separator.isBlank()) {
            return null;
        }
        return separator
                .replace("\\r\\n", "\n")
                .replace("\\n", "\n")
                .replace("\\t", "\t")
                .replace("\r\n", "\n");
    }

    private String unit(ChunkingStrategy strategy) {
        return strategy == ChunkingStrategy.TOKEN_ESTIMATE ? "estimated_tokens" : "characters";
    }

    public record ChunkingResult(
            ChunkingStrategy chunkingStrategy,
            String chunkUnit,
            String chunkSeparator,
            int chunkSize,
            int chunkOverlap,
            List<String> chunks
    ) {
    }
}
