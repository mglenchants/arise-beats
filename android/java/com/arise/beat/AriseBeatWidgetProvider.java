package com.arise.beat;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.Base64;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

public class AriseBeatWidgetProvider extends AppWidgetProvider {

    public static final String PREFS_NAME = "arise_beat_widget_prefs";
    public static final String KEY_TITLE = "title";
    public static final String KEY_ARTIST = "artist";
    public static final String KEY_PLAYING = "playing";
    public static final String KEY_POS_MS = "pos_ms";
    public static final String KEY_DUR_MS = "dur_ms";
    public static final String KEY_ART_B64 = "art_b64";
    public static final String KEY_QUICK_JSON = "quick_json";

    private static final int[] SLOT_IDS = {
            R.id.widget_slot_0, R.id.widget_slot_1, R.id.widget_slot_2, R.id.widget_slot_3
    };
    private static final int[] SLOT_ART_IDS = {
            R.id.widget_slot_art_0, R.id.widget_slot_art_1, R.id.widget_slot_art_2, R.id.widget_slot_art_3
    };
    private static final int[] SLOT_TITLE_IDS = {
            R.id.widget_slot_title_0, R.id.widget_slot_title_1, R.id.widget_slot_title_2, R.id.widget_slot_title_3
    };

    // 4 vibrant Solo Leveling Liquid Glass card palettes
    private static final int[][] SLOT_PALETTES = {
            {0xFF1E3A8A, 0xFF2563EB, 0xFF38BDF8}, // Shadow Sapphire
            {0xFF7F1D1D, 0xFFDC2626, 0xFFFB7185}, // Monarch Crimson
            {0xFF3B0764, 0xFF7C3AED, 0xFFC084FC}, // Abyssal Violet
            {0xFF0F4C5C, 0xFF0891B2, 0xFF67E8F9}  // Arcane Cyan
    };

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId);
        }
    }

    public static void saveStateAndUpdate(
            Context context,
            String title,
            String artist,
            boolean playing,
            long posMs,
            long durMs,
            String artDataUrl
    ) {
        try {
            SharedPreferences.Editor ed = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit();
            if (title != null && !title.isEmpty()) ed.putString(KEY_TITLE, title);
            if (artist != null && !artist.isEmpty()) ed.putString(KEY_ARTIST, artist);
            ed.putBoolean(KEY_PLAYING, playing);
            ed.putLong(KEY_POS_MS, Math.max(0L, posMs));
            ed.putLong(KEY_DUR_MS, Math.max(0L, durMs));
            if (artDataUrl != null) {
                ed.putString(KEY_ART_B64, artDataUrl);
            }
            ed.apply();
            updateAllWidgets(context);
        } catch (Throwable ignored) {
        }
    }

    public static void saveQuickTracksAndUpdate(Context context, String quickJson) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_QUICK_JSON, quickJson != null ? quickJson : "[]")
                    .apply();
            updateAllWidgets(context);
        } catch (Throwable ignored) {
        }
    }

    public static void updateAllWidgets(Context context) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            if (mgr == null) return;
            ComponentName cn = new ComponentName(context, AriseBeatWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids == null || ids.length == 0) return;
            for (int id : ids) {
                updateSingleWidget(context, mgr, id);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void updateSingleWidget(Context context, AppWidgetManager mgr, int widgetId) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String title = prefs.getString(KEY_TITLE, "Arise Beats");
        String artist = prefs.getString(KEY_ARTIST, "Tap to play offline music");
        boolean playing = prefs.getBoolean(KEY_PLAYING, false);
        long posMs = prefs.getLong(KEY_POS_MS, 0L);
        long durMs = prefs.getLong(KEY_DUR_MS, 0L);
        String artDataUrl = prefs.getString(KEY_ART_B64, "");
        String quickJson = prefs.getString(KEY_QUICK_JSON, "[]");

        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_arise_beat);
        views.setTextViewText(R.id.widget_title, title);
        views.setTextViewText(R.id.widget_artist, artist);
        views.setTextViewText(R.id.widget_cur_time, formatMmSs(posMs));
        views.setTextViewText(R.id.widget_dur_time, formatMmSs(durMs));

        int progress = (durMs > 0L) ? (int) Math.min(1000L, (posMs * 1000L) / durMs) : 0;
        views.setProgressBar(R.id.widget_progress, 1000, progress, false);
        views.setImageViewResource(
                R.id.widget_btn_play,
                playing ? R.drawable.ic_widget_pause_dark : R.drawable.ic_widget_play_dark
        );

        Bitmap defaultCover = decodeDefaultCover(context);
        Bitmap rawMainArt = decodeDataUrlBitmap(artDataUrl);
        Bitmap effectiveArt = (rawMainArt != null) ? rawMainArt : defaultCover;

        // Dynamic album-color tinted Liquid Glass backdrop
        Bitmap bgGlass = renderLiquidGlassBackdrop(effectiveArt);
        if (bgGlass != null) {
            views.setImageViewBitmap(R.id.widget_bg_art, bgGlass);
        }

        // Crisp rounded main cover art + rounded top-right ARISE emblem
        Bitmap mainArt = makeRoundedBitmap(effectiveArt, 180, 28f);
        if (mainArt != null) {
            views.setImageViewBitmap(R.id.widget_art, mainArt);
        } else {
            views.setImageViewResource(R.id.widget_art, R.drawable.ic_arise_cover);
        }
        Bitmap brandIcon = makeRoundedBitmap(defaultCover, 64, 32f);
        if (brandIcon != null) {
            views.setImageViewBitmap(R.id.widget_brand, brandIcon);
        }

        // Open main player / library / add
        views.setOnClickPendingIntent(R.id.widget_root, activityIntent(context, 100, "player", null));
        views.setOnClickPendingIntent(R.id.widget_btn_library, activityIntent(context, 101, "library", null));
        views.setOnClickPendingIntent(R.id.widget_btn_add, activityIntent(context, 102, "add", null));

        // Direct transport controls via MediaPlaybackService
        views.setOnClickPendingIntent(R.id.widget_btn_prev, serviceIntent(context, 201, MediaPlaybackService.ACTION_PREV));
        views.setOnClickPendingIntent(R.id.widget_btn_play, serviceIntent(context, 202, MediaPlaybackService.ACTION_TOGGLE));
        views.setOnClickPendingIntent(R.id.widget_btn_next, serviceIntent(context, 203, MediaPlaybackService.ACTION_NEXT));

        // Bottom 4 full-bleed vibrant quick-play cover cards
        String[] defaultLabels = {"Demo Beat", "Favorites", "Playlists", "Equalizer"};
        String[] defaultViews  = {"demo",      "favorites", "playlists", "equalizer"};
        try {
            JSONArray arr = new JSONArray(quickJson);
            for (int i = 0; i < 4; i++) {
                if (i < arr.length()) {
                    JSONObject obj = arr.getJSONObject(i);
                    String tId = obj.optString("id", "");
                    String tTitle = obj.optString("title", defaultLabels[i]);
                    String tArt = obj.optString("art", "");
                    views.setTextViewText(SLOT_TITLE_IDS[i], tTitle);
                    Bitmap rawSlot = decodeDataUrlBitmap(tArt);
                    Bitmap cardBmp = renderQuickCardBitmap(rawSlot, defaultCover, i);
                    if (cardBmp != null) {
                        views.setImageViewBitmap(SLOT_ART_IDS[i], cardBmp);
                    }
                    views.setOnClickPendingIntent(
                            SLOT_IDS[i],
                            activityIntent(context, 300 + i, "player", tId)
                    );
                } else {
                    views.setTextViewText(SLOT_TITLE_IDS[i], defaultLabels[i]);
                    Bitmap cardBmp = renderQuickCardBitmap(null, defaultCover, i);
                    if (cardBmp != null) {
                        views.setImageViewBitmap(SLOT_ART_IDS[i], cardBmp);
                    }
                    views.setOnClickPendingIntent(
                            SLOT_IDS[i],
                            activityIntent(context, 300 + i, defaultViews[i], null)
                    );
                }
            }
        } catch (Throwable ignored) {
        }

        mgr.updateAppWidget(widgetId, views);
    }

    private static Bitmap decodeDefaultCover(Context ctx) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeResource(ctx.getResources(), R.drawable.ic_arise_cover, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeDataUrlBitmap(String dataUrl) {
        if (dataUrl == null || dataUrl.isEmpty()) return null;
        try {
            int comma = dataUrl.indexOf(',');
            if (comma > 0) {
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int extractDominantColor(Bitmap bmp) {
        if (bmp == null) return 0xFF1D4ED8;
        try {
            Bitmap tiny = Bitmap.createScaledBitmap(bmp, 12, 12, true);
            long rSum = 0, gSum = 0, bSum = 0, wSum = 0;
            for (int y = 0; y < 12; y++) {
                for (int x = 0; x < 12; x++) {
                    int px = tiny.getPixel(x, y);
                    int r = (px >> 16) & 0xFF;
                    int g = (px >> 8) & 0xFF;
                    int b = px & 0xFF;
                    int sat = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                    int w = 1 + (sat * sat) / 256;
                    rSum += (long) r * w;
                    gSum += (long) g * w;
                    bSum += (long) b * w;
                    wSum += w;
                }
            }
            if (wSum <= 0) return 0xFF1D4ED8;
            int r = (int) (rSum / wSum);
            int g = (int) (gSum / wSum);
            int b = (int) (bSum / wSum);
            return 0xFF000000 | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
        } catch (Throwable t) {
            return 0xFF1D4ED8;
        }
    }

    private static int mixColor(int c1, int c2, float ratio) {
        float inv = 1f - ratio;
        int r = (int) (((c1 >> 16) & 0xFF) * inv + ((c2 >> 16) & 0xFF) * ratio);
        int g = (int) (((c1 >> 8) & 0xFF) * inv + ((c2 >> 8) & 0xFF) * ratio);
        int b = (int) ((c1 & 0xFF) * inv + (c2 & 0xFF) * ratio);
        return 0xFF000000 | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    private static Bitmap renderLiquidGlassBackdrop(Bitmap art) {
        try {
            int w = 480, h = 340;
            float radius = 38f;
            int dom = extractDominantColor(art);
            int topColor = mixColor(0xFF0B1020, dom, 0.42f);
            int midColor = mixColor(0xFF070B16, dom, 0.22f);
            int botColor = 0xFF060812;

            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            RectF rect = new RectF(0, 0, w, h);

            Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            bgPaint.setShader(new LinearGradient(
                    0, 0, w, h,
                    new int[]{topColor, midColor, botColor},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP
            ));
            c.drawRoundRect(rect, radius, radius, bgPaint);

            // Luminous radial bloom behind top-left album art
            int glowCol = (0x55 << 24) | (dom & 0x00FFFFFF);
            Paint bloom = new Paint(Paint.ANTI_ALIAS_FLAG);
            bloom.setShader(new RadialGradient(
                    w * 0.18f, h * 0.22f, w * 0.55f,
                    glowCol, 0x00000000,
                    Shader.TileMode.CLAMP
            ));
            c.drawRoundRect(rect, radius, radius, bloom);

            // Top specular liquid glass highlight sheen
            Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
            sheen.setShader(new LinearGradient(
                    0, 0, 0, h * 0.35f,
                    0x26FFFFFF, 0x00FFFFFF,
                    Shader.TileMode.CLAMP
            ));
            c.drawRoundRect(new RectF(2, 2, w - 2, h - 2), radius - 2, radius - 2, sheen);

            // Crisp frosted glass border
            Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(2.2f);
            border.setShader(new LinearGradient(
                    0, 0, w, h,
                    0x55D8EAFF, 0x1A93C5FD,
                    Shader.TileMode.CLAMP
            ));
            c.drawRoundRect(new RectF(1.5f, 1.5f, w - 1.5f, h - 1.5f), radius - 1.5f, radius - 1.5f, border);

            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap renderQuickCardBitmap(Bitmap trackArt, Bitmap defaultCover, int slotIndex) {
        try {
            int size = 180;
            float radius = 28f;
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            RectF full = new RectF(0, 0, size, size);

            Bitmap content = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cc = new Canvas(content);

            if (trackArt != null) {
                Bitmap sq = centerCropSquare(trackArt, size);
                cc.drawBitmap(sq, 0, 0, new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            } else {
                int[] pal = SLOT_PALETTES[slotIndex % SLOT_PALETTES.length];
                Paint grad = new Paint(Paint.ANTI_ALIAS_FLAG);
                grad.setShader(new LinearGradient(
                        0, 0, size, size,
                        new int[]{pal[0], pal[1], pal[2]},
                        new float[]{0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP
                ));
                cc.drawRect(full, grad);

                // Liquid Glass specular orb highlight
                Paint orb = new Paint(Paint.ANTI_ALIAS_FLAG);
                orb.setShader(new RadialGradient(
                        size * 0.25f, size * 0.2f, size * 0.72f,
                        0x55FFFFFF, 0x00FFFFFF,
                        Shader.TileMode.CLAMP
                ));
                cc.drawRect(full, orb);

                // Centered circular glowing ARISE Beat emblem medallion
                if (defaultCover != null) {
                    int medSize = 92;
                    Bitmap med = makeRoundedBitmap(defaultCover, medSize, medSize / 2f);
                    if (med != null) {
                        int left = (size - medSize) / 2;
                        int top = (size - medSize) / 2 - 12;
                        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
                        ring.setColor(0x66FFFFFF);
                        cc.drawCircle(size / 2f, top + medSize / 2f, medSize / 2f + 4f, ring);
                        cc.drawBitmap(med, left, top, new Paint(Paint.ANTI_ALIAS_FLAG));
                    }
                }
            }

            // Smooth bottom dark gradient scrim so bold white track title pops clearly
            Paint scrim = new Paint(Paint.ANTI_ALIAS_FLAG);
            scrim.setShader(new LinearGradient(
                    0, size * 0.45f, 0, size,
                    0x00000000, 0xD8050812,
                    Shader.TileMode.CLAMP
            ));
            cc.drawRect(full, scrim);

            // Clip into crisp rounded card
            Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            canvas.drawRoundRect(full, radius, radius, maskPaint);
            maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(content, 0, 0, maskPaint);

            // Subtle glass inner rim
            Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(2f);
            rim.setColor(0x38FFFFFF);
            canvas.drawRoundRect(new RectF(1f, 1f, size - 1f, size - 1f), radius - 1f, radius - 1f, rim);

            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap centerCropSquare(Bitmap src, int size) {
        int w = src.getWidth();
        int h = src.getHeight();
        int side = Math.min(w, h);
        int x = (w - side) / 2;
        int y = (h - side) / 2;
        Bitmap cropped = Bitmap.createBitmap(src, x, y, side, side);
        return Bitmap.createScaledBitmap(cropped, size, size, true);
    }

    private static Bitmap makeRoundedBitmap(Bitmap raw, int sizePx, float radiusPx) {
        if (raw == null) return null;
        try {
            Bitmap scaled = centerCropSquare(raw, sizePx);
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            Rect rect = new Rect(0, 0, sizePx, sizePx);
            RectF rectF = new RectF(rect);
            canvas.drawRoundRect(rectF, radiusPx, radiusPx, paint);
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(scaled, rect, rect, paint);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static PendingIntent activityIntent(Context ctx, int reqCode, String view, String trackId) {
        Intent intent = new Intent(ctx, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (view != null) intent.putExtra(MainActivity.EXTRA_OPEN_VIEW, view);
        if (trackId != null && !trackId.isEmpty()) intent.putExtra(MainActivity.EXTRA_PLAY_TRACK_ID, trackId);
        return PendingIntent.getActivity(
                ctx,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static PendingIntent serviceIntent(Context ctx, int reqCode, String action) {
        Intent intent = new Intent(ctx, MediaPlaybackService.class);
        intent.setAction(action);
        return PendingIntent.getService(
                ctx,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static String formatMmSs(long ms) {
        if (ms <= 0L) return "00:00";
        long sec = ms / 1000L;
        long m = sec / 60L;
        long s = sec % 60L;
        return String.format("%02d:%02d", m, s);
    }
}
