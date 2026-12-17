package com.xreous.stepperng.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reliability corpus for Auto-Regex. Each case is a realistic message, the text the operator
 * highlights, and a "next response" in which the value (and usually some neighbouring noise) has
 * changed. A generated regex must:
 * <ol>
 *   <li>capture exactly the highlighted occurrence in the original (not an earlier lookalike), and</li>
 *   <li>capture the new value from the next response.</li>
 * </ol>
 * Some cases also list unrelated messages the regex must not match at all: published variables
 * and {@code $DVAR}s run against every proxied response, so a generic anchor like {@code r=} picks
 * up values from other pages. Regexes run the way {@code RegexVariable} runs them: DOTALL, first
 * match, group 1.
 */
class RegexGeneratorCorpusTest {

    private record Case(String name, String original, String selected, int occurrence,
                        String next, String expectedNext, List<String> unrelated) {}

    private static final List<Case> CASES = new ArrayList<>();

    private static void add(String name, String original, String selected, String next, String expectedNext) {
        CASES.add(new Case(name, original, selected, 0, next, expectedNext, List.of()));
    }

    private static void addNth(String name, String original, String selected, int occurrence, String next, String expectedNext) {
        CASES.add(new Case(name, original, selected, occurrence, next, expectedNext, List.of()));
    }

    /** As {@link #add}, plus messages from elsewhere in the traffic that must not match. */
    private static void addScoped(String name, String original, String selected, String next, String expectedNext,
                                  String... unrelated) {
        CASES.add(new Case(name, original, selected, 0, next, expectedNext, List.of(unrelated)));
    }

    /** Ordinary traffic full of short, common parameter names. */
    private static final String[] NOISE = {
            "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n\r\n<a href=\"/search?q=shoes&r=abc123&l=en\">next</a>"
                    + "<a href=\"/p#t=xyz&ty=1\">x</a>",
            "GET /dashboard?r=1&l=2 HTTP/1.1\r\nHost: example.com\r\nReferer: https://example.com/?r=99&ty=QQ==\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{\"next\":\"/items?page=2&r=zz\",\"l\":\"S0\"}",
            "POST /track HTTP/1.1\r\nContent-Type: application/x-www-form-urlencoded\r\n\r\nev=click&r=home&k=v",
    };

    private static final String H = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 512\r\n\r\n";
    private static final String HJ = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n";

