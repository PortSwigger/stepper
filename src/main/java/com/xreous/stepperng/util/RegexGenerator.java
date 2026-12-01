package com.xreous.stepperng.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Auto-Regex: turns a highlighted value in an HTTP message into an extraction regex.
 *
 * <p>Strategy: several anchoring strategies each propose a candidate (JSON path, cookie pair,
 * HTML attribute, query parameter, body start, then the older line-based heuristics). Every
 * candidate is checked the way {@code RegexVariable} will run it (DOTALL, first match, group 1):
 * <ul>
 *   <li><b>exact</b>: it must capture the highlighted occurrence at the highlighted position, not an
 *       earlier lookalike;</li>
 *   <li><b>rotation</b>: with the value swapped for a different one of another length, it must still
 *       capture the new value.</li>
 * </ul>
 * The first candidate passing both wins. If none does, the shortest unique literal prefix is grown
 * backwards from the selection, which is exact on the current message by construction.
 */
public class RegexGenerator {

    private static final String REGEX_SPECIAL = "\\[](){}.*+?^$|";

    private static final Pattern JSON_KEY_DOUBLE = Pattern.compile("\"([A-Za-z_][A-Za-z0-9_.-]*)\"\\s*:\\s*\"?\\s*$");
    private static final Pattern JSON_KEY_SINGLE = Pattern.compile("'([A-Za-z_][A-Za-z0-9_.-]*)'\\s*:\\s*'?\\s*$");
    private static final Pattern HEADER_FULL_LINE = Pattern.compile("^([A-Za-z][A-Za-z0-9-]*):\\s*$");
    private static final Pattern HEADER_TAIL = Pattern.compile("([A-Za-z][A-Za-z0-9-]*):\\s*$");
    private static final Pattern HEADER_LINE_START = Pattern.compile("^[A-Za-z][A-Za-z0-9-]*:\\s+");
    private static final Pattern HEADER_NAME = Pattern.compile("([A-Za-z][A-Za-z0-9-]*):");
    private static final Pattern ASSIGNMENT = Pattern.compile("([A-Za-z_][A-Za-z0-9_.-]*)=\\s*\"?\\s*$");
    private static final Pattern COOKIE_HEADER_PREFIX = Pattern.compile("^(Set-Cookie|Cookie)\\s*:\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern COOKIE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");
    private static final Pattern TAG_NAME = Pattern.compile("<([A-Za-z][A-Za-z0-9:._-]*)");
    private static final Pattern TAG_ATTR = Pattern.compile(
            "\\s([A-Za-z_:][A-Za-z0-9_:.-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))");
    /** Attributes that name an element, in order of preference, for anchoring a sibling attribute. */
    private static final List<String> IDENTIFYING_ATTRS = List.of(
            "name", "id", "property", "http-equiv", "itemprop", "for", "key", "data-name", "data-key");
    private static final int MAX_TAG_SCAN = 4096;
    private static final int MAX_GROWN_PREFIX = 256;

    public static String escapeRegex(String literal) {
        StringBuilder sb = new StringBuilder();
        for (char c : literal.toCharArray()) {
            if (REGEX_SPECIAL.indexOf(c) >= 0) sb.append('\\').append(c);
            else if (c == '\r') sb.append("\\r");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\t') sb.append("\\t");
            else sb.append(c);
        }
        return sb.toString();
    }

    /**
     * Converts a byte offset into {@code bytes} (as Burp editors report selections) to a char
     * offset into {@code new String(bytes, UTF_8)}. They differ once any multi-byte character
     * precedes the offset.
     */
    public static int charOffset(byte[] bytes, int byteOffset) {
        if (bytes == null || byteOffset <= 0) return Math.max(0, byteOffset);
        int end = Math.min(byteOffset, bytes.length);
        return new String(bytes, 0, end, java.nio.charset.StandardCharsets.UTF_8).length();
    }

    /** A selection after normalisation: surrounding line breaks trimmed, offset pointing at the text. */
    private record Selection(String text, int start) {}

    private static Selection normalise(String fullText, String selectedText, int selectionStart) {
        if (selectedText == null || selectedText.isEmpty() || fullText == null || fullText.isEmpty()) return null;
        int trimStart = 0;
        int trimEnd = selectedText.length();
        while (trimStart < trimEnd && (selectedText.charAt(trimStart) == '\r' || selectedText.charAt(trimStart) == '\n'))
            trimStart++;
        while (trimEnd > trimStart && (selectedText.charAt(trimEnd - 1) == '\r' || selectedText.charAt(trimEnd - 1) == '\n'))
            trimEnd--;
        if (trimStart >= trimEnd) return null;
        int start = selectionStart + trimStart;
        String sel = selectedText.substring(trimStart, trimEnd);
        // Defensive: if the offset doesn't point at the selection (e.g. a byte offset was passed
        // for text containing multi-byte characters), use the nearest real occurrence.
        if (start < 0 || start + sel.length() > fullText.length() || !fullText.startsWith(sel, start)) {
            start = nearestOccurrence(fullText, sel, start);
            if (start < 0) return null;
        }
        return new Selection(sel, start);
    }

