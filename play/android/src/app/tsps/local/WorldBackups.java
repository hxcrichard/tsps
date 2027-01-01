package app.tsps.local;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class WorldBackups {
    private static final String MANIFEST = "tsps-world.json";
    private static final long MAX_RESTORE_BYTES = 1024L * 1024 * 1024;

    static String save(Context context, String id) throws Exception {
        File root = WorldFiles.root(context, id);
        String name = WorldFiles.name(root);
        String slug = name.replaceAll("[^a-zA-Z0-9_-]+", "-");
        String filename = "TSPS-" + slug + "-" +
            LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss-SSS")) + ".zip";
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, filename);
        values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TSPS Local");
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Could not create the backup in Downloads.");
        try {
            try (OutputStream output = resolver.openOutputStream(uri);
                 ZipOutputStream zip = new ZipOutputStream(output)) {
                zip.putNextEntry(new ZipEntry(MANIFEST));
                zip.write(new JSONObject().put("format", 1).put("name", name).toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                Path data = new File(root, "server/data").toPath();
                try (var paths = Files.walk(data)) {
                    for (Path path : (Iterable<Path>) paths::iterator) {
                        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                        String leaf = path.getFileName().toString();
                        if (leaf.equals("world-admin.token") || leaf.equals("world-admin.restart.json")) continue;
                        zip.putNextEntry(new ZipEntry("data/" + data.relativize(path).toString().replace(File.separatorChar, '/')));
                        Files.copy(path, zip);
                        zip.closeEntry();
                    }
                }
            }
            ContentValues publish = new ContentValues();
            publish.put(MediaStore.Downloads.IS_PENDING, 0);
            if (resolver.update(uri, publish, null, null) != 1) throw new IOException("Could not publish the backup.");
            return filename;
        } catch (Exception failure) {
            resolver.delete(uri, null, null);
            throw failure;
        }
    }

    static String restore(Context context, Uri uri) throws Exception {
        File stage = WorldFiles.stage(context);
        try {
            WorldFiles.seed(context, stage);
            String name = null;
            long remaining = MAX_RESTORE_BYTES;
            int entries = 0;
            File server = new File(stage, "server");
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 ZipInputStream zip = new ZipInputStream(input)) {
                for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                    String entryName = entry.getName();
                    if (++entries > 30000) throw new IOException("The backup has too many files.");
                    if (entryName.equals(MANIFEST) && name == null && !entry.isDirectory()) {
                        byte[] metadata = zip.readNBytes(8193);
                        if (metadata.length > 8192) throw new IOException("Invalid backup manifest.");
                        JSONObject manifest = new JSONObject(new String(metadata, StandardCharsets.UTF_8));
                        if (manifest.getInt("format") != 1) throw new IOException("Unsupported backup format.");
                        name = manifest.getString("name");
                        continue;
                    }
                    if (!entryName.startsWith("data/") || entryName.contains("\\")
                        || entryName.substring(5).isEmpty() || entryName.contains("/../")) {
                        throw new IOException("Unexpected path in the backup.");
                    }
                    File target = WorldFiles.archiveFile(new File(server, "data"), entryName.substring(5));
                    if (entry.isDirectory()) {
                        Files.createDirectories(target.toPath());
                        continue;
                    }
                    Files.createDirectories(target.getParentFile().toPath());
                    try (OutputStream output = Files.newOutputStream(target.toPath())) {
                        byte[] block = new byte[16384];
                        for (int length; (length = zip.read(block)) != -1;) {
                            remaining -= length;
                            if (remaining < 0) throw new IOException("The backup is too large.");
                            output.write(block, 0, length);
                        }
                    }
                }
            }
            if (name == null) throw new IOException("This isn’t a TSPS Local world backup.");
            String restored = name.length() > 49 ? name.substring(0, 49) : name;
            WorldFiles.setName(stage, restored + " (restored)");
            return WorldFiles.publish(context, stage);
        } finally {
            WorldFiles.removeTree(stage.toPath());
        }
    }
}
