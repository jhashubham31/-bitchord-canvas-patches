package app.template.extension;

import android.content.Context;
import android.content.Intent;

/** Legacy entry point. Current v1.10.1 patch routes through NativeStoryBridge. */
public final class ShareInterceptor {
    private ShareInterceptor() {}
    public static void share(Context context, Intent originalChooser) {
        if (context != null && originalChooser != null) context.startActivity(originalChooser);
    }
}
