package incari.tools.shaders;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jspecify.annotations.Nullable;

/**
 * The shader files in the game's jar, and Incari's own in Incari's pack, named the way the game names them at run time: a stage by
 * the file's id without extension ({@code minecraft:core/gui}), an include by its file name under
 * {@code shaders/include} ({@code minecraft:globals.glsl}), a post effect by its file name under
 * {@code post_effect} ({@code minecraft:blur}).
 */
final class GameShaderFiles {

    private final Map<String, String> vertex = new HashMap<>();
    private final Map<String, String> fragment = new HashMap<>();
    private final Map<String, String> includes = new HashMap<>();
    private final Map<String, String> postEffects = new TreeMap<>();

    static GameShaderFiles read(Path clientJar) throws IOException {
        GameShaderFiles files = new GameShaderFiles();
        try (ZipFile jar = new ZipFile(clientJar.toFile())) {
            Enumeration<? extends ZipEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory()) {
                    files.add(entry.getName(), jar, entry);
                }
            }
        }
        files.addIncariPack();
        return files;
    }

    /**
     * Incari's own shaders, from Incari's pack on the class path ({@code IncariPack}): listed in
     * its {@code files.txt}, since a class path can't be listed.
     */
    private void addIncariPack() throws IOException {
        String root = "/incari-pack/";
        try (InputStream list = GameShaderFiles.class.getResourceAsStream(root + "files.txt")) {
            if (list == null) {
                throw new IOException("Incari's pack isn't on the class path");
            }
            for (String line : new String(list.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .toList()) {
                String entry = line.trim();
                if (entry.isEmpty() || entry.startsWith("#")) {
                    continue;
                }
                // "<path> = <file>": the file is served at the path (Incari's shaders are kept as
                // .frag/.vert, never in the game's .fsh/.vsh, and served as the game names them).
                int equals = entry.indexOf('=');
                String path = equals < 0 ? entry : entry.substring(0, equals).trim();
                String file = equals < 0 ? entry : entry.substring(equals + 1).trim();
                try (InputStream in = GameShaderFiles.class.getResourceAsStream(root + file)) {
                    if (in == null) {
                        throw new IOException("Incari's pack lists " + file + ", which isn't there");
                    }
                    add(path, new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
    }

    private void add(String name, ZipFile jar, ZipEntry entry) throws IOException {
        // Only shaders and post effects are read: the jar holds thousands of other files.
        if (name.startsWith("assets/") && (name.contains("/shaders/") || name.contains("/post_effect/"))) {
            add(name, text(jar, entry));
        }
    }

    private void add(String name, String text) {
        // assets/<namespace>/<path>
        String[] parts = name.split("/", 3);
        if (parts.length < 3 || !parts[0].equals("assets")) {
            return;
        }
        String namespace = parts[1];
        String path = parts[2];
        if (path.startsWith("shaders/include/") && path.endsWith(".glsl")) {
            includes.put(namespace + ":" + path.substring("shaders/include/".length()), text);
        } else if (path.startsWith("shaders/") && path.endsWith(".vsh")) {
            vertex.put(namespace + ":" + strip(path, "shaders/", ".vsh"), text);
        } else if (path.startsWith("shaders/") && path.endsWith(".fsh")) {
            fragment.put(namespace + ":" + strip(path, "shaders/", ".fsh"), text);
        } else if (path.startsWith("post_effect/") && path.endsWith(".json")) {
            postEffects.put(namespace + ":" + strip(path, "post_effect/", ".json"), text);
        }
    }

    private static String strip(String path, String prefix, String suffix) {
        return path.substring(prefix.length(), path.length() - suffix.length());
    }

    private static String text(ZipFile jar, ZipEntry entry) throws IOException {
        try (InputStream in = jar.getInputStream(entry)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Nullable
    String shader(ShaderType type, String id) {
        return (type == ShaderType.VERTEX ? vertex : fragment).get(id);
    }

    Map<String, String> includes() {
        return includes;
    }

    /** Post effect JSON by id, sorted. */
    Map<String, String> postEffects() {
        return postEffects;
    }

    int shaderCount() {
        return vertex.size() + fragment.size();
    }
}
