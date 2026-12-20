package com.li.taiqiu;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private static final int REQUEST_PROJECTION = 1001;
    private static final int REQUEST_NOTIFICATION = 1002;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("台球视觉辅助");
        title.setTextSize(24);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("\n移植自开源项目 Whank-top/Taiqiu（MIT 许可）。\n\n"
                + "手动模式：悬浮窗里拖动母球（蓝）、目标球（红）和台面边框，"
                + "自动画出瞄准线、目标球轨迹和母球分离轨迹，支持最多 3 库反弹。\n\n"
                + "截屏识别模式：同意屏幕录制后，自动识别画面中的母球和白色瞄准线，"
                + "延长轨迹并预测反弹；识别不准时可切回手动微调。\n\n"
                + "使用步骤：\n1. 先点「授予悬浮窗权限」并允许\n"
                + "2. 点「启动手动辅助」或「启动截屏识别」\n"
                + "3. 悬浮小面板可切换编辑/锁定、反弹次数和关闭\n");
        desc.setTextSize(15);
        root.addView(desc);

        root.addView(makeButton("授予悬浮窗权限", v -> requestOverlayPermission()));
        root.addView(makeButton("启动手动辅助", v -> startOverlay(false)));
        root.addView(makeButton("启动截屏识别", v -> startProjection()));
        root.addView(makeButton("停止辅助", v -> {
            stopService(new Intent(this, OverlayService.class));
            Toast.makeText(this, "已停止", Toast.LENGTH_SHORT).show();
        }));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATION);
        }
    }

    private Button makeButton(String text, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        button.setLayoutParams(params);
        return button;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private boolean hasOverlayPermission() {
        return Settings.canDrawOverlays(this);
    }

    private void requestOverlayPermission() {
        if (hasOverlayPermission()) {
            Toast.makeText(this, "悬浮窗权限已授予", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private void startOverlay(boolean capture) {
        if (!hasOverlayPermission()) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_LONG).show();
            requestOverlayPermission();
            return;
        }
        Intent intent = new Intent(this, OverlayService.class);
        intent.setAction(capture ? OverlayService.ACTION_CAPTURE : OverlayService.ACTION_MANUAL);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        Toast.makeText(this, "辅助已启动，回到游戏即可", Toast.LENGTH_SHORT).show();
        moveTaskToBack(true);
    }

    private void startProjection() {
        if (!hasOverlayPermission()) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_LONG).show();
            requestOverlayPermission();
            return;
        }
        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            Toast.makeText(this, "设备不支持屏幕录制", Toast.LENGTH_LONG).show();
            return;
        }
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                OverlayService.projectionResultCode = resultCode;
                OverlayService.projectionData = data;
                startOverlay(true);
            } else {
                Toast.makeText(this, "未同意屏幕录制，已取消", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
