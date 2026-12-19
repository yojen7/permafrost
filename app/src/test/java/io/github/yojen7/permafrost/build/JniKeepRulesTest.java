package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.DexJni;
import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class JniKeepRulesTest {
    private static final DexJni.Method SIGN = new DexJni.Method(DexJni.OWNER, "sign", "(J[B)[B");
    private record Entry(String owner, String name, String result, List<String> params, int flags, boolean defined) {}

    private static Entry nativeMethod(String owner, String result, int flags, boolean defined) {
        return new Entry(owner, "sign", result, List.of("J", "[B"), flags, defined);
    }

    private static Entry constructor(String parameter, int flags) {
        return new Entry(DexJni.EXCEPTION, "<init>", "V", List.of(parameter), flags, true);
    }

    private static byte[] fixture(Entry... entries) throws IOException {
        // The fixture has real DEX id tables, class_defs and encoded class_data. It is never executed.
        Map<String, Integer> strings = new LinkedHashMap<>();
        Map<String, Integer> types = new LinkedHashMap<>();
        for (Entry entry : entries) {
            strings.computeIfAbsent(entry.name(), ignored -> strings.size());
            for (String type : concat(entry.owner(), entry.result(), entry.params())) {
                types.computeIfAbsent(type, ignored -> types.size());
                strings.computeIfAbsent(type, ignored -> strings.size());
            }
        }
        int stringAt = 112, typeAt = stringAt + strings.size() * 4;
        int protoAt = typeAt + types.size() * 4, methodAt = protoAt + entries.length * 12;
        List<String> owners = java.util.Arrays.stream(entries).map(Entry::owner).distinct().toList();
        int classAt = methodAt + entries.length * 8, dataAt = classAt + owners.size() * 32;
        ByteBuffer out = ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN);
        out.put("dex\n039\0".getBytes(StandardCharsets.US_ASCII));
        out.putInt(36, 112); out.putInt(40, 0x12345678);
        out.putInt(56, strings.size()); out.putInt(60, stringAt);
        out.putInt(64, types.size()); out.putInt(68, typeAt);
        out.putInt(72, entries.length); out.putInt(76, protoAt);
        out.putInt(88, entries.length); out.putInt(92, methodAt);
        out.putInt(96, owners.size()); out.putInt(100, classAt);
        out.position(dataAt);
        for (var string : strings.entrySet()) {
            out.putInt(stringAt + string.getValue() * 4, out.position());
            uleb(out, string.getKey().length());
            out.put(string.getKey().getBytes(StandardCharsets.UTF_8)).put((byte) 0);
        }
        for (var type : types.entrySet()) out.putInt(typeAt + type.getValue() * 4, strings.get(type.getKey()));
        for (int i = 0; i < entries.length; i++) {
            Entry entry = entries[i];
            while ((out.position() & 3) != 0) out.put((byte) 0);
            int params = out.position();
            out.putInt(entry.params().size());
            for (String parameter : entry.params()) out.putShort(types.get(parameter).shortValue());
            out.putInt(protoAt + i * 12 + 4, types.get(entry.result()));
            out.putInt(protoAt + i * 12 + 8, params);
            out.putShort(methodAt + i * 8, types.get(entry.owner()).shortValue());
            out.putShort(methodAt + i * 8 + 2, (short) i);
            out.putInt(methodAt + i * 8 + 4, strings.get(entry.name()));
        }
        int code = out.position(); out.put((byte) 0);
        for (int i = 0; i < owners.size(); i++) {
            String owner = owners.get(i);
            List<Integer> indexes = new ArrayList<>();
            for (int j = 0; j < entries.length; j++) {
                if (entries[j].owner().equals(owner) && entries[j].defined()) indexes.add(j);
            }
            out.putInt(classAt + i * 32, types.get(owner));
            out.putInt(classAt + i * 32 + 24, out.position());
            uleb(out, 0); uleb(out, 0); uleb(out, indexes.size()); uleb(out, 0);
            int previous = 0;
            for (int index : indexes) {
                uleb(out, index - previous); previous = index;
                uleb(out, entries[index].flags());
                uleb(out, (entries[index].flags() & 0x100) != 0 ? 0 : code);
            }
        }
        out.putInt(32, out.position());
        return java.util.Arrays.copyOf(out.array(), out.position());
    }

    private static List<String> concat(String owner, String result, List<String> params) {
        List<String> all = new ArrayList<>(List.of(owner, result)); all.addAll(params); return all;
    }

    private static void uleb(ByteBuffer out, int value) {
        do {
            int next = value & 127; value >>>= 7;
            out.put((byte) (next | (value == 0 ? 0 : 128)));
        } while (value != 0);
    }

    private static void verify(Entry... entries) throws IOException {
        DexJni.verify(List.of(fixture(entries)), Set.of(SIGN));
    }

    @Test public void verifiesDefinitionsAndConstructorAcrossDexFiles() throws Exception {
        DexJni.verify(List.of(fixture(nativeMethod(DexJni.OWNER, "[B", 0x109, true)),
                fixture(constructor("Ljava/lang/String;", 0x10001))), Set.of(SIGN));
    }

    @Test public void nameInStringAndMethodIdTablesIsNotADefinition() throws Exception {
        assertThrows(IOException.class, () -> verify(nativeMethod(DexJni.OWNER, "[B", 0x109, false),
                constructor("Ljava/lang/String;", 0x10001)));
    }

    @Test public void rejectsWrongOwnerPrototypeAndFlags() throws Exception {
        for (Entry broken : List.of(nativeMethod("Lother/Class;", "[B", 0x109, true),
                new Entry(DexJni.OWNER, "other", "[B", List.of("J", "[B"), 0x109, true),
                new Entry(DexJni.OWNER, "sign", "[B", List.of("I", "[B"), 0x109, true),
                nativeMethod(DexJni.OWNER, "[J", 0x109, true),
                nativeMethod(DexJni.OWNER, "[B", 0x9, true),
                nativeMethod(DexJni.OWNER, "[B", 0x101, true),
                nativeMethod(DexJni.OWNER, "[B", 0x10a, true))) {
            assertThrows(broken.toString(), IOException.class, () -> verify(broken, constructor("Ljava/lang/String;", 0x10001)));
        }
    }

    @Test public void rejectsMissingExtraAndDuplicateDefinitions() throws Exception {
        Entry good = nativeMethod(DexJni.OWNER, "[B", 0x109, true);
        Entry init = constructor("Ljava/lang/String;", 0x10001);
        assertThrows(IOException.class, () -> verify(init));
        assertThrows(IOException.class, () -> verify(good, nativeMethod(DexJni.OWNER, "[J", 0x109, true), init));
        assertThrows(IOException.class, () -> DexJni.verify(List.of(fixture(good, init), fixture(good)), Set.of(SIGN)));
    }

    @Test public void requiresPublicStringConstructorWithCode() throws Exception {
        Entry good = nativeMethod(DexJni.OWNER, "[B", 0x109, true);
        assertThrows(IOException.class, () -> verify(good));
        for (Entry broken : List.of(constructor("I", 0x10001), constructor("Ljava/lang/String;", 0x10002),
                constructor("Ljava/lang/String;", 0x10101))) {
            assertThrows(IOException.class, () -> verify(good, broken));
        }
    }

    @Test public void rejectsDuplicateClassesWithDisjointMethodDefinitions() throws Exception {
        Entry first = nativeMethod(DexJni.OWNER, "[B", 0x109, true);
        Entry second = new Entry(DexJni.OWNER, "other", "[B", List.of("J", "[B"), 0x109, true);
        assertThrows(IOException.class, () -> DexJni.verify(List.of(
                fixture(first, constructor("Ljava/lang/String;", 0x10001)), fixture(second)),
                Set.of(SIGN, new DexJni.Method(DexJni.OWNER, "other", "(J[B)[B"))));
    }

    @Test public void rejectsTruncatedAndOutOfRangeTables() throws Exception {
        byte[] good = fixture(nativeMethod(DexJni.OWNER, "[B", 0x109, true), constructor("Ljava/lang/String;", 0x10001));
        assertRefused("Unsupported DEX header", java.util.Arrays.copyOf(good, 100));
        ByteBuffer.wrap(good).order(ByteOrder.LITTLE_ENDIAN).putInt(92, good.length - 1);
        assertRefused("DEX table outside file", good);
    }

    private static void assertRefused(String why, byte[] dex) {
        assertEquals(why, assertThrows(IOException.class, () -> DexJni.verify(List.of(dex), Set.of(SIGN))).getMessage());
    }
}
