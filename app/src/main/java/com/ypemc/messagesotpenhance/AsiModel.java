package com.ypemc.messagesotpenhance;

import com.google.flatbuffers.FlatBufferBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * A second, rules-only TC3A model. The Android classifier still performs matching, ranking
 * and entity construction. This class handles static model bytes, never conversations.
 * Schema: external/libtextclassifier/native/actions/actions_model.fbs (Android 17).
 */
final class AsiModel {
    static final String PACKAGE = "com.google.android.as";
    static final String EXT = "com.google.android.ext.services";
    static final String ASSET = "textclassifier/actions_suggestions.universal.model";
    private static final int MIN_SIZE = 1024;
    private static final int MAX_SIZE = 512 * 1024;
    private static final int DROP_WHITESPACE = 8;
    private static final int DROP_PUNCTUATION = 16;

    private AsiModel() {}

    private static byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(163840);
        byte[] chunk = new byte[8192];
        int total = 0;
        for (int n; (n = input.read(chunk)) != -1;) {
            total += n;
            if (total > MAX_SIZE) throw new IOException("Oversized actions model");
            out.write(chunk, 0, n);
        }
        byte[] bytes = out.toByteArray();
        if (bytes.length < MIN_SIZE || bytes[4] != 'T' || bytes[5] != 'C'
                || bytes[6] != '3' || bytes[7] != 'A') {
            throw new IOException("Unknown actions model");
        }
        return bytes;
    }

    static String[] patterns(String selection) {
        String[] rules = Engines.patterns(selection);
        if (rules == null) return null;
        for (int i = 0; i < rules.length; i++) {
            // ICU case folding is already Unicode-aware.
            String rule = rules[i].replace("(?iu)", "(?i)").replace("(?isu)", "(?is)");
            Pattern compiled = Pattern.compile(rule);
            if (compiled.matcher("").groupCount() != 1 || compiled.matcher("").find())
                throw new IllegalArgumentException("Invalid suggestion rule");
            rules[i] = rule;
        }
        return rules;
    }

    static byte[] build(InputStream asset, String selection) throws IOException {
        return build(asset, selection, false);
    }

    static byte[] buildForExtServices(InputStream asset, String selection) throws IOException {
        return build(asset, selection, true);
    }

    private static byte[] build(InputStream asset, String selection, boolean detectLanguage)
            throws IOException {
        String[] expressions = patterns(selection);
        if (expressions == null) throw new IllegalArgumentException("No language rules");
        byte[] factory = read(asset);
        try {
            ByteBuffer source = ByteBuffer.wrap(factory).order(ByteOrder.LITTLE_ENDIAN);
            int root = source.getInt(0);
            if (root < 8 || root > factory.length - 4)
                throw new IOException("Invalid actions model root");
            FlatBufferBuilder builder = new FlatBufferBuilder(factory.length + 32768);
            // Builder offsets count backwards from the end. Preserve the complete verified
            // source, including shared vtables. Only referenced subtrees are reachable.
            int base = builder.createByteVector(factory) - Integer.BYTES;
            int copy = copyActions(builder, source, root, base);
            int[] rules = new int[expressions.length];
            for (int i = 0; i < rules.length; i++) {
                int pattern = builder.createString(expressions[i]);
                builder.startTable(5); // RegexRule
                builder.addOffset(0, pattern, 0);
                builder.addOffset(2, copy, 0);
                rules[i] = builder.endTable();
            }
            int vector = builder.createVectorOfTables(rules);
            builder.startTable(3); // RulesModel
            builder.addOffset(0, vector, 0);
            builder.addBoolean(1, false, true); // Compile before publishing the classifier.
            int rulesModel = builder.endTable();
            // ExtServices detects the language of each message. Very short inputs such as
            // "OTP 01234567" can have no language tag. The supplemental grammar works without
            // one. Only extend a factory table with all-default preconditions, preserving
            // custom thresholds (including sensitivity) on any other model.
            int preconditions = 0;
            if (detectLanguage && hasField(source, root, 6)) {
                int table = ref(source, root, 6);
                int vtable = table - source.getInt(table);
                if (source.getShort(vtable) == 4 && source.getShort(vtable + 2) == 4) {
                    builder.startTable(8);
                    builder.addBoolean(6, true, false); // handle_missing_locale_as_supported
                    builder.addBoolean(7, true, false); // handle_unknown_locale_as_supported
                    preconditions = builder.endTable();
                }
            }
            // The factory model opts out of exact-match deduplication. Use TC3's defaults
            // here so two labels for one span (e.g. 验证码（OTP）) give one candidate.
            builder.startTable(7); // RankingOptions
            int ranking = builder.endTable();
            builder.startTable(15); // ActionsModel
            // Locale (*), name, reply type, preconditions, intent options, resources, entity
            // schema. Do not import unrelated rules or annotation mappings.
            builder.addOffset(0, base - ref(source, root, 0), 0);
            for (int slot : new int[]{2, 4, 6, 11, 12, 13}) {
                if (slot == 6 && preconditions != 0) {
                    builder.addOffset(slot, preconditions, 0);
                } else if (hasField(source, root, slot)) {
                    builder.addOffset(slot, base - ref(source, root, slot), 0);
                }
            }
            int versionField = field(source, root, 1);
            if (versionField > factory.length - 4) throw new IOException("Truncated model version");
            int version = source.getInt(versionField);
            if (version <= 0) throw new IOException("Invalid actions model version");
            builder.addInt(1, version, 0);
            builder.addOffset(10, rulesModel, 0);
            builder.addOffset(14, ranking, 0);
            builder.finish(builder.endTable(), "TC3A");
            return builder.sizedByteArray();
        } catch (IndexOutOfBoundsException | IllegalArgumentException malformed) {
            throw new IOException("Malformed actions model", malformed);
        }
    }

    private static int copyActions(FlatBufferBuilder builder, ByteBuffer b, int root, int base)
            throws IOException {
        int rules = ref(b, ref(b, root, 10), 0);
        int count = vectorCount(b, rules);
        for (int i = 0; i < count; i++) {
            int rule = element(b, rules, i);
            if (!hasField(b, rule, 2)) continue;
            int actions = ref(b, rule, 2);
            if (vectorCount(b, actions) != 1) continue;
            int spec = element(b, actions, 0);
            if (!hasField(b, spec, 0) || !hasField(b, spec, 1)) continue;
            int actionMeta = ref(b, spec, 0);
            if (!hasField(b, actionMeta, 0) || !"copy".equals(string(b, actionMeta, 0))) continue;
            int groups = ref(b, spec, 1);
            if (vectorCount(b, groups) != 1) continue;
            int group = element(b, groups, 0);
            if (!hasField(b, group, 0) || !hasField(b, group, 2)) continue;
            int groupIdField = field(b, group, 0);
            if (groupIdField > b.capacity() - 4 || b.getInt(groupIdField) != 1
                    || !"otp_code".equals(string(b, group, 2))) continue;
            // Only our strictly delimited 3+3 patterns capture separators. Have TC3
            // normalize those before filling the original entity, preserving case.
            builder.startTable(1); // NormalizationOptions
            builder.addInt(0, DROP_WHITESPACE | DROP_PUNCTUATION, 0);
            int normalization = builder.endTable();
            builder.startTable(8); // RuleCapturingGroup
            builder.addInt(0, 1, 0);
            for (int slot : new int[]{1, 2, 3}) {
                if (hasField(b, group, slot)) {
                    builder.addOffset(slot, base - ref(b, group, slot), 0);
                }
            }
            builder.addOffset(5, normalization, 0);
            int capture = builder.endTable();
            int captures = builder.createVectorOfTables(new int[]{capture});
            builder.startTable(2); // RuleActionSpec
            builder.addOffset(0, base - actionMeta, 0);
            builder.addOffset(1, captures, 0);
            int action = builder.endTable();
            return builder.createVectorOfTables(new int[]{action});
        }
        throw new IOException("No compatible copy action in actions model");
    }

    private static boolean hasField(ByteBuffer b, int table, int index) throws IOException {
        if (table < 4 || table > b.capacity() - 4) throw new IOException("Invalid table offset");
        int vt = table - b.getInt(table);
        if (vt < 4 || vt > b.capacity() - 4) throw new IOException("Invalid vtable offset");
        int vtLen = b.getShort(vt) & 0xffff;
        if (vtLen < 4 || vt + vtLen > b.capacity()) throw new IOException("Invalid vtable size");
        int entry = 4 + 2 * index;
        return entry + 2 <= vtLen && (b.getShort(vt + entry) & 0xffff) > 0;
    }

    private static int field(ByteBuffer b, int table, int index) throws IOException {
        if (!hasField(b, table, index)) throw new IOException("Missing model field");
        int vt = table - b.getInt(table);
        int pos = table + (b.getShort(vt + 4 + 2 * index) & 0xffff);
        if (pos < 4 || pos >= b.capacity()) throw new IOException("Field out of bounds");
        return pos;
    }

    private static int ref(ByteBuffer b, int table, int index) throws IOException {
        int at = field(b, table, index);
        if (at > b.capacity() - 4) throw new IOException("Reference out of bounds");
        int target = at + b.getInt(at);
        if (target < 4 || target >= b.capacity()) throw new IOException("Target out of bounds");
        return target;
    }

    private static int vectorCount(ByteBuffer b, int vector) throws IOException {
        if (vector < 4 || vector > b.capacity() - 4) throw new IOException("Invalid vector");
        int count = b.getInt(vector);
        if (count < 0 || count > (b.capacity() - vector - 4) / 4)
            throw new IOException("Vector count out of bounds");
        return count;
    }

    private static int element(ByteBuffer b, int vector, int index) throws IOException {
        int at = vector + 4 + index * 4;
        if (at < 4 || at > b.capacity() - 4) throw new IOException("Element out of bounds");
        int target = at + b.getInt(at);
        if (target < 4 || target >= b.capacity()) throw new IOException("Element target out of bounds");
        return target;
    }

    private static String string(ByteBuffer b, int table, int index) throws IOException {
        int at = ref(b, table, index);
        if (at > b.capacity() - 4) throw new IOException("String length out of bounds");
        int len = b.getInt(at);
        if (len < 0 || len > 4096 || at + 4 + len > b.capacity())
            throw new IOException("String out of bounds");
        return new String(b.array(), at + 4, len, StandardCharsets.UTF_8);
    }
}
