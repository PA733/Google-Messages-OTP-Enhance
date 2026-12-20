package com.ypemc.messagesotpenhance;

import static org.junit.Assert.*;

import android.content.SharedPreferences;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.Test;

public final class AsiModelTest {
    private static final String EXAMPLE = "otp-language/1\ninline\t验证码\njoin\t为";

    @Test public void notificationRulesFollowOnlyTheSelectedEngine() {
        Map<String, Object> saved = new HashMap<>();
        SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    assertEquals("getString", method.getName());
                    assertEquals(Engines.KEY, args[0]);
                    return saved.getOrDefault(args[0], args[1]);
                });
        String legacyKey = "notifications.v1";
        assertTrue(Engines.affectsSelection(Engines.KEY));
        assertTrue(Engines.affectsSelection(null));
        assertFalse(Engines.affectsSelection(legacyKey));
        assertEquals(Engines.DEFAULT, Engines.selection(prefs));
        saved.put(legacyKey, false);
        assertArrayEquals(AsiModel.patterns(Engines.DEFAULT), AsiModel.patterns(Engines.selection(prefs)));
        String plugin = Engines.external("example/.Plugin", EXAMPLE);
        saved.put(Engines.KEY, plugin);
        assertArrayEquals(AsiModel.patterns(plugin), AsiModel.patterns(Engines.selection(prefs)));
        saved.put(legacyKey, true);
        saved.put(Engines.KEY, Engines.NATIVE);
        assertNull(AsiModel.patterns(Engines.selection(prefs)));
    }

    @Test public void hostSpecificRulesDoNotMutateMessagesRules() {
        String[] before = Languages.patterns();
        String[] suggestions = AsiModel.patterns(Engines.DEFAULT);
        assertArrayEquals(before, Languages.patterns());
        assertTrue(matches(before, "验证码：314-159"));
        for (String text : List.of("验证码：314-159-265", "验证码：314 159 265", "验证码：1234-5678",
                "验证码：123456789", "取件码：314159", "订单号：314159", "发票验证码：314159"))
            assertFalse(text, matches(suggestions, text));
        for (String text : List.of("验证码：314-159", "验证码：314 159", "【演示】您的验证码为314159。", "登入驗證碼：314159",
                "314159 是您的验证码。", "动态密码：314159，5分钟内有效。", "验证码：0123"))
            assertTrue(text, matches(suggestions, text));
    }

    @Test public void useOnlySelectedProfileAndRejectCorruption() {
        String[] plugin = AsiModel.patterns(Engines.external("example/.Plugin", EXAMPLE));
        assertTrue(matches(plugin, "验证码为314159"));
        assertFalse(matches(plugin, "动态密码：314159"));
        assertTrue(matches(plugin, "验证码为314 159"));
        assertNull(AsiModel.patterns(Engines.NATIVE));
        assertNull(AsiModel.patterns(null));
        assertNull(AsiModel.patterns("unknown"));
        assertNull(AsiModel.patterns("external:" + "x".repeat(513) + "\n" + EXAMPLE));
        assertThrows(IllegalArgumentException.class, () ->
                AsiModel.patterns("external:example/.Plugin\n" + EXAMPLE + "\nraw\t.*"));
    }

    @Test public void rejectTruncatedOversizedOrUnverifiedModelBeforeParsing() {
        for (int size : new int[]{0, 4, 512, 144439, 144440, 144441, 512 * 1024 + 1}) {
            byte[] corrupt = new byte[size];
            if (size > 8) System.arraycopy(new byte[]{'T','C','3','A'}, 0, corrupt, 4, 4);
            assertThrows(IOException.class, () ->
                    AsiModel.build(new ByteArrayInputStream(corrupt), Engines.DEFAULT));
        }
    }

    private static boolean matches(String[] rules, String text) {
        return Arrays.stream(rules).anyMatch(rule -> Pattern.compile(rule).matcher(text).find());
    }
}
