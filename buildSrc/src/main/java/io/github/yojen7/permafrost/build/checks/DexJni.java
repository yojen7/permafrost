package io.github.yojen7.permafrost.build.checks;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read defined methods, their owners, prototypes and access flags from standard DEX files. */
public final class DexJni {
    public static final String OWNER = "Lio/github/yojen7/permafrost/secp256k1/Secp256k1CFunctions;";
    public static final String EXCEPTION = "Lio/github/yojen7/permafrost/secp256k1/Secp256k1Exception;";
    public record Method(String owner, String name, String descriptor) {}
    public record Definition(Method method, int flags, int codeOffset) {}
    private record Contents(Set<String> classes, List<Definition> methods) {}

    private DexJni() {}

    public static void verify(List<byte[]> dexes, Set<Method> declarations) throws IOException {
        if (declarations.isEmpty()) throw new IOException("No JNI declarations");
        Map<Method, Definition> defined = new HashMap<>();
        Set<String> classes = new HashSet<>();
        for (byte[] dex : dexes) {
            Contents contents = contents(dex);
            for (String owner : contents.classes()) {
                if (!classes.add(owner)) throw new IOException("Duplicate DEX class " + owner);
            }
            for (Definition item : contents.methods()) {
                if (defined.put(item.method(), item) != null) {
                    throw new IOException("Duplicate method definition " + item.method());
                }
            }
        }
        Set<Method> natives = new HashSet<>();
        for (Definition item : defined.values()) {
            if (item.method().owner().equals(OWNER) && (item.flags() & 0x100) != 0) {
                if ((item.flags() & 0x40f) != 0x9 || item.codeOffset() != 0) {
                    throw new IOException("JNI method must remain public, static and native " + item.method());
                }
                natives.add(item.method());
            }
        }
        if (natives.size() != declarations.size() || !natives.equals(declarations)) {
            throw new IOException("JNI definitions differ from declarations. Expected " + declarations + ", found " + natives);
        }
        Method constructor = new Method(EXCEPTION, "<init>", "(Ljava/lang/String;)V");
        Definition init = defined.get(constructor);
        if (init == null || (init.flags() & 0x1000f) != 0x10001 ||
                (init.flags() & 0x500) != 0 || init.codeOffset() == 0) {
            throw new IOException("Missing public Secp256k1Exception(String) constructor");
        }
    }

    public static List<Definition> read(byte[] bytes) throws IOException {
        return contents(bytes).methods();
    }

    private static Contents contents(byte[] bytes) throws IOException {
        try {
            return new Reader(bytes).definitions();
        } catch (IndexOutOfBoundsException | ArithmeticException | IllegalArgumentException malformed) {
            throw new IOException("Malformed DEX metadata", malformed);
        }
    }

    private static final class Reader {
        private final byte[] bytes;
        private final ByteBuffer data;
        private final String[] strings;
        private final String[] types;
        private final int protoCount, protoOffset, methodCount, methodOffset, classCount, classOffset;

        Reader(byte[] bytes) throws IOException {
            this.bytes = bytes;
            data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            if (bytes.length < 112 || data.getInt(0) != 0x0a786564 || bytes[7] != 0 ||
                    data.getInt(36) != 112 || data.getInt(40) != 0x12345678 ||
                    unsigned(32) != bytes.length) throw new IOException("Unsupported DEX header");
            for (int i = 4; i < 7; i++) if (bytes[i] < '0' || bytes[i] > '9') throw new IOException("Invalid DEX version");
            int stringCount = unsigned(56), stringOffset = unsigned(60);
            table(stringOffset, stringCount, 4);
            strings = new String[stringCount];
            for (int i = 0; i < stringCount; i++) {
                Cursor cursor = new Cursor(unsigned(stringOffset + i * 4));
                cursor.uleb(); // UTF-16 length precedes the encoded string.
                int start = cursor.at;
                while (bytes[cursor.at] != 0) cursor.at++;
                strings[i] = new String(bytes, start, cursor.at - start, StandardCharsets.UTF_8);
            }
            int typeCount = unsigned(64), typeOffset = unsigned(68);
            table(typeOffset, typeCount, 4);
            types = new String[typeCount];
            for (int i = 0; i < typeCount; i++) types[i] = strings[unsigned(typeOffset + i * 4)];
            protoCount = unsigned(72); protoOffset = unsigned(76); table(protoOffset, protoCount, 12);
            methodCount = unsigned(88); methodOffset = unsigned(92); table(methodOffset, methodCount, 8);
            classCount = unsigned(96); classOffset = unsigned(100); table(classOffset, classCount, 32);
        }

