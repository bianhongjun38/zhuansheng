package com.zsb.plan;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Vector artwork for the study trail and its navigation. */
final class SummitArt extends View {
    static final int TRAIL = 0;
    static final int TODAY = 1;
    static final int REVIEW = 2;
    static final int PLANNER = 3;
    static final int ATLAS = 4;
    static final int TOWER = 5;
    static final int DATA = 6;
    static final int BOOK = 7;
    static final int CHECK = 8;
    static final int PLAY = 9;
    static final int STOP = 10;
    static final int NEXT = 11;
    static final int BRAND = 12;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int type;
    private int tint;

    SummitArt(Context context, int type, int tint) {
        super(context);
        this.type = type;
        this.tint = tint;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setTint(int color) {
        tint = color;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        if (type == TRAIL) {
            canvas.scale(getWidth() / 360f, getHeight() / 114f);
            drawTrail(canvas);
        } else {
            float size = Math.min(getWidth(), getHeight());
            canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
            canvas.scale(size / 24f, size / 24f);
            drawIcon(canvas);
        }
        canvas.restore();
    }

    private void drawTrail(Canvas c) {
        color(Color.WHITE);
        paint.setShader(new LinearGradient(0, 0, 0, 114,
                0xFF13242B, 0xFF2A4F4B, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 360, 114, paint);
        paint.setShader(new RadialGradient(278, 43, 88, new int[]{0x98D8A770, 0x22C89E65, 0x00C89E65},
                new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(160, 0, 360, 114, paint);
        paint.setShader(null);

        color(0x90ABCBC5);
        c.drawCircle(45, 23, 1.25f, paint);
        c.drawCircle(145, 14, 1.1f, paint);
        c.drawCircle(200, 28, .9f, paint);
        c.drawCircle(316, 19, 1.1f, paint);
        c.drawCircle(333, 39, .9f, paint);
        stroke(0x7FA9C4BD, .8f);
        poly(c, 94, 18, 94, 24);
        poly(c, 91, 21, 97, 21);
        poly(c, 230, 13, 230, 18);
        poly(c, 227.5f, 15.5f, 232.5f, 15.5f);

        stroke(0x50FFB57B, .85f);
        c.drawCircle(278, 45, 30, paint);
        color(Color.WHITE);
        paint.setShader(new LinearGradient(0, 23, 0, 68, 0xFFFFD6A2, 0xFFFFB178, Shader.TileMode.CLAMP));
        c.drawCircle(278, 45, 22, paint);
        paint.setShader(null);

        ridge(c, 0xFF385651, 0, 73, 39, 56, 62, 67, 108, 43, 144, 61, 191, 75,
                223, 58, 250, 66, 302, 51, 325, 57, 360, 43);
        ridge(c, 0xFF2B4946, 0, 88, 25, 85, 64, 64, 90, 54, 111, 59,
                149, 85, 184, 88, 230, 73, 259, 76, 293, 65, 321, 74, 360, 70);
        ridge(c, 0xFF213D3B, 0, 79, 43, 84, 72, 94, 116, 83, 143, 75,
                160, 77, 188, 91, 217, 96, 249, 92, 286, 79, 309, 77, 360, 92);
        ridge(c, 0xFF162D30, 0, 94, 34, 91, 70, 100, 106, 104, 147, 95, 174, 95,
                217, 105, 257, 101, 293, 94, 321, 98, 360, 91);

        stroke(0x81E2CA91, .95f);
        path.reset();
        path.moveTo(143, 114);
        path.cubicTo(155, 105, 194, 111, 206, 102);
        path.cubicTo(210, 98, 181, 98, 196, 93);
        path.cubicTo(212, 88, 235, 92, 244, 86);
        path.cubicTo(249, 83, 236, 82, 248, 77);
        c.drawPath(path, paint);
        color(0xFFE6C48D);
        c.drawCircle(248, 77, 1.7f, paint);

        stroke(0xFF12272B, 1.25f);
        pine(c, 24, 105, 15);
        pine(c, 32, 106, 10);
        pine(c, 318, 110, 13);
        pine(c, 329, 109, 20);
        pine(c, 337, 108, 12);
    }

    private void ridge(Canvas c, int fill, float... points) {
        path.reset();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        path.lineTo(360, 114);
        path.lineTo(0, 114);
        path.close();
        color(fill);
        c.drawPath(path, paint);
    }

    private void pine(Canvas c, float x, float y, float height) {
        poly(c, x, y, x, y - height);
        poly(c, x - height * .26f, y - height * .28f, x, y - height * .58f,
                x + height * .26f, y - height * .28f);
        poly(c, x - height * .19f, y - height * .54f, x, y - height * .79f,
                x + height * .19f, y - height * .54f);
    }

    private void drawIcon(Canvas c) {
        stroke(tint, 1.55f);
        switch (type) {
            case TODAY:
            case BRAND:
                poly(c, 2.5f, 19, 9.6f, 9.4f, 13.1f, 13.9f, 15.5f, 10.9f, 21.5f, 19, 2.5f, 19);
                if (type == BRAND) stroke(MainActivity.C_ORANGE, 1.55f);
                c.drawCircle(16.9f, 6.2f, 2.3f, paint);
                break;
            case REVIEW:
                c.drawRoundRect(5.5f, 4.5f, 19, 20.5f, 2, 2, paint);
                poly(c, 3, 7, 3, 18);
                poly(c, 8.5f, 11.5f, 11, 14, 16, 9.2f);
                break;
            case PLANNER:
                c.drawRoundRect(3.8f, 5.5f, 20.2f, 20.2f, 2.2f, 2.2f, paint);
                poly(c, 4, 10, 20, 10);
                poly(c, 8, 3.5f, 8, 7.4f);
                poly(c, 16, 3.5f, 16, 7.4f);
                poly(c, 8, 14, 11, 14);
                break;
            case ATLAS:
                c.drawCircle(12, 12, 8.3f, paint);
                c.drawOval(8.4f, 3.7f, 15.6f, 20.3f, paint);
                poly(c, 4, 12, 20, 12);
                break;
            case TOWER:
                poly(c, 4, 20, 20, 20);
                poly(c, 6, 19.8f, 6.8f, 11, 5.6f, 8.5f, 5.6f, 5, 8.5f, 5, 8.5f, 7.6f,
                        10.5f, 7.6f, 10.5f, 5, 13.5f, 5, 13.5f, 7.6f, 15.5f, 7.6f, 15.5f, 5,
                        18.4f, 5, 18.4f, 8.5f, 17.2f, 11, 18, 19.8f);
                poly(c, 11, 16, 11, 13.5f, 13, 13.5f, 13, 16);
                break;
            case DATA:
                poly(c, 4.2f, 4.2f, 4.2f, 19.4f, 20.4f, 19.4f);
                poly(c, 8.3f, 15.8f, 8.3f, 12.5f);
                poly(c, 12.7f, 15.8f, 12.7f, 9.1f);
                poly(c, 17, 15.8f, 17, 5.6f);
                break;
            case BOOK:
                poly(c, 12, 6, 7.5f, 3.8f, 3.5f, 3.8f, 3.5f, 17.8f, 7.5f, 17.8f, 12, 20.2f,
                        16.5f, 17.8f, 20.5f, 17.8f, 20.5f, 3.8f, 16.5f, 3.8f, 12, 6, 12, 20.2f);
                break;
            case CHECK:
                poly(c, 5.5f, 12.2f, 10.2f, 16.6f, 18.4f, 7.4f);
                break;
            case PLAY:
                poly(c, 8.4f, 5.5f, 18.1f, 12, 8.4f, 18.5f, 8.4f, 5.5f);
                break;
            case STOP:
                c.drawRoundRect(6.5f, 6.5f, 17.5f, 17.5f, 1.3f, 1.3f, paint);
                break;
            case NEXT:
                poly(c, 9.4f, 6, 15.4f, 12, 9.4f, 18);
                break;
            default:
                break;
        }
    }

    private void color(int value) {
        paint.setColor(value);
        paint.setStyle(Paint.Style.FILL);
    }

    private void stroke(int value, float width) {
        paint.setColor(value);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
    }

    private void poly(Canvas c, float... points) {
        path.reset();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        c.drawPath(path, paint);
    }
}
