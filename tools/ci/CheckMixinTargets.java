import java.lang.classfile.*;
import java.lang.classfile.attribute.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Read the compiled annotations, including descriptors, without loading Minecraft classes. */
public class CheckMixinTargets {
    static int checks, missing;
    static List<Annotation> annotations(AttributedElement e) {
        var result = new ArrayList<Annotation>();
        e.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(a -> result.addAll(a.annotations()));
        e.findAttribute(Attributes.runtimeInvisibleAnnotations()).ifPresent(a -> result.addAll(a.annotations()));
        return result;
    }

    static List<AnnotationValue> values(Annotation annotation, String key) {
        for (var entry : annotation.elements()) {
            if (entry.name().equalsString(key)) {
                if (entry.value() instanceof AnnotationValue.OfArray array) return array.values();
                return List.of(entry.value());
            }
        }
        return List.of();
    }

    static List<String> strings(Annotation a, String key) {
        return values(a, key).stream().filter(AnnotationValue.OfString.class::isInstance)
                .map(v -> ((AnnotationValue.OfString) v).stringValue()).toList();
    }

    static void check(boolean found, String description) {
        checks++;
        if (!found) {
            System.err.println("Mixin target missing " + description);
            missing++;
        }
    }

    static boolean matches(MethodModel method, String selector) {
        String name = method.methodName().stringValue();
        return selector.equals(name) || selector.equals(name + method.methodType().stringValue());
    }

    static boolean calls(MethodModel method, String target) {
        if (method.code().isEmpty()) return false;
        for (var e : method.code().get()) {
            if (e instanceof InvokeInstruction i && target.equals("L" + i.owner().asInternalName()
                    + ";" + i.name().stringValue() + i.type().stringValue())) return true;
            if (e instanceof FieldInstruction f && target.equals("L" + f.owner().asInternalName()
                    + ";" + f.name().stringValue() + ":" + f.type().stringValue())) return true;
        }
        return false;
    }

    static void audit(String name, ClassModel mixin, ClassModel target) {
        for (var field : mixin.fields()) {
            if (annotations(field).stream().anyMatch(a -> a.className().stringValue().endsWith("/Shadow;"))) {
                check(target.fields().stream().anyMatch(f -> f.fieldName().equals(field.fieldName()) && f.fieldType().equals(field.fieldType())),
                        name + " @Shadow " + field.fieldName() + " " + field.fieldType());
            }
        }
        for (var method : mixin.methods()) {
            for (var a : annotations(method)) {
                String type = a.className().stringValue();
                if (type.endsWith("/Shadow;") || type.endsWith("/Overwrite;")) {
                    String selector = method.methodName().stringValue().replaceFirst("^shadow\\$", "") + method.methodType().stringValue();
                    check(target.methods().stream().anyMatch(m -> matches(m, selector)), name + " " + selector);
                }
                if (!values(a, "require").isEmpty() && values(a,"require").getFirst() instanceof AnnotationValue.OfInt i && i.intValue() == 0) continue;
                List<String> selectors = strings(a, "method");
                if (selectors.isEmpty() || selectors.stream().anyMatch(s -> s.contains("*") || s.startsWith("L"))) continue;
                var methods = target.methods().stream().filter(m -> selectors.stream().anyMatch(s -> matches(m, s))).toList();
                String desc = name + " " + method.methodName() + " in " + selectors;
                check(!methods.isEmpty(), desc);
                if (methods.isEmpty()) continue;
                if (type.endsWith("/Inject;")) {
                    String handler = method.methodType().stringValue();
                    int ci = handler.indexOf("Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo");
                    if (ci > 1) {
                        String args = handler.substring(0, ci) + ")";
                        check(methods.stream().anyMatch(m -> m.methodType().stringValue().startsWith(args)),
                                desc + " expects " + args + " but found " + methods.stream().map(m -> m.methodType().stringValue()).toList());
                    }
                }
                for (var at : values(a, "at")) {
                    if (!(at instanceof AnnotationValue.OfAnnotation nested)) continue;
                    for (String ref : strings(nested.annotation(), "target")) {
                        if (ref.startsWith("L") && ref.contains(";") && (ref.contains("(") || ref.contains(":"))) {
                            check(methods.stream().anyMatch(m -> calls(m, ref)), desc + " -> " + ref);
                        }
                    }
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var config = Files.readString(Path.of("src/main/resources/bukkitfabric.mixins.json"));
        var pattern = Pattern.compile("\"([\\w.]+)\"");
        var names = pattern.matcher(config.substring(config.indexOf("\"mixins\"")));
        try (ZipFile game = new ZipFile(args[0])) {
            while (names.find()) {
                String name = names.group(1).replace('.', '/');
                Path file = Path.of("build/classes/java/main/org/cardboardpowered/mixin/" + name + ".class");
                if (!Files.isRegularFile(file)) continue;
                var mixin = ClassFile.of().parse(file);
                for (var a : annotations(mixin)) {
                    if (!a.className().stringValue().endsWith("/Mixin;")) continue;
                    var owners = new ArrayList<>(strings(a, "targets"));
                    for (var v : values(a, "value")) {
                        if (v instanceof AnnotationValue.OfClass c) {
                            String descriptor = c.className().stringValue();
                            owners.add(descriptor.substring(1, descriptor.length() - 1));
                        }
                    }
                    if (owners.size() != 1) continue;
                    String owner = owners.getFirst().replace('.', '/');
                    if (!owner.startsWith("net/minecraft/")) continue;
                    var entry = game.getEntry(owner + ".class");
                    check(entry != null, name + " -> " + owner);
                    if (entry != null) try (var in = game.getInputStream(entry)) {
                        audit(name, mixin, ClassFile.of().parse(in.readAllBytes()));
                    }
                }
            }
        }
        System.out.printf("Mixin descriptors checked %d, missing %d%n", checks, missing);
        if (checks == 0 || missing != 0) System.exit(1);
    }
}