    /**
     * True if {@code regex} captures the selection and would still capture it after the value
     * changes. Applies the same selection normalisation as {@link #generateRegex}.
     */
    public static boolean isRobust(String regex, String fullText, String selectedText, int selectionStart) {
        Selection s = normalise(fullText, selectedText, selectionStart);
        return s != null && regex != null && !regex.isEmpty()
                && capturesAt(regex, fullText, s.text(), s.start())
                && survivesRotation(regex, fullText, s.text(), s.start());
    }

    public static String generateRegex(String fullText, String selectedText, int selectionStart) {
        Selection s = normalise(fullText, selectedText, selectionStart);
        if (s == null) return "";
        final String text = fullText;
        final String sel = s.text();
        final int start = s.start();

        List<java.util.function.Supplier<String>> strategies = List.of(
                () -> tryJsonAnchor(text, sel, start),
                () -> tryCookieHeaderAnchor(text, sel, start),
                () -> tryHtmlAttributeAnchor(text, sel, start),
                () -> tryQueryParamAnchor(text, sel, start),
                () -> tryBodyStartAnchor(text, sel, start),
                () -> tryElementTextAnchor(text, sel, start),
                () -> legacyHeuristic(text, sel, start));

        // Preference: robust and matching only this occurrence > robust > exact on this message only.
        // "Only this occurrence" matters because published variables and DVARs run against every
        // proxied response: an anchor that already matches twice here is generic enough to misfire elsewhere.
        String robust = null;
        String exactOnly = null;
        for (var strategy : strategies) {
            String candidate;
            try {
                candidate = strategy.get();
            } catch (RuntimeException e) {
                continue; // a strategy tripping over odd input must not break generation
            }
            if (candidate == null || candidate.isEmpty() || !capturesAt(candidate, text, sel, start)) continue;
            if (survivesRotation(candidate, text, sel, start)) {
                if (matchCount(candidate, text, 2) == 1) return candidate;
                if (robust == null) robust = candidate;
            } else if (exactOnly == null) {
                exactOnly = candidate;
            }
        }

        String grown = growUniqueAnchor(text, sel, start);
        boolean grownRobust = grown != null && survivesRotation(grown, text, sel, start);
        if (grownRobust && matchCount(grown, text, 2) == 1) return grown;
        if (robust != null) return robust;
        if (grownRobust) return grown;
        return exactOnly != null ? exactOnly : (grown != null ? grown : "");
    }

    /** Number of matches of {@code regex} in {@code text}, counting no further than {@code limit}. */
    static int matchCount(String regex, String text, int limit) {
        try {
            Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
            int n = 0;
            while (n < limit && m.find()) n++;
            return n;
        } catch (PatternSyntaxException | StackOverflowError e) {
            return 0;
        }
    }

    private static String legacyHeuristic(String fullText, String selectedText, int selectionStart) {
        int selectionEnd = selectionStart + selectedText.length();
        int lineEnd = findLineEnd(fullText, selectionStart);
        if (selectionEnd <= lineEnd) {
            return generateSameLineRegex(fullText, selectedText, selectionStart, selectionEnd);
        }
        return generateMultiLineRegex(fullText, selectedText, selectionStart, selectionEnd);
    }

    // --- verification ----------------------------------------------------------------------

    /** True if {@code regex}, run as RegexVariable runs it, captures {@code sel} at {@code start}. */
    static boolean capturesAt(String regex, String text, String sel, int start) {
        try {
            Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
            if (!m.find()) return false;
            int g = m.groupCount() >= 1 ? 1 : 0;
            return m.start(g) == start && sel.equals(m.group(g));
        } catch (PatternSyntaxException | StackOverflowError e) {
            return false;
        }
    }

    /**
     * True if the regex still captures the value after it changes: the selection is replaced by a
     * same-shaped value of a different length (letters stay letters, digits stay digits, punctuation
     * is kept), as a rotated token would be.
     */
    static boolean survivesRotation(String regex, String text, String sel, int start) {
        String rotated = rotate(sel);
        String mutated = text.substring(0, start) + rotated + text.substring(start + sel.length());
        return capturesAt(regex, mutated, rotated, start);
    }

