package com.xreous.stepperng.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property tests for Auto-Regex over randomly generated messages full of lookalike structure
 * (repeated inputs, duplicate keys, several cookies and parameters).
 *
 * <p>Invariant: a non-empty generated regex, run as RegexVariable runs it, captures exactly the
 * highlighted occurrence. It may never silently capture a different one.
 */
class RegexGeneratorPropertyTest {

    private static final long SEED = 0x5739_9E9L;
    private static final String ALNUM = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String TOKENISH = ALNUM + "-_.+/=";

    private record Field(int start, int end) {}

    private static String token(Random r, String alphabet, int min, int max) {
        int n = min + r.nextInt(max - min + 1);
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(alphabet.charAt(r.nextInt(alphabet.length())));
        return sb.toString();
    }

    /** Builds a message and records the span of every value an operator might highlight. */
    private static String message(Random r, List<Field> fields) {
        StringBuilder sb = new StringBuilder("HTTP/1.1 200 OK\r\n");
        String[] names = {"token", "csrf", "id", "session", "nonce", "state"};
        int headers = 1 + r.nextInt(4);
        for (int i = 0; i < headers; i++) {
            sb.append("X-").append(names[r.nextInt(names.length)]).append(": ");
            value(sb, fields, token(r, TOKENISH, 4, 24));
            sb.append("\r\n");
        }
        int cookies = r.nextInt(3);
        for (int i = 0; i < cookies; i++) {
            sb.append("Set-Cookie: ").append(names[r.nextInt(names.length)]).append('=');
            value(sb, fields, token(r, ALNUM, 4, 20));
            sb.append("; Path=/\r\n");
        }
        sb.append("\r\n");
        int blocks = 2 + r.nextInt(5);
        for (int b = 0; b < blocks; b++) {
            switch (r.nextInt(5)) {
                case 0 -> { // hidden inputs, often with repeated attribute names
                    sb.append("<input type=\"hidden\" name=\"").append(names[r.nextInt(names.length)]).append("\" value=\"");
                    value(sb, fields, token(r, TOKENISH, 1, 30));
                    sb.append("\">\n");
                }
                case 1 -> { // JSON with keys that repeat across objects
                    sb.append("{\"").append(names[r.nextInt(names.length)]).append("\":\"");
                    value(sb, fields, token(r, ALNUM, 1, 20));
                    sb.append("\",\"").append(names[r.nextInt(names.length)]).append("\":{\"")
                      .append(names[r.nextInt(names.length)]).append("\":\"");
                    value(sb, fields, token(r, ALNUM, 1, 20));
                    sb.append("\"}}\n");
                }
                case 2 -> { // links with query strings
                    sb.append("<a href=\"/p?").append(names[r.nextInt(names.length)]).append('=');
                    value(sb, fields, token(r, ALNUM, 1, 16));
                    sb.append('&').append(names[r.nextInt(names.length)]).append('=');
                    value(sb, fields, token(r, ALNUM, 1, 16));
                    sb.append("\">x</a>\n");
                }
                case 3 -> { // repeated cells
                    sb.append("<tr><td>");
                    value(sb, fields, token(r, ALNUM, 1, 12));
                    sb.append("</td><td>");
                    value(sb, fields, token(r, ALNUM, 1, 12));
                    sb.append("</td></tr>\n");
                }
                default -> { // free text with assignments
                    sb.append("var ").append(names[r.nextInt(names.length)]).append(" = '");
                    value(sb, fields, token(r, TOKENISH, 2, 20));
                    sb.append("';\n");
                }
            }
        }
        return sb.toString();
    }

    private static void value(StringBuilder sb, List<Field> fields, String v) {
        fields.add(new Field(sb.length(), sb.length() + v.length()));
        sb.append(v);
    }

    private static boolean capturesExactly(String regex, String text, int start, String sel) {
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
        if (!m.find()) return false;
        int g = m.groupCount() >= 1 ? 1 : 0;
        return m.start(g) == start && sel.equals(m.group(g));
    }

    @Test
    void wholeValueSelectionsAreAlwaysExact() {
        Random r = new Random(SEED);
        int checked = 0;
        List<String> failures = new ArrayList<>();
        for (int doc = 0; doc < 400; doc++) {
            List<Field> fields = new ArrayList<>();
            String text = message(r, fields);
            for (Field f : fields) {
                String sel = text.substring(f.start, f.end);
                String regex = RegexGenerator.generateRegex(text, sel, f.start);
                checked++;
                if (regex.isEmpty() || !capturesExactly(regex, text, f.start, sel)) {
                    if (failures.size() < 10) failures.add("sel=" + sel + " @" + f.start + " regex=" + regex);
                }
            }
        }
        System.out.println("Auto-Regex property: " + checked + " whole-value selections checked");
        assertTrue(failures.isEmpty(), "inexact or empty regexes:\n" + String.join("\n", failures));
    }

    @Test
    void arbitrarySelectionsAreNeverWrong() {
        Random r = new Random(SEED + 1);
        int checked = 0, empty = 0;
        List<String> failures = new ArrayList<>();
        for (int doc = 0; doc < 300; doc++) {
            String text = message(r, new ArrayList<>());
            for (int k = 0; k < 10; k++) {
                int start = r.nextInt(text.length() - 1);
                int end = Math.min(text.length(), start + 1 + r.nextInt(40));
                String sel = text.substring(start, end);
                if (sel.isBlank() || sel.startsWith("\r") || sel.startsWith("\n")
                        || sel.endsWith("\r") || sel.endsWith("\n")) continue; // generateRegex trims these
                String regex = RegexGenerator.generateRegex(text, sel, start);
                checked++;
                if (regex.isEmpty()) { empty++; continue; }
                if (!capturesExactly(regex, text, start, sel) && failures.size() < 10) {
                    failures.add("sel=" + sel.replace("\r", "\\r").replace("\n", "\\n") + " @" + start + " regex=" + regex);
                }
            }
        }
        System.out.println("Auto-Regex property: " + checked + " arbitrary selections, " + empty + " gave no regex");
        assertTrue(failures.isEmpty(), "regexes that capture something else:\n" + String.join("\n", failures));
        assertTrue(empty < checked / 50, "too many selections produced no regex: " + empty + "/" + checked);
    }

    @Test
    void largeResponseStaysInteractive() {
        StringBuilder sb = new StringBuilder("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n\r\n<html><body>\n");
        Random r = new Random(SEED + 2);
        while (sb.length() < 1_000_000) {
            sb.append("<input type=\"hidden\" name=\"f").append(r.nextInt(50)).append("\" value=\"")
              .append(token(r, ALNUM, 8, 32)).append("\">\n<td>").append(token(r, ALNUM, 3, 9)).append("</td>\n");
        }
        sb.append("<input type=\"hidden\" name=\"csrf_token\" value=\"FINAL-TOKEN-123\">\n</body></html>");
        String text = sb.toString();
        int start = text.indexOf("FINAL-TOKEN-123");

        RegexGenerator.generateRegex(text, "FINAL-TOKEN-123", start); // warm up
        long t0 = System.nanoTime();
        String regex = RegexGenerator.generateRegex(text, "FINAL-TOKEN-123", start);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("Auto-Regex on " + text.length() / 1024 + " KiB: " + ms + " ms -> " + regex);
        assertTrue(capturesExactly(regex, text, start, "FINAL-TOKEN-123"));
        assertTrue(ms < 2000, "generation took " + ms + " ms");
    }
}
