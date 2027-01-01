package app.tsps.local;

import android.content.Context;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class WorldFiles {
    private static final String ORIGINAL = "default";
    private static final String PREFS = "world-profiles";

    static File shared(Context context) {
        return new File(context.getFilesDir(), "engine");
    }

    private static File worlds(Context context) {
        return new File(context.getFilesDir(), "worlds");
    }

    static File root(Context context, String id) {
        if (id == null || !id.matches("default|[a-f0-9-]{36}")) throw new IllegalArgumentException("Invalid world profile.");
        return new File(worlds(context), id);
    }

    static File cache(Context context) throws IOException {
        String target = Files.readString(new File(shared(context), "server/target.txt").toPath()).trim();
        if (!target.matches("osrs-[0-9]+_[0-9-]+")) throw new IOException("Invalid cache target.");
        return new File(shared(context), "caches/" + target);
    }

    static synchronized void prepare(Context context) throws IOException {
        File shared = shared(context);
        File marker = new File(shared, ".engine-ready");
        if (!marker.isFile()) {
            try (InputStream asset = context.getAssets().open("engine.zip")) {
                extract(asset, shared);
            }
            Files.writeString(marker.toPath(), "1");
        }
        String installedApk = context.getApplicationInfo().sourceDir;
        File pluginsVersion = new File(shared, ".plugins-apk");
        if (!pluginsVersion.isFile() || !installedApk.equals(Files.readString(pluginsVersion.toPath()))) {
            updatePlugins(context, new File(shared, "server/plugins"));
            for (String id : list(context)) updatePlugins(context, new File(root(context, id), "server/plugins"));
            Files.writeString(pluginsVersion.toPath(), installedApk);
        }
        File clientVersion = new File(shared, ".client-apk");
        if (!clientVersion.isFile() || !installedApk.equals(Files.readString(clientVersion.toPath()))) {
            try (InputStream asset = context.getAssets().open("client.zip")) {
                extract(asset, new File(shared, "client"));
            }
            Files.writeString(clientVersion.toPath(), installedApk);
        }

        File original = root(context, ORIGINAL);
        File originalServer = new File(original, "server");
        File previousCache = new File(originalServer, "caches");
        File sharedCache = new File(shared, "caches");
        if (previousCache.isDirectory() && !Files.isSymbolicLink(previousCache.toPath()) && !sharedCache.exists()) {
            Files.move(previousCache.toPath(), sharedCache.toPath(), StandardCopyOption.ATOMIC_MOVE);
        }
        Files.createDirectories(sharedCache.toPath());
        if (originalServer.isDirectory()) {
            linkIfAbsent(previousCache.toPath(), sharedCache.toPath());
        } else if (list(context).isEmpty()) {
            String initial = stage(context).getName();
            File temporary = new File(worlds(context), initial);
            try {
                seed(context, temporary);
                setName(temporary, "My TSPS World");
                Files.move(temporary.toPath(), original.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception failure) {
                removeTree(temporary.toPath());
                throw new IOException("Could not create the first profile.", failure);
            }
        }
    }

    static List<String> list(Context context) {
        List<String> result = new ArrayList<>();
        File[] folders = worlds(context).listFiles();
        if (folders != null) for (File folder : folders) {
            String id = folder.getName();
            if (id.matches("default|[a-f0-9-]{36}") && folder.isDirectory()
                && new File(folder, "server/target.txt").isFile()) result.add(id);
        }
        result.sort(Comparator.naturalOrder());
        return result;
    }

    static String selected(Context context) {
        String remembered = context.getSharedPreferences(PREFS, 0).getString("selected", ORIGINAL);
        List<String> profiles = list(context);
        return profiles.contains(remembered) ? remembered : profiles.isEmpty() ? ORIGINAL : profiles.get(0);
    }

    static void select(Context context, String id) {
        if (!list(context).contains(id)) throw new IllegalArgumentException("World profile is missing.");
        context.getSharedPreferences(PREFS, 0).edit().putString("selected", id).apply();
    }

    static File stage(Context context) throws IOException {
        Files.createDirectories(worlds(context).toPath());
        return Files.createTempDirectory(worlds(context).toPath(), ".profile-").toFile();
    }

    static String publish(Context context, File stage) throws IOException {
        String id = UUID.randomUUID().toString();
        Files.move(stage.toPath(), root(context, id).toPath(), StandardCopyOption.ATOMIC_MOVE);
        return id;
    }

    static void seed(Context context, File folder) throws IOException {
        File server = new File(folder, "server");
        File source = new File(shared(context), "server");
        Files.createDirectories(server.toPath());
        for (String directory : new String[]{"data", "plugins"}) {
            copyTree(new File(source, directory).toPath(), new File(server, directory).toPath());
        }
        for (String file : new String[]{"target.txt", "package.json"}) {
            Files.copy(new File(source, file).toPath(), new File(server, file).toPath());
        }
        for (String part : new String[]{"dist", "node_modules"}) {
            linkIfAbsent(new File(server, part).toPath(), new File(source, part).toPath());
        }
        linkIfAbsent(new File(server, "caches").toPath(), new File(shared(context), "caches").toPath());
    }

    static String create(Context context, String name, String settingsFrom) throws Exception {
        File stage = stage(context);
        try {
            seed(context, stage);
            if (settingsFrom != null) {
                File source = config(root(context, settingsFrom)).getParentFile();
                File destination = config(stage).getParentFile();
                for (String filename : new String[]{"world.local.json", "npc-drops-custom.json", "reward-overrides.local.json"}) {
                    File settings = new File(source, filename);
                    if (settings.isFile()) Files.copy(settings.toPath(), new File(destination, filename).toPath());
                }
            }
            setName(stage, name);
            return publish(context, stage);
        } finally {
            removeTree(stage.toPath());
        }
    }

    private static File config(File world) {
        return new File(world, "server/data/definitions/world.local.json");
    }

    static String name(File world) {
        try {
            File config = config(world);
            if (config.isFile()) return new JSONObject(Files.readString(config.toPath())).optString("name", "My TSPS World");
        } catch (Exception ignored) {}
        return "My TSPS World";
    }

    static void setName(File world, String name) throws Exception {
        if (name.isBlank() || name.length() > 60) throw new IOException("Enter a world name from 1 to 60 characters.");
        File config = config(world);
        JSONObject json = config.isFile() ? new JSONObject(Files.readString(config.toPath())) : new JSONObject();
        json.put("name", name);
        Path pending = Files.createTempFile(config.toPath().getParent(), ".name-", ".json");
        try {
            Files.writeString(pending, json.toString(2));
            Files.move(pending, config.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static void linkIfAbsent(Path link, Path target) throws IOException {
        if (!Files.exists(link, LinkOption.NOFOLLOW_LINKS)) Files.createSymbolicLink(link, target);
    }

    private static void updatePlugins(Context context, File target) throws IOException {
        try (InputStream asset = context.getAssets().open("plugin-updates.zip")) {
            extract(asset, target);
        }
    }

    private static void copyTree(Path source, Path destination) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                Path target = destination.resolve(source.relativize(path));
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(target);
                else Files.copy(path, target);
            }
        }
    }

    static void removeTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.delete(path);
        }
    }

    static void extract(InputStream input, File folder) throws IOException {
        Files.createDirectories(folder.toPath());
        try (ZipInputStream zip = new ZipInputStream(input)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                File file = archiveFile(folder, entry.getName());
                if (entry.isDirectory()) Files.createDirectories(file.toPath());
                else {
                    Files.createDirectories(file.getParentFile().toPath());
                    Files.copy(zip, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    static File archiveFile(File folder, String name) throws IOException {
        File file = new File(folder, name);
        if (!file.getCanonicalPath().startsWith(folder.getCanonicalPath() + File.separator)) {
            throw new IOException("Invalid archive path.");
        }
        return file;
    }

    static boolean hasCache(File folder) {
        for (String name : new String[]{"main_file_cache.dat2", "main_file_cache.idx255", "keys.json", "info.json"}) {
            if (!new File(folder, name).isFile()) return false;
        }
        return true;
    }

    static File questHelper(Context context) throws IOException {
        File launcher = new File(context.getApplicationInfo().nativeLibraryDir, "libtsps_quest_helper.so");
        if (!launcher.isFile()) return null;
        File folder = new File(shared(context), "quest-helper");
        File marker = new File(folder, ".apk");
        String apk = context.getApplicationInfo().sourceDir;
        if (!marker.isFile() || !apk.equals(Files.readString(marker.toPath()))) {
            try (InputStream asset = context.getAssets().open("quest-helper.zip")) {
                extract(asset, folder);
            }
            Files.writeString(marker.toPath(), apk);
        }
        return folder;
    }

    static File runtimeLibraries(Context context) throws IOException {
        File folder = new File(context.getFilesDir(), "runtime-libraries");
        Files.createDirectories(folder.toPath());
        File installed = new File(context.getApplicationInfo().nativeLibraryDir);
        try (InputStream manifest = context.getAssets().open("runtime-libraries.txt")) {
            for (String entry : new String(manifest.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String[] names = entry.split(" ", 2);
                File link = new File(folder, names[0]);
                if (Files.isSymbolicLink(link.toPath())) Files.delete(link.toPath());
                Files.createSymbolicLink(link.toPath(), new File(installed, names[1]).toPath());
            }
        }
        return folder;
    }
}
