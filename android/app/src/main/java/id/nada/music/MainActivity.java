package id.nada.music;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.KeyEvent;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.androidgamesdk.GameActivity;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** The window. Everything it shows is drawn by the Rust library, which GameActivity starts. */
public class MainActivity extends GameActivity {
    static {
        System.loadLibrary("ytm_rs");
    }

    private static final int PICK_FILES = 1;
    private static final int PICK_FOLDER = 2;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Android draws the app under the status and navigation bars, and the keyboard over
        // it. The Rust side knows nothing of them: shrink its surface to what's left free.
        View content = findViewById(android.R.id.content);
        ViewCompat.setOnApplyWindowInsetsListener(content, (view, insets) -> {
            Insets taken = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            view.setPadding(taken.left, taken.top, taken.right, taken.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        // Back (the button or the swipe) is the Rust side's Esc: it closes what's open, then
        // goes back a page. Leaving the app is Home's.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                press(KeyEvent.KEYCODE_ESCAPE);
            }
        });
        // For the player's notification, which Android 13 and later ask the user about.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 0);
        }
    }

    private void press(int key) {
        long now = SystemClock.uptimeMillis();
        onKeyDown(key, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0));
        onKeyUp(key, new KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0));
    }

    private final Handler handler = new Handler(Looper.getMainLooper());

    /**
     * What the Rust side asks for, by leaving a file in the app's folder:
     * login.request, a sign-in page (login.rs): its address, where it lands once signed in,
     * the cookie only a signed-in session has, and whether it wants every cookie or that one;
     * pick.request, Android's picker (rfd.rs): "file", "files" or "folder";
     * and media.state, once a song plays: the service that keeps it playing out of sight.
     */
    private final Runnable lookForRequests = new Runnable() {
        @Override
        public void run() {
            File login = new File(getFilesDir(), "login.request");
            if (login.exists()) {
                try {
                    List<String> lines = Files.readAllLines(login.toPath(), StandardCharsets.UTF_8);
                    if (lines.size() >= 4) {
                        startActivity(new Intent(MainActivity.this, LoginActivity.class)
                                .putExtra("start", lines.get(0))
                                .putExtra("home", lines.get(1))
                                .putExtra("cookie", lines.get(2))
                                .putExtra("all", lines.get(3).equals("all")));
                    }
                } catch (Exception e) {
                    // Asked again by the next press.
                }
                login.delete();
            }
            File pick = new File(getFilesDir(), "pick.request");
            if (pick.exists()) {
                try {
                    String kind = new String(Files.readAllBytes(pick.toPath()), StandardCharsets.UTF_8).trim();
                    if (kind.equals("folder")) {
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER);
                    } else {
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("*/*")
                                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, kind.equals("files")), PICK_FILES);
                    }
                } catch (Exception e) {
                    answerPick(new ArrayList<>());
                }
                pick.delete();
            }
            if (!PlaybackService.running) {
                try {
                    File state = new File(getFilesDir(), "media.state");
                    String[] lines = state.exists() ? new String(Files.readAllBytes(state.toPath()), StandardCharsets.UTF_8).split("\n", -1) : new String[0];
                    if (lines.length > 2 && lines[2].equals("1")) {
                        startForegroundService(new Intent(MainActivity.this, PlaybackService.class));
                    }
                } catch (Exception e) {
                    // Looked at again in half a second.
                }
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(lookForRequests);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(lookForRequests);
        super.onPause();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_FILES && request != PICK_FOLDER) {
            return;
        }
        List<Uri> picked = new ArrayList<>();
        if (result == RESULT_OK && data != null) {
            ClipData many = data.getClipData();
            if (many != null) {
                for (int i = 0; i < many.getItemCount(); i++) {
                    picked.add(many.getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                picked.add(data.getData());
            }
        }
        // Copying a large file takes a while: not on the thread that draws.
        new Thread(() -> {
            List<String> paths = new ArrayList<>();
            for (Uri uri : picked) {
                try {
                    paths.add(request == PICK_FOLDER ? folderPath(uri) : copyToCache(uri));
                } catch (Exception e) {
                    // Left out: the Rust side gets the ones that could be read.
                }
            }
            answerPick(paths);
        }).start();
    }

    /**
     * The Rust side reads files by their path, and the picker gives none: the path of a
     * folder on the phone's own storage is worked out from its id ("primary:Music/Mine").
     */
    private String folderPath(Uri tree) throws Exception {
        String id = DocumentsContract.getTreeDocumentId(tree);
        if (!id.startsWith("primary:")) {
            throw new Exception("not on the phone's own storage");
        }
        return "/storage/emulated/0/" + id.substring("primary:".length());
    }

    /** A picked file, copied to the app's cache under its own name. */
    private String copyToCache(Uri uri) throws Exception {
        String name = "picked";
        try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) {
                name = c.getString(0).replace('/', '_');
            }
        }
        File dir = new File(getCacheDir(), "picked");
        dir.mkdirs();
        File to = new File(dir, name);
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            Files.copy(in, to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return to.getAbsolutePath();
    }

    /** One path a line; none for a picker closed without a choice. */
    private void answerPick(List<String> paths) {
        try {
            File tmp = new File(getFilesDir(), "pick.result.tmp");
            Files.write(tmp.toPath(), (String.join("\n", paths) + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), new File(getFilesDir(), "pick.result").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            // Nothing to tell it with.
        }
    }

    /**
     * The keyboard's own Enter (Search, Done, Go) is an "editor action", not a key and not
     * text, so the Rust side never hears of it. It gets the Enter key instead.
     */
    @Override
    public void onEditorAction(int action) {
        press(KeyEvent.KEYCODE_ENTER);
    }
}
