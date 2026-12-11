import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipFile;

/** Check named descriptors against the actual game JAR, before Loom widens access. */
public final class CheckAccessWidener {
    public static void main(String[] args) throws Exception {
        int count = 0, missing = 0;
        Map<String, ClassModel> models = new HashMap<>();
        var file = Path.of("src/main/resources/bukkitfabric.accesswidener");
        try (ZipFile game = new ZipFile(args[0])) {
            int line = 0;
            for (String raw : Files.readAllLines(file)) {
                line++;
                String[] row = raw.split("#", 2)[0].trim().split("\\s+");
                if (row.length < 3 || row[0].equals("classTweaker") || row[0].equals("extend-enum")) continue;
                String owner = row[2];
                if (!owner.startsWith("net/minecraft/")) continue;
                count++;
                var entry = game.getEntry(owner + ".class");
                if (entry != null && !models.containsKey(owner)) {
                    try (var in = game.getInputStream(entry)) {
                        models.put(owner, ClassFile.of().parse(in.readAllBytes()));
                    }
                }
                ClassModel model = models.get(owner);
                boolean found = model != null && switch (row[1]) {
                    case "class" -> true;
                    case "field" -> model.fields().stream().anyMatch(f ->
                        f.fieldName().equalsString(row[3]) && f.fieldType().equalsString(row[4]));
                    case "method" -> model.methods().stream().anyMatch(m ->
                        m.methodName().equalsString(row[3]) && m.methodType().equalsString(row[4]));
                    default -> throw new IllegalArgumentException(raw);
                };
                if (!found) {
                    missing++;
                    System.err.println("AW missing at " + line + " " + raw);
                }
            }
        }
        System.out.printf("AW checked %d targets, %d missing%n", count, missing);
        if (count == 0 || missing != 0) System.exit(1);
    }
}
