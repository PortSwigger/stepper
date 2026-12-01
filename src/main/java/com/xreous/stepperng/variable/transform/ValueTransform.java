package com.xreous.stepperng.variable.transform;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;

/**
 * Built-in transforms applied to a captured value after extraction. Each operates on bytes so a
 * chain can carry binary between steps (e.g. Base64 decode then Hex encode); the chain itself
 * requires the final result to be valid UTF-8, since substitution writes values as UTF-8.
 *
 * <p>The {@link #id()} is the stable serialised form. Never rename an id once released.
 */
public enum ValueTransform {

    BASE64_DECODE("b64d", "Base64 decode") {
        @Override byte[] apply(byte[] in, Set<String> flags) throws TransformException {
            String s = new String(in, StandardCharsets.ISO_8859_1)
                    .replaceAll("\\s", "")
                    .replace('-', '+')
                    .replace('_', '/');
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '=') end--;
            s = s.substring(0, end);
            if (s.length() % 4 == 1) throw new TransformException("not valid Base64 (truncated input)");
            s = s + "=".repeat((4 - s.length() % 4) % 4);
            try {
                return Base64.getDecoder().decode(s);
            } catch (IllegalArgumentException e) {
                throw new TransformException("not valid Base64 (" + e.getMessage() + ")");
            }
        }
    },

    BASE64_ENCODE("b64e", "Base64 encode") {
        @Override byte[] apply(byte[] in, Set<String> flags) {
            return Base64.getEncoder().encode(in);
        }
    },

    BASE64URL_ENCODE("b64ue", "Base64URL encode (no padding)") {
        @Override byte[] apply(byte[] in, Set<String> flags) {
            return Base64.getUrlEncoder().withoutPadding().encode(in);
        }
    },

    URL_DECODE("urld", "URL decode", List.of(TransformOption.PLUS_AS_SPACE)) {
        @Override byte[] apply(byte[] in, Set<String> flags) throws TransformException {
            boolean plusAsSpace = flags.contains(TransformOption.PLUS_AS_SPACE.key());
            ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
            for (int i = 0; i < in.length; i++) {
                byte b = in[i];
                if (b == '%') {
                    int hi = i + 2 < in.length ? Character.digit(in[i + 1], 16) : -1;
                    int lo = i + 2 < in.length ? Character.digit(in[i + 2], 16) : -1;
                    if (hi < 0 || lo < 0) throw new TransformException("malformed percent-escape at offset " + i);
                    out.write((hi << 4) | lo);
                    i += 2;
                } else if (b == '+' && plusAsSpace) {
                    out.write(' ');
                } else {
                    out.write(b);
                }
            }
            return out.toByteArray();
        }
    },

    URL_ENCODE("urle", "URL encode") {
        @Override byte[] apply(byte[] in, Set<String> flags) {
            StringBuilder sb = new StringBuilder(in.length * 3);
            for (byte b : in) {
                int c = b & 0xFF;
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                        || c == '-' || c == '.' || c == '_' || c == '~') {
                    sb.append((char) c);
                } else {
                    sb.append('%').append(HEX_UPPER[c >> 4]).append(HEX_UPPER[c & 0xF]);
                }
            }
            return sb.toString().getBytes(StandardCharsets.US_ASCII);
        }
    },

    JSON_UNESCAPE("jsonu", "JSON/JS string unescape") {
        @Override byte[] apply(byte[] in, Set<String> flags) throws TransformException {
            String s = text(in);
            StringBuilder sb = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c != '\\') { sb.append(c); continue; }
                if (i + 1 >= s.length()) throw new TransformException("trailing backslash");
                char e = s.charAt(++i);
                switch (e) {
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> { sb.append((char) hexValue(s, i + 1, 4)); i += 4; }
                    case 'x' -> { sb.append((char) hexValue(s, i + 1, 2)); i += 2; }
                    // \" \\ \/ \' and JS identity escapes: the escaped character itself.
                    default -> sb.append(e);
                }
            }
            return utf8(sb.toString());
        }
    },

    HTML_DECODE("htmld", "HTML entity decode") {
        @Override byte[] apply(byte[] in, Set<String> flags) throws TransformException {
            String s = text(in);
            StringBuilder sb = new StringBuilder(s.length());
            int i = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                int semi = c == '&' ? s.indexOf(';', i + 1) : -1;
                if (semi < 0 || semi - i > 12) { sb.append(c); i++; continue; }
                String name = s.substring(i + 1, semi);
                String decoded = decodeEntity(name);
                if (decoded == null) { sb.append(c); i++; continue; }
                sb.append(decoded);
                i = semi + 1;
            }
            return utf8(sb.toString());
        }
    },

    HEX_DECODE("hexd", "Hex decode") {
        @Override byte[] apply(byte[] in, Set<String> flags) throws TransformException {
            String s = new String(in, StandardCharsets.ISO_8859_1).replaceAll("[\\s:]", "");
            if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
            if (s.length() % 2 != 0) throw new TransformException("odd number of hex digits");
            byte[] out = new byte[s.length() / 2];
            for (int i = 0; i < out.length; i++) {
                int hi = Character.digit(s.charAt(i * 2), 16);
                int lo = Character.digit(s.charAt(i * 2 + 1), 16);
                if (hi < 0 || lo < 0) throw new TransformException("not a hex digit at offset " + (i * 2));
                out[i] = (byte) ((hi << 4) | lo);
            }
            return out;
        }
    },

    HEX_ENCODE("hexe", "Hex encode") {
        @Override byte[] apply(byte[] in, Set<String> flags) {
            StringBuilder sb = new StringBuilder(in.length * 2);
            for (byte b : in) sb.append(HEX_LOWER[(b >> 4) & 0xF]).append(HEX_LOWER[b & 0xF]);
            return sb.toString().getBytes(StandardCharsets.US_ASCII);
        }
    },

    TRIM("trim", "Trim whitespace") {
        @Override byte[] apply(byte[] in, Set<String> flags) {
            int start = 0, end = in.length;
            while (start < end && isAsciiSpace(in[start])) start++;
            while (end > start && isAsciiSpace(in[end - 1])) end--;
            byte[] out = new byte[end - start];
            System.arraycopy(in, start, out, 0, out.length);
            return out;
        }
    };

    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();
    private static final char[] HEX_LOWER = "0123456789abcdef".toCharArray();

    private final String id;
    private final String label;
    private final List<TransformOption> options;

    ValueTransform(String id, String label) {
        this(id, label, List.of());
    }

    ValueTransform(String id, String label, List<TransformOption> options) {
        this.id = id;
        this.label = label;
        this.options = options;
    }

    abstract byte[] apply(byte[] in, Set<String> flags) throws TransformException;

    public String id() { return id; }

    public String label() { return label; }

    /** Boolean options this transform understands; empty for most. */
    public List<TransformOption> options() { return options; }

    public static ValueTransform fromId(String id) {
        if (id == null) return null;
        for (ValueTransform t : values()) {
            if (t.id.equalsIgnoreCase(id)) return t;
        }
        return null;
    }

    @Override
    public String toString() { return label; }

    // --- helpers ---------------------------------------------------------------------------

    /** Strict UTF-8 decode; fails rather than substituting replacement characters. */
    static String text(byte[] in) throws TransformException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(in))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new TransformException("input is binary, not UTF-8 text");
        }
    }

    /** Strict UTF-8 encode; fails on unpaired surrogates (e.g. from a lone {@code \\uD800}). */
    static byte[] utf8(String s) throws TransformException {
        try {
            ByteBuffer bb = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(s));
            byte[] out = new byte[bb.remaining()];
            bb.get(out);
            return out;
        } catch (CharacterCodingException e) {
            throw new TransformException("result contains an unpaired surrogate");
        }
    }

    private static int hexValue(String s, int from, int len) throws TransformException {
        if (from + len > s.length()) throw new TransformException("truncated escape at offset " + (from - 2));
        int v = 0;
        for (int i = from; i < from + len; i++) {
            int d = Character.digit(s.charAt(i), 16);
            if (d < 0) throw new TransformException("invalid hex in escape at offset " + (from - 2));
            v = (v << 4) | d;
        }
        return v;
    }

    private static String decodeEntity(String name) throws TransformException {
        switch (name) {
            case "amp": return "&";
            case "lt": return "<";
            case "gt": return ">";
            case "quot": return "\"";
            case "apos": return "'";
            default: break;
        }
        if (name.length() < 2 || name.charAt(0) != '#') return null;
        boolean hex = name.charAt(1) == 'x' || name.charAt(1) == 'X';
        String digits = name.substring(hex ? 2 : 1);
        if (digits.isEmpty()) return null;
        int cp;
        try {
            cp = Integer.parseInt(digits, hex ? 16 : 10);
        } catch (NumberFormatException e) {
            return null;
        }
        if (!Character.isValidCodePoint(cp) || (cp >= 0xD800 && cp <= 0xDFFF)) {
            throw new TransformException("invalid character reference &" + name + ";");
        }
        return new String(Character.toChars(cp));
    }

    private static boolean isAsciiSpace(byte b) {
        return b == ' ' || b == '\t' || b == '\n' || b == '\r' || b == '\f' || b == 0x0B;
    }
}
