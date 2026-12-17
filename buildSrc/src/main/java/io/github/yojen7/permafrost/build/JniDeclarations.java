package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.DexJni;

import com.sun.source.tree.ArrayTypeTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.PrimitiveTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

/** Parse declarations through the JDK syntax tree, including every primitive array shape. */
final class JniDeclarations {
    private JniDeclarations() {}

    public static Set<DexJni.Method> natives(File source) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IOException("JNI declaration checks require the build JDK");
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        Set<DexJni.Method> result = new HashSet<>();
        int count = 0;
        boolean found = false;
        try (var manager = compiler.getStandardFileManager(diagnostics, null, null)) {
            JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null,
                    manager.getJavaFileObjects(source));
            for (var unit : task.parse()) {
                for (Tree type : unit.getTypeDecls()) {
                    if (!(type instanceof ClassTree tree) ||
                            !tree.getSimpleName().contentEquals("Secp256k1CFunctions")) continue;
                    if (found) throw new IOException("Multiple JNI declaration classes");
                    found = true;
                    if (unit.getPackageName() == null) throw new IOException("Missing JNI package");
                    String owner = "L" + unit.getPackageName().toString().replace('.', '/') +
                            "/" + tree.getSimpleName() + ";";
                    if (!DexJni.OWNER.equals(owner)) throw new IOException("Unexpected JNI class " + owner);
                    for (Tree member : tree.getMembers()) {
                        if (!(member instanceof MethodTree method) ||
                                !method.getModifiers().getFlags().contains(Modifier.NATIVE)) continue;
                        count++;
                        var flags = method.getModifiers().getFlags();
                        if (!flags.contains(Modifier.PUBLIC) || !flags.contains(Modifier.STATIC)) {
                            throw new IOException("JNI declarations must remain public and static");
                        }
                        StringBuilder descriptor = new StringBuilder("(");
                        for (var parameter : method.getParameters()) descriptor.append(descriptor(parameter.getType()));
                        descriptor.append(')').append(descriptor(method.getReturnType()));
                        if (!result.add(new DexJni.Method(owner, method.getName().toString(), descriptor.toString()))) {
                            throw new IOException("Duplicate JNI declaration " + method.getName());
                        }
                    }
                }
            }
        }
        if (!found || count == 0 || result.size() != count ||
                diagnostics.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR)) {
            throw new IOException("Cannot inventory every JNI declaration in " + source);
        }
        return result;
    }

    private static String descriptor(Tree type) throws IOException {
        if (type == null) throw new IOException("Missing JNI declaration type");
        if (type instanceof ArrayTypeTree array) return "[" + descriptor(array.getType());
        if (type instanceof PrimitiveTypeTree primitive) {
            return switch (primitive.getPrimitiveTypeKind()) {
                case BOOLEAN -> "Z"; case BYTE -> "B"; case CHAR -> "C"; case SHORT -> "S";
                case INT -> "I"; case LONG -> "J"; case FLOAT -> "F"; case DOUBLE -> "D"; case VOID -> "V";
                default -> throw new IOException("Unsupported JNI primitive " + type);
            };
        }
        if (type.toString().equals("String") || type.toString().equals("java.lang.String")) return "Ljava/lang/String;";
        throw new IOException("Unsupported JNI declaration type " + type);
    }
}
