package app.template.extension;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * Reads only a *previously resolved* in-memory BitChord CanvasRepository entry.
 *
 * The app owns the Canvas lookup and the player's authentication. We do not
 * intercept cookies, invoke Spotify APIs or turn on any disabled provider.
 * In particular this bridge never triggers network lookup or caches raw video.
 *
 * Reflection is version-sensitive, so callers must always allow null.
 */
public final class CanvasCacheBridge {
    private CanvasCacheBridge() {}

    public static CanvasClip find(String videoId) {
        if (videoId == null || !videoId.matches("[A-Za-z0-9_-]{6,20}")) return null;
        try {
            Class<?> repository = Class.forName("com.music.bitchord.data.canvas.CanvasRepository");
            Field cacheField = repository.getDeclaredField("cache");
            cacheField.setAccessible(true);
            Object cacheValue = cacheField.get(null);
            if (!(cacheValue instanceof Map)) return null;

            Map<?, ?> cache = (Map<?, ?>) cacheValue;
            synchronized (cache) {
                // Cache keys are song|VIDEO_ID|spotifyFirst=...|spotifyDisabled=...
                // Do not accept album entries or accidentally match a partial id.
                String prefix = "song|" + videoId + "|";
                for (Map.Entry<?, ?> item : cache.entrySet()) {
                    if (!(item.getKey() instanceof String)) continue;
                    String key = (String) item.getKey();
                    if (!key.startsWith(prefix)) continue;

                    // Respect the app's Spotify-disabled cache state.
                    if (key.endsWith("|spotifyDisabled=true")) continue;

                    Object entry = item.getValue();
                    if (entry == null) continue;
                    Field artworkField = entry.getClass().getDeclaredField("artwork");
                    artworkField.setAccessible(true);
                    Object artwork = artworkField.get(entry);
                    if (artwork == null) continue;

                    String url = property(artwork, "getPortraitUrl");
                    if (url == null) url = property(artwork, "getUrl");
                    String fallback = property(artwork, "getFallbackUrl");
                    if (!safeHttp(url)) url = null;
                    if (!safeHttp(fallback)) fallback = null;
                    if (url == null) url = fallback;
                    if (url == null) continue;
                    return new CanvasClip(url, fallback);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // BitChord may change/obfuscate these implementation details.
        }
        return null;
    }

    private static boolean safeHttp(String url) {
        if (url == null) return false;
        try {
            java.net.URI uri = new java.net.URI(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        } catch (Exception ignored) { return false; }
    }

    private static String property(Object target, String getter) throws ReflectiveOperationException {
        Method method = target.getClass().getMethod(getter);
        Object val = method.invoke(target);
        return val instanceof String && !((String) val).isEmpty() ? (String) val : null;
    }

    public static final class CanvasClip {
        public final String url, fallback;
        CanvasClip(String url, String fallback) {
            this.url = url;
            this.fallback = fallback;
        }
    }
}
