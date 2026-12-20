package com.li.taiqiu;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PointF;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 纯视觉检测（无 OpenCV 依赖的轻量移植）。
 * 思路来自 Whank-top/Taiqiu 的 detection.py（MIT License, Copyright (c) 2026 Whank）：
 * 先做白色像素掩码（原项目用 HSV 白色区间，这里用等价的低饱和+高亮度判定），
 * 再找实心白色圆（母球）和白色瞄准线像素，用主成分方向重建瞄准射线。
 * 原项目用 HoughCircles/HoughLinesP；安卓版改用连通域 + PCA，避免引入 OpenCV 大体积依赖。
 */
public final class Detector {

    public static class Result {
        public PointF cue;        // 母球中心（原图坐标）
        public PointF ghost;      // 瞄准线末端 / 碰撞环位置（原图坐标）
        public float ballRadius;  // 估计球半径（原图坐标）
        public float confidence;  // 0~1 粗略置信度
    }

    private Detector() {
    }

    private static boolean isWhite(int pixel) {
        int r = Color.red(pixel);
        int g = Color.green(pixel);
        int b = Color.blue(pixel);
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        // 高亮度 + 低饱和 ≈ HSV 白色掩码
        return min > 195 && (max - min) < 45;
    }

    /**
     * @param bitmap 截屏帧（任意尺寸，内部按步长采样）
     * @param scaleX bitmap 坐标 -> 屏幕坐标的倍率
     * @param scaleY 同上
     */
    public static Result detect(Bitmap bitmap, float scaleX, float scaleY) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w < 40 || h < 40) {
            return null;
        }
        int step = Math.max(1, Math.min(w, h) / 360);
        int gw = w / step;
        int gh = h / step;
        boolean[] mask = new boolean[gw * gh];
        int whiteCount = 0;
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                if (isWhite(bitmap.getPixel(gx * step, gy * step))) {
                    mask[gy * gw + gx] = true;
                    whiteCount++;
                }
            }
        }
        if (whiteCount < 30 || whiteCount > gw * gh * 0.45f) {
            return null;
        }

        // 连通域：找最像实心圆的白色团块作为母球
        boolean[] visited = new boolean[gw * gh];
        List<int[]> components = new ArrayList<>(); // minx,miny,maxx,maxy,count,sumx,sumy
        int[] dx = {1, -1, 0, 0};
        int[] dy = {0, 0, 1, -1};
        for (int i = 0; i < mask.length; i++) {
            if (!mask[i] || visited[i]) {
                continue;
            }
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(i);
            visited[i] = true;
            int minx = gw, miny = gh, maxx = 0, maxy = 0, count = 0;
            long sumx = 0, sumy = 0;
            while (!queue.isEmpty()) {
                int cur = queue.poll();
                int cx = cur % gw;
                int cy = cur / gw;
                count++;
                sumx += cx;
                sumy += cy;
                minx = Math.min(minx, cx);
                maxx = Math.max(maxx, cx);
                miny = Math.min(miny, cy);
                maxy = Math.max(maxy, cy);
                for (int k = 0; k < 4; k++) {
                    int nx = cx + dx[k];
                    int ny = cy + dy[k];
                    if (nx < 0 || ny < 0 || nx >= gw || ny >= gh) {
                        continue;
                    }
                    int ni = ny * gw + nx;
                    if (mask[ni] && !visited[ni]) {
                        visited[ni] = true;
                        queue.add(ni);
                    }
                }
            }
            if (count >= 12) {
                components.add(new int[]{minx, miny, maxx, maxy, count,
                        (int) (sumx / count), (int) (sumy / count)});
            }
        }
        if (components.isEmpty()) {
            return null;
        }

        int[] best = null;
        double bestScore = -1;
        for (int[] c : components) {
            int bw = c[2] - c[0] + 1;
            int bh = c[3] - c[1] + 1;
            if (bw < 4 || bh < 4 || bw > gw * 0.25f || bh > gh * 0.25f) {
                continue;
            }
            double aspect = (double) Math.min(bw, bh) / Math.max(bw, bh);
            double density = (double) c[4] / (bw * bh);
            // 实心圆：长宽接近、填充率约 pi/4≈0.78；瞄准线团块则细长、低填充
            double score = aspect * 2.0 + density - Math.abs(density - 0.78);
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best == null) {
            return null;
        }
        float cueGx = best[5];
        float cueGy = best[6];
        float radiusG = Math.max(best[2] - best[0] + 1, best[3] - best[1] + 1) / 2f;

        // 瞄准线像素：母球之外的白色像素，PCA 求主方向
        double mx = 0, my = 0;
        int n = 0;
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                if (!mask[gy * gw + gx]) {
                    continue;
                }
                double dist = Math.hypot(gx - cueGx, gy - cueGy);
                if (dist > radiusG * 1.6) {
                    mx += gx;
                    my += gy;
                    n++;
                }
            }
        }
        if (n < 20) {
            return null;
        }
        mx /= n;
        my /= n;
        double sxx = 0, syy = 0, sxy = 0;
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                if (!mask[gy * gw + gx]) {
                    continue;
                }
                double dist = Math.hypot(gx - cueGx, gy - cueGy);
                if (dist <= radiusG * 1.6) {
                    continue;
                }
                double px = gx - mx;
                double py = gy - my;
                sxx += px * px;
                syy += py * py;
                sxy += px * py;
            }
        }
        double theta = 0.5 * Math.atan2(2 * sxy, sxx - syy);
        double dirx = Math.cos(theta);
        double diry = Math.sin(theta);
        // 方向应背离母球
        if ((mx - cueGx) * dirx + (my - cueGy) * diry < 0) {
            dirx = -dirx;
            diry = -diry;
        }
        // 线性度检查：主轴方差应明显大于副轴，否则不是一条线
        double varMain = sxx * dirx * dirx + 2 * sxy * dirx * diry + syy * diry * diry;
        double varTotal = sxx + syy;
        if (varTotal <= 0 || varMain / varTotal < 0.75) {
            return null;
        }
        // 瞄准线末端：沿方向投影最远的白色像素
        double maxProj = -1;
        double endx = mx, endy = my;
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                if (!mask[gy * gw + gx]) {
                    continue;
                }
                double dist = Math.hypot(gx - cueGx, gy - cueGy);
                if (dist <= radiusG * 1.6) {
                    continue;
                }
                double proj = (gx - cueGx) * dirx + (gy - cueGy) * diry;
                if (proj > maxProj) {
                    maxProj = proj;
                    endx = gx;
                    endy = gy;
                }
            }
        }
        if (maxProj < radiusG * 3) {
            return null;
        }

        Result result = new Result();
        result.cue = new PointF(cueGx * step * scaleX, cueGy * step * scaleY);
        result.ghost = new PointF((float) endx * step * scaleX, (float) endy * step * scaleY);
        result.ballRadius = Math.max(8f, radiusG * step * scaleX);
        result.confidence = (float) Math.min(1.0, varMain / varTotal);
        return result;
    }
}
