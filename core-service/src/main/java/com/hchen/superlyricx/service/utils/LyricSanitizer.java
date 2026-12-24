package com.hchen.superlyricx.service.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.superlyricapi.model.Line;
import com.hchen.superlyricapi.model.Lyric;
import com.hchen.superlyricapi.model.Word;
import com.hchen.superlyricx.kernel.text.LyricText;
import com.hchen.superlyricx.service.config.SlxLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Defensive boundary sanitizer ensuring invisible chars and broken word timings
 * never cause downstream `Canvas.drawTextRun` crashes.
 */
public final class LyricSanitizer {
    private static final String TAG = "SLX-Sanitizer";

    private LyricSanitizer() {
    }

    @Nullable
    public static Line sanitizeLine(@Nullable Line line) {
        if (line == null) return null;
        String cleanText = LyricText.cleanInvisibleChars(line.getText());
        long start = Math.max(0L, line.getStart());
        long end = Math.max(start, line.getEnd());

        String cleanTranslation = LyricText.cleanInvisibleChars(line.getTranslation());
        if (cleanTranslation.trim().isEmpty()) cleanTranslation = null;

        String cleanPhonetic = LyricText.cleanInvisibleChars(line.getPhonetic());
        if (cleanPhonetic.trim().isEmpty()) cleanPhonetic = null;

        List<Word> cleanWords = null;
        List<Word> rawWords = line.getWords();
        if (rawWords != null && !rawWords.isEmpty()) {
            cleanWords = validateWords(rawWords, cleanText, start, end);
        }
        return new Line(cleanText, start, end, cleanWords, cleanTranslation, cleanPhonetic);
    }

    @Nullable
    public static Lyric sanitizeLyric(@Nullable Lyric lyric) {
        if (lyric == null) return null;
        try {
            List<Line> cleanLines = new ArrayList<>(lyric.getLines().size());
            for (Line line : lyric.getLines()) {
                Line clean = sanitizeLine(line);
                if (clean != null) cleanLines.add(clean);
            }
            if (cleanLines.isEmpty()) return null;
            return new Lyric(
                lyric.getId(),
                lyric.getTitle(),
                lyric.getArtist(),
                lyric.getAlbum(),
                Math.max(0L, lyric.getDuration()),
                cleanLines
            );
        } catch (Throwable t) {
            SlxLog.e(TAG, "Lyric sanitization failed", t);
            return null;
        }
    }

    @Nullable
    private static List<Word> validateWords(@NonNull List<Word> rawWords,
                                            @NonNull String cleanLineText,
                                            long lineStart,
                                            long lineEnd) {
        List<Word> validated = new ArrayList<>(rawWords.size());
        StringBuilder combined = new StringBuilder();
        for (Word word : rawWords) {
            if (word == null) return null;
            String text = LyricText.cleanInvisibleChars(word.getText());
            long start = Math.max(lineStart, word.getStart());
            long end = Math.max(start, word.getEnd());
            if (lineEnd > lineStart && end > lineEnd) end = lineEnd;
            if (lineEnd > lineStart && start > lineEnd) start = lineEnd;
            combined.append(text);
            validated.add(new Word(text, start, end));
        }
        String joined = combined.toString();
        if (joined.length() > cleanLineText.length()) return null;
        if (!joined.equals(cleanLineText)) {
            String a = joined.replaceAll("[\\s\\u3000]+", "");
            String b = cleanLineText.replaceAll("[\\s\\u3000]+", "");
            if (!a.equals(b)) return null;
        }
        return validated;
    }
}
