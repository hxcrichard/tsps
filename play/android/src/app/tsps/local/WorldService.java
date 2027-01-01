package app.tsps.local;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class WorldService extends Service {
    static final String STOP = "app.tsps.local.STOP";
    static final String SWITCH = "app.tsps.local.SWITCH";
    static final String PROFILE = "profile";
    static volatile String state = "Stopped";
    static volatile String address;
    static volatile String active;
    static volatile String lastBackup;
    static volatile Snapshot snapshot;
    static final String adminToken = token();

    static final class Snapshot {
        final String name;
        final List<String> players;

        Snapshot(String name, List<String> players) {
            this.name = name;
            this.players = List.copyOf(players);
        }
    }

    private volatile Process process;
    private volatile boolean stopping;
    private volatile String nextProfile;
    private volatile long stopTime;
    private volatile long processGeneration;
    private Thread host;
    private PowerManager.WakeLock wakeLock;
    private ScheduledExecutorService monitor;

    private static String token() {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        StringBuilder result = new StringBuilder(64);
        for (byte value : random) result.append(String.format("%02x", value & 0xff));
        return result.toString();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action) || SWITCH.equals(action)) {
            if (host != null) requestStop(SWITCH.equals(action) ? intent.getStringExtra(PROFILE) : null);
            else stopSelf();
            return START_NOT_STICKY;
        }
        if (host != null) return START_NOT_STICKY;

        active = WorldFiles.selected(this);
        address = null;
        snapshot = null;
        state = "Starting";
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("world", "World hosting", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, notification());
        wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TSPS:LocalWorld");
        wakeLock.acquire();
        monitor = Executors.newSingleThreadScheduledExecutor();
        monitor.scheduleWithFixedDelay(this::updateStatus, 0, 3, TimeUnit.SECONDS);
        host = new Thread(this::runWorld, "tsps-world");
        host.start();
        return START_NOT_STICKY;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, WorldService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        Snapshot world = snapshot;
        String id = active;
        String title = world != null ? world.name : id == null ? "TSPS Local" : WorldFiles.name(WorldFiles.root(this, id));
        String detail = state.equals("Online") && world != null
            ? world.players.size() + (world.players.size() == 1 ? " player online" : " players online") : state;
        return new Notification.Builder(this, "world")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(detail)
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "Stop world", stop).build())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build();
    }

    static Snapshot readStatus() throws Exception {
        HttpURLConnection connection = (HttpURLConnection) URI.create("http://127.0.0.1:49601/status").toURL().openConnection();
        try {
            connection.setRequestProperty("Authorization", "Bearer " + adminToken);
            connection.setConnectTimeout(800);
            connection.setReadTimeout(1500);
            try (InputStream input = connection.getInputStream()) {
                JSONObject status = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
                JSONArray names = status.getJSONArray("players");
                List<String> players = new ArrayList<>(names.length());
                for (int i = 0; i < names.length(); i++) players.add(names.getString(i));
                return new Snapshot(status.getString("name"), players);
            }
        } finally {
            connection.disconnect();
        }
    }

    private void updateStatus() {
        long generation = processGeneration;
        try {
            Snapshot update = readStatus();
            if (generation != processGeneration) return;
            snapshot = update;
            if (stopping && System.currentTimeMillis() - stopTime > 45000) {
                state = "Save not confirmed. Retry Stop world";
            } else if (!stopping) {
                state = "Online";
            }
        } catch (Exception ignored) {
            // The private listener closes before a restart or while writing the backup.
        }
        if (active != null) getSystemService(NotificationManager.class).notify(1, notification());
    }

    private void runWorld() {
        try {
            WorldFiles.prepare(this);
            if (!WorldFiles.hasCache(WorldFiles.cache(this))) throw new IOException("Import the game cache first.");
            File shared = WorldFiles.shared(this);
            File entry = new File(shared, "host.cjs");
            try (InputStream script = getAssets().open("host.cjs")) {
                Files.copy(script, entry.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            File runtime = new File(getApplicationInfo().nativeLibraryDir);
            File libraries = WorldFiles.runtimeLibraries(this);
            File questHelper = WorldFiles.questHelper(this);
            while (active != null) {
                String id = active;
                File root = WorldFiles.root(this, id);
                ProcessBuilder command = new ProcessBuilder(new File(runtime, "libtsps_node.so").getPath(),
                    "--max-old-space-size=2560", entry.getPath());
                command.directory(new File(root, "server"));
                command.redirectErrorStream(true);
                command.redirectOutput(new File(root, "world.log"));
                command.environment().put("LD_LIBRARY_PATH", libraries.getPath());
                address = WorldNetwork.wifiAddress(this);
                String bindAddress = address == null ? "127.0.0.1" : address;
                command.environment().put("HOST", bindAddress);
                command.environment().put("WEBSOCKET_BIND_HOST", bindAddress);
                command.environment().put("TSPS_CLIENT_ROOT", new File(shared, "client").getPath());
                command.environment().put("WORLD_ADMIN_TOKEN", adminToken);
                if (questHelper != null) {
                    command.environment().put("QUEST_HELPER_ANDROID_LAUNCHER", new File(runtime, "libtsps_quest_helper.so").getPath());
                    command.environment().put("QUEST_HELPER_ANDROID_JAVA_HOME", new File(questHelper, "java").getPath());
                    command.environment().put("QUEST_HELPER_ANDROID_BRIDGE", new File(questHelper, "bridge").getPath());
                    command.environment().put("QUEST_HELPER_HEAP_MB", "384");
                    command.environment().put("QUEST_HELPER_MAX_SESSIONS", "24");
                    command.environment().put("TMPDIR", getCacheDir().getPath());
                }
                processGeneration++;
                Process started = command.start();
                process = started;
                if (stopping) sendStop(started);
                int result = started.waitFor();
                process = null;
                processGeneration++;
                snapshot = null;
                if (result == 75 && !stopping) {
                    state = "Restarting";
                    continue;
                }
                if (result != 0 && result != 75) throw new IOException("The server exited (" + result + "). See World log.");
                if (!stopping) break;

                state = "Backing up to Downloads";
                lastBackup = WorldBackups.save(this, id);
                String target = nextProfile;
                if (target == null) break;
                WorldFiles.select(this, target);
                active = target;
                nextProfile = null;
                stopping = false;
                state = "Starting";
            }
            state = "Stopped";
        } catch (Exception failure) {
            state = failure.getMessage() == null ? "World failed. See World log." : failure.getMessage();
        } finally {
            active = null;
            address = null;
            snapshot = null;
            stopSelf();
        }
    }

    private void requestStop(String target) {
        if (process == null && stopping) return;
        nextProfile = target;
        stopping = true;
        stopTime = System.currentTimeMillis();
        state = "Saving and stopping";
        Process running = process;
        if (running != null) new Thread(() -> sendStop(running), "tsps-stop").start();
    }

    private static void sendStop(Process running) {
        try {
            running.getOutputStream().write("stop\n".getBytes(StandardCharsets.UTF_8));
            running.getOutputStream().flush();
        } catch (IOException ignored) {
            // The hosting thread will observe the process exit.
        }
    }

    @Override public void onDestroy() {
        if (!stopping && process != null) requestStop(null);
        if (monitor != null) monitor.shutdownNow();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
}