    static String rotate(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 3);
        for (char c : value.toCharArray()) sb.append(rotateChar(c));
        // Change the length too, so regexes that bake in a fixed width are caught.
        int extra = 0;
        for (int i = 0; i < value.length() && extra < 3; i++) {
            char c = value.charAt(i);
            if (Character.isLetterOrDigit(c) && c < 128) { sb.append(rotateChar(rotateChar(c))); extra++; }
        }
        return sb.toString();
    }

    private static char rotateChar(char c) {
        if (c >= 'a' && c <= 'z') return c == 'z' ? 'a' : (char) (c + 1);
        if (c >= 'A' && c <= 'Z') return c == 'Z' ? 'A' : (char) (c + 1);
        if (c >= '0' && c <= '9') return c == '9' ? '0' : (char) (c + 1);
        return c;
    }

    private static int nearestOccurrence(String text, String sel, int hint) {
        int best = -1;
        int from = 0;
        while (true) {
            int idx = text.indexOf(sel, from);
            if (idx < 0) break;
            if (best < 0 || Math.abs(idx - hint) < Math.abs(best - hint)) best = idx;
            from = idx + 1;
        }
        return best;
    }

    // --- strategies --------------------------------------------------------------------------

    /**
     * Selection is a whole attribute value inside a tag: anchor on the tag name and, when present,
     * an identifying sibling attribute ({@code name}, {@code id}, ...), e.g.
     * {@code <input[^>]*?\sname\s*=\s*"csrf"[^>]*?\svalue\s*=\s*"([^"]*)"}.
     */
    static String tryHtmlAttributeAnchor(String text, String sel, int start) {
        int end = start + sel.length();
        int lt = -1;
        for (int i = start - 1; i >= Math.max(0, start - MAX_TAG_SCAN); i--) {
            char c = text.charAt(i);
            if (c == '>') return null;
            if (c == '<') { lt = i; break; }
        }
        if (lt < 0) return null;
        int gt = -1;
        for (int i = end; i < Math.min(text.length(), end + MAX_TAG_SCAN); i++) {
            char c = text.charAt(i);
            if (c == '<') return null;
            if (c == '>') { gt = i; break; }
        }
        if (gt < 0) return null;

        String tag = text.substring(lt, gt + 1);
        Matcher tm = TAG_NAME.matcher(tag);
        if (!tm.lookingAt()) return null;
        String tagName = tm.group(1);

        record Attr(String name, int valueStart, int valueEnd, char quote, String value) {}
        List<Attr> attrs = new ArrayList<>();
        Matcher am = TAG_ATTR.matcher(tag);
        while (am.find()) {
            int g = am.group(2) != null ? 2 : am.group(3) != null ? 3 : 4;
            char q = g == 2 ? '"' : g == 3 ? '\'' : 0;
            attrs.add(new Attr(am.group(1), lt + am.start(g), lt + am.end(g), q, am.group(g)));
        }
        Attr selected = null;
        for (Attr a : attrs) if (a.valueStart == start && a.valueEnd == end) selected = a;
        if (selected == null) return null;

        Attr ident = null;
        outer:
        for (String pref : IDENTIFYING_ATTRS) {
            for (Attr a : attrs) {
                if (a != selected && a.name.equalsIgnoreCase(pref) && !a.value.isEmpty() && a.value.length() <= 80) {
                    ident = a;
                    break outer;
                }
            }
        }

        String capture = switch (selected.quote) {
            case '"' -> "\"([^\"]*)\"";
            case '\'' -> "'([^']*)'";
            default -> "([^\\s>]*)";
        };
        String selPart = "\\s" + escapeRegex(selected.name) + "\\s*=\\s*" + capture;
        String head = "<" + escapeRegex(tagName) + "\\b[^>]*?";
        if (ident == null) return head + selPart;
        String q = ident.quote == 0 ? "" : String.valueOf(ident.quote);
        String identPart = "\\s" + escapeRegex(ident.name) + "\\s*=\\s*" + q + escapeRegex(ident.value) + q
                + (ident.quote == 0 ? "(?=[\\s>])" : "");
        return ident.valueStart < selected.valueStart
                ? head + identPart + "[^>]*?" + selPart
                : head + selPart + "[^>]*?" + identPart;
    }

    /** Selection is the whole text content of an element: {@code <sessionKey>([^<]*)</sessionKey>}. */
    static String tryElementTextAnchor(String text, String sel, int start) {
        int end = start + sel.length();
        if (start == 0 || text.charAt(start - 1) != '>' || !text.startsWith("</", end)) return null;
        if (sel.indexOf('<') >= 0) return null;
        int lt = text.lastIndexOf('<', start - 1);
        if (lt < 0 || start - lt > MAX_TAG_SCAN) return null;
        Matcher tm = TAG_NAME.matcher(text.substring(lt, start));
        if (!tm.lookingAt()) return null;
        String tagName = tm.group(1);
        if (!text.startsWith("</" + tagName + ">", end)) return null;
        String t = escapeRegex(tagName);
        return "<" + t + "(?:\\s[^>]*)?>([^<]*)</" + t + ">";
    }

    /**
     * Selection is a whole query, fragment or form parameter value. The bare {@code name=} is never
     * enough on its own: published variables and DVARs run against every proxied response, and short
     * names like {@code r} or {@code k} occur everywhere. So the parameter is scoped to where it lives:
     * <ul>
     *   <li>a header line: {@code \nLocation:[^\r\n]*?[?&#]r=(...)}</li>
     *   <li>the request or status line: {@code ^[^\r\n]*?[?&#]r=(...)}</li>
     *   <li>a URL in the body: its path, {@code /reset\?(?:[^\s"'<>]*?[&#])?k=(...)}</li>
     *   <li>a form-encoded body: the blank line before it</li>
     * </ul>
     */
    static String tryQueryParamAnchor(String text, String sel, int start) {
        int end = start + sel.length();
        if (start < 2 || text.charAt(start - 1) != '=') return null;
        int nameEnd = start - 1;
        int nameStart = nameEnd;
        while (nameStart > 0 && isParamNameChar(text.charAt(nameStart - 1))) nameStart--;
        if (nameStart == nameEnd || nameStart == 0) return null;
        char before = text.charAt(nameStart - 1);
        if (before != '?' && before != '&' && before != '#' && before != '\n') return null;
        if (end < text.length() && "&#\"' \t\r\n<>;".indexOf(text.charAt(end)) < 0) return null; // partial value
        if (sel.indexOf('&') >= 0) return null;

        String name = escapeRegex(text.substring(nameStart, nameEnd));
        String capture = "=([^&#\\s\"'<>;]*)";
        String param = "[?&#]" + name + capture;

        int bodyStart = findHttpBodyStart(text);
        int lineStart = findLineStart(text, start);
        String scope = urlScope(text, nameStart - 1);
        String inUrl = scope == null ? null : escapeRegex(scope) + "(?:[^\\s\"'<>]*?[&#])?" + name + capture;
        if (bodyStart < 0 || start < bodyStart) {
            // Request/status line: every request has one, so the path is what identifies it.
            if (lineStart == 0) return inUrl == null ? null : "^[^\\r\\n]*?" + inUrl;
            String line = text.substring(lineStart, findLineEnd(text, start));
            Matcher h = HEADER_NAME.matcher(line);
            if (h.lookingAt()) return "\\n" + escapeRegex(h.group(1)) + ":[^\\r\\n]*?" + param;
            return null;
        }
        if (inUrl != null) return inUrl;
        if (lineStart == bodyStart) { // form-encoded body: anchor on the blank line before it
            String separator = text.startsWith("\r\n\r\n", bodyStart - 4) ? "\r\n\r\n" : "\n\n";
            return escapeRegex(separator) + "(?:[^\\r\\n]*?&)?" + name + capture;
        }
        return null;
    }

    /**
     * For a parameter whose delimiter is at {@code delimPos}, the URL's last path segment up to and
     * including its {@code ?} or {@code #} (e.g. {@code /reset?}), or the whole URL prefix when the
     * last segment is too short to identify it. Null if there's no usable URL around it.
     */
    private static String urlScope(String text, int delimPos) {
        int urlStart = delimPos;
        while (urlStart > 0 && " \t\r\n\"'<>()".indexOf(text.charAt(urlStart - 1)) < 0 && delimPos - urlStart < 2048) {
            urlStart--;
        }
        String url = text.substring(urlStart, delimPos + 1);
        int q = -1;
        for (int i = 0; i < url.length(); i++) {
            if (url.charAt(i) == '?' || url.charAt(i) == '#') { q = i; break; }
        }
        if (q <= 0) return null;
        String path = url.substring(0, q);
        int slash = path.lastIndexOf('/');
        String segment = slash >= 0 ? path.substring(slash) : path;
        if (segment.length() >= 4) return segment + url.charAt(q);
        if (path.length() >= 3 && path.length() <= 120) return path + url.charAt(q);
        return null;
    }

    private static boolean isParamNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == '[' || c == ']' || c == '%';
    }

    /** Selection starts the HTTP body: anchor on the blank line that ends the headers. */
    static String tryBodyStartAnchor(String text, String sel, int start) {
        int bodyStart = findHttpBodyStart(text);
        if (bodyStart < 0 || start != bodyStart) return null;
        String separator = text.startsWith("\r\n\r\n", bodyStart - 4) ? "\r\n\r\n" : "\n\n";
        return escapeRegex(separator) + captureFor(text, start, start + sel.length(), sel);
    }

    /**
     * Fallback: the shortest literal prefix whose first occurrence ends exactly at the selection,
     * then the capture and suffix from {@link #captureFor}. Exact on the current message by
     * construction; the prefix is widened to a word boundary for readability.
     */
    static String growUniqueAnchor(String text, String sel, int start) {
        String tail = captureFor(text, start, start + sel.length(), sel);
        int limit = Math.min(start, MAX_GROWN_PREFIX);
        for (int k = 1; k <= limit; k++) {
            String prefix = text.substring(start - k, start);
            if (text.indexOf(prefix) != start - k) continue;
            int widened = k;
            while (widened < limit && isWordChar(text.charAt(start - widened - 1)) && isWordChar(text.charAt(start - widened))) {
                widened++;
            }
            String regex = escapeRegex(text.substring(start - widened, start)) + tail;
            if (capturesAt(regex, text, sel, start)) return regex;
            regex = escapeRegex(prefix) + tail;
            if (capturesAt(regex, text, sel, start)) return regex;
        }
        // Selection at (or indistinguishable from) the very start of the text.
        String anchored = "^" + tail;
        return capturesAt(anchored, text, sel, start) ? anchored : null;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * Capture group plus literal suffix for a selection. A delimiter right after the selection
     * that doesn't occur inside it becomes a greedy negated class ({@code ([^"\r\n]*)"}), which
     * survives value changes. Otherwise the capture is lazy and the suffix is the shortest following
     * literal whose first occurrence after the selection start is exactly at the selection end, so
     * the lazy match can't stop early inside the selection.
     */
    static String captureFor(String text, int start, int end, String sel) {
        boolean multiLine = sel.indexOf('\n') >= 0 || sel.indexOf('\r') >= 0;
        if (end >= text.length()) return multiLine ? "([\\s\\S]*)" : "([^\\r\\n]*)";
        char next = text.charAt(end);
        if (!multiLine) {
            if (next == '\r' || next == '\n') return "([^\\r\\n]*)";
            if (!Character.isLetterOrDigit(next) && sel.indexOf(next) < 0) {
                return "([^" + escapeClassChar(next) + "\\r\\n]*)" + escapeRegex(String.valueOf(next));
            }
        }
        String lazy = multiLine ? "([\\s\\S]*?)" : "([^\\r\\n]*?)";
        int maxLen = Math.min(text.length() - end, 64);
        for (int len = 1; len <= maxLen; len++) {
            if (text.indexOf(text.substring(end, end + len), start) != end) continue;
            // Finish a partly-taken word so the suffix reads naturally ("def." not "de").
            while (len < maxLen && isWordChar(text.charAt(end + len - 1)) && isWordChar(text.charAt(end + len))) len++;
            return lazy + escapeRegex(text.substring(end, end + len));
        }
        return lazy + escapeRegex(text.substring(end, end + maxLen));
    }

    private static String escapeClassChar(char c) {
        if (c == '\\' || c == ']' || c == '[' || c == '^' || c == '-' || c == '&') return "\\" + c;
        if (c == '\t') return "\\t";
        return String.valueOf(c);
    }

    private static String generateSameLineRegex(String fullText, String selectedText,
                                                  int absStart, int absEnd) {
        String prefix = findNearestPrefix(fullText, absStart);
        String suffix = findNearestSuffix(fullText, absEnd);

        if (!prefix.isEmpty() && !suffix.isEmpty()) {
            return escapeRegex(prefix) + "([^\\r\\n]*?)" + escapeRegex(suffix);
        }

        if (!prefix.isEmpty()) {
            int lineEnd = findLineEnd(fullText, absEnd);
            String remaining = fullText.substring(absEnd, lineEnd);
            if (remaining.trim().isEmpty()) {
                return escapeRegex(prefix) + "([^\\r\\n]+)";
            }
            return escapeRegex(prefix) + "([^\\r\\n]*?)\\s";
        }

        if (!suffix.isEmpty()) {
            return "([^\\s]+?)" + escapeRegex(suffix);
        }

        return generateFromStructuralContext(fullText, selectedText, absStart, absEnd);
    }

    private static String generateMultiLineRegex(String fullText, String selectedText,
                                                   int absStart, int absEnd) {
        String prefix = findNearestPrefix(fullText, absStart);
        String suffix = findNearestSuffix(fullText, absEnd);

        if (!prefix.isEmpty() && !suffix.isEmpty()) {
            return escapeRegex(prefix) + "([\\s\\S]*?)" + escapeRegex(suffix);
        }
        if (!prefix.isEmpty()) {
            String nextAnchor = grabNextNonEmptyLinePrefix(fullText, absEnd, 20);
            if (!nextAnchor.isEmpty()) {
                return escapeRegex(prefix) + "([\\s\\S]*?)" + escapeRegex(nextAnchor);
            }
            return escapeRegex(prefix) + "([\\s\\S]*?)\\r?\\n";
        }
        return generateFromStructuralContext(fullText, selectedText, absStart, absEnd);
    }

    private static String generateFromStructuralContext(String fullText, String selectedText,
                                                         int absStart, int absEnd) {
        String prevAnchor = grabPreviousLineEnd(fullText, absStart, 30);
        String nextAnchor = grabNextNonEmptyLinePrefix(fullText, absEnd, 30);

        if (!prevAnchor.isEmpty() && !nextAnchor.isEmpty()) {
            String capture = selectedText.contains("\n") ? "([\\s\\S]*?)" : "([^\\r\\n]+?)";
            return escapeRegex(prevAnchor) + "\\s+" + capture + "\\s*" + escapeRegex(nextAnchor);
        }
        if (!prevAnchor.isEmpty()) {
            return escapeRegex(prevAnchor) + "\\s+([^\\r\\n]+)";
        }
        if (!nextAnchor.isEmpty()) {
            return "([^\\r\\n]+?)\\s*" + escapeRegex(nextAnchor);
        }
        return "";
    }

    private static String findNearestPrefix(String fullText, int selStart) {
        int lineStart = findLineStart(fullText, selStart);
        String before = fullText.substring(lineStart, selStart);
        if (before.isEmpty()) return "";

        // HTTP header lines: prefer the full "Name: " prefix over any colon found by the
        // generic backward scan, so URL/port colons inside the value don't become the anchor.
        if (HEADER_LINE_START.matcher(before).find()) return before;

        int bestKeyStart = -1;
        for (int i = before.length() - 1; i >= 0; i--) {
            char c = before.charAt(i);
            if (c == '"' || c == '\'') {
                String sub = before.substring(0, i + 1);
                int keyMatch = findJsonKeyAnchor(sub);
                if (keyMatch >= 0) {
                    bestKeyStart = keyMatch;
                    break;
                }
            }
            if (c == ':') {
                String sub = before.substring(0, i + 1);
                int keyMatch = findJsonKeyAnchor(sub);
                if (keyMatch >= 0) {
                    bestKeyStart = keyMatch;
                    break;
                }
                int headerMatch = findHeaderAnchor(sub);
                if (headerMatch >= 0) {
                    bestKeyStart = headerMatch;
                    break;
                }
            }
            if (c == '>') {
                int tagStart = findTagAnchor(before, i);
                if (tagStart >= 0) {
                    bestKeyStart = tagStart;
                    break;
                }
            }
            if (c == '=') {
                int eqAnchor = findAssignmentAnchor(before, i);
                if (eqAnchor >= 0) {
                    bestKeyStart = eqAnchor;
                    break;
                }
            }
        }

        if (bestKeyStart >= 0) {
            String anchor = before.substring(bestKeyStart);
            if (anchorKeyLength(anchor) < 3 && bestKeyStart > 0) {
                String extended = extendAnchorBackward(before, bestKeyStart);
                if (extended != null) return extended;
            }
            return anchor;
        }

        int lastDelim = -1;
        for (int i = before.length() - 1; i >= 0; i--) {
            char c = before.charAt(i);
            if (c == ',' || c == ';' || c == '&' || c == '?' || c == '\t') {
                lastDelim = i;
                break;
            }
        }
        if (lastDelim >= 0 && lastDelim < before.length() - 1) {
            return before.substring(lastDelim + 1);
        }

        if (before.length() <= 60) {
            return before;
        }
        return "";
    }

    private static int findJsonKeyAnchor(String before) {
        Matcher m = JSON_KEY_DOUBLE.matcher(before);
        if (m.find()) return m.start();
        m = JSON_KEY_SINGLE.matcher(before);
        if (m.find()) return m.start();
        return -1;
    }

    private static int findHeaderAnchor(String before) {
        Matcher m = HEADER_FULL_LINE.matcher(before.trim());
        if (m.find()) return before.length() - before.stripLeading().length();
        m = HEADER_TAIL.matcher(before);
        if (m.find()) return m.start();
        return -1;
    }

    private static int findTagAnchor(String before, int closePos) {
        for (int i = closePos - 1; i >= 0; i--) {
            if (before.charAt(i) == '<') {
                return i;
            }
        }
        return closePos;
    }

    private static int findAssignmentAnchor(String before, int eqPos) {
        Matcher m = ASSIGNMENT.matcher(before.substring(0, eqPos + 1));
        if (m.find()) return m.start();
        return -1;
    }

    private static String findNearestSuffix(String fullText, int selEnd) {
        int lineEnd = findLineEnd(fullText, selEnd);
        String after = fullText.substring(selEnd, lineEnd);
        if (after.isEmpty()) return "";

        for (int i = 0; i < after.length(); i++) {
            char c = after.charAt(i);
            if (c == '"' || c == '\'' || c == '<' || c == ',' || c == ';'
                    || c == '}' || c == ')' || c == ']' || c == '&') {
                int end = i + 1;
                if ((c == '"' || c == '\'') && end < after.length()) {
                    char next = after.charAt(end);
                    if (next == ',' || next == '}' || next == ']') {
                        end++;
                        if (next == ',' && end < after.length() && after.charAt(end) == '"') {
                            int keyEnd = after.indexOf('"', end + 1);
                            if (keyEnd > 0 && keyEnd - end < 30) {
                                end = keyEnd + 1;
                            }
                        }
                    }
                }
                return after.substring(0, end);
            }
        }

        if (after.length() <= 30) return after;
        return "";
    }

    static int findLineStart(String text, int pos) {
        for (int i = pos - 1; i >= 0; i--) {
            if (text.charAt(i) == '\n' || text.charAt(i) == '\r') return i + 1;
        }
        return 0;
    }

    static int findLineEnd(String text, int pos) {
        for (int i = pos; i < text.length(); i++) {
            if (text.charAt(i) == '\r' || text.charAt(i) == '\n') return i;
        }
        return text.length();
    }

    private static String grabPreviousLineEnd(String text, int pos, int maxChars) {
        int cursor = findLineStart(text, pos);
        for (int attempt = 0; attempt < 5 && cursor > 0; attempt++) {
            int prevLineEnd = cursor - 1;
            if (prevLineEnd > 0 && text.charAt(prevLineEnd - 1) == '\r') prevLineEnd--;
            int prevLineStart = findLineStart(text, prevLineEnd);
            String prev = text.substring(prevLineStart, prevLineEnd);
            if (!prev.trim().isEmpty()) {
                int take = Math.min(prev.length(), maxChars);
                return prev.substring(prev.length() - take);
            }
            cursor = prevLineStart;
        }
        return "";
    }

    private static String grabNextNonEmptyLinePrefix(String text, int pos, int maxChars) {
        int cursor = findLineEnd(text, pos);
        for (int attempt = 0; attempt < 5 && cursor < text.length(); attempt++) {
            int next = cursor;
            if (next < text.length() && text.charAt(next) == '\r') next++;
            if (next < text.length() && text.charAt(next) == '\n') next++;
            if (next >= text.length()) return "";
            int nextEnd = findLineEnd(text, next);
            String line = text.substring(next, nextEnd);
            if (!line.trim().isEmpty()) {
                int take = Math.min(line.length(), maxChars);
                return line.substring(0, take);
            }
            cursor = nextEnd;
        }
        return "";
    }

    private static int anchorKeyLength(String anchor) {
        int i = 0;
        while (i < anchor.length() && (anchor.charAt(i) == '"' || anchor.charAt(i) == '\'')) i++;
        int start = i;
        while (i < anchor.length() && (Character.isLetterOrDigit(anchor.charAt(i))
                || anchor.charAt(i) == '_' || anchor.charAt(i) == '-' || anchor.charAt(i) == '.')) {
            i++;
        }
        return i - start;
    }

    private static String extendAnchorBackward(String before, int bestKeyStart) {
        int scan = bestKeyStart - 1;
        while (scan >= 0 && Character.isWhitespace(before.charAt(scan))) scan--;
        if (scan < 0) return null;

        int limit = Math.max(0, bestKeyStart - 60);
        int extStart = -1;

        for (int i = scan; i >= limit; i--) {
            char c = before.charAt(i);
            if (c == ',' || c == ';' || c == '{' || c == '[' || c == '&' || c == '\t') {
                extStart = i;
                break;
            }
        }

        if (extStart >= 0) {
            String extended = before.substring(extStart);
            if (extended.length() > 80) {
                extended = before.substring(bestKeyStart > 20 ? bestKeyStart - 20 : 0);
            }
            return extended;
        }

        int take = Math.min(bestKeyStart, 30);
        if (take > 0) {
            return before.substring(bestKeyStart - take);
        }
        return null;
    }

    /** Resolves the JSON path of {@code selectedText} to an unambiguous anchored regex, or {@code null} if the selection isn't a unique non-array leaf. */
    private static String tryJsonAnchor(String text, String selectedText, int selectionStart) {
        if (selectedText.indexOf('\n') >= 0 || selectedText.indexOf('\r') >= 0) return null;
        String regex = tryJsonAnchorForText(text, selectedText, text);
        if (regex != null) return regex;

        int bodyStart = findHttpBodyStart(text);
        if (bodyStart >= 0 && selectionStart >= bodyStart) {
            return tryJsonAnchorForText(text.substring(bodyStart), selectedText, text);
        }
        return null;
    }

    private static String tryJsonAnchorForText(String jsonText, String selectedText, String matchText) {
        JsonElement root;
        try {
            root = JsonParser.parseString(jsonText);
        } catch (Exception e) { return null; }
        if (root == null || (!root.isJsonObject() && !root.isJsonArray())) return null;

        List<JsonMatch> matches = new ArrayList<>();
        findJsonPaths(root, new ArrayDeque<>(), selectedText, matches);
        if (matches.size() != 1) return null;

        // Anchor on the object keys along the path; array indexes can't be expressed in a regex,
        // so they're skipped and the caller's position check rejects the result if that makes it ambiguous.
        JsonMatch match = matches.get(0);
        List<String> keys = new ArrayList<>();
        for (String seg : match.path) if (!seg.startsWith("[")) keys.add(seg);
        if (keys.isEmpty()) return null;

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) sb.append("[\\s\\S]*?");
            sb.append(escapeRegex("\"" + keys.get(i) + "\"")).append("\\s*:\\s*");
        }
        // String values are delimited by quotes; numbers/booleans/null are bounded by JSON structural chars.
        sb.append(match.isString ? "\"([^\"]*)\"" : "([^,}\\]\\s]+)");
        String regex = sb.toString();

        return regex; // verified (position and rotation) by generateRegex
    }

    private static int findHttpBodyStart(String text) {
        int crlf = text.indexOf("\r\n\r\n");
        int lf = text.indexOf("\n\n");
        if (crlf < 0) return lf >= 0 ? lf + 2 : -1;
        if (lf < 0) return crlf + 4;
        return crlf < lf ? crlf + 4 : lf + 2;
    }

    private record JsonMatch(List<String> path, boolean isString) {}

    private static void findJsonPaths(JsonElement node, Deque<String> path, String target, List<JsonMatch> out) {
        if (node.isJsonObject()) {
            for (var entry : node.getAsJsonObject().entrySet()) {
                path.addLast(entry.getKey());
                findJsonPaths(entry.getValue(), path, target, out);
                path.removeLast();
            }
        } else if (node.isJsonArray()) {
            var arr = node.getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) {
                path.addLast("[" + i + "]");
                findJsonPaths(arr.get(i), path, target, out);
                path.removeLast();
            }
        } else if (node.isJsonPrimitive()) {
            JsonPrimitive prim = node.getAsJsonPrimitive();
            if (target.equals(prim.getAsString())) {
                out.add(new JsonMatch(new ArrayList<>(path), prim.isString()));
            }
        }
    }

    /** Anchors selections inside {@code Cookie:}/{@code Set-Cookie:} headers on the enclosing {@code name=value} pair. */
    private static String tryCookieHeaderAnchor(String fullText, String selectedText, int selectionStart) {
        int lineStart = findLineStart(fullText, selectionStart);
        int lineEnd = findLineEnd(fullText, selectionStart);
        int selectionEnd = selectionStart + selectedText.length();
        if (selectionEnd > lineEnd) return null;

        String line = fullText.substring(lineStart, lineEnd);
        Matcher hm = COOKIE_HEADER_PREFIX.matcher(line);
        if (!hm.find()) return null;
        String headerName = hm.group(1);
        int valueStart = hm.end();

        int selInLine = selectionStart - lineStart;
        int selEndInLine = selectionEnd - lineStart;
        if (selInLine < valueStart) return null;

        int pairStart = selInLine;
        while (pairStart > valueStart && line.charAt(pairStart - 1) != ';') pairStart--;
        while (pairStart < line.length() && Character.isWhitespace(line.charAt(pairStart))) pairStart++;

        int pairEnd = selEndInLine;
        while (pairEnd < line.length() && line.charAt(pairEnd) != ';') pairEnd++;
        int trimmedEnd = pairEnd;
        while (trimmedEnd > pairStart && Character.isWhitespace(line.charAt(trimmedEnd - 1))) trimmedEnd--;

        String pair = line.substring(pairStart, trimmedEnd);
        int eq = pair.indexOf('=');
        if (eq <= 0) return null;
        String name = pair.substring(0, eq);
        String value = pair.substring(eq + 1);
        if (!COOKIE_NAME.matcher(name).matches()) return null;
        if (!selectedText.equals(value) && !selectedText.equals(value.trim())) return null;

        boolean firstPair = pairStart == valueStart;
        boolean isSetCookie = "Set-Cookie".equalsIgnoreCase(headerName);

        String regex;
        if (isSetCookie && firstPair) {
            regex = escapeRegex(headerName) + ":\\s*" + escapeRegex(name) + "=([^;\\r\\n]*)";
        } else {
            // Negative lookbehind prevents matching a name that's a suffix of another (e.g. "id" inside "sid").
            regex = escapeRegex(headerName) + ":[^\\r\\n]*?(?<![A-Za-z0-9_.-])"
                    + escapeRegex(name) + "=([^;\\r\\n]*)";
        }

        try {
            Matcher m = Pattern.compile(regex).matcher(fullText);
            if (m.find() && selectedText.equals(m.group(1).trim())) return regex;
        } catch (PatternSyntaxException ignored) {}
        return null;
    }
}
