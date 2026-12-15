package app.template.extension;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Routes only the BitChord song share action into the new story menu.
 * Keeps the existing link-sharing chooser as the third option.
 *
 * Does not read playback audio or Spotify's proprietary Canvas videos.
 */
public final class ShareInterceptor {
    private static final Pattern VIDEO_ID = Pattern.compile("[?&]v=([a-zA-Z0-9_-]{6,20})");
    private ShareInterceptor() { }

    public static void share(Context context, Intent originalChooser) {
        if (context == null || originalChooser == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Intent send = originalChooser.getParcelableExtra(Intent.EXTRA_INTENT);
                CharSequence titleValue = originalChooser.getCharSequenceExtra(Intent.EXTRA_TITLE);
                String title = titleValue == null ? "Now Playing" : titleValue.toString();
                String link = send == null ? null : send.getStringExtra(Intent.EXTRA_TEXT);
                if (link == null || !link.startsWith("https://music.youtube.com/watch?v=")) {
                    context.startActivity(originalChooser);
                    return;
                }
                Matcher matcher = VIDEO_ID.matcher(link);
                if (!matcher.find()) {
                    context.startActivity(originalChooser);
                    return;
                }
                String videoId = matcher.group(1);
                new AlertDialog.Builder(context)
                    .setTitle("Share " + title)
                    .setItems(new CharSequence[]{
                        "Music card (PNG)",
                        "Animated music story (MP4)",
                        "Original song link"
                    }, (dialog, selected) -> {
                        if (selected == 2) {
                            context.startActivity(originalChooser);
                        } else {
                            exportAsync(context, originalChooser, title, videoId, selected == 1);
                        }
                    }).setNegativeButton("Cancel", null).show();
            } catch (Exception exception) {
                context.startActivity(originalChooser);
            }
        });
    }

    private static void exportAsync(Context context, Intent chooser, String title, String videoId, boolean video) {
        Toast.makeText(context, "Preparing music story...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            Bitmap artwork = null;
            try {
                artwork = loadArtwork(videoId);
                java.io.File exported = video
                    ? CanvasExporter.mp4(context, title, artwork)
                    : CanvasExporter.png(context, title, artwork);
                final java.io.File file = exported;
                new Handler(Looper.getMainLooper()).post(() -> {
                    try {
                        CanvasExporter.share(context, file);
                    } catch (Exception exception) {
                        Toast.makeText(context, "Sharing unavailable", Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception exception) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    Toast.makeText(context, "Story export failed. Use Share song link instead.", Toast.LENGTH_LONG).show();
                });
            } finally {
                if (artwork != null && !artwork.isRecycled()) artwork.recycle();
            }
        }, "BitChord-CanvasExport").start();
    }

    private static Bitmap loadArtwork(String videoId) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(5000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "BitChord-CanvasShare/1.0");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            if (conn.getContentLength() > 5_000_000) return null;
            try (java.io.InputStream stream = conn.getInputStream()) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 1;
                return BitmapFactory.decodeStream(stream, null, options);
            }
        } catch (Exception ignore) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
