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
            Object cacheValue = null;
            for (Field possible : repository.getDeclaredFields()) {
                if (!Map.class.isAssignableFrom(possible.getType())) continue;
                if (!java.lang.reflect.Modifier.isStatic(possible.getModifiers())) continue;
                possible.setAccessible(true);
                Object candidate = possible.get(null);
                if (candidate instanceof Map) {
                    Map<?, ?> possibleCache = (Map<?, ?>) candidate;
                    boolean hasSongEntry = false;
                    for (Object key : possibleCache.keySet()) {
                        if (key instanceof String && ((String) key).startsWith("song|" + videoId + "|")) {
                            hasSongEntry = true;
                            break;
                        }
                    }
                    if (hasSongEntry) { cacheValue = candidate; break; }
                }
            }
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
                    Object artwork = null;
                    for (Field field : entry.getClass().getDeclaredFields()) {
                        if (!field.getType().getName().endsWith(".CanvasArtwork")) continue;
                        field.setAccessible(true);
                        artwork = field.get(entry);
                        break;
                    }
                    if (artwork == null) continue;

                    String url = property(artwork, "getPortraitUrl", "portraitUrl");
                    if (url == null) url = property(artwork, "getUrl", "url");
                    String fallback = property(artwork, "getFallbackUrl", "fallbackUrl");
                    if (url == null) {
                        // R8 may rename getters and fields; identify HTTP URLs by value.
                        for (Field field : artwork.getClass().getDeclaredFields()) {
                            if (field.getType() != String.class) continue;
                            field.setAccessible(true);
                            Object v = field.get(artwork);
                            if (v instanceof String && safeHttp((String) v)) {
                                url = (String) v;
                                break;
                            }
                        }
                    }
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

    private static String property(Object target, String getter, String field) {
        try {
            Method method = target.getClass().getMethod(getter);
            Object val = method.invoke(target);
            if (val instanceof String && !((String) val).isEmpty()) return (String) val;
        } catch (ReflectiveOperationException ignored) {}
        try {
            Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            Object val = f.get(target);
            return val instanceof String && !((String) val).isEmpty() ? (String) val : null;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    public static final class CanvasClip {
        public final String url, fallback;
        CanvasClip(String url, String fallback) {
            this.url = url;
            this.fallback = fallback;
        }
    }
}
