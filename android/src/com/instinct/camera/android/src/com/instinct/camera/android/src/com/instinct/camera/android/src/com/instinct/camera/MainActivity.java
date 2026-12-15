package com.instinct.camera;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaRecorder;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/* كاميرا بسيطة للتصوير بجودة عالية: Camera2 + MediaRecorder. */
public class MainActivity extends Activity {

    private static final int REQ_PERMS = 41;

    private AutoFitTextureView preview;
    private FrameLayout stage;
    private TextView timerView;
    private TextView hintView;
    private View focusRing;
    private Button recordBtn;
    private Button switchBtn;
    private Button qualityBtn;

    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession session;
    private CaptureRequest.Builder sessionBuilder;
    private Surface previewSurface;
    private Surface recordSurface;
    private CameraCharacteristics characteristics;
    private HandlerThread bgThread;
    private Handler bgHandler;
    private Handler ui;

    private String cameraId;
    private boolean front = false;
    private Size previewSize;
    private Size videoSize;
    private boolean has4k = false;
    private boolean want4k = false;

    private boolean recording = false;
    private long recordStart = 0;
    private MediaRecorder recorder;
    private Uri pendingUri;
    private ParcelFileDescriptor pendingPfd;
    private File pendingFile;
    private Runnable ticker;
    private boolean opening = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Handler(Looper.getMainLooper());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        cameraManager = (CameraManager) getSystemService(CAMERA_SERVICE);
        buildUi();
    }

    /* ---------- الشاشة ---------- */

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        preview = new AutoFitTextureView(this);
        FrameLayout.LayoutParams pv = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        pv.gravity = Gravity.CENTER;
        root.addView(preview, pv);

        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        timerView = new TextView(this);
        timerView.setTextColor(Color.WHITE);
        timerView.setTextSize(18f);
        timerView.setTypeface(timerView.getTypeface(), android.graphics.Typeface.BOLD);
        timerView.setBackground(makePill(0x66000000));
        timerView.setPadding(dp(14), dp(6), dp(14), dp(6));
        timerView.setVisibility(View.GONE);
        FrameLayout.LayoutParams tv = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tv.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        tv.topMargin = dp(28);
        stage.addView(timerView, tv);

        hintView = new TextView(this);
        hintView.setText("اضغط في أي مكان على الشاشة عشان تركّز وتضبط الإضاءة");
        hintView.setTextColor(0xFFEDEDED);
        hintView.setTextSize(13f);
        hintView.setBackground(makePill(0x66000000));
        hintView.setPadding(dp(12), dp(5), dp(12), dp(5));
        FrameLayout.LayoutParams hv = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hv.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        hv.topMargin = dp(74);
        stage.addView(hintView, hv);

        focusRing = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(dp(2), 0xFFFFD24A);
        ring.setColor(Color.TRANSPARENT);
        focusRing.setBackground(ring);
        focusRing.setVisibility(View.GONE);
        FrameLayout.LayoutParams fv = new FrameLayout.LayoutParams(dp(84), dp(84));
        fv.gravity = Gravity.TOP | Gravity.START;
        stage.addView(focusRing, fv);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(dp(10), dp(14), dp(10), dp(26));
        bar.setBackgroundColor(0x99000000);

        switchBtn = makeButton("تبديل الكاميرا", 0xFF222222);
        qualityBtn = makeButton("1080p", 0xFF222222);
        recordBtn = makeButton("تسجيل", 0xFFC62828);

        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        side.setMargins(dp(5), 0, dp(5), 0);
        bar.addView(switchBtn, side);
        bar.addView(qualityBtn, side);
        bar.addView(recordBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));

        FrameLayout.LayoutParams bv = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bv.gravity = Gravity.BOTTOM;
        root.addView(bar, bv);

        recordBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (recording) stopRecording(); else startRecording();
            }
        });
        switchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (recording) { toast("أوقف التسجيل الأول"); return; }
                front = !front;
                closeCamera();
                openCamera();
            }
        });
        qualityBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (recording) { toast("أوقف التسجيل الأول"); return; }
                want4k = !want4k;
                closeCamera();
                openCamera();
            }
        });

        preview.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_UP) focusAt(event.getX(), event.getY());
                return true;
            }
        });

        setContentView(root);
    }

    private Button makeButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15f);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(22));
        bg.setColor(color);
        b.setBackground(bg);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        return b;
    }

    private GradientDrawable makePill(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(20));
        d.setColor(color);
        return d;
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    /* ---------- الأذونات ---------- */

    private boolean hasPermissions() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return false;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false;
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return true;
    }

    private void askPermissions() {
        List<String> wanted = new ArrayList<>();
        wanted.add(Manifest.permission.CAMERA);
        wanted.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT < 29) wanted.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        requestPermissions(wanted.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMS) return;
        if (hasPermissions()) openCamera();
        else toast("التطبيق محتاج إذن الكاميرا والميكروفون عشان يشتغل");
    }

    /* ---------- دورة الحياة ---------- */

    @Override
    protected void onResume() {
        super.onResume();
        startBackgroundThread();
        if (!hasPermissions()) {
            askPermissions();
            return;
        }
        if (preview.isAvailable()) {
            openCamera();
        } else {
            preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                    openCamera();
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) { }
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { return true; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { }
            });
        }
    }

    @Override
    protected void onPause() {
        if (recording) stopRecording();
        closeCamera();
        stopBackgroundThread();
        super.onPause();
    }

    private void startBackgroundThread() {
        if (bgThread != null) return;
        bgThread = new HandlerThread("camera-bg");
        bgThread.start();
        bgHandler = new Handler(bgThread.getLooper());
    }

    private void stopBackgroundThread() {
        if (bgThread == null) return;
        bgThread.quitSafely();
        try { bgThread.join(500); } catch (InterruptedException ignored) { }
        bgThread = null;
        bgHandler = null;
    }

    /* ---------- الكاميرا ---------- */

    private String pickCameraId(boolean useFront) {
        try {
            String fallback = null;
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics c = cameraManager.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (facing == null) continue;
                boolean isFront = facing == CameraCharacteristics.LENS_FACING_FRONT;
                if (fallback == null) fallback = id;
                if (isFront == useFront) return id;
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    private void openCamera() {
        if (opening || cameraDevice != null) return;
        try {
            String id = pickCameraId(front);
            if (id == null) { toast("مفيش كاميرا متاحة على الجهاز"); return; }
            cameraId = id;
            characteristics = cameraManager.getCameraCharacteristics(id);
            Integer sensor = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            chooseSizes(characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP),
                    sensor == null ? 90 : sensor);
            opening = true;
            cameraManager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    opening = false;
                    cameraDevice = camera;
                    createPreviewSession();
                }
                @Override public void onDisconnected(CameraDevice camera) {
                    opening = false;
                    camera.close();
                    cameraDevice = null;
                }
                @Override public void onError(CameraDevice camera, int error) {
                    opening = false;
                    camera.close();
                    cameraDevice = null;
                    toast("الكاميرا وقعت، اقفل التطبيق وافتحه تاني");
                }
            }, bgHandler);
        } catch (SecurityException e) {
            opening = false;
            toast("مفيش إذن للكاميرا");
        } catch (Exception e) {
            opening = false;
            toast("مش قادر أفتح الكاميرا");
        }
    }

    private void chooseSizes(StreamConfigurationMap map, int sensorOrientation) {
        Size[] videoSizes = null;
        if (map != null) videoSizes = map.getOutputSizes(MediaRecorder.class);
        has4k = contains(videoSizes, 3840, 2160);
        if (want4k && !has4k) want4k = false;
        Size want = want4k ? new Size(3840, 2160) : new Size(1920, 1080);
        videoSize = pickVideo(videoSizes, want);
        Size[] previewSizes = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        previewSize = pickPreview(previewSizes, videoSize);
        if (preview != null) {
            /* في الوضع الرأسي الصورة بتتعرض بالطول، فالمعاينة بتاخد نفس نسبة 9:16. */
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            boolean portrait = rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180;
            if (portrait) preview.setAspectRatio(previewSize.getHeight(), previewSize.getWidth());
            else preview.setAspectRatio(previewSize.getWidth(), previewSize.getHeight());
        }
        if (qualityBtn != null) {
            qualityBtn.setVisibility(has4k ? View.VISIBLE : View.GONE);
            qualityBtn.setText(want4k ? "4K" : "1080p");
        }
    }

    private boolean contains(Size[] sizes, int w, int h) {
        if (sizes == null) return false;
        for (Size s : sizes) if (s.getWidth() == w && s.getHeight() == h) return true;
        return false;
    }

    private Size pickVideo(Size[] sizes, Size want) {
        if (sizes == null || sizes.length == 0) return want;
        Size best = null;
        for (Size s : sizes) {
            if (s.getWidth() > want.getWidth() || s.getHeight() > want.getHeight()) continue;
            if (Math.abs(s.getWidth() * 9 - s.getHeight() * 16) > 16 * 9) continue; /* 16:9 بس */
            if (best == null || s.getWidth() > best.getWidth()) best = s;
        }
        if (best != null) return best;
        for (Size s : sizes) if (s.getWidth() == 1920 && s.getHeight() == 1080) return s;
        return sizes[0];
    }

    private Size pickPreview(Size[] sizes, Size video) {
        if (sizes == null || sizes.length == 0) return new Size(1280, 720);
        double target = (double) video.getWidth() / video.getHeight();
        Size best = null;
        for (Size s : sizes) {
            double ratio = (double) s.getWidth() / s.getHeight();
            if (Math.abs(ratio - target) > 0.05) continue;
            if (s.getWidth() > 1920) continue;
            if (best == null || s.getWidth() > best.getWidth()) best = s;
        }
        return best == null ? sizes[0] : best;
    }

    private SurfaceTexture previewTexture() {
        SurfaceTexture st = preview.getSurfaceTexture();
        if (st != null) st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
        return st;
    }

    private void createPreviewSession() {
        if (cameraDevice == null || previewSize == null) return;
        SurfaceTexture st = previewTexture();
        if (st == null) return;
        releaseSurfaces();
        previewSurface = new Surface(st);
        final Surface surface = previewSurface;
        try {
            CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(surface);
            applyFocusModes(builder, false);
            sessionBuilder = builder;
            cameraDevice.createCaptureSession(Arrays.asList(surface),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            try {
                                s.setRepeatingRequest(sessionBuilder.build(), null, bgHandler);
                            } catch (Exception e) {
                                toast("مش قادر أشغّل المعاينة");
                            }
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (hintView != null) hintView.setVisibility(View.VISIBLE);
                                }
                            });
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            toast("مش قادر أجهّز الكاميرا");
                        }
                    }, bgHandler);
        } catch (Exception e) {
            toast("مش قادر أجهّز الكاميرا");
        }
    }

    private void applyFocusModes(CaptureRequest.Builder builder, boolean recordingMode) {
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
        builder.set(CaptureRequest.CONTROL_AF_MODE,
                recordingMode ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                        : CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
        builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
        builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON);
    }

    private void closeCamera() {
        try {
            if (session != null) { session.close(); session = null; }
            if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null; }
        } catch (Exception ignored) { }
        opening = false;
        sessionBuilder = null;
        releaseSurfaces();
    }

    /* ---------- التركيز باللمس ---------- */

    private void focusAt(float x, float y) {
        if (session == null || cameraDevice == null || characteristics == null) return;
        Rect active = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (active == null || previewSurface == null) return;
        float fx = Math.max(0f, Math.min(1f, x / Math.max(1, preview.getWidth())));
        float fy = Math.max(0f, Math.min(1f, y / Math.max(1, preview.getHeight())));
        int cx = active.left + (int) (fx * active.width());
        int cy = active.top + (int) (fy * active.height());
        int half = Math.min(active.width(), active.height()) / 8;
        Rect area = new Rect(
                Math.max(active.left, cx - half), Math.max(active.top, cy - half),
                Math.min(active.right, cx + half), Math.min(active.bottom, cy + half));
        final MeteringRectangle metering = new MeteringRectangle(area, MeteringRectangle.METERING_WEIGHT_MAX - 1);
        showFocusRing(x, y);
        try {
            CaptureRequest.Builder trigger = buildRequest(recording
                    ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
            trigger.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
            trigger.set(CaptureRequest.CONTROL_AF_REGIONS, new MeteringRectangle[]{metering});
            trigger.set(CaptureRequest.CONTROL_AE_REGIONS, new MeteringRectangle[]{metering});
            trigger.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
            session.capture(trigger.build(), null, bgHandler);
        } catch (Exception ignored) { }
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (session == null || cameraDevice == null) return;
                try {
                    CaptureRequest.Builder normal = buildRequest(recording
                            ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
                    normal.set(CaptureRequest.CONTROL_AF_MODE, recording
                            ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                            : CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                    normal.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
                    normal.set(CaptureRequest.CONTROL_AF_REGIONS, new MeteringRectangle[]{metering});
                    normal.set(CaptureRequest.CONTROL_AE_REGIONS, new MeteringRectangle[]{metering});
                    session.setRepeatingRequest(normal.build(), null, bgHandler);
                } catch (Exception ignored) { }
            }
        }, 1500);
    }

    /* بيبني طلب تصوير جديد على نفس الأسطح الحالية (معاينة + تسجيل لو شغال). */
    private CaptureRequest.Builder buildRequest(int template) throws Exception {
        CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(template);
        if (previewSurface != null) builder.addTarget(previewSurface);
        if (recording && recordSurface != null) builder.addTarget(recordSurface);
        applyFocusModes(builder, template == CameraDevice.TEMPLATE_RECORD);
        return builder;
    }

    private void releaseSurfaces() {
        try { if (previewSurface != null) previewSurface.release(); } catch (Exception ignored) { }
        try { if (recordSurface != null) recordSurface.release(); } catch (Exception ignored) { }
        previewSurface = null;
        recordSurface = null;
    }

    private void showFocusRing(float x, float y) {
        if (focusRing == null) return;
        focusRing.setX(x - dp(42));
        focusRing.setY(y - dp(42));
        focusRing.setVisibility(View.VISIBLE);
        focusRing.animate().alpha(1f).setDuration(80).withEndAction(new Runnable() {
            @Override public void run() {
                focusRing.animate().alpha(0f).setDuration(600).withEndAction(new Runnable() {
                    @Override public void run() { focusRing.setVisibility(View.GONE); focusRing.setAlpha(1f); }
                }).start();
            }
        }).start();
    }

    /* ---------- التسجيل ---------- */

    private void startRecording() {
        if (cameraDevice == null) { toast("الكاميرا لسه بتفتح"); return; }
        try {
            prepareRecorder();
            startRecordSession();
        } catch (Exception e) {
            cleanupRecorder();
            closePendingOutput();
            recording = false;
            updateRecordUi();
            toast("مش قادر أبدأ التسجيل");
        }
    }

    private void prepareRecorder() throws Exception {
        recorder = new MediaRecorder();
        recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        recorder.setVideoSize(videoSize.getWidth(), videoSize.getHeight());
        recorder.setVideoFrameRate(30);
        int bitrate = videoSize.getWidth() >= 3000 ? 55000000 : 20000000;
        recorder.setVideoEncodingBitRate(bitrate);
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
        recorder.setAudioEncodingBitRate(192000);
        recorder.setAudioSamplingRate(48000);
        recorder.setAudioChannels(2);
        recorder.setOrientationHint(orientationHint());

        String name = "CAM_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CameraApp");
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            ContentResolver resolver = getContentResolver();
            pendingUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (pendingUri == null) throw new Exception("MediaStore insert failed");
            pendingPfd = resolver.openFileDescriptor(pendingUri, "w");
            if (pendingPfd == null) throw new Exception("openFileDescriptor failed");
            recorder.setOutputFile(pendingPfd.getFileDescriptor());
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_MOVIES), "CameraApp");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("mkdirs failed");
            pendingFile = new File(dir, name);
            recorder.setOutputFile(pendingFile.getAbsolutePath());
        }
        recorder.prepare();
    }

    private void startRecordSession() throws Exception {
        if (session != null) { session.close(); session = null; }
        SurfaceTexture st = previewTexture();
        if (st == null) throw new Exception("no preview surface");
        releaseSurfaces();
        previewSurface = new Surface(st);
        recordSurface = recorder.getSurface();
        final Surface previewSurfaceRef = previewSurface;
        final Surface recordSurfaceRef = recordSurface;
        final CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
        builder.addTarget(previewSurfaceRef);
        builder.addTarget(recordSurfaceRef);
        applyFocusModes(builder, true);
        sessionBuilder = builder;
        cameraDevice.createCaptureSession(Arrays.asList(previewSurfaceRef, recordSurfaceRef),
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        session = s;
                        try {
                            recorder.start();
                        } catch (Exception e) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    toast("مش قادر أبدأ التسجيل");
                                    cleanupRecorder();
                                    closePendingOutput();
                                    createPreviewSession();
                                }
                            });
                            return;
                        }
                        try {
                            s.setRepeatingRequest(sessionBuilder.build(), null, bgHandler);
                        } catch (Exception ignored) { }
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                recording = true;
                                recordStart = System.currentTimeMillis();
                                updateRecordUi();
                                startTicker();
                            }
                        });
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession s) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                toast("مش قادر أجهّز التسجيل");
                                cleanupRecorder();
                                closePendingOutput();
                            }
                        });
                    }
                }, bgHandler);
    }

    private void stopRecording() {
        if (!recording && recorder == null) return;
        boolean ok = true;
        try {
            if (session != null) {
                session.stopRepeating();
                session.abortCaptures();
            }
        } catch (Exception ignored) { }
        try {
            recorder.stop();
        } catch (Exception e) {
            ok = false;
        }
        cleanupRecorder();
        finalizePendingOutput(ok);
        recording = false;
        updateRecordUi();
        stopTicker();
        createPreviewSession();
        toast(ok ? "تم الحفظ في الاستوديو" : "التسجيل كان قصير أوي، مش اتحفظ");
    }

    private void cleanupRecorder() {
        try {
            if (recorder != null) {
                recorder.reset();
                recorder.release();
            }
        } catch (Exception ignored) { }
        recorder = null;
    }

    private void finalizePendingOutput(boolean ok) {
        try {
            if (Build.VERSION.SDK_INT >= 29 && pendingUri != null) {
                if (pendingPfd != null) { pendingPfd.close(); pendingPfd = null; }
                ContentResolver resolver = getContentResolver();
                if (ok) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Video.Media.IS_PENDING, 0);
                    resolver.update(pendingUri, values, null, null);
                } else {
                    resolver.delete(pendingUri, null, null);
                }
                pendingUri = null;
            } else if (pendingFile != null) {
                if (ok) {
                    MediaScannerConnection.scanFile(this,
                            new String[]{pendingFile.getAbsolutePath()}, new String[]{"video/mp4"}, null);
                } else {
                    if (pendingFile.exists()) pendingFile.delete();
                }
                pendingFile = null;
            }
        } catch (Exception ignored) { }
    }

    private void closePendingOutput() {
        try {
            if (pendingPfd != null) { pendingPfd.close(); pendingPfd = null; }
        } catch (Exception ignored) { }
        if (pendingUri != null) {
            try { getContentResolver().delete(pendingUri, null, null); } catch (Exception ignored) { }
            pendingUri = null;
        }
        if (pendingFile != null && pendingFile.exists()) pendingFile.delete();
        pendingFile = null;
    }

    private int orientationHint() {
        int sensor = 90;
        try {
            Integer s = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (s != null) sensor = s;
        } catch (Exception ignored) { }
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        int device = 0;
        if (rotation == Surface.ROTATION_90) device = 90;
        else if (rotation == Surface.ROTATION_180) device = 180;
        else if (rotation == Surface.ROTATION_270) device = 270;
        if (front) {
            return (sensor - device + 360) % 360;
        }
        return (sensor + device) % 360;
    }

    /* ---------- الواجهة أثناء التسجيل ---------- */

    private void startTicker() {
        timerView.setVisibility(View.VISIBLE);
        hintView.setVisibility(View.GONE);
        ticker = new Runnable() {
            @Override public void run() {
                if (!recording) return;
                long ms = System.currentTimeMillis() - recordStart;
                long total = ms / 1000;
                timerView.setText(String.format(Locale.US, "%02d:%02d", total / 60, total % 60));
                ui.postDelayed(this, 300);
            }
        };
        ui.post(ticker);
    }

    private void stopTicker() {
        if (ticker != null) { ui.removeCallbacks(ticker); ticker = null; }
        timerView.setVisibility(View.GONE);
        timerView.setText("00:00");
        if (hintView != null) hintView.setVisibility(View.VISIBLE);
    }

    private void updateRecordUi() {
        recordBtn.setText(recording ? "إيقاف" : "تسجيل");
        switchBtn.setEnabled(!recording);
        qualityBtn.setEnabled(!recording);
    }

    private void toast(final String text) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Toast.makeText(MainActivity.this, text, Toast.LENGTH_SHORT).show();
            }
        });
    }
}
