package com.instinct.camera;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.MultiResolutionStreamConfigurationMap;
import android.hardware.camera2.params.MultiResolutionStreamInfo;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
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
import android.util.Range;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.WindowInsets;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/* كاميرا بسيطة للتصوير بجودة عالية: Camera2 + MediaRecorder. */
public class MainActivity extends Activity {

    private static final int REQ_PERMS = 41;
    private static final int MODE_VIDEO = 0;
    private static final int MODE_PHOTO = 1;
    private static final int MODE_NIGHT = 2;
    private static final int MODE_DOC = 3;
    private static final int MODE_SLOW = 4;
    private static final int MODE_PANO = 5;
    private static final int MODE_PORTRAIT = 6;
    private static final int PANO_FRAMES = 3;

    private AutoFitTextureView preview;
    private FrameLayout stage;
    private TextView timerView;
    private TextView hintView;
    private View focusRing;
    private View shutterView;
    private View shutterInner;
    private Button switchBtn;
    private Button qualityBtn;
    private LinearLayout modeBar;
    private LinearLayout modeRowA;
    private View topBar;
    private View bottomBar;
    private HorizontalScrollView modeScroll;
    private ImageView galleryBtn;
    private LinearLayout zoomRow;
    private TextView zoomPill;
    private final java.util.Map<Float, Button> zoomChips = new java.util.HashMap<>();
    private ScaleGestureDetector scaleDetector;
    private float zoom = 1f;
    private float maxZoom = 1f;
    private boolean zoomSupported = false;
    private long lastScaleEnd = 0;
    private long lastZoomApply = 0;
    private final java.util.Map<Integer, Button> modeButtons = new java.util.HashMap<>();
    private int mode = MODE_VIDEO;
    private java.util.List<VideoOption> slowOptions = new ArrayList<>();
    private VideoOption slowOption;
    private double maxExposureNs = 0;
    private int maxIso = 0;
    private boolean manualExposureOk = false;
    private TextView nightHint;
    private final java.util.List<int[]> panoPixels = new ArrayList<>();
    private int panoWidth;
    private int panoHeight;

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

