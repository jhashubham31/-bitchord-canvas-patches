package app.template.extension;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.Image;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.UUID;

/**
 * Creates a silent animated album-art card (not a Spotify Canvas rip).
 * Uses the existing BitChord cache/shared FileProvider configuration.
 */
public final class CanvasExporter {
    private static final int PNG_W = 1080, PNG_H = 1920;
    private static final int VIDEO_W = 720, VIDEO_H = 1280;
    private static final int FPS = 12, FRAMES = FPS * 6;

    private CanvasExporter() { }

    private static File output(Context context, String suffix) {
        File dir = new File(context.getCacheDir(), "shared/canvas-share");
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("Cannot make cache directory");
        return new File(dir, UUID.randomUUID() + "." + suffix);
    }

    private static void draw(Bitmap target, String title, Bitmap art, float t) {
        int w = target.getWidth(), h = target.getHeight();
        Canvas canvas = new Canvas(target);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        int color = art != null && !art.isRecycled() ? art.getPixel(art.getWidth()/2, art.getHeight()/2) : 0xff515b8a;
        p.setShader(new LinearGradient(0, 0, w, h, new int[]{color, 0xff181925, Color.BLACK}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, p);
        p.setShader(null);
        float scale = w/1080f;
        canvas.save();
        canvas.scale(scale, scale);
        float y = 870f;
        float side = 780f * (1 + 0.03f * (float)Math.sin(t));
        RectF box = new RectF((1080-side)/2, y-side/2, (1080+side)/2, y+side/2);
        p.setColor(0xff2c3040);
        canvas.drawRoundRect(box, 30, 30, p);
        if (art != null && !art.isRecycled()) {
            int crop = Math.min(art.getWidth(), art.getHeight());
            Rect src = new Rect((art.getWidth()-crop)/2, (art.getHeight()-crop)/2, (art.getWidth()+crop)/2, (art.getHeight()+crop)/2);
            canvas.save();
            canvas.clipRect(box);
            canvas.drawBitmap(art, src, box, p);
            canvas.restore();
        }
        p.setShader(null); p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        p.setTextSize(34);
        canvas.drawText("NOW PLAYING", 90, 290, p);
        p.setTextSize(62);
        String clean = title == null ? "Now Playing" : title;
        while(clean.length() > 2 && p.measureText(clean) > 900) clean = clean.substring(0, clean.length()-2);
        if (!clean.equals(title)) clean = clean + "...";
        canvas.drawText(clean, 90, 1430, p);
        p.setTextSize(35); p.setColor(0xffdadbe5);
        canvas.drawText("Shared from BitChord", 90, 1500, p);
        p.setColor(Color.WHITE);
        for (int i=0; i<30; i++) {
            float height=10f+38f*Math.abs((float)Math.sin(i*0.7+t));
            canvas.drawRoundRect(90+i*30, 1600-height, 105+i*30, 1600+height, 7, 7, p);
        }
        p.setTextSize(37);
        canvas.drawText("BitChord", 90, 1790, p);
        canvas.restore();
    }

    public static File png(Context context, String title, Bitmap art) throws Exception {
        File target=output(context, "png");
        Bitmap bmp=Bitmap.createBitmap(PNG_W, PNG_H, Bitmap.Config.ARGB_8888);
        try(FileOutputStream os=new FileOutputStream(target)) {
            draw(bmp, title, art, 0);
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, os)) throw new Exception("PNG encoder failed");
            return target;
        } catch(Exception error) { target.delete(); throw error; }
        finally { bmp.recycle(); }
    }

    /**
     * Copies a publicly playable, already-cached BitChord Canvas video into
     * the share directory. This intentionally does NOT attempt to decrypt,
     * record app playback, reuse cookies, or extract audio from paid streams.
     *
     * Works for a progressive MP4 URL. HLS/DASH and protected streams
     * gracefully fall back to the generated album-art animation.
     */
    public static File realCanvasMp4(Context context, CanvasCacheBridge.CanvasClip clip) throws Exception {
        if (clip == null) throw new Exception("No cached canvas");
        Exception failure = null;
        for (String url : new String[]{clip.url, clip.fallback}) {
            if (url == null) continue;
            File target = output(context, "mp4");
            java.net.HttpURLConnection connection = null;
            try {
                String current = url;
                for (int redirects = 0; redirects < 5; redirects++) {
                    java.net.URI uri = new java.net.URI(current);
                    if (!"https".equalsIgnoreCase(uri.getScheme())
                            || uri.getHost() == null) throw new Exception("Invalid Canvas URL");
                    connection = (java.net.HttpURLConnection) new java.net.URL(current).openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(6500);
                    connection.setReadTimeout(12000);
                    int response = connection.getResponseCode();
                    if (response >= 300 && response < 400) {
                        String next = connection.getHeaderField("Location");
                        if (next == null) throw new Exception("Canvas redirect without location");
                        current = uri.resolve(next).toString();
                        connection.disconnect();
                        connection = null;
                        continue;
                    }
                    if (response != 200) throw new Exception("Canvas HTTP " + response);
                    if (connection.getContentLengthLong() > 30_000_000) {
                        throw new Exception("Canvas too large");
                    }
                    long bytes = 0;
                    try (java.io.InputStream input = connection.getInputStream();
                         FileOutputStream out = new FileOutputStream(target)) {
                        byte[] buffer = new byte[65536];
                        int n;
                        while ((n = input.read(buffer)) != -1) {
                            bytes += n;
                            if (bytes > 30_000_000) throw new Exception("Canvas too large");
                            out.write(buffer, 0, n);
                        }
                    }
                    if (bytes < 64) throw new Exception("Canvas response empty");
                    // MediaExtractor confirms we downloaded a playable video,
                    // rather than HTML, HLS playlist, or an image masquerading as MP4.
                    android.media.MediaExtractor media = new android.media.MediaExtractor();
                    try {
                        media.setDataSource(target.getAbsolutePath());
                        boolean hasVideo = false;
                        for (int i = 0; i < media.getTrackCount(); i++) {
                            String mime = media.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                            if (mime != null && mime.startsWith("video/")) {
                                hasVideo = true;
                                break;
                            }
                        }
                        if (!hasVideo) throw new Exception("Canvas has no video stream");
                    } finally {
                        media.release();
                    }
                    return target;
                }
                throw new Exception("Too many canvas redirects");
            } catch (Exception error) {
                failure = error;
                target.delete();
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        throw failure == null ? new Exception("No playable canvas") : failure;
    }

    public static File mp4(Context context, String title, Bitmap art) throws Exception {
        File target=output(context, "mp4");
        MediaCodec encoder=MediaCodec.createEncoderByType("video/avc");
        MediaMuxer muxer=null;
        Bitmap picture=Bitmap.createBitmap(VIDEO_W, VIDEO_H, Bitmap.Config.ARGB_8888);
        boolean muxerStarted=false;
        boolean encoderStarted=false;
        try {
            MediaFormat format=MediaFormat.createVideoFormat("video/avc", VIDEO_W, VIDEO_H);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 2500000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            encoderStarted=true;
            muxer=new MediaMuxer(target.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            int inputFrame=0, track=-1;
            boolean eosQueued=false, done=false;
            long deadline=android.os.SystemClock.elapsedRealtime()+120000L;
            int[] pixels=new int[VIDEO_W*VIDEO_H];
            while(!done) {
                if(android.os.SystemClock.elapsedRealtime()>deadline) throw new Exception("MP4 export timed out");
                if(!eosQueued) {
                    int input=encoder.dequeueInputBuffer(10000);
                    if(input>=0) {
                        long pts=(long)inputFrame*1000000L/FPS;
                        if(inputFrame>=FRAMES) {
                            encoder.queueInputBuffer(input, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            eosQueued=true;
                        } else {
                            draw(picture, title, art, (float)(2*Math.PI*inputFrame/FRAMES));
                            picture.getPixels(pixels, 0, VIDEO_W, 0, 0, VIDEO_W, VIDEO_H);
                            Image image=encoder.getInputImage(input);
                            if(image==null) throw new Exception("Device does not expose flexible YUV input");
                            try {
                                Image.Plane[] planes=image.getPlanes();
                                for(int y=0;y<VIDEO_H;y++) for(int x=0;x<VIDEO_W;x++) {
                                    int rgb=pixels[y*VIDEO_W+x];
                                    int r=Color.red(rgb),g=Color.green(rgb),b=Color.blue(rgb);
                                    int Y=((66*r+129*g+25*b+128)>>8)+16;
                                    writePlane(planes[0],x,y,Y);
                                    if((x&1)==0 && (y&1)==0) {
                                        int U=((-38*r-74*g+112*b+128)>>8)+128;
                                        int V=((112*r-94*g-18*b+128)>>8)+128;
                                        writePlane(planes[1],x/2,y/2,U);
                                        writePlane(planes[2],x/2,y/2,V);
                                    }
                                }
                                encoder.queueInputBuffer(input, 0, VIDEO_W*VIDEO_H*3/2, pts, 0);
                            } finally { image.close(); }
                            inputFrame++;
                        }
                    }
                }
                int output=encoder.dequeueOutputBuffer(info,10000);
                if(output==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if(muxerStarted) throw new Exception("Duplicate output format");
                    track=muxer.addTrack(encoder.getOutputFormat());
                    muxer.start();
                    muxerStarted=true;
                } else if(output>=0) {
                    ByteBuffer data=encoder.getOutputBuffer(output);
                    if(data != null && info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                        if(!muxerStarted) throw new Exception("Encoder output before muxer start");
                        data.position(info.offset);
                        data.limit(info.offset+info.size);
                        muxer.writeSampleData(track, data, info);
                    }
                    done=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    encoder.releaseOutputBuffer(output, false);
                }
            }
            muxer.stop();
            muxerStarted=false;
            return target;
        } catch(Exception error) {
            target.delete();
            throw error;
        } finally {
            picture.recycle();
            if(encoderStarted) try {encoder.stop();}catch(Exception ignored){}
            encoder.release();
            if(muxer!=null) {
                if(muxerStarted) try{muxer.stop();}catch(Exception ignored){}
                muxer.release();
            }
        }
    }

    private static void writePlane(Image.Plane plane,int x,int y,int value) {
        plane.getBuffer().put(y*plane.getRowStride()+x*plane.getPixelStride(),
            (byte)Math.min(255,Math.max(0,value)));
    }

    public static void share(Context context,File file) {
        Uri uri; 
        try {
            Class<?> provider = Class.forName("androidx.core.content.FileProvider");
            uri = (Uri) provider.getMethod("getUriForFile", Context.class, String.class, File.class)
                .invoke(null, context, context.getPackageName()+".fileprovider", file);
        } catch (Exception e) {
            throw new IllegalStateException("Host app FileProvider unavailable", e);
        }
        Intent send=new Intent(Intent.ACTION_SEND);
        send.setType(file.getName().endsWith(".mp4") ? "video/mp4" : "image/png");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri("BitChord story", uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser=Intent.createChooser(send, "Share music story");
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(chooser);
    }
}
