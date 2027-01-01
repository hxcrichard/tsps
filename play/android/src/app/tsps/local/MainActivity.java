package app.tsps.local;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.io.File;
import java.io.InputStream;
import java.io.IOException;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout panel;
    private TextView world;
    private TextView status;
    private TextView players;
    private TextView backup;
    private Button start;
    private Button stop;
    private Button play;
    private Button settings;
    private Button share;
    private Button qr;
    private Button switchWorld;
    private Button create;
    private Button rename;
    private Button delete;
    private Button saveBackup;
    private Button restore;
    private static final String STOPPED_SETTINGS = "http://127.0.0.1:49602";
    private Process settingsProcess; // Accessed on the worker.
    private boolean stoppedSettingsOpen;
    private WebView web;
    private boolean prepared;
    private boolean ready;
    private boolean working;
    private String setupError;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            updateDashboard();
            main.postDelayed(this, 1200);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        dashboard();
        worker.execute(() -> {
            try {
                WorldFiles.prepare(this);
                boolean hasCache = WorldFiles.hasCache(WorldFiles.cache(this));
                main.post(() -> {
                    prepared = true;
                    ready = hasCache;
                    dashboard();
                });
            } catch (Exception problem) {
                main.post(() -> { setupError = problem.getMessage(); updateDashboard(); });
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        main.post(refresh);
    }

    @Override protected void onStop() {
        main.removeCallbacks(refresh);
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (web != null) web.destroy();
        worker.execute(this::closeSettingsProcess);
        worker.shutdown();
        super.onDestroy();
    }

    private void dashboard() {
        if (web != null) { web.destroy(); web = null; }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(20), dp(24), dp(24));
        panel.setBackgroundColor(Color.rgb(20, 24, 24));
        scroll.addView(panel);
        setContentView(scroll);
        applyImmersive(getWindow());
        label("TSPS Local", 31);

        if (!ready) {
            label("Import a matching TSPS cache ZIP to play.", 16);
            Button importCache = button("Import game cache", () -> chooseZip(10));
            importCache.setEnabled(prepared);
        }

        world = label("", 23);
        status = label("", 16);
        players = label("", 16);
        backup = label("", 14);
        play = button("Play", () -> openWeb(WorldNetwork.LOCAL_PLAY));
        start = button("Start world", this::startWorld);
        stop = button("Stop world", () -> startService(new Intent(this, WorldService.class).setAction(WorldService.STOP)));
        share = button("Share join link", this::shareLink);
        qr = button("Join QR code", this::showQr);
        settings = button("World settings", this::openSettings);

        label("World profiles", 22);
        switchWorld = button("Switch world", this::chooseWorld);
        create = button("Create world", this::createDialog);
        rename = button("Rename selected world", this::renameDialog);
        delete = button("Delete selected world", this::deleteDialog);
        saveBackup = button("Back up selected world", this::backupSelected);
        restore = button("Restore as new world", () -> chooseZip(12));
        button("World log", this::showLog);
        updateDashboard();
    }

    private void startWorld() {
        startForegroundService(new Intent(this, WorldService.class));
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 11);
        }
    }

    private void updateDashboard() {
        if (web != null || status == null) return;
        String state = WorldService.state;
        boolean hosting = WorldService.active != null;
        boolean online = hosting && state.equals("Online");
        WorldService.Snapshot snapshot = WorldService.snapshot;
        if (prepared) {
            String selected = WorldFiles.selected(this);
            world.setText(snapshot == null ? WorldFiles.name(WorldFiles.root(this, selected)) : snapshot.name);
        }
        boolean sharing = online && joinUrl() != null;
        String hostingState = online && !sharing ? "Online on this phone · Wi-Fi sharing unavailable" : state;
        status.setText(setupError != null ? setupError : !prepared ? "Preparing the app…" : hostingState);
        players.setText(snapshot == null || !online ? "Online players —"
            : "Online players  " + snapshot.players.size() +
                (snapshot.players.isEmpty() ? "" : "\n" + String.join("\n", snapshot.players)));
        backup.setText(WorldService.lastBackup == null ? "" : "Latest backup in Downloads\n" + WorldService.lastBackup);
        backup.setVisibility(WorldService.lastBackup == null ? View.GONE : View.VISIBLE);
        start.setEnabled(!working && ready && !hosting);
        stop.setEnabled(hosting && !state.equals("Saving and stopping") && !state.equals("Backing up to Downloads"));
        play.setEnabled(online);
        settings.setEnabled(!working && (online || (prepared && !hosting)));
        share.setEnabled(sharing);
        qr.setEnabled(sharing);
        boolean hasProfiles = prepared && !working;
        switchWorld.setEnabled(hasProfiles && (!hosting || online));
        create.setEnabled(hasProfiles);
        restore.setEnabled(hasProfiles);
        rename.setEnabled(hasProfiles && !hosting);
        delete.setEnabled(hasProfiles && !hosting && WorldFiles.list(this).size() > 1);
        saveBackup.setEnabled(hasProfiles && !hosting);
    }

    private void chooseWorld() {
        List<String> profiles = WorldFiles.list(this);
        String[] choices = new String[profiles.size()];
        String selected = WorldFiles.selected(this);
        for (int i = 0; i < profiles.size(); i++) {
            String id = profiles.get(i);
            choices[i] = WorldFiles.name(WorldFiles.root(this, id)) + (id.equals(selected) ? "  (selected)" : "");
        }
        showDialog(new AlertDialog.Builder(this).setTitle("Switch world").setItems(choices, (dialog, index) -> {
            String id = profiles.get(index);
            if (selected.equals(id)) return;
            if (WorldService.active == null) {
                WorldFiles.select(this, id);
                updateDashboard();
            } else {
                confirmSwitch(id);
            }
        }).setNegativeButton("Cancel", null).create());
    }

    private void confirmSwitch(String id) {
        runTask("Checking who is online…", () -> {
            WorldService.Snapshot snapshot;
            try { snapshot = WorldService.readStatus(); }
            catch (Exception unavailable) { snapshot = null; }
            WorldService.Snapshot current = snapshot;
            main.post(() -> {
                if (WorldService.active == null) {
                    WorldFiles.select(this, id);
                    updateDashboard();
                    return;
                }
                if (current != null && current.players.isEmpty()) {
                    switchTo(id);
                    return;
                }
                String message = current == null
                    ? "The player count is unavailable. Switching will save and stop the current world."
                    : "Players online: " + String.join(", ", current.players) +
                      ". Switching disconnects them after saving and backing up this world.";
                showDialog(new AlertDialog.Builder(this).setTitle("Switch to " + WorldFiles.name(WorldFiles.root(this, id)) + "?")
                    .setMessage(message).setNegativeButton("Stay here", null)
                    .setPositiveButton("Switch world", (dialog, which) -> switchTo(id)).create());
            });
        });
    }

    private void switchTo(String id) {
        startService(new Intent(this, WorldService.class).setAction(WorldService.SWITCH).putExtra(WorldService.PROFILE, id));
    }

    private void createDialog() {
        final String selected = WorldFiles.selected(this);
        showDialog(new AlertDialog.Builder(this).setTitle("Create world")
            .setItems(new String[]{"Start fresh", "Copy selected world’s settings"}, (dialog, which) ->
                askName("Name the new world", "", name -> runTask("Creating world…", () -> {
                    String id = WorldFiles.create(this, name, which == 1 ? selected : null);
                    if (WorldService.active == null) WorldFiles.select(this, id);
                    main.post(() -> toast("World created"));
                })))
            .setNegativeButton("Cancel", null).create());
    }

    private void renameDialog() {
        String selected = WorldFiles.selected(this);
        File root = WorldFiles.root(this, selected);
        askName("Rename world", WorldFiles.name(root), name -> runTask("Renaming world…", () -> {
            if (WorldService.active != null) throw new IllegalStateException("Stop hosting before renaming a profile.");
            WorldFiles.setName(root, name);
        }));
    }

    private void deleteDialog() {
        String selected = WorldFiles.selected(this);
        File root = WorldFiles.root(this, selected);
        showDialog(new AlertDialog.Builder(this).setTitle("Delete " + WorldFiles.name(root) + "?")
            .setMessage("This permanently deletes this profile and its player saves. Backups in Downloads are kept.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete world", (dialog, which) ->
                runTask("Deleting world…", () -> {
                    if (WorldService.active != null) throw new IllegalStateException("Stop hosting before deleting a profile.");
                    List<String> other = WorldFiles.list(this);
                    other.remove(selected);
                    if (other.isEmpty()) throw new IllegalStateException("Keep at least one world profile.");
                    WorldFiles.select(this, other.get(0));
                    WorldFiles.removeTree(root.toPath());
                })).create());
    }

    private void backupSelected() {
        String selected = WorldFiles.selected(this);
        runTask("Backing up to Downloads…", () -> {
            if (WorldService.active != null) throw new IllegalStateException("Stop hosting before making a manual backup.");
            WorldService.lastBackup = WorldBackups.save(this, selected);
        });
    }

    private interface NameAction { void run(String name); }

    private void askName(String title, String initial, NameAction action) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setText(initial);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty() || name.length() > 60) {
                input.setError("Enter a name from 1 to 60 characters.");
                return;
            }
            dialog.dismiss();
            action.run(name);
        }));
        showDialog(dialog);
    }

    private interface Task { void run() throws Exception; }

    private void runTask(String message, Task task) {
        if (working) return;
        working = true;
        setupError = message;
        updateDashboard();
        worker.execute(() -> {
            String error = null;
            try { task.run(); }
            catch (Exception problem) { error = problem.getMessage(); }
            String result = error;
            main.post(() -> {
                working = false;
                setupError = result;
                updateDashboard();
                if (result != null) toast(result);
            });
        });
    }

    private String joinUrl() {
        String address = WorldService.address;
        if (address == null || !address.equals(WorldNetwork.wifiAddress(this))) return null;
        return "http://" + address + ":" + WorldNetwork.WEB_PORT + "/";
    }

    private void shareLink() {
        String url = joinUrl();
        if (url == null) return;
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url);
        startActivity(Intent.createChooser(share, "Share join link"));
    }

    private void showQr() {
        String url = joinUrl();
        if (url == null) return;
        try {
            int size = 512;
            BitMatrix matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size);
            int[] pixels = new int[size * size];
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                pixels[y * size + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
            }
            ImageView image = new ImageView(this);
            image.setContentDescription("Scan to join " + url);
            image.setImageBitmap(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888));
            image.setAdjustViewBounds(true);
            showDialog(new AlertDialog.Builder(this).setTitle("Join on the same Wi-Fi").setView(image)
                .setPositiveButton("Done", null).create());
        } catch (Exception problem) { toast("Could not make the QR code."); }
    }

    private void openSettings() {
        String token = WorldService.adminToken;
        if (WorldService.active != null) {
            openWeb(WorldNetwork.ADMIN + "/?token=" + token);
            return;
        }
        File root = WorldFiles.root(this, WorldFiles.selected(this));
        runTask("Opening world settings…", () -> {
            try {
                File entry = new File(WorldFiles.shared(this), "stopped-settings.cjs");
                try (InputStream script = getAssets().open("stopped-settings.cjs")) {
                    Files.copy(script, entry.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                File runtime = new File(getApplicationInfo().nativeLibraryDir, "libtsps_node.so");
                ProcessBuilder command = new ProcessBuilder(runtime.getPath(), entry.getPath());
                command.directory(new File(root, "server"));
                command.redirectErrorStream(true);
                command.redirectOutput(new File(root, "settings.log"));
                command.environment().put("LD_LIBRARY_PATH", WorldFiles.runtimeLibraries(this).getPath());
                command.environment().put("WORLD_ADMIN_TOKEN", token);
                command.environment().put("TSPS_SETTINGS_CACHE", ready ? "1" : "0");
                settingsProcess = command.start();
                for (int attempt = 0; attempt < 60 && settingsProcess.isAlive(); attempt++) {
                    if (settingsAvailable(token)) {
                        main.post(() -> {
                            if (isDestroyed() || isFinishing()) return;
                            stoppedSettingsOpen = true;
                            openWeb(STOPPED_SETTINGS + "/?token=" + token);
                        });
                        return;
                    }
                    Thread.sleep(150);
                }
                throw new IOException("World settings could not open. See the settings log.");
            } catch (Exception error) {
                closeSettingsProcess();
                throw error;
            }
        });
    }

    private boolean settingsAvailable(String token) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(STOPPED_SETTINGS + "/api/settings-ready").toURL().openConnection();
            connection.setConnectTimeout(250);
            connection.setReadTimeout(250);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            return connection.getResponseCode() == 204;
        } catch (IOException ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void closeSettingsProcess() {
        if (settingsProcess == null) return;
        settingsProcess.destroyForcibly();
        try {
            settingsProcess.waitFor();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } finally {
            settingsProcess = null;
        }
    }

    private void openWeb(String url) {
        URI allowed = URI.create(url);
        web = new WebView(this);
        web.setFocusableInTouchMode(true);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri target = request.getUrl();
                return !"http".equals(target.getScheme()) || !allowed.getHost().equals(target.getHost()) || allowed.getPort() != target.getPort();
            }
        });
        setContentView(web);
        applyImmersive(getWindow());
        web.requestFocus();
        web.loadUrl(url);
    }

    private static void applyImmersive(Window window) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getDecorView().getWindowInsetsController();
            if (controller == null) return;
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsets.Type.systemBars());
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) applyImmersive(getWindow());
    }

    private void showDialog(AlertDialog dialog) {
        Window window = dialog.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dialog.show();
        applyImmersive(window);
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        window.getDecorView().post(() -> applyImmersive(window));
    }

    @Override public void onBackPressed() {
        if (web != null) {
            dashboard();
            if (stoppedSettingsOpen) {
                stoppedSettingsOpen = false;
                runTask("Closing world settings…", this::closeSettingsProcess);
            }
            return;
        }
        super.onBackPressed();
    }

    private void chooseZip(int request) {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip");
        startActivityForResult(picker, request);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == 12) {
            runTask("Restoring as a new profile…", () -> {
                String id = WorldBackups.restore(this, uri);
                if (WorldService.active == null) WorldFiles.select(this, id);
                main.post(() -> toast("Backup restored as a new world"));
            });
        } else if (requestCode == 10) {
            runTask("Importing cache…", () -> {
                try (InputStream source = getContentResolver().openInputStream(uri)) {
                    if (source == null) throw new IllegalStateException("Could not open the cache ZIP.");
                    File cache = WorldFiles.cache(this);
                    File pending = Files.createTempDirectory(cache.toPath().getParent(), ".cache-").toFile();
                    try {
                        WorldFiles.extract(source, pending);
                        if (!WorldFiles.hasCache(pending)) throw new IllegalStateException("The ZIP is missing the required cache files.");
                        Files.move(pending.toPath(), cache.toPath());
                    } finally {
                        WorldFiles.removeTree(pending.toPath());
                    }
                    main.post(() -> { ready = true; dashboard(); });
                }
            });
        }
    }

    private void showLog() {
        File file = new File(WorldFiles.root(this, WorldFiles.selected(this)), "world.log");
        String body;
        try (java.io.RandomAccessFile log = new java.io.RandomAccessFile(file, "r")) {
            int length = (int) Math.min(log.length(), 24000);
            log.seek(log.length() - length);
            byte[] data = new byte[length];
            log.readFully(data);
            body = new String(data, StandardCharsets.UTF_8);
        } catch (Exception ignored) { body = "No world log yet."; }
        ScrollView scroll = new ScrollView(this);
        TextView text = new TextView(this);
        text.setTextIsSelectable(true);
        text.setText(body);
        scroll.addView(text);
        showDialog(new AlertDialog.Builder(this).setTitle("World log").setView(scroll).setPositiveButton("Close", null).create());
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    private Button button(String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(view -> action.run());
        panel.addView(button);
        return button;
    }

    private TextView label(String title, int size) {
        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(size);
        label.setTextColor(Color.rgb(242, 232, 209));
        label.setPadding(0, dp(5), 0, dp(5));
        panel.addView(label);
        return label;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
