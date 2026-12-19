// SPDX-License-Identifier: AGPL-3.0-only
package com.ypemc.messagesotpenhance.otphelper;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import static org.junit.Assert.*;

public final class ProfileContractTest {
    private static final Path SOURCE = Path.of("src/main");
    private static final Path FILE = SOURCE.resolve("res/raw/otphelper.txt");
    private static final Pattern LITERAL =
            Pattern.compile("[\\p{L}\\p{M}][\\p{L}\\p{M}\\p{Nd} ’'־-]{0,47}");
    private static final Set<String> KEYS =
            Set.of("word", "inline", "join", "reverse", "ignore", "currency");

    @Test public void conformsToLanguageProtocolOne() throws Exception {
        String raw = Files.readString(FILE, StandardCharsets.UTF_8);
        assertFalse("Keep LF line endings", raw.contains("\r"));
        String contents = raw.trim();
        assertTrue(contents.length() <= 8192);
        String[] lines = contents.split("\n", -1);
        assertTrue(lines.length >= 2 && lines.length <= 129);
        assertEquals("otp-language/1", lines[0]);
        Set<String> types = new HashSet<>(), seen = new HashSet<>();
        for (int i = 1; i < lines.length; i++) {
            String[] pair = lines[i].split("\t", -1);
            assertEquals(lines[i], 2, pair.length);
            String key = pair[0], label = pair[1];
            assertTrue(key, KEYS.contains(key));
            types.add(key);
            assertTrue(label, LITERAL.matcher(label).matches());
            assertEquals(label, label.trim());
            if (key.equals("inline") || key.equals("word")) assertTrue(label, label.length() >= 2);
            assertTrue(lines[i], seen.add(lines[i].toLowerCase(Locale.ROOT)));
        }
        assertEquals(KEYS, types);
    }

    @Test public void includesDistinctiveTermsAndBothWordOrders() throws Exception {
        List<String> rows = Files.readAllLines(FILE);
        for (String row : List.of("word\tvahvistuskoodi", "word\tkertakäyttökoodisi",
                "word\tkod autoryzacji", "word\tkod weryfikacyjny", "word\tکد تایید",
                "word\tرمز پویا", "word\tקוד האימות", "inline\t验证码", "inline\t驗證碼",
                "join\t为", "join\t為", "reverse\t是您的登录", "reverse\ton")) {
            assertTrue(row, rows.contains(row));
        }
    }

    @Test public void excludesInvoiceAndDiscountLabels() throws Exception {
        List<String> rows = Files.readAllLines(FILE);
        for (String phrase : List.of("发票验证码", "發票驗證碼", "discount code", "تخفیف"))
            assertTrue(phrase, rows.contains("ignore\t" + phrase));
        for (String unit : List.of("USD", "EUR", "GBP"))
            assertTrue(unit, rows.contains("currency\t" + unit));
        assertFalse(rows.contains("word\tcode"));
        assertFalse(rows.contains("inline\t码"));
    }

    @Test public void exposesOnlyThePublicRuleService() throws Exception {
        var doc = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(SOURCE.resolve("AndroidManifest.xml").toFile());
        for (String tag : List.of("uses-permission", "uses-permission-sdk-23", "activity",
                "activity-alias", "receiver", "provider")) {
            assertEquals(tag, 0, doc.getElementsByTagName(tag).getLength());
        }
        assertEquals(1, doc.getElementsByTagName("service").getLength());
        var service = (org.w3c.dom.Element) doc.getElementsByTagName("service").item(0);
        assertEquals("true", service.getAttribute("android:exported"));
        assertEquals(".RulesService", service.getAttribute("android:name"));
        assertEquals(1, service.getElementsByTagName("action").getLength());
        var action = (org.w3c.dom.Element) service.getElementsByTagName("action").item(0);
        assertEquals("com.ypemc.messagesotpenhance.action.LANGUAGE_RULES",
                action.getAttribute("android:name"));
    }
}