    static {
        add("hidden csrf input after another hidden input",
                H + "<form><input type=\"hidden\" name=\"return\" value=\"/home\">\n"
                        + "<input type=\"hidden\" name=\"csrf_token\" value=\"a1b2c3d4\">\n<input name=\"user\" value=\"\"></form>",
                "a1b2c3d4",
                H + "<form><input type=\"hidden\" name=\"return\" value=\"/dashboard\">\n"
                        + "<input type=\"hidden\" name=\"csrf_token\" value=\"ZZ-99_x\">\n<input name=\"user\" value=\"\"></form>",
                "ZZ-99_x");

        add("ASP.NET EVENTVALIDATION after VIEWSTATE",
                H + "<input type=\"hidden\" name=\"__VIEWSTATE\" id=\"__VIEWSTATE\" value=\"/wEPDwUKLTE2\" />\r\n"
                        + "<input type=\"hidden\" name=\"__EVENTVALIDATION\" id=\"__EVENTVALIDATION\" value=\"/wEdAAO+abc==\" />",
                "/wEdAAO+abc==",
                H + "<input type=\"hidden\" name=\"__VIEWSTATE\" id=\"__VIEWSTATE\" value=\"/wEPDwUKOTk5\" />\r\n"
                        + "<input type=\"hidden\" name=\"__EVENTVALIDATION\" id=\"__EVENTVALIDATION\" value=\"/wEdXYZ/q+r==\" />",
                "/wEdXYZ/q+r==");

        add("meta csrf-token after viewport meta",
                H + "<head><meta name=\"viewport\" content=\"width=device-width\">\n<meta name=\"csrf-token\" content=\"Tk9QRQ\"></head>",
                "Tk9QRQ",
                H + "<head><meta name=\"viewport\" content=\"width=device-width\">\n<meta name=\"csrf-token\" content=\"bmV3LXRva2Vu\"></head>",
                "bmV3LXRva2Vu");

        add("value attribute before name attribute",
                H + "<input value=\"first\" name=\"a\"><input value=\"s3cr3t\" name=\"nonce\">",
                "s3cr3t",
                H + "<input value=\"other\" name=\"a\"><input value=\"n3w\" name=\"nonce\">",
                "n3w");

        add("single-quoted attribute",
                H + "<input type='hidden' name='x' value='1'><input type='hidden' name='token' value='abc'>",
                "abc",
                H + "<input type='hidden' name='x' value='2'><input type='hidden' name='token' value='defgh'>",
                "defgh");

        add("JSON nested token",
                HJ + "{\"user\":{\"id\":1},\"auth\":{\"access_token\":\"eyJ.a.b\",\"expires_in\":3600}}",
                "eyJ.a.b",
                HJ + "{\"user\":{\"id\":2},\"auth\":{\"access_token\":\"eyJ.c.d.e\",\"expires_in\":7200}}",
                "eyJ.c.d.e");

        add("JSON value inside array element",
                HJ + "{\"data\":[{\"type\":\"session\",\"token\":\"t-123\"}]}",
                "t-123",
                HJ + "{\"data\":[{\"type\":\"session\",\"token\":\"t-98765\"}]}",
                "t-98765");

        add("JSON pretty printed",
                HJ + "{\n  \"refresh\": \"r1\",\n  \"access\": \"a1\"\n}",
                "a1",
                HJ + "{\n  \"refresh\": \"r22\",\n  \"access\": \"a22\"\n}",
                "a22");

        add("OAuth code in Location header",
                "HTTP/1.1 302 Found\r\nLocation: https://app.example/cb?code=AbC123&state=xyz\r\n\r\n",
                "AbC123",
                "HTTP/1.1 302 Found\r\nLocation: https://app.example/cb?code=Q9-z_8&state=other\r\n\r\n",
                "Q9-z_8");

        add("query parameter last in Location header",
                "HTTP/1.1 302 Found\r\nLocation: /next?step=2&ticket=ST-1-abc\r\n\r\n",
                "ST-1-abc",
                "HTTP/1.1 302 Found\r\nLocation: /next?step=3&ticket=ST-22-xyzw\r\n\r\n",
                "ST-22-xyzw");

        add("Set-Cookie session",
                "HTTP/1.1 200 OK\r\nSet-Cookie: lang=en; Path=/\r\nSet-Cookie: SESSIONID=abc123; HttpOnly\r\n\r\n",
                "abc123",
                "HTTP/1.1 200 OK\r\nSet-Cookie: lang=fr; Path=/\r\nSet-Cookie: SESSIONID=Zz9; HttpOnly\r\n\r\n",
                "Zz9");

        add("bearer token in request header",
                "GET /api HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer eyJhbGciOi.payload.sig\r\n\r\n",
                "eyJhbGciOi.payload.sig",
                "GET /api HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer eyJnew.p2.s2\r\n\r\n",
                "eyJnew.p2.s2");

        add("custom header value",
                "HTTP/1.1 200 OK\r\nX-Request-Id: 1\r\nX-CSRF-Token: 6f1e2d\r\n\r\n",
                "6f1e2d",
                "HTTP/1.1 200 OK\r\nX-Request-Id: 2\r\nX-CSRF-Token: 0a0b0c0d\r\n\r\n",
                "0a0b0c0d");

        add("JS variable assignment",
                H + "<script>var cfg = 1;\nwindow.__TOKEN__ = \"js-tok-1\";\n</script>",
                "js-tok-1",
                H + "<script>var cfg = 2;\nwindow.__TOKEN__ = \"js-tok-22\";\n</script>",
                "js-tok-22");

        add("form-encoded body parameter",
                "POST /login HTTP/1.1\r\nContent-Type: application/x-www-form-urlencoded\r\n\r\nuser=bob&token=xyz&remember=1",
                "xyz",
                "POST /login HTTP/1.1\r\nContent-Type: application/x-www-form-urlencoded\r\n\r\nuser=al&token=uvw987&remember=0",
                "uvw987");

        add("XML element text",
                "HTTP/1.1 200 OK\r\n\r\n<resp><status>ok</status><sessionKey>K-1</sessionKey></resp>",
                "K-1",
                "HTTP/1.1 200 OK\r\n\r\n<resp><status>ok</status><sessionKey>K-2000</sessionKey></resp>",
                "K-2000");

        add("SAML-ish attribute on element",
                "HTTP/1.1 200 OK\r\n\r\n<samlp:Response ID=\"_r1\" InResponseTo=\"_q1\"><saml:Assertion ID=\"_a123\">",
                "_a123",
                "HTTP/1.1 200 OK\r\n\r\n<samlp:Response ID=\"_r2\" InResponseTo=\"_q2\"><saml:Assertion ID=\"_a99999\">",
                "_a99999");

        add("whole plain-text body",
                "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 12\r\n\r\ntok-abcdefgh",
                "tok-abcdefgh",
                "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 7\r\n\r\ntok-xyz",
                "tok-xyz");

        add("value with regex metacharacters",
                "HTTP/1.1 200 OK\r\n\r\nsig=a+b/c==;next=1",
                "a+b/c==",
                "HTTP/1.1 200 OK\r\n\r\nsig=zz*(q)?+==;next=2",
                "zz*(q)?+==");

        add("table cell after a same-tag cell",
                H + "<tr><th>Key</th><td>Name</td><td>api-key-1</td></tr>",
                "api-key-1",
                H + "<tr><th>Key</th><td>Name</td><td>api-key-22</td></tr>",
                "api-key-22");

        addNth("second of two identical-key JSON objects (selected by position)",
                HJ + "{\"a\":{\"token\":\"x1\"},\"b\":{\"token\":\"y2\"}}",
                "y2", 0,
                HJ + "{\"a\":{\"token\":\"x9\"},\"b\":{\"token\":\"y88\"}}",
                "y88");

        String loc = "HTTP/1.1 302 Found\r\nServer: x\r\nLocation: https://example.com?#t=eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxIn0.c2ln"
                + "&l=Q900417K&ty=SURQTE9HSU4=&r=MGYzYzlhMjEtNWI3ZS00ZDJhLTljMTEtN2U1ZDNiMmExZjAw\r\nContent-Length: 0\r\n\r\n";
        String locNext = "HTTP/1.1 302 Found\r\nServer: x\r\nLocation: https://example.com?#t=eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIyIn0.ZGlm"
                + "&l=Q123456Z&ty=T1RQ&r=YTFiMmMzZDQtMDAwMC00ZmZm\r\nContent-Length: 0\r\n\r\n";
        addScoped("short param in Location fragment (r)", loc,
                "MGYzYzlhMjEtNWI3ZS00ZDJhLTljMTEtN2U1ZDNiMmExZjAw", locNext, "YTFiMmMzZDQtMDAwMC00ZmZm", NOISE);
        addScoped("short param in Location fragment (ty, base64 padding)", loc, "SURQTE9HSU4=", locNext, "T1RQ", NOISE);
        addScoped("first param after fragment marker (t)", loc,
                "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxIn0.c2ln", locNext, "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIyIn0.ZGlm", NOISE);

        addScoped("short param on the request line",
                "GET /oauth/authorize?client_id=app&r=st-123 HTTP/1.1\r\nHost: idp\r\n\r\n", "st-123",
                "GET /oauth/authorize?client_id=app&r=st-98765 HTTP/1.1\r\nHost: idp\r\n\r\n", "st-98765", NOISE);

        addScoped("short param in a body link",
                H + "<a href=\"/home\">home</a> <a href=\"/account/reset?u=7&k=RsT-77\">reset</a>", "RsT-77",
                H + "<a href=\"/home\">home</a> <a href=\"/account/reset?u=8&k=XyZ-123456\">reset</a>", "XyZ-123456", NOISE);

        add("non-ASCII text before the selection",
                HJ + "{\"greeting\":\"héllo wörld ✓\",\"csrf\":\"c-1\"}",
                "c-1",
                HJ + "{\"greeting\":\"grüß dich ✓✓\",\"csrf\":\"c-777\"}",
                "c-777");
    }

