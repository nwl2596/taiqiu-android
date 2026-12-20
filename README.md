# 台球视觉辅助（安卓版）

把开源项目 [Whank-top/Taiqiu](https://github.com/Whank-top/Taiqiu)（Python 桌面纯视觉台球辅助）
移植到安卓：悬浮瞄准层 + MediaProjection 截屏识别，GitHub Actions 云端打包 APK。

## 功能

- **手动模式**：拖动母球（蓝点）、目标球（红点）和台面边框（黄框两角标定），
  实时绘制母球轨迹（黄色）、目标球轨迹（红色虚线）、母球碰后分离轨迹（蓝色虚线），
  支持 0–3 库反弹与 6 袋进袋判定。
- **截屏识别模式**：同意屏幕录制后，自动识别画面中的母球与白色瞄准线
  （白色掩码 + 连通域 + PCA 主方向，等价于原项目的 HSV 白色掩码思路，
  无 OpenCV 依赖），延长轨迹并预测反弹；带时序平滑抑制抖动。
- 悬浮小面板：编辑/锁定（触摸穿透）、反弹次数切换、关闭；面板可拖动。

## 与原项目的差异

- 原项目是 Windows + PyQt5 + OpenCV + mss 截屏；本项目是原生安卓 Java，
  用 MediaProjection 截屏、WindowManager 悬浮窗。
- 检测算法做了轻量等价移植（连通域 + PCA 代替 HoughCircles/HoughLinesP），
  识别精度低于原项目，复杂画面建议切手动微调。
- 物理射线追踪（反弹/进袋）按原 `physics.py` 逻辑移植。

## 安装使用

1. 从本仓库 Releases 下载 `taiqiu-android.apk` 安装（允许「安装未知应用」）。
2. 打开应用，点「授予悬浮窗权限」并允许。
3. 点「启动手动辅助」或「启动截屏识别」（后者需同意屏幕录制）。
4. 回到游戏，悬浮层即显示轨迹；小面板可锁定穿透、改反弹次数、关闭。

## 云端构建

推送到 `main` 分支后，GitHub Actions 自动用 JDK 17 + Android SDK 构建
`assembleDebug`，产物上传为 artifact 并发布到 Release（tag `build-<运行号>`）。

## 许可与出处

- 原项目：https://github.com/Whank-top/Taiqiu
- License：MIT，Copyright (c) 2026 Whank（见 [LICENSE](LICENSE)）。
- 本工具仅供学习计算机视觉与图形叠加技术使用，请遵守所在游戏平台的用户协议。
