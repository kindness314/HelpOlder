package cn.helpolder.family;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;

public final class RemoteAssistService extends Service {
    static final String STOP = "cn.helpolder.family.END_ASSISTANCE";
    private static final String CHANNEL = "family_remote";
    private static final long SESSION_MS = 20 * 60 * 1000L, PAIR_MS = 3 * 60 * 1000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    static RemoteAssistService active;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable expire = this::end;
    private final RemoteSession session = new RemoteSession();
    private final Runnable idleCheck = this::checkIdle;
    private volatile RemoteHttps https;
    private volatile boolean ended, control;
    private volatile boolean fullDisplay = true;
    private final java.util.concurrent.atomic.AtomicBoolean gesturePending = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile int screenEpoch;
    private volatile Frame frame;
    private String secret;
    private byte[] webpage, script, stylesheet;
    private long lastGesture;
    private volatile boolean visible = true;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private HandlerThread captureThread;
    private volatile ImageReader reader;
    private Bitmap bitmap;
    private java.nio.ByteBuffer packedPixels;
    private int rotation, displayWidth, displayHeight, sequence;
    private long lastFrame;
    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override public void onStop() { end(); }
        @Override public void onCapturedContentResize(int width, int height) {
            resize();
            fullDisplay = width == displayWidth && height == displayHeight;
            if (!fullDisplay) control = false;
        }
        @Override public void onCapturedContentVisibilityChanged(boolean shown) {
            visible = shown;
            if (!shown) { screenEpoch++; frame = null; }
        }
    };
    private final DisplayManager.DisplayListener displays = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) { if (id == Display.DEFAULT_DISPLAY) resize(); }
    };

    private static final class Frame {
        final int id, rotation, width, height, epoch;
        final byte[] jpeg;
        final long captured;
        Frame(int id, int rotation, int width, int height, int epoch, long captured, byte[] jpeg) {
            this.captured = captured;
            this.id = id; this.rotation = rotation; this.width = width; this.height = height;
            this.epoch = epoch; this.jpeg = jpeg;
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) { end(); return START_NOT_STICKY; }
        if (active != null) return START_NOT_STICKY;
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(31, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(31, notification());
            active = this;
            if (ended) return START_NOT_STICKY;
            Intent grant = intent.getParcelableExtra("projection");
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK, grant);
            if (projection == null) throw new IllegalStateException();
            projection.registerCallback(projectionCallback, main);
            getSystemService(DisplayManager.class).registerDisplayListener(displays, main);
            captureThread = new HandlerThread("family-capture");
            captureThread.start();
            resize();
            main.postDelayed(expire, PAIR_MS);
            String address = intent.getStringExtra("address");
            new Thread(() -> startHttps(address), "family-session").start();
        } catch (RuntimeException error) { end(); }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "家人远程协助", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 30, new Intent(this, RemoteAssistActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 31, new Intent(this, RemoteAssistService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("正在进行家人协助").setContentText("点此查看连接或结束协助").setContentIntent(open)
                .setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE).addAction(android.R.drawable.ic_menu_close_clear_cancel,
                        "结束协助", stop).build();
    }

    private void resize() {
        if (ended || captureThread == null) return;
        Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) { end(); return; }
        android.graphics.Point size = new android.graphics.Point();
        display.getRealSize(size);
        int newRotation = display.getRotation();
        if (reader != null && displayWidth == size.x && displayHeight == size.y && rotation == newRotation) return;
        screenEpoch++;
        frame = null;
        int density = getResources().getDisplayMetrics().densityDpi;
        double factor = Math.min(1.0, 960.0 / Math.max(size.x, size.y));
        int w = Math.max(1, (int) Math.round(size.x * factor)), h = Math.max(1, (int) Math.round(size.y * factor));
        // One retained image plus two slots for acquireLatestImage to discard older buffers.
        ImageReader next = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
        Handler captureHandler = new Handler(captureThread.getLooper());
        class LatestImage implements ImageReader.OnImageAvailableListener, Runnable {
            private Image latest;
            private int epoch;
            private long captured;
            private boolean scheduled;

            @Override public void onImageAvailable(ImageReader images) {
                if (ended || images != reader) return;
                int generation = screenEpoch;
                Image image = images.acquireLatestImage();
                if (image == null) return;
                if (latest != null) latest.close();
                latest = image;
                epoch = generation;
                captured = SystemClock.elapsedRealtime();
                if (!scheduled) {
                    scheduled = true;
                    captureHandler.postDelayed(this, Math.max(0, lastFrame + 330 - captured));
                }
            }

            @Override public void run() {
                scheduled = false;
                // Detached readers release all their acquired images on this same thread.
                if (ended || next != reader) return;
                Image image = latest;
                latest = null;
                capture(image, w, h, size.x, size.y, newRotation, epoch, captured);
            }
        }
        try {
            if (virtualDisplay == null) virtualDisplay = projection.createVirtualDisplay("Family assistance", w, h, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, next.getSurface(), null, main);
            else {
                virtualDisplay.resize(w, h, density);
                virtualDisplay.setSurface(next.getSurface());
            }
            if (virtualDisplay == null) throw new IllegalStateException();
        } catch (RuntimeException error) { next.close(); end(); return; }
        ImageReader previous = reader;
        reader = next;
        displayWidth = size.x; displayHeight = size.y; rotation = newRotation;
        if (previous != null) captureHandler.post(previous::close);
        LatestImage listener = new LatestImage();
        next.setOnImageAvailableListener(listener, captureHandler);
        captureHandler.post(() -> listener.onImageAvailable(next));
    }

    private void capture(Image latest, int w, int h, int dw, int dh, int angle, int epoch, long captured) {
        try (Image image = latest) {
            if (ended || !visible || epoch != screenEpoch || !paired()) return;
            lastFrame = SystemClock.elapsedRealtime();
            Image.Plane plane = image.getPlanes()[0];
            if (plane.getPixelStride() != 4 || plane.getRowStride() < w * 4) return;
            if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
                if (bitmap != null) bitmap.recycle();
                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            }
            java.nio.ByteBuffer buffer = plane.getBuffer();
            if (plane.getRowStride() == w * 4) bitmap.copyPixelsFromBuffer(buffer);
            else {
                int length = w * h * 4;
                if (packedPixels == null || packedPixels.capacity() != length) packedPixels = java.nio.ByteBuffer.allocate(length);
                packedPixels.clear();
                for (int y = 0; y < h; y++) {
                    int offset = y * plane.getRowStride();
                    buffer.limit(offset + w * 4).position(offset);
                    packedPixels.put(buffer);
                }
                packedPixels.flip();
                bitmap.copyPixelsFromBuffer(packedPixels);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(65536);
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, 62, bytes) && bytes.size() <= 750000
                    && !ended && visible && epoch == screenEpoch)
                frame = new Frame(++sequence, angle, dw, dh, epoch, captured, bytes.toByteArray());
        } catch (IllegalStateException ignored) { /* A detached reader may have a queued callback. */ }
    }

    private void startHttps(String address) {
        try {
            InetAddress bind = InetAddress.getByName(address);
            if (!addresses().containsKey(bind.getHostAddress())) throw new IllegalStateException();
            byte[] token = new byte[16];
            RANDOM.nextBytes(token);
            synchronized (session) {
                if (ended) return;
                secret = RemoteHttps.hex(token);
            }
            webpage = asset(R.raw.remote_page); script = asset(R.raw.remote_script); stylesheet = asset(R.raw.remote_style);
            RemoteHttps server = new RemoteHttps(bind, this::request);
            if (!main.post(() -> {
                if (ended) new Thread(server::close).start();
                else {
                    https = server;
                    server.listen(() -> main.post(() -> { if (https == server) end(); }));
                }
            })) server.close();
        } catch (Exception failure) { main.post(this::end); }
    }

    private byte[] asset(int resource) throws java.io.IOException {
        try (InputStream in = getResources().openRawResource(resource)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int count; (count = in.read(buffer)) != -1; ) out.write(buffer, 0, count);
            return out.toByteArray();
        }
    }

    static java.util.Map<String, String> addresses() {
        java.util.Map<String, String> result = new java.util.TreeMap<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InetAddress address : Collections.list(nic.getInetAddresses())) if (address instanceof Inet4Address) {
                    String label = RemoteNetwork.label(nic.getName(), (Inet4Address) address);
                    if (!label.isEmpty()) result.put(address.getHostAddress(), label);
                }
            }
        } catch (java.net.SocketException ignored) { }
        return result;
    }

    private RemoteHttps.Reply request(String method, String path, String auth, String client, String args, String host) {
        if (ended) return RemoteHttps.Reply.text(410, "ended");
        if ("GET".equals(method)) {
            if ("/".equals(path)) return new RemoteHttps.Reply(200, "text/html; charset=utf-8", webpage, "");
            if ("/viewer.js".equals(path)) return new RemoteHttps.Reply(200, "text/javascript; charset=utf-8", script, "");
            if ("/viewer.css".equals(path)) return new RemoteHttps.Reply(200, "text/css; charset=utf-8", stylesheet, "");
        }
        synchronized (session) {
            if (secret == null || !MessageDigest.isEqual(("Bearer " + secret).getBytes(StandardCharsets.US_ASCII),
                    auth.getBytes(StandardCharsets.US_ASCII)) || !client.matches("[a-f0-9]{32}")) return RemoteHttps.Reply.text(403, "denied");
            long now = SystemClock.elapsedRealtime();
            if ("POST".equals(method) && "/pair".equals(path) && !session.paired()) {
                return RemoteHttps.Reply.text(session.request(client, host, now) ? 202 : 409, "pending");
            }
            if ("POST".equals(method) && "/stop".equals(path) && session.cancel(client))
                return RemoteHttps.Reply.text(200, "cancelled");
            if (!session.authorized(client)) return RemoteHttps.Reply.text(403, "denied");
            if (session.remaining(now) <= 0) return RemoteHttps.Reply.text(410, "ended");
            if ("GET".equals(method) && "/frame".equals(path)) session.poll(client, now);
        }
        if ("POST".equals(method) && "/pair".equals(path)) return RemoteHttps.Reply.text(200, "paired");
        if ("POST".equals(method) && "/stop".equals(path)) {
            main.post(this::end);
            return RemoteHttps.Reply.text(202, "ending");
        }
        if ("GET".equals(method) && "/frame".equals(path)) {
            Frame current = frame;
            if (current == null || !visible || current.epoch != screenEpoch || locked()) return RemoteHttps.Reply.text(204, "");
            return new RemoteHttps.Reply(200, "image/jpeg", current.jpeg, "X-Family-Frame: " + current.epoch + "." + current.id
                    + "\r\nX-Family-Control: " + (control && RemoteSession.recent(current.captured,
                    SystemClock.elapsedRealtime()) ? "1" : "0") + "\r\n");
        }
        if ("POST".equals(method) && "/gesture".equals(path) && control && args.length() <= 48
                && gesturePending.compareAndSet(false, true)) {
            int epoch = screenEpoch;
            main.post(() -> {
                try { if (epoch == screenEpoch) gesture(args); }
                finally { gesturePending.set(false); }
            });
            return RemoteHttps.Reply.text(202, "queued");
        }
        return RemoteHttps.Reply.text(404, "unavailable");
    }

    private boolean locked() { return getSystemService(KeyguardManager.class).isKeyguardLocked(); }

    private void gesture(String args) {
        Frame current = frame;
        long now = SystemClock.elapsedRealtime();
        if (ended || !control || !fullDisplay || current == null || current.epoch != screenEpoch || now - lastGesture < 300 || locked()
                || RemoteAssistActivity.visible || current.rotation != rotation || current.width != displayWidth || current.height != displayHeight) return;
        String[] fields = args.split(",", -1);
        if (fields.length != 6) return;
        try {
            String[] frameId = fields[0].split("\\.", -1);
            if (frameId.length != 2 || Integer.parseInt(frameId[0]) != current.epoch) return;
            int id = Integer.parseInt(frameId[1]), duration = Integer.parseInt(fields[5]);
            if (!visible || !RemoteSession.fresh(current.id, id, current.captured, now) || duration < 55 || duration > 600) return;
            float[] coords = new float[4];
            for (int i = 0; i < coords.length; i++) {
                int value = Integer.parseInt(fields[i + 1]);
                if (value < 0 || value > 10000) return;
                coords[i] = value / 10000f * ((i % 2 == 0 ? displayWidth : displayHeight) - 1);
                if (value < 150 || value > 9850) return;
            }
            lastGesture = now;
            AssistService.remoteGesture(coords, duration);
        } catch (NumberFormatException ignored) { }
    }

    String pendingLabel() {
        synchronized (session) {
            return session.label(SystemClock.elapsedRealtime());
        }
    }

    void approve(String label) {
        synchronized (session) {
            if (ended || !session.approve(label, SystemClock.elapsedRealtime())) return;
            frame = null;
            screenEpoch++;
        }
        main.removeCallbacks(expire);
        main.postDelayed(expire, SESSION_MS);
        checkIdle();
    }

    private void checkIdle() {
        long remaining;
        synchronized (session) { remaining = session.remaining(SystemClock.elapsedRealtime()); }
        if (remaining <= 0) end();
        else main.postDelayed(idleCheck, remaining);
    }

    boolean paired() { synchronized (session) { return session.paired(); } }
    boolean controlling() { return control; }
    void setControl(boolean allow) {
        if (control && !allow) screenEpoch++;
        control = allow && fullDisplay && paired() && AssistService.isConnected();
    }

    void screenChanged() { if (control) screenEpoch++; }
    String fingerprint() { RemoteHttps server = https; return server == null ? "" : server.fingerprint; }
    String url() {
        RemoteHttps server = https;
        synchronized (session) { return server == null || session.paired() ? "" : "https://" + server.authority + "/#" + secret; }
    }

    void end() {
        if (ended) return;
        ended = true;
        control = false;
        frame = null;
        if (active == this) active = null;
        main.removeCallbacks(expire);
        main.removeCallbacks(idleCheck);
        synchronized (session) { secret = null; session.clear(); }
        RemoteHttps server = https;
        https = null;
        if (server != null) new Thread(server::close, "family-https-close").start();
        getSystemService(DisplayManager.class).unregisterDisplayListener(displays);
        if (virtualDisplay != null) virtualDisplay.release();
        if (projection != null) { projection.unregisterCallback(projectionCallback); projection.stop(); }
        if (captureThread != null) {
            new Handler(captureThread.getLooper()).post(() -> {
                if (reader != null) reader.close();
                if (bitmap != null) bitmap.recycle();
            });
            captureThread.quitSafely();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() { end(); super.onDestroy(); }
}
