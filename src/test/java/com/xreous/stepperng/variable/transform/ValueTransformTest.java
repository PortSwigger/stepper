package com.xreous.stepperng.variable.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ValueTransformTest {

    private static String run(String in, TransformStep... steps) {
        TransformChain.Result r = TransformChain.of(steps).apply(in);
        assertTrue(r.ok(), () -> "expected success, got: " + r.error());
        return r.value();
    }

    private static String fail(String in, TransformStep... steps) {
        TransformChain.Result r = TransformChain.of(steps).apply(in);
        assertFalse(r.ok(), () -> "expected failure, got: " + r.value());
        assertNull(r.value());
        return r.error();
    }

    private static TransformStep s(ValueTransform t, TransformOption... o) {
        return new TransformStep(t, o);
    }

    @Test
    void base64DecodeStandardAndUrlSafe() {
        // "subjects?_d" encodes to "c3ViamVjdHM/X2Q=" (std) / "c3ViamVjdHM_X2Q" (url-safe, unpadded)
        assertEquals("subjects?_d", run("c3ViamVjdHM/X2Q=", s(ValueTransform.BASE64_DECODE)));
        assertEquals("subjects?_d", run("c3ViamVjdHM_X2Q", s(ValueTransform.BASE64_DECODE)));
        assertEquals("subjects?_d", run("c3ViamVjdHM_X2Q=", s(ValueTransform.BASE64_DECODE)));
    }

    @Test
    void base64DecodeIsPaddingAndWhitespaceTolerant() {
        assertEquals("a", run("YQ", s(ValueTransform.BASE64_DECODE)));
        assertEquals("a", run("YQ==", s(ValueTransform.BASE64_DECODE)));
        assertEquals("a", run("YQ=", s(ValueTransform.BASE64_DECODE)));
        assertEquals("hello world", run("aGVsbG8g\r\nd29ybGQ=", s(ValueTransform.BASE64_DECODE)));
        assertEquals("", run("", s(ValueTransform.BASE64_DECODE)));
    }

    @Test
    void base64DecodeRejectsGarbage() {
        assertTrue(fail("Y", s(ValueTransform.BASE64_DECODE)).contains("Base64"));
        assertTrue(fail("ab!d", s(ValueTransform.BASE64_DECODE)).contains("Base64"));
    }

    @Test
    void base64DecodeOfBinaryFailsUnlessReencoded() {
        // 0xff 0xfe 0x00 is not UTF-8
        String err = fail("//4A", s(ValueTransform.BASE64_DECODE));
        assertTrue(err.contains("binary"), err);
        assertEquals("fffe00", run("//4A", s(ValueTransform.BASE64_DECODE), s(ValueTransform.HEX_ENCODE)));
    }

    @Test
    void base64Encode() {
        assertEquals("c3ViamVjdHM/X2Q=", run("subjects?_d", s(ValueTransform.BASE64_ENCODE)));
        assertEquals("c3ViamVjdHM_X2Q", run("subjects?_d", s(ValueTransform.BASE64URL_ENCODE)));
        assertEquals("w6k=", run("é", s(ValueTransform.BASE64_ENCODE)));
    }

    @Test
    void urlDecodeKeepsPlusByDefault() {
        assertEquals("a+b c/=", run("a+b%20c%2F%3d", s(ValueTransform.URL_DECODE)));
    }

    @Test
    void urlDecodePlusAsSpaceToggle() {
        assertEquals("a b c", run("a+b%20c", s(ValueTransform.URL_DECODE, TransformOption.PLUS_AS_SPACE)));
        // encoded plus is still a plus
        assertEquals("a+b", run("a%2Bb", s(ValueTransform.URL_DECODE, TransformOption.PLUS_AS_SPACE)));
    }

    @Test
    void urlDecodeUtf8AndMalformed() {
        assertEquals("é", run("%C3%A9", s(ValueTransform.URL_DECODE)));
        assertTrue(fail("100%", s(ValueTransform.URL_DECODE)).contains("percent"));
        assertTrue(fail("%zz", s(ValueTransform.URL_DECODE)).contains("percent"));
        assertTrue(fail("%4", s(ValueTransform.URL_DECODE)).contains("percent"));
    }

    @Test
    void urlEncodeIsComponentEncoding() {
        assertEquals("a%2Bb%20c%2F%3D%26~._-", run("a+b c/=&~._-", s(ValueTransform.URL_ENCODE)));
        assertEquals("%C3%A9", run("é", s(ValueTransform.URL_ENCODE)));
    }

    @Test
    void urlDecodeThenBase64Decode() {
        // base64 "Pz8+Pw==" ("??>?") in a query string
        assertEquals("??>?", run("Pz8%2BPw%3D%3D", s(ValueTransform.URL_DECODE), s(ValueTransform.BASE64_DECODE)));
    }

    @Test
    void jsonUnescape() {
        assertEquals("a/b\"c\\d\n", run("a\\/b\\\"c\\\\d\\n", s(ValueTransform.JSON_UNESCAPE)));
        assertEquals("+é", run("\\u002b\\u00E9", s(ValueTransform.JSON_UNESCAPE)));
        assertEquals("😀", run("\\uD83D\\uDE00", s(ValueTransform.JSON_UNESCAPE)));
        assertEquals("/", run("\\x2f", s(ValueTransform.JSON_UNESCAPE)));
        assertNotNull(fail("abc\\", s(ValueTransform.JSON_UNESCAPE)));
        assertNotNull(fail("\\u12", s(ValueTransform.JSON_UNESCAPE)));
        assertNotNull(fail("\\uD83D", s(ValueTransform.JSON_UNESCAPE)));
    }

    @Test
    void htmlDecode() {
        assertEquals("a+b&c<d>\"'", run("a&#x2B;b&amp;c&lt;d&gt;&quot;&#39;", s(ValueTransform.HTML_DECODE)));
        assertEquals("&nbsp; & x", run("&nbsp; & x", s(ValueTransform.HTML_DECODE)));
        assertEquals("😀", run("&#128512;", s(ValueTransform.HTML_DECODE)));
        assertNotNull(fail("&#xD800;", s(ValueTransform.HTML_DECODE)));
    }

    @Test
    void hex() {
        assertEquals("hi", run("6869", s(ValueTransform.HEX_DECODE)));
        assertEquals("hi", run("0x68 69", s(ValueTransform.HEX_DECODE)));
        assertEquals("hi", run("68:69", s(ValueTransform.HEX_DECODE)));
        assertEquals("6869", run("hi", s(ValueTransform.HEX_ENCODE)));
        assertNotNull(fail("686", s(ValueTransform.HEX_DECODE)));
        assertNotNull(fail("6g", s(ValueTransform.HEX_DECODE)));
    }

    @Test
    void trim() {
        assertEquals("tok en", run(" \t tok en\r\n", s(ValueTransform.TRIM)));
    }

    @Test
    void emptyChainAndNullAreIdentity() {
        assertEquals("x", TransformChain.EMPTY.apply("x").value());
        assertTrue(TransformChain.EMPTY.apply(null).ok());
        assertNull(TransformChain.of(s(ValueTransform.BASE64_DECODE)).apply(null).value());
    }

    @Test
    void failureReportsStepNumberAndLabel() {
        TransformChain.Result r = TransformChain.of(s(ValueTransform.URL_DECODE), s(ValueTransform.BASE64_DECODE)).apply("%%%");
        assertEquals(0, r.failedStep());
        assertTrue(r.error().startsWith("Step 1 (URL decode)"), r.error());
    }

    @Test
    void unknownTransformFailsVisibly() {
        TransformChain chain = TransformChain.of(new TransformStep("rot13", java.util.Set.of()));
        TransformChain.Result r = chain.apply("abc");
        assertFalse(r.ok());
        assertTrue(r.error().contains("rot13"), r.error());
        assertEquals("Unknown (rot13)", chain.describe());
    }

    @Test
    void traceRecordsEachStep() {
        TransformChain.Result r = TransformChain.of(s(ValueTransform.URL_DECODE), s(ValueTransform.BASE64_DECODE))
                .trace("YWI%3D");
        assertEquals(java.util.List.of("YWI=", "ab"), r.trace());
    }

    @Test
    void describe() {
        assertEquals("URL decode (+ as space) → Base64 decode",
                TransformChain.of(s(ValueTransform.URL_DECODE, TransformOption.PLUS_AS_SPACE),
                        s(ValueTransform.BASE64_DECODE)).describe());
        assertEquals("", TransformChain.EMPTY.describe());
    }

    @Test
    void idsAreStable() {
        // Serialised form; changing any of these breaks existing exports.
        assertEquals("b64d", ValueTransform.BASE64_DECODE.id());
        assertEquals("b64e", ValueTransform.BASE64_ENCODE.id());
        assertEquals("b64ue", ValueTransform.BASE64URL_ENCODE.id());
        assertEquals("urld", ValueTransform.URL_DECODE.id());
        assertEquals("urle", ValueTransform.URL_ENCODE.id());
        assertEquals("jsonu", ValueTransform.JSON_UNESCAPE.id());
        assertEquals("htmld", ValueTransform.HTML_DECODE.id());
        assertEquals("hexd", ValueTransform.HEX_DECODE.id());
        assertEquals("hexe", ValueTransform.HEX_ENCODE.id());
        assertEquals("trim", ValueTransform.TRIM.id());
        assertEquals("plusAsSpace", TransformOption.PLUS_AS_SPACE.key());
    }
}
