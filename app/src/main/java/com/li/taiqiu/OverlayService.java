package com.li.taiqiu;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * 悬浮瞄准层 + 可选截屏识别。
 * 轨迹配色沿用原项目：母球轨迹黄色、目标球轨迹红色虚线、母球碰后轨迹蓝色虚线。
 */
public class OverlayService extends Service {

    public static final String ACTION_MANUAL = "com.li.taiqiu.MANUAL";
    public static final String ACTION_CAPTURE = "com.li.taiqiu.CAPTURE";

    // MediaProjection 授权结果由 MainActivity 传入（Intent 无法直接跨组件安全传递时用静态持有）
    public static int projectionResultCode = 0;
    public static Intent projectionData = null;

    private static final String CHANNEL_ID = "taiqiu_overlay";
    private static final int NOTIFICATION_ID = 42;

    private WindowManager windowManager;
    private AimView aimView;
    private LinearLayout panel;
    private WindowManager.LayoutParams aimParams;
    private WindowManager.LayoutParams panelParams;
    private boolean editMode = true;
    private boolean captureMode = false;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastDetectAt = 0L;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_MANUAL;
        captureMode = ACTION_CAPTURE.equals(action);
        startForegroundWithType(captureMode);
        if (aimView == null) {
            showOverlay();
        }
        if (captureMode) {
            startCapture();
        } else {
            stopCapture();
            if (aimView != null) {
                aimView.autoMode = false;
                aimView.invalidate();
            }
        }
        return START_STICKY;
    }

    private void startForegroundWithType(boolean capture) {
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "台球视觉辅助", NotificationManager.IMPORTANCE_LOW);
            manager.createNotificationChannel(channel);
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification notification = builder
                .setContentTitle("台球视觉辅助运行中")
                .setContentText(capture ? "截屏识别模式" : "手动瞄准模式")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            int type = capture
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            startForeground(NOTIFICATION_ID, notification, type);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int type = capture ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0;
            startForeground(NOTIFICATION_ID, notification, type);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void showOverlay() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics metrics = getResources().getDisplayMetrics();

        aimView = new AimView(this);
        aimView.initDefaults(metrics.widthPixels, metrics.heightPixels);
        aimParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        aimParams.gravity = Gravity.TOP | Gravity.START;
        windowManager.addView(aimView, aimParams);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setBackgroundColor(Color.argb(200, 30, 30, 30));
        int pad = dp(6);
        panel.setPadding(pad, pad, pad, pad);

        Button editButton = panelButton("编辑中");
        editButton.setOnClickListener(v -> {
            editMode = !editMode;
            editButton.setText(editMode ? "编辑中" : "已锁定");
            applyTouchMode();
            Toast.makeText(this, editMode
                    ? "拖动蓝点=母球 红点=目标球 黄框角=台面"
                    : "已锁定，触摸穿透到游戏", Toast.LENGTH_SHORT).show();
        });
        Button bounceButton = panelButton("反弹3");
        bounceButton.setOnClickListener(v -> {
            aimView.maxBounces = (aimView.maxBounces + 1) % 4;
            bounceButton.setText("反弹" + aimView.maxBounces);
            aimView.invalidate();
        });
        Button closeButton = panelButton("关闭");
        closeButton.setOnClickListener(v -> stopSelf());

        panel.addView(editButton);
        panel.addView(bounceButton);
        panel.addView(closeButton);

        panelParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.x = dp(12);
        panelParams.y = dp(48);
        windowManager.addView(panel, panelParams);
        makePanelDraggable();
        applyTouchMode();
    }

    private Button panelButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(13);
        button.setTextColor(Color.WHITE);
        button.setBackgroundColor(Color.argb(120, 70, 70, 70));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        params.leftMargin = dp(4);
        params.rightMargin = dp(4);
        button.setLayoutParams(params);
        return button;
    }

    private void applyTouchMode() {
        if (aimParams == null || aimView == null) {
            return;
        }
        if (editMode) {
            aimParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            aimParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        windowManager.updateViewLayout(aimView, aimParams);
    }

    private void makePanelDraggable() {
        panel.setOnTouchListener(new View.OnTouchListener() {
            private int startX;
            private int startY;
            private float touchX;
            private float touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = panelParams.x;
                        startY = panelParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        panelParams.x = startX + (int) (event.getRawX() - touchX);
                        panelParams.y = startY + (int) (event.getRawY() - touchY);
                        windowManager.updateViewLayout(panel, panelParams);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    // ---------- 截屏识别 ----------

    private void startCapture() {
        if (mediaProjection != null) {
            return;
        }
        if (projectionData == null) {
            Toast.makeText(this, "缺少屏幕录制授权，请从主界面重新启动", Toast.LENGTH_LONG).show();
            return;
        }
        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            return;
        }
        mediaProjection = manager.getMediaProjection(projectionResultCode, projectionData);
        projectionData = null;
        if (mediaProjection == null) {
            Toast.makeText(this, "屏幕录制启动失败", Toast.LENGTH_LONG).show();
            return;
        }
        mediaProjection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopCapture();
            }
        }, handler);

        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int width = metrics.widthPixels;
        int height = metrics.heightPixels;
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay(
                "taiqiu-capture", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, handler);
        imageReader.setOnImageAvailableListener(reader -> {
            long now = System.currentTimeMillis();
            if (now - lastDetectAt < 250) {
                Image skip = reader.acquireLatestImage();
                if (skip != null) {
                    skip.close();
                }
                return;
            }
            lastDetectAt = now;
            Image image = reader.acquireLatestImage();
            if (image == null) {
                return;
            }
            try {
                Bitmap bitmap = imageToBitmap(image, width, height);
                if (bitmap != null) {
                    Detector.Result result = Detector.detect(bitmap, 1f, 1f);
                    bitmap.recycle();
                    if (result != null && aimView != null) {
                        aimView.applyDetection(result);
                    }
                }
            } catch (Exception ignored) {
                // 单帧失败忽略，下一帧继续
            } finally {
                image.close();
            }
        }, handler);
        if (aimView != null) {
            aimView.autoMode = true;
        }
        Toast.makeText(this, "截屏识别已启动", Toast.LENGTH_SHORT).show();
    }

    private Bitmap imageToBitmap(Image image, int width, int height) {
        Image.Plane[] planes = image.getPlanes();
        if (planes.length == 0) {
            return null;
        }
        ByteBuffer buffer = planes[0].getBuffer();
        int pixelStride = planes[0].getPixelStride();
        int rowStride = planes[0].getRowStride();
        int rowPadding = rowStride - pixelStride * width;
        int bitmapWidth = width + rowPadding / pixelStride;
        Bitmap bitmap = Bitmap.createBitmap(bitmapWidth, height, Bitmap.Config.ARGB_8888);
        bitmap.copyPixelsFromBuffer(buffer);
        if (bitmapWidth != width) {
            Bitmap cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height);
            bitmap.recycle();
            return cropped;
        }
        return bitmap;
    }

    private void stopCapture() {
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
        if (mediaProjection != null) {
            try {
                mediaProjection.stop();
            } catch (Exception ignored) {
            }
            mediaProjection = null;
        }
    }

    @Override
    public void onDestroy() {
        stopCapture();
        if (windowManager != null) {
            if (aimView != null) {
                try {
                    windowManager.removeView(aimView);
                } catch (Exception ignored) {
                }
            }
            if (panel != null) {
                try {
                    windowManager.removeView(panel);
                } catch (Exception ignored) {
                }
            }
        }
        super.onDestroy();
    }

    // ---------- 瞄准层绘制 ----------

    static class AimView extends View {
        final PointF cue = new PointF(300, 600);
        final PointF target = new PointF(700, 500);
        final RectF table = new RectF(60, 200, 1000, 800);
        float ballRadius = 26f;
        int maxBounces = 3;
        boolean autoMode = false;
        private PointF autoGhost = null;
        private int dragging = 0; // 1 cue 2 target 3 tableTL 4 tableBR

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        AimView(Context context) {
            super(context);
        }

        void initDefaults(int width, int height) {
            table.set(width * 0.06f, height * 0.18f, width * 0.94f, height * 0.78f);
            cue.set(width * 0.30f, height * 0.55f);
            target.set(width * 0.62f, height * 0.45f);
            ballRadius = Math.max(16f, Math.min(width, height) * 0.028f);
        }

        void applyDetection(Detector.Result result) {
            // 时序平滑，抑制抖动（原项目用帧缓冲稳定器，这里用指数平滑等价实现）
            float alpha = 0.45f;
            cue.x += (result.cue.x - cue.x) * alpha;
            cue.y += (result.cue.y - cue.y) * alpha;
            if (autoGhost == null) {
                autoGhost = new PointF(result.ghost.x, result.ghost.y);
            } else {
                autoGhost.x += (result.ghost.x - autoGhost.x) * alpha;
                autoGhost.y += (result.ghost.y - autoGhost.y) * alpha;
            }
            ballRadius = Math.max(10f, Math.min(60f, result.ballRadius));
            postInvalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float pocketRadius = Math.max(20f, ballRadius * 1.5f);

            // 台面边框与球袋
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3f);
            paint.setPathEffect(null);
            paint.setColor(Color.argb(160, 255, 210, 60));
            canvas.drawRect(table, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(200, 20, 20, 20));
            for (PointF pocket : Physics.pockets(table)) {
                canvas.drawCircle(pocket.x, pocket.y, pocketRadius * 0.8f, paint);
            }

            PointF ghost;
            PointF targetDir;
            if (autoMode && autoGhost != null) {
                ghost = autoGhost;
                float dx = ghost.x - cue.x;
                float dy = ghost.y - cue.y;
                float len = (float) Math.hypot(dx, dy);
                targetDir = len > 1 ? new PointF(dx / len, dy / len) : new PointF(1, 0);
                // 目标球位置估计：碰撞环前方一个球径
                target.set(ghost.x + targetDir.x * ballRadius * 2f,
                        ghost.y + targetDir.y * ballRadius * 2f);
            } else {
                float dx = target.x - cue.x;
                float dy = target.y - cue.y;
                float len = Math.max(1f, (float) Math.hypot(dx, dy));
                targetDir = new PointF(dx / len, dy / len);
                ghost = new PointF(target.x - targetDir.x * ballRadius * 2f,
                        target.y - targetDir.y * ballRadius * 2f);
            }

            // 母球轨迹（黄色实线）
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4f);
            paint.setPathEffect(null);
            paint.setColor(Color.argb(230, 255, 220, 40));
            canvas.drawLine(cue.x, cue.y, ghost.x, ghost.y, paint);

            // 碰撞环（假想球）
            paint.setStrokeWidth(3f);
            paint.setColor(Color.argb(230, 255, 255, 255));
            canvas.drawCircle(ghost.x, ghost.y, ballRadius, paint);

            // 目标球轨迹（红色虚线，含反弹/进袋）
            List<PointF> targetPath = Physics.traceRay(
                    target, targetDir.x, targetDir.y, table, maxBounces, pocketRadius);
            drawPath(canvas, targetPath, Color.argb(230, 255, 70, 70), true);

            // 母球碰后分离轨迹（蓝色虚线）：入射方向在碰撞法线上的切向分量
            float inX = ghost.x - cue.x;
            float inY = ghost.y - cue.y;
            float inLen = Math.max(1f, (float) Math.hypot(inX, inY));
            inX /= inLen;
            inY /= inLen;
            float dot = inX * targetDir.x + inY * targetDir.y;
            float sepX = inX - dot * targetDir.x;
            float sepY = inY - dot * targetDir.y;
            if (Math.hypot(sepX, sepY) > 0.08f) {
                List<PointF> cuePath = Physics.traceRay(
                        ghost, sepX, sepY, table, maxBounces, pocketRadius);
                drawPath(canvas, cuePath, Color.argb(230, 80, 160, 255), true);
            } else {
                // 正面碰撞：母球沿入射方向跟进
                List<PointF> cuePath = Physics.traceRay(
                        ghost, inX, inY, table, maxBounces, pocketRadius);
                drawPath(canvas, cuePath, Color.argb(160, 80, 160, 255), true);
            }

            // 拖动点
            paint.setStyle(Paint.Style.FILL);
            paint.setPathEffect(null);
            paint.setColor(Color.argb(255, 60, 140, 255));
            canvas.drawCircle(cue.x, cue.y, ballRadius * 0.75f, paint);
            paint.setColor(Color.argb(255, 255, 70, 70));
            canvas.drawCircle(target.x, target.y, ballRadius * 0.75f, paint);
            paint.setColor(Color.argb(255, 255, 210, 60));
            canvas.drawCircle(table.left, table.top, 14f, paint);
            canvas.drawCircle(table.right, table.bottom, 14f, paint);
        }

        private void drawPath(Canvas canvas, List<PointF> path, int color, boolean dashed) {
            if (path.size() < 2) {
                return;
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4f);
            paint.setColor(color);
            paint.setPathEffect(dashed ? new DashPathEffect(new float[]{18f, 12f}, 0f) : null);
            for (int i = 1; i < path.size(); i++) {
                PointF a = path.get(i - 1);
                PointF b = path.get(i);
                canvas.drawLine(a.x, a.y, b.x, b.y, paint);
                canvas.drawCircle(b.x, b.y, 6f, paint);
            }
            paint.setPathEffect(null);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX();
            float y = event.getY();
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = pickHandle(x, y);
                    return dragging != 0;
                case MotionEvent.ACTION_MOVE:
                    if (dragging == 1) {
                        cue.set(x, y);
                        autoGhost = null;
                    } else if (dragging == 2) {
                        target.set(x, y);
                    } else if (dragging == 3) {
                        table.left = Math.min(x, table.right - 120f);
                        table.top = Math.min(y, table.bottom - 120f);
                    } else if (dragging == 4) {
                        table.right = Math.max(x, table.left + 120f);
                        table.bottom = Math.max(y, table.top + 120f);
                    }
                    invalidate();
                    return dragging != 0;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = 0;
                    return true;
                default:
                    return false;
            }
        }

        private int pickHandle(float x, float y) {
            float threshold = Math.max(56f, ballRadius * 2.2f);
            if (Math.hypot(x - cue.x, y - cue.y) < threshold) {
                return 1;
            }
            if (Math.hypot(x - target.x, y - target.y) < threshold) {
                return 2;
            }
            if (Math.hypot(x - table.left, y - table.top) < threshold) {
                return 3;
            }
            if (Math.hypot(x - table.right, y - table.bottom) < threshold) {
                return 4;
            }
            return 0;
        }
    }
}