    private static String capture(String regex, String text) {
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
        if (!m.find()) return null;
        return m.groupCount() >= 1 ? m.group(1) : m.group();
    }

    private static int captureStart(String regex, String text) {
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
        if (!m.find()) return -1;
        return m.groupCount() >= 1 ? m.start(1) : m.start();
    }

    private static int nthIndexOf(String text, String needle, int n) {
        int idx = -1;
        for (int i = 0; i <= n; i++) {
            idx = text.indexOf(needle, idx + 1);
            if (idx < 0) return -1;
        }
        return idx;
    }

    @Test
    void corpus() {
        List<String> failures = new ArrayList<>();
        int exact = 0, generalises = 0;
        for (Case c : CASES) {
            int start = nthIndexOf(c.original, c.selected, c.occurrence);
            assertTrue(start >= 0, c.name + ": selection not in text");
            String regex = RegexGenerator.generateRegex(c.original, c.selected, start);
            boolean okExact = !regex.isEmpty() && c.selected.equals(capture(regex, c.original))
                    && captureStart(regex, c.original) == start;
            boolean okNext = !regex.isEmpty() && c.expectedNext.equals(capture(regex, c.next));
            if (Boolean.getBoolean("stepper.printRegexes")) System.out.printf("  %-55s %s%n", c.name, regex);
            if (okExact) exact++;
            if (okNext) generalises++;
            boolean okScoped = true;
            for (String u : c.unrelated) {
                if (!regex.isEmpty() && Pattern.compile(regex, Pattern.DOTALL).matcher(u).find()) okScoped = false;
            }
            if (!okExact || !okNext || !okScoped) {
                failures.add(String.format("%-55s exact=%-5s next=%-5s scoped=%-5s regex=%s got=%s / %s",
                        c.name, okExact, okNext, okScoped, regex,
                        regex.isEmpty() ? "-" : capture(regex, c.original),
                        regex.isEmpty() ? "-" : capture(regex, c.next)));
            }
        }
        System.out.printf("Auto-Regex corpus: %d cases, exact on original %d, generalises %d%n",
                CASES.size(), exact, generalises);
        failures.forEach(f -> System.out.println("  FAIL " + f));
        assertTrue(failures.isEmpty(), failures.size() + " corpus cases failed:\n" + String.join("\n", failures));
    }
}
