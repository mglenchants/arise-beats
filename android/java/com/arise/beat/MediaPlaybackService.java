package com.arise.beat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;
import android.util.Base64;
import android.view.KeyEvent;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

public class MediaPlaybackService extends MediaBrowserService {

    public static final String CHANNEL_ID = "arise_beat_playback";
    public static final int NOTIF_ID = 7701;

    private static final String PREFS_RESUME = "arise_media_resume";
    private static final String KEY_TITLE    = "title";
    private static final String KEY_ARTIST   = "artist";
    private static final String KEY_POS_MS   = "pos_ms";
    private static final String KEY_DUR_MS   = "dur_ms";
    private static final String ART_CACHE_FILE = "arise_resume_art.jpg";

    private static final String ROOT_RECENT = "arise_recent_root";
    private static final String ROOT_BROWSE = "arise_browse_root";
    private static final String MEDIA_ID_LAST = "arise_last_track";

    public static final String ACTION_UPDATE        = "com.arise.beat.ACTION_UPDATE";
    public static final String ACTION_PROGRESS      = "com.arise.beat.ACTION_PROGRESS";
    public static final String ACTION_PLAY          = "com.arise.beat.ACTION_PLAY";
    public static final String ACTION_PAUSE         = "com.arise.beat.ACTION_PAUSE";
    public static final String ACTION_TOGGLE        = "com.arise.beat.ACTION_TOGGLE";
    public static final String ACTION_NEXT          = "com.arise.beat.ACTION_NEXT";
    public static final String ACTION_PREV          = "com.arise.beat.ACTION_PREV";
    public static final String ACTION_STOP          = "com.arise.beat.ACTION_STOP";
    public static final String ACTION_DETACH_PAUSED = "com.arise.beat.ACTION_DETACH_PAUSED";

    public static final String EXTRA_TITLE   = "title";
    public static final String EXTRA_ARTIST  = "artist";
    public static final String EXTRA_PLAYING = "playing";
    public static final String EXTRA_POS_MS  = "pos_ms";
    public static final String EXTRA_DUR_MS  = "dur_ms";
    public static final String EXTRA_SPEED   = "speed";

    public interface ControlListener {
        void onMediaControl(String action, long value);
    }

    private static volatile ControlListener controlListener;
    private static volatile String pendingArtDataUrl;

    public static void setControlListener(ControlListener listener) {
        controlListener = listener;
    }

    public static void setPendingArtDataUrl(String dataUrl) {
        pendingArtDataUrl = dataUrl;
    }

    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;
    private boolean noisyRegistered = false;
    private boolean isForeground = false;

    private String curTitle = "Arise Beats";
    private String curArtist = "Shadow Monarch";
    private boolean curPlaying = false;
    private long curPosMs = 0L;
    private long curDurMs = 0L;
    private float curSpeed = 1.0f;
    private String lastArtHash = "";
    private Bitmap curArtBitmap = null;
    private long lastWidgetProgressTs = 0L;

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                dispatchControl("pause", 0L);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        restoreResumeState();
        if (curArtBitmap == null) {
            curArtBitmap = loadDefaultIconBitmap();
        }
        createNotificationChannel();
        initWakeLock();
        initMediaSession();

