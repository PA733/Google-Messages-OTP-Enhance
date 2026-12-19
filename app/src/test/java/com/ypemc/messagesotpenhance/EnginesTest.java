package com.ypemc.messagesotpenhance;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

public class EnginesTest {
    private static final byte[] SEED = {10,7,10,3,'(','x',')',16,1};
    private static final String EXAMPLE = "otp-language/1\nword\tExample passphrase\njoin\tis";

    @Test public void liveSwitchNeverMutatesHostOrAccumulatesRules() {
        Engines routes = new Engines();
        routes.select(null);
        byte[] stock = SEED.clone();
        byte[] first = routes.apply(stock);
        assertNotSame(stock, first);
        assertSame(first, routes.apply(first));
        assertSame(first, routes.apply(stock.clone()));
        assertTrue(new String(first, StandardCharsets.UTF_8).contains("验证码"));
        assertArrayEquals(SEED, Arrays.copyOfRange(first, first.length - stock.length, first.length));
        routes.select(Engines.NATIVE);
        assertSame(stock, routes.apply(stock));
        String other = Engines.external("pkg/.Example", EXAMPLE);
        routes.select(other);
        assertEquals("pkg/.Example", Engines.component(other));
        String changed = new String(routes.apply(stock), StandardCharsets.UTF_8);
        assertTrue(changed.contains("Example passphrase"));
        assertFalse(changed.contains("验证码"));
        routes.select(Engines.DEFAULT);
        assertArrayEquals(first, routes.apply(stock));
        assertArrayEquals(SEED, stock);
    }

    @Test public void preserveUpdates() {
        GrammarExtension extension = new GrammarExtension();
        byte[] other = SEED.clone();
        byte[] a = extension.extend(other);
        other[5] = 'y';
        byte[] b = extension.extend(other);
        assertNotSame(a, b);
        assertArrayEquals(other, Arrays.copyOfRange(b,b.length-other.length,b.length));
        assertArrayEquals(SEED, Arrays.copyOfRange(a,a.length-SEED.length,a.length));
        byte[] withValidator = {10,10,10,3,'(','x',')',16,1,34,1,'x'};
        assertNotSame(withValidator, extension.extend(withValidator));
    }

    @Test public void nullDisabledUnknownOrTruncatedConfigStaysIntact() {
        GrammarExtension extension = new GrammarExtension();
        assertNull(extension.extend(null));
        for (int n = 0; n < SEED.length; n++) {
            byte[] partial = Arrays.copyOf(SEED,n);
            assertSame(partial,extension.extend(partial));
        }
        for (byte[] data : new byte[][] {new byte[300000], {10,1,10}, {8,0}, {10,0},
                {10,7,10,3,1,2,3,16,0}, {10,7,10,3,1,2,3,32,1}, {10,-1,-1,-1,0}}) {
            assertSame(data, extension.extend(data));
        }
        Random r = new Random(473);
        for (int i=0;i<4096;i++) {
            byte[] random = new byte[r.nextInt(128)];
            r.nextBytes(random);
            assertSame(random,extension.extend(random));
        }
    }

    @Test public void rejectsUnexpectedPluginInput() {
        for (String data : new String[]{"", "otp-language/2\nword\thello", EXAMPLE + "\nraw\t(a*)*",
                EXAMPLE + "\nword\t.", EXAMPLE+"\nword\ta\\Eb", EXAMPLE + "\ninline\t(?s).*",
                EXAMPLE+"\nword\t1", EXAMPLE+"\nunknown\tjoin", EXAMPLE+"\nword\tx".repeat(5000),
                "otp-language/1\njoin\tword", "otp-language/1\nword\t "}) {
            assertThrows(IllegalArgumentException.class, () -> Engines.external("p/.Name", data));
            Engines router = new Engines();
            router.select("external:p/.Name\n"+data);
            assertSame(SEED, router.apply(SEED));
        }
    }

    @Test public void optionalPluginContract() throws Exception {
        Path profile = Path.of("../otphelper-plugin/app/src/main/res/raw/otphelper.txt");
        if (!Files.isRegularFile(profile)) return;
        String data = Files.readString(profile).trim();
        Engines.external("com.ypemc.messagesotpenhance.otphelper/.RulesService", data);
        String[] expressions = new PluginRules(data).patterns();
        for (String sample : new String[]{"【示例】您的验证码是 314159。","vahvistuskoodi on 314159",
                "Kod autoryzacji: 314159", "کد تایید شما: 314159", "הקוד שלך 314159",
                "رمز پویا : 314159", "314159 是您的验证码。"}) {
            assertEquals(sample,"314159",check(expressions, sample));
        }
        for (String sample : new String[]{"discount code: 314159","کد: 314159 USD",
                "codex OTP: 314159","12345678", "Order number: 314159","发票号 314159"}) {
            assertNull(sample,check(expressions, sample));
        }
    }

    private String check(String[] expressions,String sample) {
        for(String expression:expressions) {
            Matcher matcher=Pattern.compile(expression,Pattern.UNICODE_CASE).matcher(sample);
            if(matcher.find())return matcher.group(1);
        }
        return null;
    }

    @Test(timeout=4000) public void longNonMatchingText() {
        String data="验证码：".repeat(1600)+"  ".repeat(10000)+"222222222222222";
        assertNull(check(Languages.patterns(),data));
    }
}
