package id.nada.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * Keeps the player going with the app out of sight or the screen off, and shows it in the
 * notification and on the lock screen. The player itself is the Rust side: what it plays
 * is read from media.state, and what's asked of it written to media.command (ui/android.rs).
 */
public class PlaybackService extends Service {
    static volatile boolean running;

    private static final String CHANNEL = "playback";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private String shown = "";
    private boolean playing;
    private String artUrl = "";
    private Bitmap art;

    private final Runnable look = new Runnable() {
        @Override
        public void run() {
            try {
                File state = new File(getFilesDir(), "media.state");
                String text = state.exists() ? new String(Files.readAllBytes(state.toPath()), StandardCharsets.UTF_8) : "";
                if (!text.equals(shown)) {
                    shown = text;
                    show();
                }
            } catch (Exception e) {
                // Read again in a second.
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW));
        session = new MediaSession(this, "playback");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (!playing) {
                    command("toggle");
                }
            }

            @Override
            public void onPause() {
                if (playing) {
                    command("toggle");
                }
            }

            @Override
            public void onSkipToNext() {
                command("next");
            }

            @Override
            public void onSkipToPrevious() {
                command("prev");
            }
        });
        session.setActive(true);
        wake = ((PowerManager) getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nada:playback");
        wifi = ((WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nada:playback");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification("", ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(1, notification("", ""));
        }
        handler.post(look);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            command(intent.getAction());
        }
        return START_NOT_STICKY;
    }

    /** The app swiped away: the player goes with it. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stopSelf();
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(look);
        hold(false);
        session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** The phone stays awake and on Wi-Fi only while a song plays. */
    private void hold(boolean on) {
        if (on && !wake.isHeld()) {
            wake.acquire();
            wifi.acquire();
        } else if (!on && wake.isHeld()) {
            wake.release();
            wifi.release();
        }
    }

    private void command(String what) {
        try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), "media.command"), true)) {
            out.write((what + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // The press is lost.
        }
    }

    /** media.state: the title, the artists, 1 while playing, the length in seconds, the cover's address. */
    private void show() {
        String[] lines = shown.split("\n", -1);
        String title = lines.length > 0 ? lines[0] : "";
        String artist = lines.length > 1 ? lines[1] : "";
        playing = lines.length > 2 && lines[2].equals("1");
        long seconds = 0;
        try {
            seconds = lines.length > 3 ? Long.parseLong(lines[3]) : 0;
        } catch (NumberFormatException e) {
            // Unknown length.
        }
        String url = lines.length > 4 ? lines[4] : "";
        if (!url.equals(artUrl)) {
            artUrl = url;
            art = null;
            fetchArt(url);
        }
        hold(playing);
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist);
        if (seconds > 0) {
            meta.putLong(MediaMetadata.METADATA_KEY_DURATION, seconds * 1000);
        }
        if (art != null) {
            meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        }
        session.setMetadata(meta.build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build());
        getSystemService(NotificationManager.class).notify(1, notification(title, artist));
    }

    private void fetchArt(String url) {
        if (url.isEmpty()) {
            return;
        }
        new Thread(() -> {
            try (InputStream in = new URL(url).openStream()) {
                Bitmap got = BitmapFactory.decodeStream(in);
                handler.post(() -> {
                    // Not one for a song that has since given way to another.
                    if (url.equals(artUrl) && got != null) {
                        art = got;
                        show();
                    }
                });
            } catch (Exception e) {
                // No cover on the notification.
            }
        }).start();
    }

    private PendingIntent press(String what, int code) {
        return PendingIntent.getService(this, code, new Intent(this, PlaybackService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification(String title, String artist) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title.isEmpty() ? getString(R.string.app_name) : title)
                .setContentText(artist)
                .setLargeIcon(art)
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(playing)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_previous), "Previous", press("prev", 1)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play), playing ? "Pause" : "Play", press("toggle", 2)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_next), "Next", press("next", 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
                .build();
    }
}