        try {
            IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(noisyReceiver, filter);
            }
            noisyRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private void initWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AriseBeat:PlaybackWakeLock");
                wakeLock.setReferenceCounted(false);
            }
        } catch (Throwable ignored) {
        }
    }

    private void acquireWakeLock(long timeoutMs) {
        try {
            if (wakeLock != null) {
                wakeLock.acquire(timeoutMs);
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
    }

    private void restoreResumeState() {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS_RESUME, MODE_PRIVATE);
            curTitle = sp.getString(KEY_TITLE, "Arise Beats");
            curArtist = sp.getString(KEY_ARTIST, "Shadow Monarch");
            curPosMs = Math.max(0L, sp.getLong(KEY_POS_MS, 0L));
            curDurMs = Math.max(0L, sp.getLong(KEY_DUR_MS, 0L));
            File artFile = new File(getCacheDir(), ART_CACHE_FILE);
            if (artFile.exists() && artFile.length() > 0) {
                Bitmap cached = BitmapFactory.decodeFile(artFile.getAbsolutePath());
                if (cached != null) {
                    curArtBitmap = ensureSquareArtwork(cached, 512);
                    lastArtHash = "CACHED";
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void saveResumeState(boolean saveArtFile) {
        try {
            getSharedPreferences(PREFS_RESUME, MODE_PRIVATE)
                    .edit()
                    .putString(KEY_TITLE, curTitle)
                    .putString(KEY_ARTIST, curArtist)
                    .putLong(KEY_POS_MS, curPosMs)
                    .putLong(KEY_DUR_MS, curDurMs)
                    .apply();
            if (saveArtFile && curArtBitmap != null) {
                File artFile = new File(getCacheDir(), ART_CACHE_FILE);
                try (FileOutputStream fos = new FileOutputStream(artFile)) {
                    curArtBitmap.compress(Bitmap.CompressFormat.JPEG, 85, fos);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void initMediaSession() {
        mediaSession = new MediaSession(this, "ARISEBeatMediaSession");
        mediaSession.setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                        | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        );
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent sessionPi = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        mediaSession.setSessionActivity(sessionPi);

        // Provide a MediaButtonReceiver PendingIntent so hardware / Control Center resumption works
        Intent mediaBtnIntent = new Intent(Intent.ACTION_MEDIA_BUTTON);
        mediaBtnIntent.setClass(this, MediaPlaybackService.class);
        PendingIntent mediaBtnPi = PendingIntent.getService(
                this,
                99,
                mediaBtnIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        mediaSession.setMediaButtonReceiver(mediaBtnPi);

        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPrepare() {
                updateSessionMetadata();
                updateSessionPlaybackState();
            }

            @Override
            public void onPlay() {
                resumeFromSystemTrigger("play", 0L);
            }

            @Override
            public void onPlayFromMediaId(String mediaId, Bundle extras) {
                resumeFromSystemTrigger("play", 0L);
            }

            @Override
            public void onPlayFromSearch(String query, Bundle extras) {
                resumeFromSystemTrigger("play", 0L);
            }

            @Override
            public void onPause() {
                releaseWakeLock();
                dispatchControl("pause", 0L);
            }

            @Override
            public void onSkipToNext() {
                resumeFromSystemTrigger("next", 0L);
            }

            @Override
            public void onSkipToPrevious() {
                resumeFromSystemTrigger("prev", 0L);
            }

            @Override
            public void onSeekTo(long pos) {
                curPosMs = Math.max(0L, pos);
                saveResumeState(false);
                updateSessionPlaybackState();
                AriseBeatWidgetProvider.saveStateAndUpdate(
                        MediaPlaybackService.this, curTitle, curArtist, curPlaying, curPosMs, curDurMs, null
                );
                dispatchControl("seek", curPosMs);
            }

            @Override
            public void onStop() {
                releaseWakeLock();
                dispatchControl("pause", 0L);
                detachPausedForeground();
            }
        });

        setSessionToken(mediaSession.getSessionToken());
        mediaSession.setActive(true);
        updateSessionMetadata();
        updateSessionPlaybackState();
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean awaitingPlaybackConfirm = false;
    private final Runnable resumeWatchdog = () -> {
        if (awaitingPlaybackConfirm) {
            awaitingPlaybackConfirm = false;
            curPlaying = false;
            releaseWakeLock();
            updateSessionPlaybackState();
            postOrUpdateNotification(false);
            AriseBeatWidgetProvider.saveStateAndUpdate(
                    MediaPlaybackService.this, curTitle, curArtist, false, curPosMs, curDurMs, null
            );
        }
    };

    /**
     * Called directly inside MediaSession.Callback / Media Button / Notification Play triggers.
     * Immediately wakes CPU and promotes to foreground inside Android's media-resume exemption window
     * so playback resumes reliably even after being paused/frozen or after playlist ends.
     */
    private void resumeFromSystemTrigger(String action, long value) {
        acquireWakeLock(15_000L);
        curPlaying = true;
        awaitingPlaybackConfirm = true;
        mainHandler.removeCallbacks(resumeWatchdog);
        mainHandler.postDelayed(resumeWatchdog, 3500L);
        if (mediaSession != null && !mediaSession.isActive()) {
            mediaSession.setActive(true);
        }
        updateSessionMetadata();
        updateSessionPlaybackState();
        postOrUpdateNotification(true);
        dispatchControl(action, value);
    }

    private void cancelResumeWatchdog() {
        awaitingPlaybackConfirm = false;
        mainHandler.removeCallbacks(resumeWatchdog);
    }

    private void dispatchControl(String action, long value) {
        ControlListener listener = controlListener;
        if (listener != null) {
            listener.onMediaControl(action, value);
        } else {
            // Activity was reclaimed by Android while paused — launch it to resume audio
            try {
                Intent open = new Intent(this, MainActivity.class);
                open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                open.putExtra(MainActivity.EXTRA_WIDGET_ACTION, action);
                startActivity(open);
            } catch (Throwable ignored) {
            }
        }
    }

    /* ================= MediaBrowserService (Control Center Media Player Options & Resumption) ================= */
    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        // SystemUI Media Resumption queries EXTRA_RECENT to list Arise Beats alongside Spotify / Apple Music
        if (rootHints != null && rootHints.getBoolean(BrowserRoot.EXTRA_RECENT, false)) {
            return new BrowserRoot(ROOT_RECENT, null);
        }
        return new BrowserRoot(ROOT_BROWSE, null);
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        if (curArtBitmap == null) {
            curArtBitmap = loadDefaultIconBitmap();
        }
        MediaDescription desc = new MediaDescription.Builder()
                .setMediaId(MEDIA_ID_LAST)
                .setTitle(curTitle != null && !curTitle.isEmpty() ? curTitle : "Arise Beats")
                .setSubtitle(curArtist != null && !curArtist.isEmpty() ? curArtist : "Shadow Monarch")
                .setDescription("Arise Beats Offline Player")
                .setIconBitmap(curArtBitmap)
                .build();
        items.add(new MediaBrowser.MediaItem(desc, MediaBrowser.MediaItem.FLAG_PLAYABLE));
        result.sendResult(items);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_STICKY;
        }
        String action = intent.getAction();
        if (Intent.ACTION_MEDIA_BUTTON.equals(action)) {
            KeyEvent ke = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            if (ke != null && ke.getAction() == KeyEvent.ACTION_DOWN) {
                int code = ke.getKeyCode();
                if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
                    resumeFromSystemTrigger("play", 0L);
                } else if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                    cancelResumeWatchdog();
                    releaseWakeLock();
                    dispatchControl("pause", 0L);
                } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_HEADSETHOOK) {
                    if (curPlaying) {
                        cancelResumeWatchdog();
                        releaseWakeLock();
                        dispatchControl("toggle", 0L);
                    } else {
                        resumeFromSystemTrigger("toggle", 0L);
                    }
                } else if (code == KeyEvent.KEYCODE_MEDIA_NEXT) {
                    resumeFromSystemTrigger("next", 0L);
                } else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                    resumeFromSystemTrigger("prev", 0L);
                }
            }
            return START_STICKY;
        } else if (ACTION_TOGGLE.equals(action)) {
            if (curPlaying) {
                cancelResumeWatchdog();
                releaseWakeLock();
                dispatchControl("toggle", 0L);
            } else {
                resumeFromSystemTrigger("toggle", 0L);
            }
            return START_STICKY;
        } else if (ACTION_PLAY.equals(action)) {
            resumeFromSystemTrigger("play", 0L);
            return START_STICKY;
        } else if (ACTION_PAUSE.equals(action)) {
            cancelResumeWatchdog();
            releaseWakeLock();
            dispatchControl("pause", 0L);
            return START_STICKY;
        } else if (ACTION_NEXT.equals(action)) {
            resumeFromSystemTrigger("next", 0L);
            return START_STICKY;
        } else if (ACTION_PREV.equals(action)) {
            resumeFromSystemTrigger("prev", 0L);
            return START_STICKY;
        } else if (ACTION_DETACH_PAUSED.equals(action)) {
            cancelResumeWatchdog();
            detachPausedForeground();
            return START_NOT_STICKY;
        } else if (ACTION_STOP.equals(action)) {
            cancelResumeWatchdog();
            stopPlaybackForeground();
            return START_NOT_STICKY;
        } else if (ACTION_PROGRESS.equals(action)) {
            cancelResumeWatchdog();
            curPosMs = Math.max(0L, intent.getLongExtra(EXTRA_POS_MS, curPosMs));
            curDurMs = Math.max(0L, intent.getLongExtra(EXTRA_DUR_MS, curDurMs));
            curPlaying = intent.getBooleanExtra(EXTRA_PLAYING, curPlaying);
            saveResumeState(false);
            updateSessionPlaybackState();
            long nowMs = SystemClock.elapsedRealtime();
            if (nowMs - lastWidgetProgressTs >= 6000L) {
                lastWidgetProgressTs = nowMs;
                AriseBeatWidgetProvider.saveStateAndUpdate(
                        this, curTitle, curArtist, curPlaying, curPosMs, curDurMs, null
                );
            }
            return START_STICKY;
        }

        // ACTION_UPDATE
        cancelResumeWatchdog();
        String t = intent.getStringExtra(EXTRA_TITLE);
        String a = intent.getStringExtra(EXTRA_ARTIST);
        if (t != null && !t.isEmpty()) curTitle = t;
        if (a != null && !a.isEmpty()) curArtist = a;
        curPlaying = intent.getBooleanExtra(EXTRA_PLAYING, curPlaying);
        curPosMs = Math.max(0L, intent.getLongExtra(EXTRA_POS_MS, curPosMs));
        curDurMs = Math.max(0L, intent.getLongExtra(EXTRA_DUR_MS, curDurMs));
        curSpeed = intent.getFloatExtra(EXTRA_SPEED, 1.0f);

        String artUrl = pendingArtDataUrl;
        String artForWidget = null;
        boolean artChanged = false;
        if (artUrl != null) {
            pendingArtDataUrl = null;
            artForWidget = artUrl;
            artChanged = updateArtworkBitmap(artUrl);
        } else if (curArtBitmap == null) {
            curArtBitmap = loadDefaultIconBitmap();
        }

        if (curPlaying) {
            // Keep CPU awake during active playback (renewed per track; 4h safety cap)
            acquireWakeLock(4L * 60L * 60L * 1000L);
        } else {
            releaseWakeLock();
        }

        saveResumeState(artChanged);

        if (mediaSession != null && !mediaSession.isActive()) {
            mediaSession.setActive(true);
        }
        updateSessionMetadata();
        updateSessionPlaybackState();
        postOrUpdateNotification(curPlaying);
        AriseBeatWidgetProvider.saveStateAndUpdate(
                this, curTitle, curArtist, curPlaying, curPosMs, curDurMs, artForWidget
        );

        return START_STICKY;
    }

    private boolean updateArtworkBitmap(String dataUrl) {
        if (dataUrl == null || dataUrl.isEmpty()) {
            if (!"DEFAULT".equals(lastArtHash) || curArtBitmap == null) {
                lastArtHash = "DEFAULT";
                curArtBitmap = loadDefaultIconBitmap();
                return true;
            }
            return false;
        }
        String key = dataUrl.length() + ":" + dataUrl.substring(Math.max(0, dataUrl.length() - 24));
        if (key.equals(lastArtHash) && curArtBitmap != null) {
            return false;
        }
        try {
            int comma = dataUrl.indexOf(',');
            if (comma > 0) {
                byte[] decoded = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(decoded, 0, decoded.length);
                if (bmp != null) {
                    curArtBitmap = ensureSquareArtwork(bmp, 512);
                    lastArtHash = key;
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        curArtBitmap = loadDefaultIconBitmap();
        lastArtHash = "DEFAULT";
        return true;
    }

    private Bitmap loadDefaultIconBitmap() {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp = BitmapFactory.decodeResource(getResources(), R.drawable.ic_arise_cover, opts);
            if (bmp != null) {
                return ensureSquareArtwork(bmp, 512);
            }
        } catch (Throwable ignored) {
        }
        Bitmap fallback = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        fallback.eraseColor(0xFF1D4ED8);
        return fallback;
    }

    private static Bitmap ensureSquareArtwork(Bitmap src, int size) {
        if (src == null) return null;
        if (src.getWidth() == size && src.getHeight() == size && src.getConfig() == Bitmap.Config.ARGB_8888) {
            return src;
        }
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            int side = Math.min(w, h);
            int x = (w - side) / 2;
            int y = (h - side) / 2;
            Bitmap cropped = Bitmap.createBitmap(src, x, y, side, side);
            return Bitmap.createScaledBitmap(cropped, size, size, true);
        } catch (Throwable t) {
            return src;
        }
    }

    private static int extractAccentColor(Bitmap bmp) {
        if (bmp == null) return 0xFF1D4ED8;
        try {
            Bitmap tiny = Bitmap.createScaledBitmap(bmp, 16, 16, true);
            long rSum = 0, gSum = 0, bSum = 0, weightSum = 0;
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    int px = tiny.getPixel(x, y);
                    int r = (px >> 16) & 0xFF;
                    int g = (px >> 8) & 0xFF;
                    int b = px & 0xFF;
                    int max = Math.max(r, Math.max(g, b));
                    int min = Math.min(r, Math.min(g, b));
                    int sat = max - min;
                    int weight = 1 + (sat * sat) / 256;
                    rSum += (long) r * weight;
                    gSum += (long) g * weight;
                    bSum += (long) b * weight;
                    weightSum += weight;
                }
            }
            if (weightSum <= 0) return 0xFF1D4ED8;
            int r = (int) Math.min(255, (rSum / weightSum));
            int g = (int) Math.min(255, (gSum / weightSum));
            int b = (int) Math.min(255, (bSum / weightSum));
            return 0xFF000000 | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
        } catch (Throwable t) {
            return 0xFF1D4ED8;
        }
    }

    private void updateSessionMetadata() {
        if (mediaSession == null) return;
        if (curArtBitmap == null) {
            curArtBitmap = loadDefaultIconBitmap();
        }
        MediaMetadata.Builder b = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, MEDIA_ID_LAST)
                .putString(MediaMetadata.METADATA_KEY_TITLE, curTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, curArtist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Arise Beats")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, curDurMs);
        if (curArtBitmap != null) {
            b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, curArtBitmap);
            b.putBitmap(MediaMetadata.METADATA_KEY_ART, curArtBitmap);
            b.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, curArtBitmap);
        }
        mediaSession.setMetadata(b.build());
    }

    private void updateSessionPlaybackState() {
        if (mediaSession == null) return;
        long actions = PlaybackState.ACTION_PLAY
                | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                | PlaybackState.ACTION_PREPARE
                | PlaybackState.ACTION_STOP;
        int state = curPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        float speed = curPlaying ? (curSpeed > 0f ? curSpeed : 1.0f) : 0f;

        PlaybackState playbackState = new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, curPosMs, speed, SystemClock.elapsedRealtime())
                .build();
        mediaSession.setPlaybackState(playbackState);
    }

    private void postOrUpdateNotification(boolean promoteForeground) {
        Notification notification = buildNotification();
        try {
            if (promoteForeground || !isForeground) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                            NOTIF_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    );
                } else {
                    startForeground(NOTIF_ID, notification);
                }
                isForeground = true;
            } else {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.notify(NOTIF_ID, notification);
                }
            }
        } catch (Throwable t) {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIF_ID, notification);
            } catch (Throwable ignored) {
            }
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        PendingIntent prevPi   = servicePendingIntent(ACTION_PREV, 1);
        PendingIntent togglePi = servicePendingIntent(ACTION_TOGGLE, 2);
        PendingIntent nextPi   = servicePendingIntent(ACTION_NEXT, 3);

        Notification.Action prevAction = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notif_prev),
                "Previous",
                prevPi
        ).build();

        Notification.Action playPauseAction = new Notification.Action.Builder(
                Icon.createWithResource(this, curPlaying ? R.drawable.ic_notif_pause : R.drawable.ic_notif_play),
                curPlaying ? "Pause" : "Play",
                togglePi
        ).build();

        Notification.Action nextAction = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notif_next),
                "Next",
                nextPi
        ).build();

        Notification.MediaStyle style = new Notification.MediaStyle()
                .setMediaSession(mediaSession.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2);

        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        if (curArtBitmap == null) {
            curArtBitmap = loadDefaultIconBitmap();
        }
        int accent = extractAccentColor(curArtBitmap);

        nb.setSmallIcon(R.drawable.ic_stat_arise_beat)
                .setContentTitle(curTitle)
                .setContentText(curArtist)
                .setSubText("Arise Beats")
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setColor(accent)
                .setContentIntent(contentPi)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(curPlaying)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .addAction(prevAction)
                .addAction(playPauseAction)
                .addAction(nextAction)
                .setStyle(style);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nb.setColorized(true);
        }
        if (curArtBitmap != null) {
            nb.setLargeIcon(Icon.createWithBitmap(curArtBitmap));
        }
        return nb.build();
    }

    private PendingIntent servicePendingIntent(String action, int reqCode) {
        Intent i = new Intent(this, MediaPlaybackService.class);
        i.setAction(action);
        return PendingIntent.getService(
                this,
                reqCode,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Arise Beats Playback",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Control Center, Live Alerts, and Lock Screen media controls");
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
    }

    private void detachPausedForeground() {
        releaseWakeLock();
        curPlaying = false;
        isForeground = false;
        saveResumeState(false);
        updateSessionPlaybackState();
        AriseBeatWidgetProvider.saveStateAndUpdate(
                this, curTitle, curArtist, false, curPosMs, curDurMs, null
        );
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_DETACH);
            } else {
                stopForeground(false);
            }
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification());
            }
        } catch (Throwable ignored) {
        }
    }

    private void stopPlaybackForeground() {
        releaseWakeLock();
        isForeground = false;
        curPlaying = false;
        saveResumeState(false);
        AriseBeatWidgetProvider.saveStateAndUpdate(
                this, curTitle, curArtist, false, curPosMs, curDurMs, null
        );
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        releaseWakeLock();
        if (noisyRegistered) {
            try { unregisterReceiver(noisyReceiver); } catch (Throwable ignored) {}
            noisyRegistered = false;
        }
        if (mediaSession != null) {
            try {
                mediaSession.setActive(false);
                mediaSession.release();
            } catch (Throwable ignored) {}
            mediaSession = null;
        }
        super.onDestroy();
    }
}
