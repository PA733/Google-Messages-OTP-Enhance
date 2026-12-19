package com.ypemc.messagesotpenhance;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Wire format for an external language engine. A plugin can supply vocabulary
 * and sequence hints, never executable expressions, paths or classes.
 */
final class PluginRules {
    static final String ACTION = "com.ypemc.messagesotpenhance.action.LANGUAGE_RULES";
    static final int VERSION = 1;
    static final int REQUEST = 1, REPLY = 2;
    static final String EXTRA = "profile";
    static final int MAX_CHARS = 8192;
    private static final Pattern LITERAL =
            Pattern.compile("[\\p{L}\\p{M}][\\p{L}\\p{M}\\p{Nd} ’'־-]{0,47}");
    private static final String WS = Languages.SPACE;

    private final List<String> words = new ArrayList<>();
    private final List<String> inline = new ArrayList<>();
    private final List<String> joins = new ArrayList<>();
    private final List<String> reverse = new ArrayList<>();
    private final List<String> skip = new ArrayList<>();
    private final List<String> currencies = new ArrayList<>();

    PluginRules(String text) {
        if (text == null || text.length() > MAX_CHARS) throw invalid();
        String[] lines = text.split("\n", -1);
        if (lines.length < 2 || lines.length > 129 || !"otp-language/1".equals(lines[0]))
            throw invalid();
        for (String line : Arrays.copyOfRange(lines, 1, lines.length)) {
            int tab = line.indexOf('\t');
            if (tab < 1) throw invalid();
            String literal = line.substring(tab + 1);
            if (!LITERAL.matcher(literal).matches() || !literal.trim().equals(literal)) throw invalid();
            List<String> target = switch (line.substring(0, tab)) {
                case "word" -> words;
                case "inline" -> inline;
                case "join" -> joins;
                case "reverse" -> reverse;
                case "ignore" -> skip;
                case "currency" -> currencies;
                default -> throw invalid();
            };
            if ((target == words || target == inline) && literal.length() < 2) throw invalid();
            target.add(Pattern.quote(literal));
        }
        if (words.isEmpty() && inline.isEmpty()) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Incompatible language pack");
    }

    private static String alternatives(List<String> list) {
        return "(?:" + String.join("|", list) + ")";
    }

    String[] patterns() {
        List<String> anchors = new ArrayList<>();
        if (!words.isEmpty())
            anchors.add("(?<![\\p{L}\\p{M}\\p{Nd}_])" + alternatives(words) + "(?![\\p{L}\\p{M}_])");
        if (!inline.isEmpty()) anchors.add(alternatives(inline));
        String label = "(?iu)(?<![/=?&])" + alternatives(anchors);
        String link = joins.isEmpty() ? "" : alternatives(joins) + "?" + WS;
        String nonCurrency = currencies.isEmpty() ? "" : "(?!" + WS + alternatives(currencies) + ")";
        String ahead = label + Languages.LABEL_END + link + Languages.VALUE + nonCurrency;
        // Only quote literal expressions. All quantifiers and capture structure are local.
        List<String> result = new ArrayList<>();
        result.add(ahead);
        if (!reverse.isEmpty()) {
            result.add("(?iu)" + Languages.BEFORE + Languages.NUMBER + Languages.CLOSE + WS
                    + alternatives(reverse) + WS + label);
        }
        if (!skip.isEmpty()) {
            // Check once from the start, not once per character. Limit the inspected text.
            String guard = "(?isu)\\A(?!.{0,2048}" + alternatives(skip) + ").{0,2048}?";
            result.replaceAll(s -> guard + s);
        }
        return result.toArray(new String[0]);
    }
}