    private ImageReader imageReader;
    private Size photoSize;
    private final java.util.List<VideoOption> videoOptions = new ArrayList<>();
    private VideoOption selectedOption;
    private SharedPreferences prefs;
    private boolean takingPhoto = false;
    private boolean recording = false;
    private long recordStart = 0;
    private MediaRecorder recorder;
    private Uri pendingUri;
    private ParcelFileDescriptor pendingPfd;
    private File pendingFile;
    private Runnable ticker;
    private boolean opening = false;
    private View previewPlaceholder;
    private TextView placeholderLabel;
    private volatile boolean sawFrame = false;
    private int previewAttempts = 0;
    private int openRetries = 0;
    private Button flashBtn;
    private int flashMode = 0;                 /* 0 مطفي · 1 أوتو · 2 شغال */
    private boolean flashAvailable = false;
    private boolean photoMaxRes = false;
    private String photoReason = "لسه مش متحدد";
    private boolean photoWide = false;
    private Size photoSize43;
    private Size photoSize169;
    private boolean maxResRejected = false;
    private final Runnable reopenRunnable = new Runnable() {
        @Override public void run() { openWhenReady(); }
    };
    private final Runnable frameWatchdog = new Runnable() {
        @Override public void run() { checkPreviewFrames(); }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Handler(Looper.getMainLooper());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("camera", MODE_PRIVATE);
        photoWide = prefs != null && prefs.getBoolean("photo_wide", false);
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

        /* بديل مخفف بدل الشاشة الفاضية لحد ما أول فريم يظهر. */
        FrameLayout starting = new FrameLayout(this);
        starting.setBackgroundColor(0xFF0E0E0E);
        starting.setClickable(false);
        placeholderLabel = new TextView(this);
        placeholderLabel.setText("بجهز الكاميرا");
        placeholderLabel.setTextColor(0xFFBFBFBF);
        placeholderLabel.setTextSize(15f);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.CENTER;
        starting.addView(placeholderLabel, plp);
        root.addView(starting, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        previewPlaceholder = starting;

        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        timerView = new TextView(this);
        timerView.setTextColor(Color.WHITE);
        timerView.setTextSize(15f);
        timerView.setTypeface(timerView.getTypeface(), android.graphics.Typeface.BOLD);
        timerView.setBackground(makePill(0x66000000));
        timerView.setPadding(dp(14), dp(5), dp(14), dp(5));
        timerView.setVisibility(View.GONE);
        FrameLayout.LayoutParams tv = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tv.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        tv.topMargin = dp(58);
        stage.addView(timerView, tv);

        hintView = new TextView(this);
        hintView.setText("اضغط في أي مكان على الشاشة عشان تركّز وتضبط الإضاءة");
        hintView.setTextColor(0xFFEDEDED);
        hintView.setTextSize(12f);
        hintView.setBackground(makePill(0x66000000));
        hintView.setPadding(dp(12), dp(4), dp(12), dp(4));
        FrameLayout.LayoutParams hv = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hv.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        hv.topMargin = dp(96);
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

        zoomPill = new TextView(this);
        zoomPill.setTextColor(Color.WHITE);
        zoomPill.setTextSize(13f);
        zoomPill.setBackground(makePill(0x99000000));
        zoomPill.setPadding(dp(14), dp(6), dp(14), dp(6));
        zoomPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams zv = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        zv.gravity = Gravity.CENTER;
        stage.addView(zoomPill, zv);

        /* الشريط العلوي: الفلاش في الأول، والجودة في الآخر. */
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(10), dp(12), dp(6));

        flashBtn = chipButton("فلاش: مطفي");
        flashBtn.setVisibility(View.GONE);
        flashBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                flashMode = (flashMode + 1) % 3;
                updateFlashUi();
                refreshRepeating();
            }
        });
        top.addView(flashBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));

        View topSpacer = new View(this);
        top.addView(topSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        zoomRow = new LinearLayout(this);
        zoomRow.setOrientation(LinearLayout.HORIZONTAL);
        zoomRow.setGravity(Gravity.CENTER);
        zoomRow.setVisibility(View.GONE);
        top.addView(zoomRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.TOP;
        root.addView(top, tlp);
        topBar = top;

        /* الشريط السفلي: الزوم، المودات، وصف التحكم. */
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(10), dp(6), dp(10), dp(12));
        bottom.setBackgroundColor(0xB3000000);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        modeRowA = new LinearLayout(this);
        modeRowA.setOrientation(LinearLayout.HORIZONTAL);
        modeRowA.setGravity(Gravity.CENTER);
        scroll.addView(modeRowA, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottom.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        modeScroll = scroll;
        addModeButton("فيديو", MODE_VIDEO, true);
        addModeButton("صورة", MODE_PHOTO, true);
        addModeButton("ليلي", MODE_NIGHT, true);
        addModeButton("مستندات", MODE_DOC, true);
        addModeButton("بطيء", MODE_SLOW, false);
        addModeButton("بانوراما", MODE_PANO, true);
        addModeButton("بورتريه", MODE_PORTRAIT, true);

        /* شريحة الدقة صغيرة فوق الزرار الكبير. */
        qualityBtn = chipButton("1080p");
        qualityBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (recording) { toast("أوقف التسجيل الأول"); return; }
                if (mode == MODE_SLOW) { showSlowDialog(); return; }
                if (mode == MODE_VIDEO) { showQualityDialog(); return; }
                if (photoSize43 != null && photoSize169 != null) {
                    photoWide = !photoWide;
                    applyPhotoAspect();
                    toast(photoWide ? "الصورة 16:9 (أعرض، بتقص من فوق وتحت)"
                            : "الصورة 4:3 (الصورة كاملة)");
                    return;
                }
                if (photoSize != null) {
                    toast("أعلى دقة للصورة: " + photoSize.getWidth() + "x" + photoSize.getHeight()
                            + " (" + megapixels(photoSize) + ") · جودة JPEG 100");
                }
            }
        });
        qualityBtn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showCameraReport();
                return true;
            }
        });
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        qlp.topMargin = dp(8);
        bottom.addView(qualityBtn, qlp);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(8);
        bottom.addView(controls, cp);

        galleryBtn = new ImageView(this);
        galleryBtn.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable gbg = new GradientDrawable();
        gbg.setShape(GradientDrawable.RECTANGLE);
        gbg.setCornerRadius(dp(10));
        gbg.setColor(0x33FFFFFF);
        galleryBtn.setBackground(gbg);
        galleryBtn.setVisibility(View.INVISIBLE);
        galleryBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openLastImage(); }
        });
        controls.addView(galleryBtn, new LinearLayout.LayoutParams(dp(46), dp(46)));

        View leftSpacer = new View(this);
        controls.addView(leftSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        FrameLayout shutter = new FrameLayout(this);
        GradientDrawable sring = new GradientDrawable();
        sring.setShape(GradientDrawable.OVAL);
        sring.setStroke(dp(4), 0xFFFFFFFF);
        sring.setColor(Color.TRANSPARENT);
        shutter.setBackground(sring);
        shutterInner = new View(this);
        GradientDrawable inner = new GradientDrawable();
        inner.setShape(GradientDrawable.OVAL);
        inner.setColor(0xFFFFFFFF);
        shutterInner.setBackground(inner);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(60), dp(60));
        ilp.gravity = Gravity.CENTER;
        shutter.addView(shutterInner, ilp);
        shutter.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (mode == MODE_VIDEO || mode == MODE_SLOW) {
                    if (recording) stopRecording(); else startRecording();
                } else {
                    takePhoto();
                }
            }
        });
        shutterView = shutter;
        controls.addView(shutter, new LinearLayout.LayoutParams(dp(76), dp(76)));

        View rightSpacer = new View(this);
        controls.addView(rightSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        switchBtn = chipButton("تبديل الكاميرا");
        switchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (recording) { toast("أوقف التسجيل الأول"); return; }
                front = !front;
                zoom = 1f;                 /* الزوم بيرجع للأول لما نغيّر الكاميرا */
                updateZoomChips();
                closeCamera();
                openCamera();
            }
        });
        controls.addView(switchBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        root.addView(bottom, blp);
        bottomBar = bottom;

        scaleDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScale(ScaleGestureDetector detector) {
                        if (!zoomSupported) return false;
                        zoom = Math.max(1f, Math.min(maxZoom, zoom * detector.getScaleFactor()));
                        showZoomPill();
                        throttleZoom();
                        return true;
                    }
                    @Override public void onScaleEnd(ScaleGestureDetector detector) {
                        lastScaleEnd = System.currentTimeMillis();
                        updateZoomChips();
                        refreshRepeating();
                        hideZoomPillLater();
                    }
                });
        preview.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (scaleDetector != null) scaleDetector.onTouchEvent(event);
                if (event.getAction() == MotionEvent.ACTION_UP
                        && (scaleDetector == null || !scaleDetector.isInProgress())
                        && System.currentTimeMillis() - lastScaleEnd > 250) {
                    focusAt(event.getX(), event.getY());
                }
                return true;
            }
        });

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int topInset = insets.getSystemWindowInsetTop();
                int botInset = insets.getSystemWindowInsetBottom();
                if (topBar != null) topBar.setPadding(dp(12), dp(10) + topInset, dp(12), dp(6));
                if (bottomBar != null) bottomBar.setPadding(dp(10), dp(6), dp(10), dp(12) + botInset);
                return insets;
            }
        });

        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                openWhenReady();
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                openWhenReady();
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                if (!sawFrame) onFirstFrame();
            }
        });

        setContentView(root);
        updateModeUi();
        loadLastThumb();
    }

    /* زرار موحّد الشكل لكل الشرائح: نفس الارتفاع ونفس الحواف. */
    private Button chipButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setTextColor(Color.WHITE);
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(19));
        bg.setColor(0x66000000);
        b.setBackground(bg);
        return b;
    }

    private void addModeButton(String text, final int value, boolean visible) {
        Button b = makeButton(text, 0xFF333333);
        b.setTextSize(12f);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setVisibility(visible ? View.VISIBLE : View.GONE);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selectMode(value); }
        });
        modeButtons.put(value, b);
        modeRowA.addView(b, lp);
    }

    private void selectMode(int value) {
        if (value == MODE_SLOW && slowOptions.isEmpty()) {
            toast("الموبايل ده مش مبلّغ إن فيه تصوير بطيء");
            return;
        }
        if (recording) stopRecording();
        mode = value;
        updateModeUi();
        closeCamera();
        openCamera();
    }

    private void updateModeUi() {
        for (java.util.Map.Entry<Integer, Button> entry : modeButtons.entrySet()) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(18));
            bg.setColor(entry.getKey() == mode ? 0xFFC9A227 : 0xFF333333);
            entry.getValue().setBackground(bg);
        }
        boolean videoMode = mode == MODE_VIDEO || mode == MODE_SLOW;
        updateFlashUi();
        updateShutter();
        updateZoomUi();
        if (mode == MODE_PANO && hintView != null) {
            hintView.setText("صوّر " + (panoPixels.size() + 1) + " من " + PANO_FRAMES
                    + " — حرّك الموبايل لليمين شوية كل مرة");
        }
        centreSelectedMode();
        if (qualityBtn != null) {
            boolean show;
            if (mode == MODE_SLOW) show = slowOptions.size() > 1;
            else if (mode == MODE_VIDEO) show = videoOptions.size() > 1;
            else show = photoSize != null;
            qualityBtn.setVisibility(show ? View.VISIBLE : View.GONE);
            if (mode == MODE_SLOW && slowOption != null) qualityBtn.setText(slowOption.shortName());
            else if (mode == MODE_VIDEO && selectedOption != null) qualityBtn.setText(selectedOption.shortName());
            else if (photoSize != null) {
                String aspect = aspectLabel(photoSize);
                qualityBtn.setText(aspect.length() == 0 ? megapixels(photoSize)
                        : megapixels(photoSize) + " · " + aspect);
            }
        }
        if (hintView != null && !recording) {
            if (mode == MODE_NIGHT) {
                hintView.setText("ثبّت الموبايل — التصوير الليلي بيفتح الغالق أطول");
            } else if (mode == MODE_DOC) {
                hintView.setText("صوّر الورقة من فوق، وخلفيتها مختلفة عن لون الورق");
            } else if (mode == MODE_SLOW) {
                hintView.setText("التسجيل بسرعة عالية — بيتشغّل بطيء في جوجل فوتوز");
            } else if (mode == MODE_PANO) {
                hintView.setText("صوّر ٣ صور وانت بتحرّك الموبايل لليمين شوية كل مرة");
            } else if (mode == MODE_PORTRAIT) {
                hintView.setText("بورتريه: خلي وش الشخص في النص — الخلفية بتتشوّش");
            } else {
                hintView.setText("اضغط في أي مكان على الشاشة عشان تركّز وتضبط الإضاءة");
            }
        }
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

    private String flashLabel() {
        if (flashMode == 1) return "فلاش: أوتو";
        if (flashMode == 2) return "فلاش: شغال";
        return "فلاش: مطفي";
    }

    private void updateFlashUi() {
        if (flashBtn == null) return;
        boolean show = flashAvailable && mode != MODE_SLOW;
        flashBtn.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        flashBtn.setText(flashLabel());
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(18));
        bg.setColor(flashMode == 0 ? 0xFF333333 : 0xFFC9A227);
        flashBtn.setBackground(bg);
    }

    /* بيحط وضع الفلاش على الطلب: في الفيديو تورش، وفي الصور أوف/أوتو/سينجل. */
    private void applyFlash(CaptureRequest.Builder builder) {
        if (!flashAvailable) return;
        boolean videoMode = mode == MODE_VIDEO || mode == MODE_SLOW;
        if (videoMode) {
            if (mode == MODE_SLOW) return;   /* السشن السريع مش بيدعم الفلاش */
            boolean torch = flashMode == 2 || (flashMode == 1 && recording);
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            builder.set(CaptureRequest.FLASH_MODE,
                    torch ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
        } else {
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
        }
    }

    /* بيعيد الطلب المتكرر عشان الفلاش/التورش يتغيّر على المعاينة على طول. */
    private void refreshRepeating() {
        if (session == null || cameraDevice == null || takingPhoto) return;
        if (session instanceof CameraConstrainedHighSpeedCaptureSession) return;
        try {
            int template = recording ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW;
            session.setRepeatingRequest(buildRequest(template).build(), null, bgHandler);
        } catch (Exception ignored) { }
    }

    /* ---------- الزوم ---------- */

    private void updateZoomUi() {
        if (zoomRow == null) return;
        zoomChips.clear();
        zoomRow.removeAllViews();
        if (!zoomSupported || mode == MODE_SLOW) {
            zoomRow.setVisibility(View.GONE);
            return;
        }
        zoomRow.setVisibility(View.VISIBLE);
        float[] steps = {1f, 2f, Math.max(2f, Math.round(maxZoom))};
        for (final float value : steps) {
            if (value > maxZoom + 0.05f) continue;
            if (zoomChips.containsKey(value)) continue;
            Button chip = chipButton(zoomLabel(value));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            lp.setMargins(dp(3), 0, dp(3), 0);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    zoom = Math.max(1f, Math.min(maxZoom, value));
                    updateZoomChips();
                    refreshRepeating();
                }
            });
            zoomChips.put(value, chip);
            zoomRow.addView(chip, lp);
        }
        updateZoomChips();
    }

    private String zoomLabel(float value) {
        if (value <= 1.05f) return "1x";
        return Math.round(value) + "x";
    }

    private void updateZoomChips() {
        if (zoomChips.isEmpty()) return;
        for (java.util.Map.Entry<Float, Button> entry : zoomChips.entrySet()) {
            boolean active = Math.abs(entry.getKey() - zoom) < 0.2f;
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(16));
            bg.setColor(active ? 0xFFC9A227 : 0x66000000);
            entry.getValue().setBackground(bg);
            entry.getValue().setTextColor(active ? 0xFF1A1A1A : Color.WHITE);
        }
    }

    private void showZoomPill() {
        if (zoomPill == null) return;
        zoomPill.setText(String.format(Locale.US, "%.1fx", zoom));
        zoomPill.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hidePill);
    }

    private void hideZoomPillLater() {
        ui.removeCallbacks(hidePill);
        ui.postDelayed(hidePill, 1100);
    }

    private final Runnable hidePill = new Runnable() {
        @Override public void run() {
            if (zoomPill != null) zoomPill.setVisibility(View.GONE);
        }
    };

    private void throttleZoom() {
        long now = System.currentTimeMillis();
        if (now - lastZoomApply < 70) return;
        lastZoomApply = now;
        refreshRepeating();
    }

    /* الزوم بيتنفّذ على الكاميرا نفسها (crop region) فبيشتغل في الفيديو والصورة. */
    private void applyZoom(CaptureRequest.Builder builder) {
        if (!zoomSupported || characteristics == null) return;
        if (mode == MODE_SLOW) return;
        try {
            Rect active = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            if (active == null) return;
            float z = Math.max(1f, Math.min(maxZoom, zoom));
            int cropWidth = Math.round(active.width() / z);
            int cropHeight = Math.round(active.height() / z);
            int cx = active.left + active.width() / 2;
            int cy = active.top + active.height() / 2;
            int left = Math.max(active.left, cx - cropWidth / 2);
            int top = Math.max(active.top, cy - cropHeight / 2);
            Rect crop = new Rect(left, top,
                    Math.min(active.right, left + cropWidth),
                    Math.min(active.bottom, top + cropHeight));
            builder.set(CaptureRequest.SCALER_CROP_REGION, crop);
        } catch (Exception ignored) { }
    }

    /* ---------- شكل زرار التصوير ---------- */

    private void updateShutter() {
        if (shutterInner == null) return;
        boolean videoMode = mode == MODE_VIDEO || mode == MODE_SLOW;
        GradientDrawable d = new GradientDrawable();
        if (recording) {
            d.setShape(GradientDrawable.RECTANGLE);
            d.setCornerRadius(dp(6));
            d.setColor(0xFFE53935);
            setShutterInnerSize(dp(30));
        } else {
            d.setShape(GradientDrawable.OVAL);
            d.setColor(videoMode ? 0xFFE53935 : 0xFFFFFFFF);
            setShutterInnerSize(dp(60));
        }
        shutterInner.setBackground(d);
    }

    private void setShutterInnerSize(int size) {
        ViewGroup.LayoutParams lp = shutterInner.getLayoutParams();
        if (lp.width == size && lp.height == size) return;
        lp.width = size;
        lp.height = size;
        shutterInner.setLayoutParams(lp);
    }

    /* ---------- آخر صورة ---------- */

    private void loadLastThumb() {
        if (galleryBtn == null || prefs == null) return;
        String saved = prefs.getString("last_image_uri", null);
        if (saved == null) {
            galleryBtn.setVisibility(View.INVISIBLE);
            return;
        }
        try {
            Uri uri = Uri.parse(saved);
            Bitmap bmp;
            if (Build.VERSION.SDK_INT >= 29) {
                bmp = getContentResolver().loadThumbnail(uri, new Size(dp(46), dp(46)), null);
            } else {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 8;
                bmp = BitmapFactory.decodeStream(in, null, o);
                if (in != null) in.close();
            }
            if (bmp != null) {
                galleryBtn.setImageBitmap(bmp);
                galleryBtn.setVisibility(View.VISIBLE);
            } else {
                galleryBtn.setVisibility(View.INVISIBLE);
            }
        } catch (Exception e) {
            galleryBtn.setVisibility(View.INVISIBLE);
        }
    }

    private void openLastImage() {
        if (prefs == null) return;
        String saved = prefs.getString("last_image_uri", null);
        if (saved == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(saved), "image/jpeg");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception e) {
            toast("مفيش تطبيق صور يفتح الصورة");
        }
    }

    private String megapixels(Size size) {
        long pixels = (long) size.getWidth() * size.getHeight();
        long mp = Math.round(pixels / 1000000.0);
        return mp + "MP";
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
        /* مش بنفتح الكاميرا قبل ما الـTextureView يبقى متقاس ومتعلق في الشاشة،
           وإلا أول فريم بيتضيع والشاشة تفضل سودا. */
        openWhenReady();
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

    /* بيفتح الكاميرا بس لما سطح المعاينة يبقى موجود ومقاسه أكبر من صفر. */
    private void openWhenReady() {
        ui.removeCallbacks(reopenRunnable);
        if (preview == null || !hasPermissions()) return;
        if (!preview.isAvailable()) return;
        if (preview.getWidth() <= 0 || preview.getHeight() <= 0) {
            ui.postDelayed(reopenRunnable, 80);
            return;
        }
        openCamera();
    }

    private void showStarting() {
        if (previewPlaceholder != null) {
            if (placeholderLabel != null) placeholderLabel.setText("بجهز الكاميرا");
            previewPlaceholder.setVisibility(View.VISIBLE);
        }
    }

    private void onFirstFrame() {
        sawFrame = true;
        ui.removeCallbacks(frameWatchdog);
        if (previewPlaceholder != null) previewPlaceholder.setVisibility(View.GONE);
    }

    /* لو السشن اتظبط وبعدها مفيش فريم وصل، بنعيد بناء السشن مرة أو مرتين
       بدل ما الشاشة تفضل سودا من غير ما حد يعرف. */
    private void checkPreviewFrames() {
        if (sawFrame || recording || takingPhoto || cameraDevice == null) return;
        if (previewAttempts >= 2) {
            if (placeholderLabel != null) {
                placeholderLabel.setText("المعاينة مش ظاهرة — دوس «تبديل الكاميرا»");
            }
            return;
        }
        previewAttempts++;
        try { if (session != null) { session.close(); session = null; } } catch (Exception ignored) { }
        releaseSurfaces();
        createPreviewSession();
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
        ui.removeCallbacks(reopenRunnable);
        try {
            String id = pickCameraId(front);
            if (id == null) { toast("مفيش كاميرا متاحة على الجهاز"); return; }
            cameraId = id;
            characteristics = cameraManager.getCameraCharacteristics(id);
            Integer sensor = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            chooseSizes(characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP),
                    sensor == null ? 90 : sensor);
            opening = true;
            sawFrame = false;
            previewAttempts = 0;
            showStarting();
            cameraManager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    opening = false;
                    openRetries = 0;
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
                    if (openRetries < 4) {
                        openRetries++;
                        ui.postDelayed(reopenRunnable, 300);
                    } else {
                        openRetries = 0;
                        toast("الكاميرا وقعت، اقفل التطبيق وافتحه تاني");
                    }
                }
            }, bgHandler);
        } catch (SecurityException e) {
            opening = false;
            toast("مفيش إذن للكاميرا");
        } catch (Exception e) {
            opening = false;
            /* الكاميرا القديمة ممكن تبقى لسه بتتقفل، فبنستنى شوية ونجرب تاني. */
            if (openRetries < 4) {
                openRetries++;
                ui.postDelayed(reopenRunnable, 250);
            } else {
                openRetries = 0;
                toast("مش قادر أفتح الكاميرا");
            }
        }
    }

    /* بيجيب كل مقاسات الفيديو اللي الكاميرا بتدعمها، ويتأكد إن فيه إنكودر
       (H.264 أو HEVC) بيقدر يعملها، ويسيب الباقي مخفي. */
    private void chooseSizes(StreamConfigurationMap map, int sensorOrientation) {
        videoOptions.clear();
        Size[] recSizes = map == null ? null : map.getOutputSizes(MediaRecorder.class);
        if (recSizes != null) {
            java.util.List<Size> sorted = new ArrayList<>(Arrays.asList(recSizes));
            Collections.sort(sorted, new Comparator<Size>() {
                @Override public int compare(Size a, Size b) {
                    return b.getWidth() * b.getHeight() - a.getWidth() * a.getHeight();
                }
            });
            for (Size size : sorted) {
                VideoOption option = optionFor(size);
                if (option != null) videoOptions.add(option);
            }
        }
        if (videoOptions.isEmpty()) {
            videoOptions.add(new VideoOption(1920, 1080, 30, 16000000, "video/avc"));
        }
        readCapabilities();
        selectedOption = savedOption();
        videoSize = new Size(selectedOption.width, selectedOption.height);
        photoSize = pickPhotoSize(map);
        Size[] previewSizes = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        previewSize = pickPreview(previewSizes, videoSize);
        setupImageReader();
        if (preview != null) {
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            boolean portrait = rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180;
            if (portrait) preview.setAspectRatio(previewSize.getHeight(), previewSize.getWidth());
            else preview.setAspectRatio(previewSize.getWidth(), previewSize.getHeight());
        }
        updateModeUi();
    }

    /* بيختار كوديك لكل مقاس: H.264 الأول، وبعده HEVC (اللي بيشيل 8K غالبًا). */
    private VideoOption optionFor(Size size) {
        String[] codecs = {"video/avc", "video/hevc"};
        for (String mime : codecs) {
            int fps = maxFpsFor(mime, size);
            if (fps < 15) continue;
            int useFps = Math.min(30, fps);
            long bits = (long) size.getWidth() * size.getHeight() * useFps * 20L / 100L;
            int bitrate = (int) Math.max(20000000L, Math.min(150000000L, bits));
            return new VideoOption(size.getWidth(), size.getHeight(), useFps, bitrate, mime);
        }
        return null;
    }

    /* أعلى معدل إطارات بيقدره أي إنكودر على الجهاز للمقاس والكوديك ده. */
    private int maxFpsFor(String mime, Size size) {
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            int best = 0;
            for (MediaCodecInfo info : list.getCodecInfos()) {
                if (!info.isEncoder()) continue;
                boolean hasType = false;
                for (String type : info.getSupportedTypes()) {
                    if (type.equalsIgnoreCase(mime)) hasType = true;
                }
                if (!hasType) continue;
                MediaCodecInfo.VideoCapabilities caps =
                        info.getCapabilitiesForType(mime).getVideoCapabilities();
                if (!caps.isSizeSupported(size.getWidth(), size.getHeight())) continue;
                Range<Double> range = caps.getSupportedFrameRatesFor(size.getWidth(), size.getHeight());
                int top = (int) Math.floor(range.getUpper());
                if (top > best) best = top;
            }
            return best;
        } catch (Exception e) {
            return 0;
        }
    }

    /* بيقرأ من الكاميرا: هل بتسمح بغالق/ISO يدوي، وهل فيها تصوير سريع. */
    private void readCapabilities() {
        manualExposureOk = false;
        maxExposureNs = 0;
        maxIso = 0;
        try {
            int[] aeModes = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
            if (aeModes != null) {
                for (int value : aeModes) {
                    if (value == CaptureRequest.CONTROL_AE_MODE_OFF) manualExposureOk = true;
                }
            }
            Range<Long> exposure = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
            if (exposure != null) maxExposureNs = exposure.getUpper();
            Range<Integer> iso = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
            if (iso != null) maxIso = iso.getUpper();
        } catch (Exception ignored) { }

        try {
            Boolean hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            flashAvailable = hasFlash != null && hasFlash;
        } catch (Exception ignored) {
            flashAvailable = false;
        }
        if (!flashAvailable) flashMode = 0;

        try {
            Float max = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
            maxZoom = (max == null || max < 1f) ? 1f : max;
        } catch (Exception ignored) {
            maxZoom = 1f;
        }
        zoomSupported = maxZoom > 1.05f;
        if (!zoomSupported) zoom = 1f;
        else zoom = Math.max(1f, Math.min(maxZoom, zoom));
        updateZoomUi();

        slowOptions.clear();
        try {
            StreamConfigurationMap map = characteristics.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map == null ? null : map.getHighSpeedVideoSizes();
            if (sizes != null) {
                for (Size size : sizes) {
                    Range<Integer>[] ranges = map.getHighSpeedVideoFpsRangesFor(size);
                    if (ranges == null) continue;
                    int best = 0;
                    for (Range<Integer> range : ranges) best = Math.max(best, range.getUpper());
                    if (best < 120) continue;
                    long bits = (long) size.getWidth() * size.getHeight() * best * 8L / 100L;
                    int bitrate = (int) Math.max(16000000L, Math.min(120000000L, bits));
                    slowOptions.add(new VideoOption(size.getWidth(), size.getHeight(), best, bitrate, "video/avc"));
                }
                /* الأفضل: ١٢٠ إطار بأكبر مقاس (1080p قبل 720p)، وبعده أعلى معدل متاح. */
                Collections.sort(slowOptions, new Comparator<VideoOption>() {
                    @Override public int compare(VideoOption a, VideoOption b) {
                        boolean a120 = a.fps == 120;
                        boolean b120 = b.fps == 120;
                        if (a120 != b120) return a120 ? -1 : 1;
                        if (a.fps != b.fps) return b.fps - a.fps;
                        return b.width * b.height - a.width * a.height;
                    }
                });
            }
        } catch (Exception ignored) { }

        Button slowBtn = modeButtons.get(MODE_SLOW);
        if (slowOptions.isEmpty()) {
            if (slowBtn != null) slowBtn.setVisibility(View.GONE);
            slowOption = null;
            if (mode == MODE_SLOW) mode = MODE_VIDEO;
        } else {
            if (slowBtn != null) slowBtn.setVisibility(View.VISIBLE);
            if (slowOption == null) slowOption = slowOptions.get(0);
        }
    }

    /* كل مقاسات JPEG المتاحة: خريطة الدقة الكاملة (لو موجودة) + الخريطة العادية. */
    private java.util.List<Size> jpegCandidates(StreamConfigurationMap map) {
        java.util.List<Size> list = new java.util.ArrayList<>();
        photoMaxRes = false;
        if (!maxResRejected && Build.VERSION.SDK_INT >= 31) {
            try {
                MultiResolutionStreamConfigurationMap big = characteristics == null ? null
                        : characteristics.get(CameraCharacteristics.SCALER_MULTI_RESOLUTION_STREAM_CONFIGURATION_MAP);
                if (big != null) {
                    java.util.Collection<MultiResolutionStreamInfo> infos = big.getOutputInfo(ImageFormat.JPEG);
                    if (infos != null) {
                        for (MultiResolutionStreamInfo info : infos) {
                            Size size = new Size(info.getWidth(), info.getHeight());
                            if (!list.contains(size)) list.add(size);
                        }
                    }
                }
            } catch (Exception e) {
                photoReason = "خطأ في خريطة الدقة الكاملة: " + e.getClass().getSimpleName();
            }
        }
        if (map != null) {
            Size[] sizes = map.getOutputSizes(ImageFormat.JPEG);
            if (sizes != null) {
                for (Size size : sizes) {
                    if (!list.contains(size)) list.add(size);
                }
            }
        }
        return list;
    }

    private boolean isRatio(Size size, double want) {
        double ratio = (double) size.getWidth() / size.getHeight();
        return Math.abs(ratio - want) <= 0.06;
    }

    private Size largestOf(java.util.List<Size> list, double ratio) {
        Size best = null;
        for (Size size : list) {
            if (size.getWidth() > 12000 || size.getHeight() > 9000) continue;
            if (ratio > 0 && !isRatio(size, ratio)) continue;
            if (best == null || (long) size.getWidth() * size.getHeight()
                    > (long) best.getWidth() * best.getHeight()) {
                best = size;
            }
        }
        return best;
    }

    /* 4:3 هو الافتراضي عشان الصورة تبقى كاملة، و16:9 اختياري.
       الاختيار بالمساحة والنسبة مش بالعرض. */
    private Size pickPhotoSize(StreamConfigurationMap map) {
        java.util.List<Size> list = jpegCandidates(map);
        photoSize43 = largestOf(list, 4.0 / 3.0);
        photoSize169 = largestOf(list, 16.0 / 9.0);
        Size chosen = photoWide ? photoSize169 : photoSize43;
        if (chosen == null) chosen = photoWide ? photoSize43 : photoSize169;
        if (chosen == null) chosen = largestOf(list, 0);
        if (chosen == null) {
            photoReason = "مفيش أي مقاس JPEG";
            return new Size(1920, 1080);
        }
        if (photoReason.startsWith("خطأ")) {
            /* سبب الخطأ بيفضل ظاهر */
        } else if (photoMaxRes) {
            photoReason = "من خريطة الدقة الكاملة (multi-resolution)";
        } else if (maxResRejected) {
            photoReason = "الدقة الكاملة اترفضت وقت تجهيز السشن · استخدمنا أكبر مقاس JPEG عادي";
        } else {
            photoReason = "الكاميرا مش مقدمة خريطة دقة كاملة · استخدمنا أكبر مقاس JPEG عادي";
        }
        return chosen;
    }

    private String aspectLabel(Size size) {
        if (size == null) return "";
        if (isRatio(size, 4.0 / 3.0)) return "4:3";
        if (isRatio(size, 16.0 / 9.0)) return "16:9";
        if (isRatio(size, 1.0)) return "1:1";
        return size.getWidth() + ":" + size.getHeight();
    }

    private void applyPhotoAspect() {
        Size next = photoWide ? photoSize169 : photoSize43;
        if (next == null) next = photoWide ? photoSize43 : photoSize169;
        if (next == null) return;
        photoSize = next;
        if (prefs != null) prefs.edit().putBoolean("photo_wide", photoWide).apply();
        setupImageReader();
        closeCamera();
        openCamera();
        updateModeUi();
    }

    private String maxSizeText(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return "مفيش";
        Size best = sizes[0];
        for (Size s : sizes) {
            if ((long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best.getWidth() + "x" + best.getHeight() + " (" + sizes.length + " مقاس)";
    }

    private String cameraReport() {
        StringBuilder sb = new StringBuilder();
        try {
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics c = cameraManager.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                String side = "؟";
                if (facing != null) {
                    if (facing == CameraCharacteristics.LENS_FACING_FRONT) side = "أمامية";
                    else if (facing == CameraCharacteristics.LENS_FACING_BACK) side = "خلفية";
                    else side = "خارجية";
                }
                sb.append("كاميرا ").append(id).append(" — ").append(side).append("\n");
                StreamConfigurationMap map = c.get(
                        CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map != null) {
                    Size[] jpegAll = map.getOutputSizes(ImageFormat.JPEG);
                    if (jpegAll != null) {
                        sb.append("  كل مقاسات JPEG:\n");
                        for (int i = 0; i < jpegAll.length; i++) {
                            sb.append("    ").append(i).append(") ")
                                    .append(jpegAll[i].getWidth()).append("x")
                                    .append(jpegAll[i].getHeight()).append("  ")
                                    .append(aspectLabel(jpegAll[i])).append("\n");
                        }
                    }
                    sb.append("  أكبر JPEG: ").append(maxSizeText(jpegAll)).append("\n");
                    sb.append("  أكبر YUV: ").append(maxSizeText(map.getOutputSizes(ImageFormat.YUV_420_888))).append("\n");
                    sb.append("  أكبر تسجيل: ").append(maxSizeText(map.getOutputSizes(MediaRecorder.class))).append("\n");
                    Size[] hs = map.getHighSpeedVideoSizes();
                    sb.append("  تصوير سريع: ").append(maxSizeText(hs)).append("\n");
                } else {
                    sb.append("  مفيش خريطة\n");
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    try {
                        MultiResolutionStreamConfigurationMap big = c.get(
                                CameraCharacteristics.SCALER_MULTI_RESOLUTION_STREAM_CONFIGURATION_MAP);
                        if (big == null) {
                            sb.append("  دقة كاملة (multi-res): الكاميرا مش مقدماها\n");
                        } else {
                            java.util.Collection<MultiResolutionStreamInfo> infos =
                                    big.getOutputInfo(ImageFormat.JPEG);
                            if (infos == null || infos.isEmpty()) {
                                sb.append("  دقة كاملة (multi-res): فاضية\n");
                            } else {
                                sb.append("  دقة كاملة (multi-res):");
                                for (MultiResolutionStreamInfo info : infos) {
                                    sb.append(" ").append(info.getWidth()).append("x").append(info.getHeight());
                                }
                                sb.append("\n");
                            }
                        }
                    } catch (Exception e) {
                        sb.append("  دقة كاملة (multi-res): خطأ ")
                                .append(e.getClass().getSimpleName()).append("\n");
                    }
                } else {
                    sb.append("  دقة كاملة: أندرويد أقل من ١٢\n");
                }
                try {
                    if (Build.VERSION.SDK_INT >= 28) {
                        java.util.Set<String> physical = c.getPhysicalCameraIds();
                        if (physical != null && !physical.isEmpty()) {
                            sb.append("  كاميرات فرعية: ").append(physical.size()).append("\n");
                        }
                    }
                } catch (Exception ignored) { }
                sb.append("\n");
            }
        } catch (Exception e) {
            sb.append("خطأ في قراءة الكاميرات: ").append(e.getClass().getSimpleName()).append("\n");
        }
        sb.append("التطبيق بيستخدم دلوقتي: ");
        if (photoSize == null) sb.append("؟");
        else sb.append(photoSize.getWidth()).append("x").append(photoSize.getHeight())
                .append(" (").append(megapixels(photoSize)).append(")");
        sb.append("\nالسبب: ").append(photoReason);
        return sb.toString();
    }

    private void showCameraReport() {
        try {
            new AlertDialog.Builder(this)
                    .setTitle("تقرير الكاميرا")
                    .setMessage(cameraReport())
                    .setPositiveButton("تمام", null)
                    .show();
        } catch (Exception e) {
            toast("مش قادر أطلع التقرير");
        }
    }

    private void setupImageReader() {
        if (imageReader != null) {
            try { imageReader.close(); } catch (Exception ignored) { }
            imageReader = null;
        }
        if (photoSize == null) return;
        try {
            int buffers = (long) photoSize.getWidth() * photoSize.getHeight() > 20000000L ? 1 : 2;
            imageReader = ImageReader.newInstance(photoSize.getWidth(), photoSize.getHeight(),
                    ImageFormat.JPEG, buffers);
            imageReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override public void onImageAvailable(ImageReader reader) { savePhoto(reader); }
            }, bgHandler);
        } catch (Exception e) {
            imageReader = null;
        }
    }

    private VideoOption savedOption() {
        String saved = prefs == null ? null : prefs.getString("video_mode", null);
        if (saved != null) {
            for (VideoOption option : videoOptions) {
                if (saved.equals(option.width + "x" + option.height + "-" + option.mime)) return option;
            }
        }
        return defaultOption();
    }

    /* الافتراضي: 4K UHD (3840x2160) عشان يوتيوب، وبعده أكبر مقاس قياسي 16:9. */
    private VideoOption defaultOption() {
        for (VideoOption option : videoOptions) {
            if (option.isUhd() && option.fps >= 24) return option;
        }
        for (VideoOption option : videoOptions) {
            if (option.standard && option.fps >= 24) return option;
        }
        for (VideoOption option : videoOptions) {
            if (option.standard) return option;
        }
        return videoOptions.get(0);
    }

    private void rememberOption(VideoOption option) {
        if (prefs == null) return;
        prefs.edit().putString("video_mode", option.width + "x" + option.height + "-" + option.mime).apply();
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
        sawFrame = false;
        previewSurface = new Surface(st);
        final Surface surface = previewSurface;
        java.util.List<Surface> surfaces = new ArrayList<>();
        surfaces.add(surface);
        if (imageReader != null) surfaces.add(imageReader.getSurface());
        try {
            CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(surface);
            applyFocusModes(builder, false);
            sessionBuilder = builder;
            cameraDevice.createCaptureSession(surfaces,
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            try {
                                s.setRepeatingRequest(sessionBuilder.build(), null, bgHandler);
                            } catch (Exception e) {
                                toast("مش قادر أشغّل المعاينة");
                            }
                            ui.removeCallbacks(frameWatchdog);
                            ui.postDelayed(frameWatchdog, 1600);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (hintView != null) hintView.setVisibility(View.VISIBLE);
                                }
                            });
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            /* لو الدقة الكاملة (٦٤ ميجابكسل) مش قابلة للدمج مع المعاينة
                               بنرجع لأكبر دقة عادية بدل ما الشاشة تفضل سودا. */
                            if (photoMaxRes && !maxResRejected) {
                                maxResRejected = true;
                                try {
                                    StreamConfigurationMap map = characteristics == null ? null
                                            : characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                                    photoSize = pickPhotoSize(map);
                                    setupImageReader();
                                    createPreviewSession();
                                    return;
                                } catch (Exception ignored) { }
                            }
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
        applyFlash(builder);
        applyZoom(builder);
    }

    private void closeCamera() {
        try {
            if (session != null) { session.close(); session = null; }
            if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null; }
        } catch (Exception ignored) { }
        opening = false;
        sessionBuilder = null;
        releaseSurfaces();
        ui.removeCallbacks(frameWatchdog);
        sawFrame = false;
        showStarting();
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
        VideoOption option = (mode == MODE_SLOW && slowOption != null) ? slowOption : selectedOption;
        recorder.setVideoSize(option.width, option.height);
        recorder.setVideoFrameRate(option.fps);
        recorder.setVideoEncodingBitRate(option.bitrate);
        if (option.isHevc()) {
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.HEVC);
        }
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
        if (mode == MODE_SLOW) {
            startSlowRecordSession();
            return;
        }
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

    /* تسجيل بطيء: جلسة تصوير سريعة مقيّدة بمقاسات الجهاز. */
    private void startSlowRecordSession() throws Exception {
        if (slowOption == null) throw new Exception("no slow option");
        if (session != null) { session.close(); session = null; }
        SurfaceTexture st = previewTexture();
        if (st == null) throw new Exception("no preview surface");
        releaseSurfaces();
        previewSurface = new Surface(st);
        recordSurface = recorder.getSurface();
        final Surface previewRef = previewSurface;
        final Surface recordRef = recordSurface;
        final CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
        builder.addTarget(previewRef);
        builder.addTarget(recordRef);
        applyFocusModes(builder, true);
        sessionBuilder = builder;
        cameraDevice.createConstrainedHighSpeedCaptureSession(
                Arrays.asList(previewRef, recordRef),
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        session = s;
                        try {
                            recorder.start();
                        } catch (Exception e) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    toast("الموبايل رفض التسجيل البطيء بالمقاس ده");
                                    cleanupRecorder();
                                    closePendingOutput();
                                    mode = MODE_VIDEO;
                                    updateModeUi();
                                    createPreviewSession();
                                }
                            });
                            return;
                        }
                        try {
                            CameraConstrainedHighSpeedCaptureSession hs =
                                    (CameraConstrainedHighSpeedCaptureSession) s;
                            hs.setRepeatingBurst(hs.createHighSpeedRequestList(builder.build()), null, bgHandler);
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
                                toast("مش قادر أجهّز التسجيل البطيء");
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
        updateShutter();
        switchBtn.setEnabled(!recording);
        qualityBtn.setEnabled(!recording);
    }

    /* خيار جودة فيديو: مقاس + كوديك + معدل إطارات + بت ريت. */
    static class VideoOption {
        final int width;
        final int height;
        final int fps;
        final int bitrate;
        final String mime;
        final String name;
        final boolean standard;
        final String ratio;

        VideoOption(int width, int height, int fps, int bitrate, String mime) {
            this.width = width;
            this.height = height;
            this.fps = fps;
            this.bitrate = bitrate;
            this.mime = mime;
            this.ratio = ratioOf(width, height);
            this.name = nameOf(width, height);
            this.standard = !"غير قياسي".equals(this.name);
        }

        boolean isHevc() {
            return "video/hevc".equals(mime);
        }

        boolean isUhd() {
            return width == 3840 && height == 2160;
        }

        String shortName() {
            return name;
        }

        String describe() {
            String head = standard ? name : ("غير قياسي (" + ratio + ")");
            return head + " · " + width + "x" + height + " · " + fps + " إطار/ث · "
                    + (bitrate / 1000000) + " ميجابت/ث · " + (isHevc() ? "HEVC" : "H.264");
        }

        static String nameOf(int w, int h) {
            if (w == 3840 && h == 2160) return "4K UHD";
            if (w == 4096 && h == 2160) return "4K DCI";
            if (w == 7680 && h == 4320) return "8K UHD";
            if (w == 8192 && h == 4320) return "8K DCI";
            double r = (double) w / h;
            if (Math.abs(r - 16.0 / 9.0) <= 0.02) {
                if (h >= 4000) return "8K UHD";
                if (h >= 2000) return "4K UHD";
                if (h >= 1400) return "1440p";
                if (h >= 1000) return "1080p";
                if (h >= 700) return "720p";
                return h + "p";
            }
            return "غير قياسي";
        }

        /* نسبة مفهومة: 16:9، 4:3، 20:9 ... وإلا النسبة المختصرة. */
        static String ratioOf(int w, int h) {
            double r = (double) w / h;
            String[] names = {"16:9", "4:3", "3:2", "5:4", "21:9", "20:9", "18:9", "1:1"};
            double[] values = {16.0 / 9.0, 4.0 / 3.0, 3.0 / 2.0, 5.0 / 4.0,
                    21.0 / 9.0, 20.0 / 9.0, 18.0 / 9.0, 1.0};
            double best = 99;
            String bestName = null;
            for (int i = 0; i < values.length; i += 1) {
                double diff = Math.abs(r - values[i]);
                if (diff < best) {
                    best = diff;
                    bestName = names[i];
                }
            }
            if (bestName != null && best <= 0.04) return bestName;
            int a = w;
            int b = h;
            while (b != 0) {
                int t = a % b;
                a = b;
                b = t;
            }
            if (a <= 0) return w + ":" + h;
            return (w / a) + ":" + (h / a);
        }
    }

    /* ---------- التصوير الفوتوغرافي ---------- */

    private void takePhoto() {
        if (session == null || imageReader == null || cameraDevice == null || takingPhoto) return;
        if (recording) { toast("أوقف التسجيل الأول"); return; }
        takingPhoto = true;
        settleThenCapture();
    }

    /* بنخلي التركيز والإضاءة يستقروا الأول (precapture) وبعدها بنصوّر،
       عشان الصورة تطلع حادة ومضبوطة زي كاميرا الموبايل الأصلية. */
    private void settleThenCapture() {
        final long start = System.currentTimeMillis();
        final boolean[] fired = {false};
        try {
            CaptureRequest.Builder settle = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            if (previewSurface != null) settle.addTarget(previewSurface);
            applyFocusModes(settle, false);
            settle.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
            settle.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                    CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START);
            session.capture(settle.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest request,
                                                         TotalCaptureResult result) {
                    if (fired[0]) return;
                    Integer ae = result.get(CaptureResult.CONTROL_AE_STATE);
                    Integer af = result.get(CaptureResult.CONTROL_AF_STATE);
                    boolean aeOk = ae == null
                            || ae == CaptureResult.CONTROL_AE_STATE_CONVERGED
                            || ae == CaptureResult.CONTROL_AE_STATE_LOCKED
                            || ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED;
                    boolean afOk = af == null
                            || af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
                            || af == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
                            || af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED;
                    if ((aeOk && afOk) || System.currentTimeMillis() - start > 1500) {
                        fired[0] = true;
                        doCapture();
                    }
                }
            }, bgHandler);
            /* لو الكاميرا مش بتبعت نتايج، مش بنستنى أكتر من ١٨٠٠ مللي. */
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (fired[0]) return;
                    fired[0] = true;
                    doCapture();
                }
            }, 1800);
        } catch (Exception e) {
            doCapture();
        }
    }

    /* أعلى معالجة يدعمها الجهاز: تقليل شوشرة وجودة حافة وتون عالية. */
    private void applyQuality(CaptureRequest.Builder builder) {
        try {
            int[] nr = characteristics.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
            if (nr != null) {
                for (int m : nr) {
                    if (m == CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) {
                        builder.set(CaptureRequest.NOISE_REDUCTION_MODE,
                                CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);
                        break;
                    }
                }
            }
        } catch (Exception ignored) { }
        try {
            int[] edge = characteristics.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
            if (edge != null) {
                for (int m : edge) {
                    if (m == CaptureRequest.EDGE_MODE_HIGH_QUALITY) {
                        builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY);
                        break;
                    }
                }
            }
        } catch (Exception ignored) { }
        try {
            int[] tone = characteristics.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES);
            if (tone != null) {
                for (int m : tone) {
                    if (m == CaptureRequest.TONEMAP_MODE_HIGH_QUALITY) {
                        builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY);
                        break;
                    }
                }
            }
        } catch (Exception ignored) { }
    }

    private void doCapture() {
        try {
            CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            builder.addTarget(previewSurface);
            builder.addTarget(imageReader.getSurface());
            applyFocusModes(builder, false);
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = 0;
            if (rotation == Surface.ROTATION_90) degrees = 90;
            else if (rotation == Surface.ROTATION_180) degrees = 180;
            else if (rotation == Surface.ROTATION_270) degrees = 270;
            Integer sensor = characteristics == null ? null
                    : characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            int sensorOrientation = sensor == null ? 90 : sensor;
            int jpegRotation = front
                    ? (sensorOrientation + degrees) % 360
                    : (sensorOrientation - degrees + 360) % 360;
            if (flashAvailable) {
                boolean manual = mode == MODE_NIGHT && manualExposureOk && maxExposureNs > 0 && maxIso > 0;
                if (manual) {
                    builder.set(CaptureRequest.FLASH_MODE,
                            flashMode == 0 ? CaptureRequest.FLASH_MODE_OFF : CaptureRequest.FLASH_MODE_SINGLE);
                } else if (flashMode == 0) {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
                } else if (flashMode == 1) {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH);
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
                } else {
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH);
                    builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE);
                }
            }
            applyQuality(builder);
            builder.set(CaptureRequest.JPEG_ORIENTATION, jpegRotation);
            builder.set(CaptureRequest.JPEG_QUALITY, (byte) 100);
            builder.set(CaptureRequest.JPEG_THUMBNAIL_QUALITY, (byte) 100);
            if (mode == MODE_NIGHT) {
                if (manualExposureOk && maxExposureNs > 0 && maxIso > 0) {
                    long exposure = (long) Math.min(maxExposureNs, 1000000000L);
                    if (exposure < 1000000L) exposure = 1000000L;
                    int iso = Math.min(maxIso, 6400);
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
                    builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure);
                    builder.set(CaptureRequest.SENSOR_SENSITIVITY, iso);
                } else {
                    toast("الموبايل ده مش بيسمح بغالق يدوي — التصوير هيبقى بالوضع العادي");
                }
            }
            session.capture(builder.build(), null, bgHandler);
        } catch (Exception e) {
            takingPhoto = false;
            toast("مش قادر أصوّر دلوقتي");
        }
    }

    private void savePhoto(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireNextImage();
            if (image == null) return;
            java.nio.ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            if (mode == MODE_DOC) {
                bytes = enhanceDocument(bytes);
            } else if (mode == MODE_PORTRAIT) {
                bytes = portraitEffect(bytes);
            } else if (mode == MODE_PANO) {
                addPanoFrame(bytes);
                return;
            }
            saveImageBytes(bytes);
        } catch (Exception e) {
            runOnUiThread(new Runnable() {
                @Override public void run() { toast("الصورة مش اتحفظت"); }
            });
        } finally {
            if (image != null) image.close();
            takingPhoto = false;
            refreshRepeating();
        }
    }

    /* بيحفظ صورة JPEG في الاستوديو، سواء جاية من الكاميرا أو من اللصق. */
    private void saveImageBytes(byte[] bytes) throws Exception {
        try {
            String name = "IMG_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/CameraApp");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                ContentResolver resolver = getContentResolver();
                Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new Exception("insert failed");
                java.io.OutputStream out = resolver.openOutputStream(uri);
                if (out == null) throw new Exception("open failed");
                out.write(bytes);
                out.close();
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, done, null, null);
                rememberLastImage(uri);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES), "CameraApp");
                if (!dir.exists() && !dir.mkdirs()) throw new Exception("mkdirs failed");
                File file = new File(dir, name);
                java.io.FileOutputStream out = new java.io.FileOutputStream(file);
                out.write(bytes);
                out.close();
                MediaScannerConnection.scanFile(this, new String[]{file.getAbsolutePath()},
                        new String[]{"image/jpeg"}, null);
                rememberLastImage(Uri.fromFile(file));
            }
        } catch (Exception error) {
            throw error;
        }
    }

    private void rememberLastImage(Uri uri) {
        if (prefs != null && uri != null) {
            prefs.edit().putString("last_image_uri", uri.toString()).apply();
        }
        if (ui != null) ui.post(new Runnable() {
            @Override public void run() { loadLastThumb(); }
        });
    }

    /* بيخلي المود المختار في نص شريط المودات. */
    private void centreSelectedMode() {
        if (modeScroll == null) return;
        final Button selected = modeButtons.get(mode);
        if (selected == null) return;
        modeScroll.post(new Runnable() {
            @Override public void run() {
                int target = selected.getLeft() + selected.getWidth() / 2 - modeScroll.getWidth() / 2;
                modeScroll.smoothScrollTo(Math.max(0, target), 0);
            }
        });
    }

    /* ---------- اختيار الجودة ---------- */

    /* ---------- وضع المستندات: تباين أعلى وقص للحواف ---------- */

    private byte[] enhanceDocument(byte[] jpeg) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            long pixels = (long) bounds.outWidth * bounds.outHeight;
            if (pixels > 20000000L) return jpeg; /* صور ضخمة: نسيبها زي ما هي */
            Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (source == null) return jpeg;
            Bitmap boosted = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(boosted);
            float contrast = 1.35f;
            float shift = (-0.5f * contrast + 0.5f) * 255f;
            ColorMatrix matrix = new ColorMatrix(new float[]{
                    contrast, 0, 0, 0, shift,
                    0, contrast, 0, 0, shift,
                    0, 0, contrast, 0, shift,
                    0, 0, 0, 1, 0
            });
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColorFilter(new ColorMatrixColorFilter(matrix));
            canvas.drawBitmap(source, 0, 0, paint);
            Bitmap result = autoCrop(boosted);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            result.compress(Bitmap.CompressFormat.JPEG, 95, out);
            byte[] enhanced = out.toByteArray();
            if (result != source && result != boosted) result.recycle();
            if (boosted != source) boosted.recycle();
            source.recycle();
            return enhanced.length > 1000 ? enhanced : jpeg;
        } catch (Throwable error) {
            return jpeg;
        }
    }

    /* قص بسيط: بيشيل الحواف اللي لونها زي لون الخلفية حوالين الورقة. */
    private Bitmap autoCrop(Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int step = Math.max(1, Math.min(width, height) / 300);
        int cornerColor = averageCorner(source, step);
        int left = width;
        int right = 0;
        int top = height;
        int bottom = 0;
        for (int y = 0; y < height; y += step) {
            for (int x = 0; x < width; x += step) {
                int pixel = source.getPixel(x, y);
                if (difference(pixel, cornerColor) > 60) {
                    if (x < left) left = x;
                    if (x > right) right = x;
                    if (y < top) top = y;
                    if (y > bottom) bottom = y;
                }
            }
        }
        if (right <= left || bottom <= top) return source;
        int margin = Math.max(4, step * 2);
        left = Math.max(0, left - margin);
        top = Math.max(0, top - margin);
        right = Math.min(width - 1, right + margin);
        bottom = Math.min(height - 1, bottom + margin);
        if ((right - left) * (bottom - top) > width * height * 0.96) return source;
        return Bitmap.createBitmap(source, left, top, right - left + 1, bottom - top + 1);
    }

    private int averageCorner(Bitmap source, int step) {
        int width = source.getWidth();
        int height = source.getHeight();
        long r = 0, g = 0, b = 0;
        int count = 0;
        for (int y = 0; y < Math.min(height, step * 6); y += step) {
            for (int x = 0; x < Math.min(width, step * 6); x += step) {
                int pixel = source.getPixel(x, y);
                r += (pixel >> 16) & 0xFF;
                g += (pixel >> 8) & 0xFF;
                b += pixel & 0xFF;
                count += 1;
            }
        }
        if (count == 0) return 0xFFFFFFFF;
        return 0xFF000000 | ((int) (r / count) << 16) | ((int) (g / count) << 8) | (int) (b / count);
    }

    private int difference(int a, int b) {
        int dr = Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF));
        int dg = Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF));
        int db = Math.abs((a & 0xFF) - (b & 0xFF));
        return (dr + dg + db) / 3;
    }

    /* ---------- التصوير البطيء ---------- */

    /* ---------- بانوراما: ٣ صور بتتلزق بمنطقة تراكب ---------- */

    private void addPanoFrame(byte[] jpeg) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            int longSide = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (longSide / (sample * 2) >= 1800) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (frame == null) throw new Exception("decode failed");
            int width = frame.getWidth();
            int height = frame.getHeight();
            int[] pixels = new int[width * height];
            frame.getPixels(pixels, 0, width, 0, 0, width, height);
            frame.recycle();
            if (panoPixels.isEmpty()) {
                panoWidth = width;
                panoHeight = height;
            } else if (width != panoWidth || height != panoHeight) {
                int[] scaled = new int[panoWidth * panoHeight];
                /* صور بمقاس مختلف: بنعيد أخذ العينات لأقرب شبكة. */
                for (int y = 0; y < panoHeight; y += 1) {
                    int sy = Math.min(height - 1, y * height / panoHeight);
                    for (int x = 0; x < panoWidth; x += 1) {
                        int sx = Math.min(width - 1, x * width / panoWidth);
                        scaled[y * panoWidth + x] = pixels[sy * width + sx];
                    }
                }
                pixels = scaled;
            }
            panoPixels.add(pixels);
        } catch (Throwable error) {
            runOnUiThread(new Runnable() {
                @Override public void run() { toast("الصورة دي مش دخلت البانوراما"); }
            });
        }
        if (panoPixels.size() >= PANO_FRAMES) {
            stitchPano();
        } else {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    toast("تمام — حرّك الموبايل لليمين وصوّر الصورة اللي بعدها");
                    updateModeUi();
                }
            });
        }
    }

    private void stitchPano() {
        final java.util.List<int[]> frames = new ArrayList<>(panoPixels);
        panoPixels.clear();
        try {
            PanoStitcher.Result result = PanoStitcher.stitch(
                    frames.toArray(new int[frames.size()][]), panoWidth, panoHeight);
            if (result == null) {
                for (int[] frame : frames) savePixels(frame, panoWidth, panoHeight);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast("مقدرتش ألزقهم مع بعض — حفظتهم صور منفصلة");
                        updateModeUi();
                    }
                });
                return;
            }
            savePixels(result.pixels, result.width, result.height);
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    toast("البانوراما اتحفظت");
                    updateModeUi();
                }
            });
        } catch (Throwable error) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    toast("البانوراما فشلت — جرّب تاني وحرّك الموبايل أقل");
                    updateModeUi();
                }
            });
        }
    }

    private void savePixels(int[] pixels, int width, int height) {
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
            bitmap.recycle();
            saveImageBytes(out.toByteArray());
        } catch (Throwable ignored) { }
    }

    /* ---------- بورتريه: تأثير تشويش حول الوش، مش بوكيه حقيقي ---------- */

    private byte[] portraitEffect(byte[] jpeg) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            if ((long) bounds.outWidth * bounds.outHeight > 16000000L) return jpeg;
            Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (source == null) return jpeg;
            int width = source.getWidth();
            int height = source.getHeight();
            int smallW = Math.max(1, width / 16);
            int smallH = Math.max(1, height / 16);
            Bitmap small = Bitmap.createScaledBitmap(source, smallW, smallH, true);
            Bitmap blurred = Bitmap.createScaledBitmap(small, width, height, true);
            small.recycle();
            Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            canvas.drawBitmap(blurred, 0, 0, null);
            blurred.recycle();
            Bitmap sharpMasked = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas maskCanvas = new Canvas(sharpMasked);
            maskCanvas.drawBitmap(source, 0, 0, null);
            Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            android.graphics.RadialGradient gradient = new android.graphics.RadialGradient(
                    width / 2f, height * 0.42f, Math.min(width, height) * 0.42f,
                    new int[]{0xFF000000, 0xFF000000, 0x00000000},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            maskPaint.setShader(gradient);
            maskPaint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
            maskCanvas.drawRect(0, 0, width, height, maskPaint);
            canvas.drawBitmap(sharpMasked, 0, 0, null);
            sharpMasked.recycle();
            source.recycle();
            ByteArrayOutputStream outStream = new ByteArrayOutputStream();
            out.compress(Bitmap.CompressFormat.JPEG, 95, outStream);
            out.recycle();
            byte[] result = outStream.toByteArray();
            return result.length > 1000 ? result : jpeg;
        } catch (Throwable error) {
            return jpeg;
        }
    }

    private void showSlowDialog() {
        if (slowOptions.isEmpty()) { toast("مفيش تصوير بطيء على الجهاز ده"); return; }
        String[] items = new String[slowOptions.size()];
        int checked = 0;
        for (int i = 0; i < slowOptions.size(); i += 1) {
            VideoOption option = slowOptions.get(i);
            items[i] = option.width + "x" + option.height + " · " + option.fps + " إطار/ث";
            if (option == slowOption) checked = i;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("التصوير البطيء");
        builder.setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                slowOption = slowOptions.get(which);
                dialog.dismiss();
                if (qualityBtn != null) qualityBtn.setText(slowOption.shortName());
                closeCamera();
                openCamera();
            }
        });
        builder.setNegativeButton("إلغاء", null);
        builder.show();
    }

    private void showQualityDialog() {
        if (videoOptions.isEmpty()) { toast("مفيش خيارات جودة على الجهاز ده"); return; }
        String[] items = new String[videoOptions.size()];
        int checked = 0;
        for (int i = 0; i < videoOptions.size(); i += 1) {
            items[i] = videoOptions.get(i).describe();
            if (videoOptions.get(i) == selectedOption) checked = i;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("جودة الفيديو");
        builder.setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                VideoOption option = videoOptions.get(which);
                selectedOption = option;
                rememberOption(option);
                dialog.dismiss();
                if (qualityBtn != null) qualityBtn.setText(option.shortName());
                closeCamera();
                openCamera();
            }
        });
        builder.setNegativeButton("إلغاء", null);
        builder.show();
    }

    private void toast(final String text) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Toast.makeText(MainActivity.this, text, Toast.LENGTH_SHORT).show();
            }
        });
    }
                          }
