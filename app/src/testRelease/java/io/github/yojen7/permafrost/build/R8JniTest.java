package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.DexJni;
import io.github.yojen7.permafrost.secp256k1.Secp256k1CFunctions;
import org.junit.Test;

import java.lang.invoke.MethodType;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.zip.ZipFile;

public class R8JniTest {
    @Test public void shrunkMethodsMatchTheCompiledBindings() throws Exception {
        var expected = new HashSet<DexJni.Method>();
        for (var method : Secp256k1CFunctions.class.getDeclaredMethods()) {
            if (!Modifier.isNative(method.getModifiers())) continue;
            var type = MethodType.methodType(method.getReturnType(), method.getParameterTypes());
            expected.add(new DexJni.Method(DexJni.OWNER, method.getName(), type.toMethodDescriptorString()));
        }
        var dexes = new ArrayList<byte[]>();
        try (var payload = new ZipFile(System.getenv("JNI_RELEASE_FIXTURE"))) {
            for (var entry : java.util.Collections.list(payload.entries())) {
                if (!entry.getName().endsWith(".dex")) continue;
                try (var stream = payload.getInputStream(entry)) {
                    dexes.add(stream.readAllBytes());
                }
            }
        }
        DexJni.verify(dexes, expected);
    }
}
