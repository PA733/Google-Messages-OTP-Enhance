package com.ypemc.messagesotpenhance;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

@RunWith(Parameterized.class)
public class LanguagesTest {
    private static final List<Pattern> EXPRESSIONS = new ArrayList<>();
    static {
        for (String s : Languages.patterns()) {
            EXPRESSIONS.add(Pattern.compile(s, Pattern.UNICODE_CASE));
        }
    }

    @Parameterized.Parameters(name="{index}: {0}")
    public static List<String[]> data() throws IOException {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                LanguagesTest.class.getResourceAsStream("/languages.tsv"), StandardCharsets.UTF_8))) {
            for (String s; (s = in.readLine()) != null; ) {
                if (!s.isEmpty() && !s.startsWith("#")) rows.add(s.split("\t", 3));
            }
        }
        return rows;
    }

    private final String expected;
    private final String sample;

    public LanguagesTest(String language, String expected, String sample) {
        this.expected = expected;
        this.sample = sample;
    }

    @Test public void extensionHasExpectedEffect() {
        for (Pattern p : EXPRESSIONS) {
            Matcher m = p.matcher(sample);
            if (m.find()) {
                assertEquals(sample, expected, m.group(1).replaceAll("[\\s_-]", ""));
                return;
            }
        }
        assertEquals(sample, "-", expected);
    }
}
