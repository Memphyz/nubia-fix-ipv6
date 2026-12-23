import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Turns a hosts file into the compact list used by the app: sorted 64-bit hashes, big-endian.
 * Usage: java tools/BuildBlocklist.java hosts app/src/main/res/raw/blocklist.bin
 */
public class BuildBlocklist {
    public static void main(String[] args) throws IOException {
        TreeSet<String> names = new TreeSet<>();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            String[] parts = line.replaceFirst("#.*", "").trim().split("\\s+");
            if (parts.length < 2 || !parts[0].equals("0.0.0.0")) continue;
            String name = parts[1].toLowerCase(Locale.ROOT);
            if (name.contains(".") && !name.matches("[0-9.]+")) names.add(name);
        }
        // Subdomains of a listed name are already covered by it.
        long[] hashes = names.stream().filter(name -> !hasListedParent(name, names))
                .mapToLong(BuildBlocklist::hash).sorted().distinct().toArray();
        try (var out = new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(Path.of(args[1]))))) {
            for (long hash : hashes) out.writeLong(hash);
        }
        System.out.println(names.size() + " names, " + hashes.length + " entries");
        for (int i = 2; i < args.length; i++) {
            boolean blocked = names.contains(args[i]) || hasListedParent(args[i], names);
            System.out.println((blocked ? "BLOCKED " : "allowed ") + args[i]);
        }
    }

    private static boolean hasListedParent(String name, Set<String> names) {
        for (int dot = name.indexOf('.'); dot >= 0; dot = name.indexOf('.', dot + 1)) {
            if (names.contains(name.substring(dot + 1))) return true;
        }
        return false;
    }

    /** FNV-1a over the name read backwards; must match Blocklist.kt. */
    private static long hash(String name) {
        long hash = 0xcbf29ce484222325L;
        for (int i = name.length() - 1; i >= 0; i--) {
            hash = (hash ^ name.charAt(i)) * 0x100000001b3L;
        }
        return hash;
    }
}
