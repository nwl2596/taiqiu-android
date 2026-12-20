package com.li.taiqiu;

import android.graphics.PointF;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;

/**
 * 射线追踪 + 库边反弹 + 进袋判定。
 * 算法移植自 Whank-top/Taiqiu 的 physics.py（MIT License, Copyright (c) 2026 Whank）。
 */
public final class Physics {

    private Physics() {
    }

    public static List<PointF> pockets(RectF table) {
        List<PointF> result = new ArrayList<>();
        float midX = table.centerX();
        result.add(new PointF(table.left, table.top));
        result.add(new PointF(midX, table.top));
        result.add(new PointF(table.right, table.top));
        result.add(new PointF(table.left, table.bottom));
        result.add(new PointF(midX, table.bottom));
        result.add(new PointF(table.right, table.bottom));
        return result;
    }

    private static PointF normalize(float vx, float vy) {
        float m = (float) Math.hypot(vx, vy);
        if (m < 1e-9f) {
            return new PointF(0f, 0f);
        }
        return new PointF(vx / m, vy / m);
    }

    private static class WallHit {
        final PointF point;
        final PointF normal;
        final float time;

        WallHit(PointF point, PointF normal, float time) {
            this.point = point;
            this.normal = normal;
            this.time = time;
        }
    }

    private static WallHit rayRectHit(float ox, float oy, float dx, float dy, RectF r) {
        WallHit best = null;
        float[][] candidates = new float[4][];
        if (Math.abs(dx) > 1e-9f) {
            candidates[0] = new float[]{(r.left - ox) / dx, 1f, 0f};
            candidates[1] = new float[]{(r.right - ox) / dx, -1f, 0f};
        }
        if (Math.abs(dy) > 1e-9f) {
            candidates[2] = new float[]{(r.top - oy) / dy, 0f, 1f};
            candidates[3] = new float[]{(r.bottom - oy) / dy, 0f, -1f};
        }
        for (float[] c : candidates) {
            if (c == null || c[0] <= 1e-4f) {
                continue;
            }
            float px = ox + dx * c[0];
            float py = oy + dy * c[0];
            if (px >= r.left - 1 && px <= r.right + 1 && py >= r.top - 1 && py <= r.bottom + 1) {
                if (best == null || c[0] < best.time) {
                    best = new WallHit(new PointF(px, py), new PointF(c[1], c[2]), c[0]);
                }
            }
        }
        return best;
    }

    private static Float rayCircleTime(PointF origin, PointF dir, PointF center, float radius) {
        float ox = origin.x - center.x;
        float oy = origin.y - center.y;
        float c = ox * ox + oy * oy - radius * radius;
        if (c <= 0f) {
            return 1e-4f;
        }
        float projection = ox * dir.x + oy * dir.y;
        float discriminant = projection * projection - c;
        if (discriminant < 0f) {
            return null;
        }
        float root = (float) Math.sqrt(discriminant);
        float first = -projection - root;
        float second = -projection + root;
        if (first > 1e-4f) {
            return first;
        }
        if (second > 1e-4f) {
            return second;
        }
        return null;
    }

    /** 从 start 沿 (dx,dy) 追踪，最多 maxBounces 次反弹，命中球袋则终止于袋口。 */
    public static List<PointF> traceRay(PointF start, float dx, float dy, RectF table,
                                        int maxBounces, float pocketRadius) {
        List<PointF> path = new ArrayList<>();
        PointF dir = normalize(dx, dy);
        if (dir.x == 0f && dir.y == 0f) {
            return path;
        }
        List<PointF> pocketList = pockets(table);
        path.add(new PointF(start.x, start.y));
        PointF origin = new PointF(start.x, start.y);
        for (int i = 0; i <= maxBounces; i++) {
            WallHit wall = rayRectHit(origin.x, origin.y, dir.x, dir.y, table);
            if (wall == null) {
                break;
            }
            float wallDistance = (float) Math.hypot(wall.point.x - origin.x, wall.point.y - origin.y);
            Float bestPocketTime = null;
            PointF bestPocket = null;
            for (PointF pocket : pocketList) {
                Float t = rayCircleTime(origin, dir, pocket, pocketRadius);
                if (t != null && (bestPocketTime == null || t < bestPocketTime)) {
                    bestPocketTime = t;
                    bestPocket = pocket;
                }
            }
            if (bestPocket != null && bestPocketTime <= wallDistance + pocketRadius * 0.15f) {
                path.add(new PointF(bestPocket.x, bestPocket.y));
                break;
            }
            path.add(wall.point);
            if (path.size() >= maxBounces + 2) {
                break;
            }
            float dot = dir.x * wall.normal.x + dir.y * wall.normal.y;
            dir = new PointF(dir.x - 2f * dot * wall.normal.x, dir.y - 2f * dot * wall.normal.y);
            origin = wall.point;
        }
        return path;
    }
}
