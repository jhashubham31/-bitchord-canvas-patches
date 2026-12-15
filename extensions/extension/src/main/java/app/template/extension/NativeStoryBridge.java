package app.template.extension;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

/**
 * Native story bridge for the exact BitChord 1.10.1 bytecode.
 * Uses the host's existing Song, Compose share state and lyrics-share pipeline.
 * No credential extraction, provider substitution or separate audio downloader.
 */
public final class NativeStoryBridge {
    private static final String MARKER = "\u200B";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<Object> playerSong = new WeakReference<>(null);
    private static WeakReference<Object> position = new WeakReference<>(null);
    private static WeakReference<Object> shareState = new WeakReference<>(null);
    private NativeStoryBridge() {}

    public static void rememberSong(Object song) {
        if (song != playerSong.get()) {
            shareState = new WeakReference<>(null);
        }
        playerSong = new WeakReference<>(song);
    }
    public static void rememberPosition(Object value) {
        position = new WeakReference<>(value);
    }
    public static void bindShareState(Object state) {
        shareState = new WeakReference<>(state);
    }

    public static void share(Context context, Intent chooser, Object callback) {
        if (context == null || chooser == null) return;
        MAIN.post(() -> {
            try {
                Object song = callback.getClass().getField("f$1").get(callback);
                Intent send = chooser.getParcelableExtra(Intent.EXTRA_INTENT);
                String link = send == null ? null : send.getStringExtra(Intent.EXTRA_TEXT);
                if (song == null || link == null || !link.equals("https://music.youtube.com/watch?v=" + videoId(song))) {
                    context.startActivity(chooser);
                    return;
                }
                new AlertDialog.Builder(context)
                    .setTitle("Share song")
                    .setItems(new CharSequence[]{"Share Spotify Canvas with audio", "Original song link"}, (dialog, choice) -> {
                        if (choice == 1) context.startActivity(chooser);
                        else open(context, song);
                    })
                    .setNegativeButton("Cancel", null).show();
            } catch (Exception e) {
                android.util.Log.w("BitChordCanvasShare", "Share menu failed", e);
                context.startActivity(chooser);
            }
        });
    }

    private static String videoId(Object song) throws Exception {
        return (String) song.getClass().getMethod("getVideoId").invoke(song);
    }

    private static void open(Context context, Object song) {
        try {
            Object current = playerSong.get();
            Object state = shareState.get();
            if (current == null || state == null || !videoId(current).equals(videoId(song))) {
                Toast.makeText(context, "Open the full player for this song, then Share.", Toast.LENGTH_LONG).show();
                return;
            }
            ClassLoader loader = song.getClass().getClassLoader();
            Class<?> lineClass = Class.forName("com.music.bitchord.ui.player.LyricsShareLine", false, loader);
            Class<?> timingClass = Class.forName("com.music.bitchord.data.lyrics.LyricLine", false, loader);
            Class<?> requestClass = Class.forName("com.music.bitchord.ui.player.LyricsShareRequest", false, loader);
            Class<?> bitmapClass = Class.forName("androidx.compose.ui.graphics.AndroidImageBitmap", false, loader);
            Class<?> mutableState = Class.forName("androidx.compose.runtime.MutableState", false, loader);
            long start = 0L;
            Object pos = position.get();
            if (pos != null) {
                try {
                    start = Math.max(0L, ((Number) pos.getClass().getMethod("getPositionMs").invoke(pos)).longValue());
                } catch (Exception ignored) {}
            }
            // Clamp to the known duration when a duration string is available.
            String duration = (String) current.getClass().getField("durationText").get(current);
            long end = start + 15000L;
            if (duration != null && duration.matches("[0-9]+(:[0-9]+){1,2}")) {
                long ms = 0L;
                for (String part : duration.split(":")) ms = ms * 60L + Long.parseLong(part);
                ms *= 1000L;
                if (ms > 0L) {
                    start = Math.min(start, Math.max(0L, ms - 15000L));
                    end = Math.min(start + 15000L, ms);
                }
            }
            // This host version represents an excerpt as a list of timed lines.
            // A zero-width marker supplies timing without displaying lyric text.
            Constructor<?> lineCtor = lineClass.getConstructor(String.class, String.class, Long.class, Long.class, timingClass, int.class);
            Object line = lineCtor.newInstance(MARKER, null, Long.valueOf(start), Long.valueOf(end), null, 4); // DEX default-mask bit 4: isGap=false
            Constructor<?> requestCtor = requestClass.getConstructor(current.getClass(), String.class, List.class, bitmapClass);
            String cover = (String) current.getClass().getField("thumbnailUrl").get(current);
            Object request = requestCtor.newInstance(current, cover, Collections.singletonList(line), null);
            mutableState.getMethod("setValue", Object.class).invoke(state, request);
        } catch (Exception e) {
            android.util.Log.w("BitChordCanvasShare", "Native Story screen could not open", e);
            Toast.makeText(context, "Native Canvas sharing could not open. Original link sharing is still available.", Toast.LENGTH_LONG).show();
        }
    }

    private static boolean markerLines(Object value) {
        if (!(value instanceof List)) return false;
        List<?> list = (List<?>) value;
        if (list.size() != 1 || list.get(0) == null) return false;
        try {
            return MARKER.equals(list.get(0).getClass().getField("text").get(list.get(0)));
        } catch (Exception ignored) { return false; }
    }

    private static boolean isStory(Object request) {
        try { return markerLines(request.getClass().getField("lines").get(request)); }
        catch (Exception ignored) { return false; }
    }

    public static Object preferredBackground(Object request, Object normal) {
        if (!isStory(request) || !(normal instanceof Enum)) return normal;
        try {
            for (Object option : normal.getClass().getEnumConstants()) {
                Object source = option.getClass().getField("source").get(option);
                if (source instanceof Enum && "SPOTIFY".equals(((Enum<?>) source).name())) return option;
            }
        } catch (Exception ignored) {}
        return normal;
    }

    public static boolean canExport(Object request, Object clip) {
        if (!isStory(request)) return true;
        if (clip == null) return false;
        try {
            Object provider = clip.getClass().getField("source").get(clip);
            return provider instanceof Enum && "SPOTIFY".equals(((Enum<?>) provider).name());
        } catch (Exception ignored) { return false; }
    }

    // For the marked request only, retain the full-size crop presentation;
    // drop the small downscale, Gaussian blur and darkening. Ordinary lyrics
    // shares retain the host's original four-effect list.
    public static List<?> storyEffects(List<?> original, Object overlay) {
        try {
            Object painter = overlay.getClass().getField("painter").get(overlay);
            if (!markerLines(painter.getClass().getField("lines").get(painter))) return original;
            if (original.size() == 4 &&
                original.get(0).getClass().getName().endsWith(".Presentation") &&
                original.get(1).getClass().getName().endsWith(".GaussianBlur") &&
                original.get(2).getClass().getName().endsWith(".Presentation") &&
                original.get(3).getClass().getName().endsWith(".RgbAdjustment")) {
                return Collections.singletonList(original.get(2));
            }
        } catch (Exception ignored) {}
        return original;
    }
}
