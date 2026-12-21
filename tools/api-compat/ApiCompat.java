import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarFile;

/**
 * Lists the classes, methods and fields of the server API that a plugin jar uses but an API version
 * does not have. The plugin is compiled against one Minecraft version and runs on several, where a
 * missing member is an error only when a script reaches it.
 *
 * <p>Usage (Java 24 or newer): {@code java tools/api-compat/ApiCompat.java plugin.jar api.jar [more.jar...]}
 */
final class ApiCompat {

    private record Type(String parent, Set<String> interfaces, Set<String> members) {
    }

    private static final Map<String, Type> API = new HashMap<>();

    private static void index(Path jar) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            for (var entry : file.stream().filter(e -> e.getName().endsWith(".class") && !e.getName().startsWith("META-INF")).toList()) {
                var model = ClassFile.of().parse(file.getInputStream(entry).readAllBytes());
                Set<String> members = new HashSet<>();
                model.methods().forEach(m -> members.add(m.methodName().stringValue() + m.methodType().stringValue()));
                model.fields().forEach(f -> members.add(f.fieldName().stringValue() + ":" + f.fieldType().stringValue()));
                Set<String> interfaces = new HashSet<>();
                model.interfaces().forEach(i -> interfaces.add(i.asInternalName()));
                API.put(model.thisClass().asInternalName(),
                        new Type(model.superclass().map(ClassEntry::asInternalName).orElse(null), interfaces, members));
            }
        }
    }

    /** Whether a class or one of its parents has a member; parents outside the jars count as having it. */
    private static boolean has(String owner, String member) {
        Type type = API.get(owner);
        if (type == null) {
            return !owner.equals("java/lang/Object");
        }
        return type.members().contains(member) || type.parent() != null && has(type.parent(), member)
                || type.interfaces().stream().anyMatch(i -> has(i, member));
    }

    private static boolean isApi(String name) {
        return name.startsWith("org/bukkit/") || name.startsWith("io/papermc/paper/") || name.startsWith("com/destroystokyo/paper/");
    }

    public static void main(String[] arguments) throws IOException {
        for (int i = 1; i < arguments.length; i++) {
            index(Path.of(arguments[i]));
        }
        Map<String, Set<String>> missing = new TreeMap<>();
        try (JarFile file = new JarFile(arguments[0])) {
            for (var entry : file.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                String user = entry.getName().replaceAll(".*/|\\.class", "");
                for (PoolEntry constant : ClassFile.of().parse(file.getInputStream(entry).readAllBytes()).constantPool()) {
                    if (constant instanceof ClassEntry type && isApi(type.asInternalName()) && !API.containsKey(type.asInternalName())) {
                        missing.computeIfAbsent(type.asInternalName(), k -> new TreeSet<>()).add(user);
                    } else if (constant instanceof MemberRefEntry member && isApi(member.owner().asInternalName())) {
                        String type = member.type().stringValue();
                        String name = member.name().stringValue() + (type.startsWith("(") ? "" : ":") + type;
                        if (API.containsKey(member.owner().asInternalName()) && !has(member.owner().asInternalName(), name)) {
                            missing.computeIfAbsent(member.owner().asInternalName() + "." + name, k -> new TreeSet<>()).add(user);
                        }
                    }
                }
            }
        }
        missing.forEach((what, users) -> System.out.println(what + "  <- " + users));
        System.out.println(API.size() + " API classes, " + missing.size() + " missing");
        System.exit(missing.isEmpty() ? 0 : 1);
    }
}