        int unsigned(int at) { return Math.toIntExact(Integer.toUnsignedLong(data.getInt(at))); }

        void table(int offset, int count, int stride) throws IOException {
            if (offset < 0 || count < 0 || (long) offset + (long) count * stride > bytes.length) {
                throw new IOException("DEX table outside file");
            }
        }

        String prototype(int index) throws IOException {
            if (index >= protoCount) throw new IOException("Invalid DEX prototype index");
            int at = protoOffset + index * 12;
            String result = types[unsigned(at + 4)];
            int parameters = unsigned(at + 8);
            StringBuilder descriptor = new StringBuilder("(");
            if (parameters != 0) {
                int count = unsigned(parameters);
                table(parameters + 4, count, 2);
                for (int i = 0; i < count; i++) descriptor.append(types[data.getChar(parameters + 4 + i * 2)]);
            }
            return descriptor.append(')').append(result).toString();
        }

        Contents definitions() throws IOException {
            List<Definition> found = new ArrayList<>();
            Set<String> classes = new HashSet<>();
            for (int i = 0; i < classCount; i++) {
                int header = classOffset + i * 32;
                String owner = types[unsigned(header)];
                boolean wanted = owner.equals(OWNER) || owner.equals(EXCEPTION);
                if (wanted && !classes.add(owner)) throw new IOException("Duplicate DEX class " + owner);
                int content = unsigned(header + 24);
                if (content == 0) continue;
                Cursor cursor = new Cursor(content);
                int staticFields = cursor.uleb(), instanceFields = cursor.uleb();
                int directMethods = cursor.uleb(), virtualMethods = cursor.uleb();
                long fields = (long) staticFields + instanceFields;
                if (fields > bytes.length / 2L) throw new IOException("Invalid DEX field count");
                for (long field = 0; field < fields; field++) { cursor.uleb(); cursor.uleb(); }
                for (int count : new int[] {directMethods, virtualMethods}) {
                    if (count > methodCount) throw new IOException("Invalid DEX method count");
                    int method = 0;
                    for (int m = 0; m < count; m++) {
                        method = Math.addExact(method, cursor.uleb());
                        int flags = cursor.uleb(), code = cursor.uleb();
                        if (method >= methodCount) throw new IOException("Invalid DEX method index");
                        int at = methodOffset + method * 8;
                        if (!owner.equals(types[data.getChar(at)])) throw new IOException("DEX method owner mismatch");
                        if (wanted) {
                            Method signature = new Method(owner, strings[unsigned(at + 4)], prototype(data.getChar(at + 2)));
                            if (code != 0 && code >= bytes.length) throw new IOException("Invalid DEX code offset");
                            found.add(new Definition(signature, flags, code));
                        }
                    }
                }
            }
            return new Contents(classes, found);
        }

        final class Cursor {
            int at;
            Cursor(int at) { this.at = at; }
            int uleb() throws IOException {
                long value = 0;
                for (int i = 0; i < 5; i++) {
                    int next = Byte.toUnsignedInt(bytes[at++]);
                    value |= (long) (next & 127) << (i * 7);
                    if ((next & 128) == 0) return Math.toIntExact(value);
                }
                throw new IOException("Invalid DEX ULEB128");
            }
        }
    }
}
