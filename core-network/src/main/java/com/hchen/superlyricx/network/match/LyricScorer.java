/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.hchen.superlyricx.network.match;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-dimensional candidate scorer (title, artist, duration, and version-variant guard).
 *
 * Candidates must score strictly greater than {@link #MIN_ACCEPT_SCORE} (75.0) to be accepted.
 * Variant mismatches (Live / Remix / Cover / Instrumental / Karaoke / DJ / language versions)
 * immediately return 0.0.
 */
public final class LyricScorer {
    private static final Pattern CLEAN_TRACK_NO_PATTERN = Pattern.compile(
        "^\\s*(?:track\\s*)?\\d{1,3}\\s*[-._\\s]\\s*",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CLEAN_SUFFIX_PATTERN = Pattern.compile(
        "\\s*[-/\\s]\\s*(?:试听版?|VIP|vip|片段|高潮版?|铃声版?).*$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CLEAN_FEAT_PATTERN = Pattern.compile(
        "\\s*(?:feat\\.|ft\\.|featuring).*$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CLEAN_EXT_PATTERN = Pattern.compile(
        "\\.(mp3|flac|wav|m4a|aac|ogg|ape|opus)$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern BRACKET_PATTERN = Pattern.compile(
        "[\\(（\\[【]([^\\)）\\]】]*)[\\)）\\]】]"
    );
    private static final Pattern TRAILING_BRACKET_PATTERN = Pattern.compile(
        "\\s*[\\(（\\[【]([^\\)）\\]】]*)[\\)）\\]】]\\s*$"
    );
    private static final Pattern LEADING_BRACKET_PATTERN = Pattern.compile(
        "^\\s*[\\(（\\[【]([^\\)）\\]】]*)[\\)）\\]】]"
    );
    private static final String VERSION_MARKER_TOKENS =
        "ver\\.?|version|remaster(?:ed)?|remix|bootleg|mashup|live|acoustic|demo|cover|tribute|dj|"
            + "nightcore|sped\\s+up|slowed|orchestral|instrumental|karaoke|"
            + "伴奏|纯音乐|现场|巡回|演唱会|片段|试听|铃声|双语|原版|重制|翻唱|版";
    private static final String SEQUEL_MARKER_TOKENS =
        "(?:part|pt)\\.?\\s+(?:[ivx]+|\\d+)|(?:ii|iii|iv|vi|vii|viii|ix)";
    private static final Pattern SOURCE_ATTRIBUTION_PATTERN = Pattern.compile(
        "^(?:from\\s+[\"“”'‘’].+[\"“”'‘’]"
            + "|from\\s+the\\s+(?:(?:original|motion\\s+picture)\\s+)*"
            + "(?:movie|film|series|show|game|soundtrack|album|anime|musical|play)\\b.*"
            + "|(?:music|theme)\\s+from\\b.*"
            + "|(?:original\\s+)?(?:motion\\s+picture\\s+)?soundtrack\\b.*)\\s*$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern RECORDING_VERSION_PATTERN = Pattern.compile(
        "(?<![a-z])(?:" + VERSION_MARKER_TOKENS + ")(?![a-z])",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern TRAILING_DELIMITER_PATTERN = Pattern.compile(
        "\\s+[-–—]\\s*(.+)$"
    );
    private static final Pattern PLAIN_TRAILING_VARIANT_PATTERN = Pattern.compile(
        "(?:(?<![a-z0-9])(?:"
            + "sped\\s+up"
            + "|\\d+(?:\\s+\\d+)?x?"
            + "|" + SEQUEL_MARKER_TOKENS
            + "|live|remaster(?:ed)?|cover|tribute|dj|nightcore|slowed|orchestral|remix|acoustic|"
            + "demo|instrumental|karaoke|ver\\.?|version|original|"
            + "english|korean|japanese|chinese|china|japan|korea"
            + "|from\\b.*"
            + ")|(?:纯音乐|演唱会|伴奏|现场|巡回|片段|试听|铃声|双语|原版|重制|翻唱|版))\\s*$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern VARIANT_MARKER_PATTERN = Pattern.compile(
        "(?<![a-z])(?:\\d|" + VERSION_MARKER_TOKENS + "|original|"
            + "chin(a|ese)|japan(ese)?|korean?|english|from|"
            + SEQUEL_MARKER_TOKENS + ")(?![a-z])",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CJK_PATTERN = Pattern.compile(
        "[\\u3040-\\u30ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uac00-\\ud7af\\uf900-\\ufaff]"
    );
    private static final Pattern COMBINING_MARK_PATTERN = Pattern.compile("\\p{M}+");
    private static final Pattern MULTIPLE_SPACES_PATTERN = Pattern.compile("\\s+");
    private static final Pattern EMBEDDED_DASH_PATTERN = Pattern.compile("\\s*[-–—]\\s*");
    private static final Set<String> NOISE_BRACKET_LABELS = Set.of(
        "explicit", "explicit version", "deluxe", "deluxe edition", "digital",
        "digital edition", "album edit", "radio edit", "clean", "clean version",
        "bonus track", "official video", "official audio", "lyric video"
    );
    private static final Set<String> ARTIST_TOKEN_STOPWORDS = Set.of(
        "the", "a", "an", "and", "of", "with", "vs"
    );
    private static final Set<String> ARTIST_VERSION_TOKENS = Set.of(
        "tribute", "cover", "karaoke", "instrumental", "remix", "live", "dj",
        "acoustic", "demo", "remaster", "remastered", "slowed", "nightcore", "orchestral",
        "version", "ver", "original"
    );

    private static final double TITLE_WEIGHT = 50.0;
    private static final double ARTIST_WEIGHT = 30.0;
    private static final double DURATION_WEIGHT = 20.0;
    private static final double MIN_TITLE_SIMILARITY = 0.3;
    private static final double THIN_TARGET_CAP = 60.0;
    private static final double CROSS_SCRIPT_ARTIST_CAP = 82.0;
    private static final double LEADING_BRACKET_CAP = 0.45;
    private static final double PLAIN_CONTAINMENT_THRESHOLD = 0.7;
    private static final double PLAIN_CONTAINMENT_CAP = 0.45;
    private static final int SHORT_LATIN_TITLE_MAX_LENGTH = 4;
    private static final double ARTIST_JW_SUPPLEMENT_MIN = 0.90;
    private static final double ARTIST_TOKEN_SUPPLEMENT_MIN = 0.80;
    private static final double ARTIST_TOKEN_JW_MIN = 0.80;

    public static final double MIN_ACCEPT_SCORE = 75.0;

    private enum TextScript {
        LATIN,
        CJK
    }

    private LyricScorer() {
    }

    @NonNull
    private static String stripTitleDecorations(@Nullable String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = CLEAN_EXT_PATTERN.matcher(s).replaceAll("");
        s = CLEAN_TRACK_NO_PATTERN.matcher(s).replaceAll("");
        s = CLEAN_SUFFIX_PATTERN.matcher(s).replaceAll("");
        s = CLEAN_FEAT_PATTERN.matcher(s).replaceAll("");
        return s.trim().toLowerCase(Locale.ROOT);
    }

    @NonNull
    public static Set<String> splitArtists(@Nullable String raw) {
        Set<String> set = new HashSet<>();
        if (raw == null || raw.trim().isEmpty()) {
            return set;
        }
        String s = CLEAN_FEAT_PATTERN.matcher(raw.trim()).replaceAll("");
        for (String part : s.split("[/&,，、|;；]")) {
            String item = normalizeForComparison(part.trim());
            if (!item.isEmpty()) {
                set.add(item);
            }
        }
        return set;
    }

    private static boolean variantMismatch(@Nullable String target, @Nullable String candidate) {
        if (target == null || candidate == null) return false;
        Set<String> left = variantSignatures(target);
        Set<String> right = variantSignatures(candidate);
        if (left.isEmpty() && right.isEmpty()) return false;
        if (left.isEmpty() || right.isEmpty()) return true;
        return !left.equals(right);
    }

    @NonNull
    private static Set<String> variantSignatures(@NonNull String raw) {
        Set<String> signatures = new HashSet<>();
        Matcher matcher = BRACKET_PATTERN.matcher(raw);
        while (matcher.find()) {
            String content = matcher.group(1);
            if (isIgnorableBracket(content)) continue;
            if (!VARIANT_MARKER_PATTERN.matcher(content).find()) continue;
            addSignatureTokens(signatures, normalizeForComparison(content));
        }
        String suffix = trailingDelimiterSuffix(raw);
        if (suffix != null && !isSourceAttribution(suffix)
            && VARIANT_MARKER_PATTERN.matcher(suffix).find()) {
            addSignatureTokens(signatures, normalizeForComparison(suffix));
        }
        signatures.addAll(plainTrailingVariants(raw));
        String decorated = stripTitleDecorations(raw);
        if (!decorated.isEmpty()) {
            signatures.addAll(plainTrailingVariants(decorated));
        }
        return signatures;
    }

    private static void addSignatureTokens(@NonNull Set<String> target, @NonNull String normalized) {
        for (String token : normalized.split(" ")) {
            if (token.isEmpty()) continue;
            if (!CJK_PATTERN.matcher(token).find()) {
                target.add(token);
                continue;
            }
            boolean marked = false;
            Matcher matcher = VARIANT_MARKER_PATTERN.matcher(token);
            while (matcher.find()) {
                String marker = matcher.group();
                if (!marker.isEmpty()) {
                    target.add(marker);
                    marked = true;
                }
            }
            if (!marked) {
                target.add(token);
            }
        }
    }

    @Nullable
    private static String trailingDelimiterSuffix(@NonNull String raw) {
        Matcher matcher = TRAILING_DELIMITER_PATTERN.matcher(raw.trim());
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    @NonNull
    private static Set<String> plainTrailingVariants(@NonNull String raw) {
        Set<String> markers = new HashSet<>();
        String body = normalizeForComparison(plainTitleBody(raw));
        while (!body.isEmpty()) {
            Matcher matcher = PLAIN_TRAILING_VARIANT_PATTERN.matcher(body);
            if (!matcher.find()) break;
            addSignatureTokens(markers, normalizeForComparison(matcher.group()));
            String stripped = body.substring(0, matcher.start()).trim();
            if (stripped.equals(body)) break;
            body = stripped;
        }
        return markers;
    }

    @NonNull
    private static String plainTitleBody(@NonNull String raw) {
        String trimmed = BRACKET_PATTERN.matcher(raw).replaceAll(" ").trim();
        Matcher matcher = TRAILING_DELIMITER_PATTERN.matcher(trimmed);
        if (matcher.find()) {
            trimmed = trimmed.substring(0, matcher.start()).trim();
        }
        return trimmed;
    }

    private static boolean isSourceAttribution(@NonNull String content) {
        String trimmed = content.trim();
        if (RECORDING_VERSION_PATTERN.matcher(trimmed).find()) return false;
        return SOURCE_ATTRIBUTION_PATTERN.matcher(trimmed).matches();
    }

    private static boolean isIgnorableBracket(@NonNull String content) {
        return NOISE_BRACKET_LABELS.contains(normalizeForComparison(content))
            || isSourceAttribution(content);
    }

    public static double calculateTitleSimilarity(@Nullable String target, @Nullable String candidate) {
        if (variantMismatch(target, candidate)) return 0.0;
        String decoratedTarget = stripTitleDecorations(target);
        String decoratedCandidate = stripTitleDecorations(candidate);
        if (decoratedTarget.isEmpty() || decoratedCandidate.isEmpty()) return 0.0;

        String normalizedTarget = normalizeForComparison(decoratedTarget);
        String normalizedCandidate = normalizeForComparison(decoratedCandidate);
        if (normalizedTarget.isEmpty() || normalizedCandidate.isEmpty()) return 0.0;

        double best = similarityOf(normalizedTarget, normalizedCandidate);
        String strippedTarget = normalizeForComparison(
            stripTrailingTranslation(stripIgnorableDecorations(decoratedTarget)));
        String strippedCandidate = normalizeForComparison(
            stripTrailingTranslation(stripIgnorableDecorations(decoratedCandidate)));
        best = Math.max(best, similarityOf(strippedTarget, strippedCandidate));

        double containment = Math.max(
            containmentRatio(normalizedTarget, normalizedCandidate),
            containmentRatio(strippedTarget, strippedCandidate));
        if (containment >= 0.0
            && containment < PLAIN_CONTAINMENT_THRESHOLD
            && best <= containment + 1e-9) {
            best = Math.min(best, PLAIN_CONTAINMENT_CAP);
        }

        String leadingTarget = leadingMeaningfulBracket(target);
        String leadingCandidate = leadingMeaningfulBracket(candidate);
        boolean sameLeading = (leadingTarget == null && leadingCandidate == null)
            || (leadingTarget != null && leadingTarget.equals(leadingCandidate));
        if (best < 1.0 && !sameLeading) {
            best = Math.min(best, LEADING_BRACKET_CAP);
        }
        return best;
    }

    private static double similarityOf(@NonNull String t1, @NonNull String t2) {
        if (t1.isEmpty() || t2.isEmpty()) return 0.0;
        if (t1.equals(t2)) return 1.0;
        if (isShortLatinWithoutSharedToken(t1, t2)) return 0.0;
        if (t1.contains(t2) || t2.contains(t1)) {
            return containmentRatio(t1, t2);
        }

        int distance = levenshteinDistance(t1, t2);
        int maxLen = Math.max(t1.length(), t2.length());
        double levenshtein = maxLen == 0 ? 1.0 : Math.max(0.0, 1.0 - (double) distance / maxLen);
        return Math.max(levenshtein, jaroWinkler(t1, t2));
    }

    private static double containmentRatio(@NonNull String t1, @NonNull String t2) {
        if (t1.isEmpty() || t2.isEmpty() || t1.equals(t2)) return -1.0;
        if (!t1.contains(t2) && !t2.contains(t1)) return -1.0;
        return (double) Math.min(t1.length(), t2.length()) / Math.max(t1.length(), t2.length());
    }

    private static boolean isShortLatinWithoutSharedToken(@NonNull String t1, @NonNull String t2) {
        if (Math.max(t1.length(), t2.length()) > SHORT_LATIN_TITLE_MAX_LENGTH) return false;
        if (pureScript(t1) != TextScript.LATIN || pureScript(t2) != TextScript.LATIN) return false;
        return Collections.disjoint(meaningfulTokens(t1), meaningfulTokens(t2));
    }

    @NonNull
    private static String stripIgnorableDecorations(@NonNull String decorated) {
        Matcher matcher = BRACKET_PATTERN.matcher(decorated);
        StringBuilder result = new StringBuilder(decorated.length());
        int last = 0;
        while (matcher.find()) {
            result.append(decorated, last, matcher.start());
            if (isIgnorableBracket(matcher.group(1))) {
                result.append(' ');
            } else {
                result.append(matcher.group());
            }
            last = matcher.end();
        }
        result.append(decorated, last, decorated.length());

        String trimmed = result.toString().trim();
        Matcher suffix = TRAILING_DELIMITER_PATTERN.matcher(trimmed);
        if (suffix.find() && isSourceAttribution(suffix.group(1))) {
            return trimmed.substring(0, suffix.start());
        }
        return result.toString();
    }

    @NonNull
    private static String stripTrailingTranslation(@NonNull String decorated) {
        String current = decorated;
        while (true) {
            if (!CJK_PATTERN.matcher(current).find()) return current;
            Matcher matcher = TRAILING_BRACKET_PATTERN.matcher(current);
            if (!matcher.find()) return current;
            if (VARIANT_MARKER_PATTERN.matcher(matcher.group(1)).find()) return current;
            String stripped = current.substring(0, matcher.start()) + current.substring(matcher.end());
            if (stripped.isEmpty() || stripped.equals(current)) return current;
            current = stripped;
        }
    }

    @Nullable
    private static String leadingMeaningfulBracket(@Nullable String raw) {
        if (raw == null) return null;
        Matcher matcher = LEADING_BRACKET_PATTERN.matcher(raw);
        if (!matcher.find()) return null;
        String content = matcher.group(1);
        if (content.trim().isEmpty() || isIgnorableBracket(content)) return null;
        return normalizeForComparison(content);
    }

    public static double calculateArtistSimilarity(@Nullable String target, @Nullable String candidate) {
        Set<String> targetArtists = splitArtists(target);
        Set<String> candidateArtists = splitArtists(candidate);
        if (targetArtists.isEmpty() || candidateArtists.isEmpty()) {
            return 0.0;
        }

        String targetText = normalizeArtistText(target);
        String candidateText = normalizeArtistText(candidate);
        double base = Math.max(
            jaccard(targetArtists, candidateArtists),
            aliasGroupJaccard(splitArtistGroups(target), splitArtistGroups(candidate))
        );
        if (hasVersionToken(meaningfulTokens(targetText))
            || hasVersionToken(meaningfulTokens(candidateText))) {
            return base == 1.0 ? 1.0 : 0.0;
        }

        double jw = jaroWinkler(targetText, candidateText);
        double token = tokenOverlap(targetText, candidateText);
        double supplement = 0.0;
        if (jw >= ARTIST_JW_SUPPLEMENT_MIN) {
            supplement = jw;
        }
        if (token >= ARTIST_TOKEN_SUPPLEMENT_MIN && jw >= ARTIST_TOKEN_JW_MIN) {
            supplement = Math.max(supplement, token);
        }
        return Math.max(base, supplement);
    }

    @NonNull
    private static List<Set<String>> splitArtistGroups(@Nullable String raw) {
        List<Set<String>> groups = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return groups;
        }
        String s = CLEAN_FEAT_PATTERN.matcher(raw.trim()).replaceAll("");
        for (String part : s.split("[/&,，、|;；]")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            Set<String> aliases = new HashSet<>();
            String full = normalizeForComparison(trimmed);
            if (!full.isEmpty()) aliases.add(full);
            String outside = normalizeForComparison(BRACKET_PATTERN.matcher(trimmed).replaceAll(" "));
            if (!outside.isEmpty()) aliases.add(outside);
            Matcher m = BRACKET_PATTERN.matcher(trimmed);
            while (m.find()) {
                String inside = normalizeForComparison(m.group(1));
                if (!inside.isEmpty()) aliases.add(inside);
            }
            if (!aliases.isEmpty()) {
                groups.add(aliases);
            }
        }
        return groups;
    }

    private static double aliasGroupJaccard(@NonNull List<Set<String>> left,
                                            @NonNull List<Set<String>> right) {
        if (left.isEmpty() || right.isEmpty()) return 0.0;
        boolean[] rightMatched = new boolean[right.size()];
        int intersection = 0;
        for (Set<String> leftAliases : left) {
            for (int j = 0; j < right.size(); j++) {
                if (rightMatched[j]) continue;
                if (!Collections.disjoint(leftAliases, right.get(j))) {
                    rightMatched[j] = true;
                    intersection++;
                    break;
                }
            }
        }
        int union = left.size() + right.size() - intersection;
        return union <= 0 ? 0.0 : (double) intersection / union;
    }

    private static double jaccard(@NonNull Set<String> left, @NonNull Set<String> right) {
        int intersection = 0;
        for (String leftItem : left) {
            if (right.contains(leftItem)) intersection++;
        }
        int union = left.size() + right.size() - intersection;
        return union <= 0 ? 0.0 : (double) intersection / union;
    }

    private static boolean hasVersionToken(@NonNull Set<String> tokens) {
        return !Collections.disjoint(tokens, ARTIST_VERSION_TOKENS)
            || (tokens.contains("sped") && tokens.contains("up"));
    }

    private static boolean artistHasVersionWord(@Nullable String raw) {
        return hasVersionToken(meaningfulTokens(normalizeArtistText(raw)));
    }

    private static double tokenOverlap(@NonNull String left, @NonNull String right) {
        Set<String> leftTokens = meaningfulTokens(left);
        Set<String> rightTokens = meaningfulTokens(right);
        if (leftTokens.isEmpty() || rightTokens.isEmpty()) return 0.0;
        int overlap = 0;
        for (String token : leftTokens) {
            if (rightTokens.contains(token)) overlap++;
        }
        if (overlap == 0) return 0.0;
        return ((double) overlap / leftTokens.size() + (double) overlap / rightTokens.size()) / 2.0;
    }

    @NonNull
    private static Set<String> meaningfulTokens(@NonNull String text) {
        Set<String> tokens = new HashSet<>();
        for (String token : text.split(" ")) {
            if (token.length() >= 2 && !ARTIST_TOKEN_STOPWORDS.contains(token)) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    @NonNull
    private static String normalizeArtistText(@Nullable String raw) {
        if (raw == null) return "";
        return normalizeForComparison(CLEAN_FEAT_PATTERN.matcher(raw.trim()).replaceAll(""));
    }

    private static boolean isCrossScriptArtist(@Nullable String target, @Nullable String candidate) {
        TextScript left = pureScript(normalizeArtistText(target));
        TextScript right = pureScript(normalizeArtistText(candidate));
        return left != null && right != null && left != right;
    }

    @Nullable
    private static TextScript pureScript(@NonNull String text) {
        TextScript found = null;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            if (!Character.isLetter(codePoint)) continue;
            TextScript script = scriptOf(codePoint);
            if (script == null) return null;
            if (found == null) {
                found = script;
            } else if (found != script) {
                return null;
            }
        }
        return found;
    }

    @Nullable
    private static TextScript scriptOf(int codePoint) {
        if ((codePoint >= 'a' && codePoint <= 'z') || (codePoint >= 'A' && codePoint <= 'Z')) {
            return TextScript.LATIN;
        }
        if ((codePoint >= 0x3040 && codePoint <= 0x30FF)
            || (codePoint >= 0x3400 && codePoint <= 0x4DBF)
            || (codePoint >= 0x4E00 && codePoint <= 0x9FFF)
            || (codePoint >= 0xAC00 && codePoint <= 0xD7AF)
            || (codePoint >= 0xF900 && codePoint <= 0xFAFF)) {
            return TextScript.CJK;
        }
        return null;
    }

    public static double calculateDurationScore(long targetDurationMs, long candidateDurationMs) {
        if (targetDurationMs <= 0 || candidateDurationMs <= 0) {
            return 0.0;
        }
        if (targetDurationMs <= 65000L && candidateDurationMs > 65000L) {
            return 80.0;
        }
        long delta = Math.abs(targetDurationMs - candidateDurationMs);
        if (delta <= 1000L) {
            return 100.0;
        } else if (delta <= 3000L) {
            return 80.0;
        } else if (delta <= 5000L) {
            return 55.0;
        } else if (delta <= 8000L) {
            return 30.0;
        } else {
            return 0.0;
        }
    }

    public static double scoreCandidate(@Nullable String targetTitle,
                                        @Nullable String targetArtist,
                                        long targetDurationMs,
                                        @Nullable String candidateTitle,
                                        @Nullable String candidateArtist,
                                        long candidateDurationMs) {
        double primary = scoreCandidateCore(
            targetTitle,
            targetArtist,
            targetDurationMs,
            candidateTitle,
            candidateArtist,
            candidateDurationMs
        );
        if (primary > MIN_ACCEPT_SCORE || targetTitle == null || targetTitle.isEmpty()) {
            return primary;
        }

        // UGC/short-video players (e.g. Qishui/Douyin) frequently place "Title-Artist" or
        // "Artist-Title" in the title while setting artist to the uploader nickname.
        // Only apply when BOTH halves strongly match the candidate's title and artist.
        double embeddedBest = scoreEmbeddedTitleArtist(
            targetTitle,
            targetDurationMs,
            candidateTitle,
            candidateArtist,
            candidateDurationMs
        );
        return Math.max(primary, embeddedBest);
    }

    private static double scoreEmbeddedTitleArtist(@NonNull String targetTitle,
                                                   long targetDurationMs,
                                                   @Nullable String candidateTitle,
                                                   @Nullable String candidateArtist,
                                                   long candidateDurationMs) {
        if (candidateTitle == null || candidateArtist == null) return 0.0;
        Matcher m = EMBEDDED_DASH_PATTERN.matcher(targetTitle);
        double best = 0.0;
        while (m.find()) {
            String left = targetTitle.substring(0, m.start()).trim();
            String right = targetTitle.substring(m.end()).trim();
            if (left.isEmpty() || right.isEmpty()) continue;

            best = Math.max(best, evaluateEmbeddedPair(left, right, targetDurationMs, candidateTitle, candidateArtist, candidateDurationMs));
            best = Math.max(best, evaluateEmbeddedPair(right, left, targetDurationMs, candidateTitle, candidateArtist, candidateDurationMs));
        }
        return best;
    }

    private static double evaluateEmbeddedPair(@NonNull String splitTitle,
                                               @NonNull String splitArtist,
                                               long targetDurationMs,
                                               @NonNull String candidateTitle,
                                               @NonNull String candidateArtist,
                                               long candidateDurationMs) {
        double titleSim = calculateTitleSimilarity(splitTitle, candidateTitle);
        if (titleSim < 0.85) return 0.0;
        double artistSim = calculateArtistSimilarity(splitArtist, candidateArtist);
        if (artistSim < 0.80) return 0.0;
        return scoreCandidateCore(splitTitle, splitArtist, targetDurationMs, candidateTitle, candidateArtist, candidateDurationMs) * 0.95;
    }

    private static double scoreCandidateCore(@Nullable String targetTitle,
                                             @Nullable String targetArtist,
                                             long targetDurationMs,
                                             @Nullable String candidateTitle,
                                             @Nullable String candidateArtist,
                                             long candidateDurationMs) {
        double titleSim = calculateTitleSimilarity(targetTitle, candidateTitle);
        if (titleSim < MIN_TITLE_SIMILARITY) {
            return 0.0;
        }

        Set<String> targetArtists = splitArtists(targetArtist);
        Set<String> candidateArtists = splitArtists(candidateArtist);
        boolean targetHasArtist = !targetArtists.isEmpty();
        boolean candidateHasArtist = !candidateArtists.isEmpty();
        boolean targetHasDuration = targetDurationMs > 0;
        boolean artistVersionWord = targetHasArtist && candidateHasArtist
            && (artistHasVersionWord(targetArtist) || artistHasVersionWord(candidateArtist));

        boolean crossScript = targetHasArtist && candidateHasArtist
            && !artistVersionWord
            && isCrossScriptArtist(targetArtist, candidateArtist);
        boolean artistComparable = targetHasArtist && !crossScript;

        double artistSim = artistComparable && candidateHasArtist
            ? calculateArtistSimilarity(targetArtist, candidateArtist)
            : 0.0;
        double durationFraction = targetHasDuration && candidateDurationMs > 0
            ? calculateDurationScore(targetDurationMs, candidateDurationMs) / 100.0
            : 0.0;

        double earned = titleSim * TITLE_WEIGHT
            + (artistComparable ? artistSim * ARTIST_WEIGHT : 0.0)
            + durationFraction * DURATION_WEIGHT;
        double total = TITLE_WEIGHT
            + (artistComparable ? ARTIST_WEIGHT : 0.0)
            + (targetHasDuration ? DURATION_WEIGHT : 0.0);

        double score = earned / total * 100.0;
        if (crossScript) {
            score = Math.min(score, CROSS_SCRIPT_ARTIST_CAP);
        }
        if (!targetHasArtist && !targetHasDuration) {
            return Math.min(score, THIN_TARGET_CAP);
        }
        return score;
    }

    private static double jaroWinkler(@NonNull String s1, @NonNull String s2) {
        if (s1.equals(s2)) return 1.0;
        if (s1.isEmpty() || s2.isEmpty()) return 0.0;

        int[] left = s1.codePoints().toArray();
        int[] right = s2.codePoints().toArray();
        int matchDistance = Math.max(0, Math.max(left.length, right.length) / 2 - 1);
        boolean[] leftMatches = new boolean[left.length];
        boolean[] rightMatches = new boolean[right.length];
        int matches = 0;
        for (int i = 0; i < left.length; i++) {
            int start = Math.max(0, i - matchDistance);
            int end = Math.min(i + matchDistance, right.length - 1);
            for (int j = start; j <= end; j++) {
                if (!rightMatches[j] && left[i] == right[j]) {
                    leftMatches[i] = true;
                    rightMatches[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) return 0.0;

        int transpositions = 0;
        int rightIndex = 0;
        for (int i = 0; i < left.length; i++) {
            if (!leftMatches[i]) continue;
            while (!rightMatches[rightIndex]) rightIndex++;
            if (left[i] != right[rightIndex]) transpositions++;
            rightIndex++;
        }

        double jaro = ((double) matches / left.length
            + (double) matches / right.length
            + (matches - transpositions / 2.0) / matches) / 3.0;
        int prefix = 0;
        int maxPrefix = Math.min(4, Math.min(left.length, right.length));
        while (prefix < maxPrefix && left[prefix] == right[prefix]) {
            prefix++;
        }
        return Math.min(1.0, jaro + prefix * 0.1 * (1.0 - jaro));
    }

    private static int levenshteinDistance(@NonNull String s1, @NonNull String s2) {
        int len1 = s1.length();
        int len2 = s2.length();
        int[] prev = new int[len2 + 1];
        int[] curr = new int[len2 + 1];

        for (int j = 0; j <= len2; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= len1; i++) {
            curr[0] = i;
            char c1 = s1.charAt(i - 1);
            for (int j = 1; j <= len2; j++) {
                char c2 = s2.charAt(j - 1);
                int cost = (c1 == c2) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            System.arraycopy(curr, 0, prev, 0, len2 + 1);
        }
        return prev[len2];
    }

    @NonNull
    private static String normalizeForComparison(@Nullable String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        if (value.isEmpty()) return "";
        value = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        value = Normalizer.normalize(value, Normalizer.Form.NFD);
        value = COMBINING_MARK_PATTERN.matcher(value).replaceAll("");

        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                builder.appendCodePoint(cp);
            } else {
                builder.append(' ');
            }
        }
        return MULTIPLE_SPACES_PATTERN.matcher(builder.toString().trim()).replaceAll(" ");
    }
}
