package com.zwerk.weather;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

/** Procedural stroke icons and tinted glass badges used across the Settings Hub and sub-pages. */
@SuppressLint("ViewConstructor")
final class SettingsIconView extends View {
    static final int APPEARANCE = 0;
    static final int UNITS = 1;
    static final int WIDGETS = 2;
    static final int ALERTS = 3;
    static final int API = 4;
    static final int GENERAL = 5;
    static final int SEARCH = 6;
    static final int WARNING = 7;
    static final int STAR = 8;

    private final int kind;
    private int tintColor;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    SettingsIconView(Context context, int kind, int tintColor) {
        super(context);
        this.kind = kind;
        this.tintColor = tintColor;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    static FrameLayout badge(Context context, int kind, int tintColor,
            int sizePx, int iconPaddingPx, int cornerRadiusPx) {
        FrameLayout container = new FrameLayout(context);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.argb(46,
                Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor)));
        background.setCornerRadius(cornerRadiusPx);
        background.setStroke(Math.max(1, Math.round(
                context.getResources().getDisplayMetrics().density)),
                Color.argb(78, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor)));
        container.setBackground(background);
        container.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        SettingsIconView icon = new SettingsIconView(context, kind, tintColor);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                sizePx - iconPaddingPx * 2, sizePx - iconPaddingPx * 2, Gravity.CENTER);
        container.addView(icon, lp);
        return container;
    }

    void setTintColor(int tintColor) {
        if (this.tintColor == tintColor) return;
        this.tintColor = tintColor;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        int save = canvas.save();
        canvas.scale(w / 24f, h / 24f);
        paint.setColor(tintColor);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.75f);

        switch (kind) {
            case APPEARANCE:
                canvas.drawCircle(12f, 12f, 3.8f, paint);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4.0;
                    float c = (float) Math.cos(a);
                    float s = (float) Math.sin(a);
                    canvas.drawLine(12f + c * 6.4f, 12f + s * 6.4f,
                            12f + c * 8.6f, 12f + s * 8.6f, paint);
                }
                break;

            case UNITS:
                path.reset();
                path.moveTo(8.5f, 13.8f);
                path.lineTo(8.5f, 5.8f);
                rect.set(8.5f, 3.3f, 13.5f, 8.3f);
                path.arcTo(rect, 180f, 180f, false);
                path.lineTo(13.5f, 13.8f);
                rect.set(7.2f, 13.0f, 14.8f, 20.6f);
                path.arcTo(rect, -42f, 264f, false);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(16.2f, 6.5f, 19.0f, 6.5f, paint);
                canvas.drawLine(16.2f, 10.0f, 18.2f, 10.0f, paint);
                canvas.drawLine(16.2f, 13.5f, 19.0f, 13.5f, paint);
                break;

            case WIDGETS:
                rect.set(3.8f, 3.8f, 10.4f, 10.4f);
                canvas.drawRoundRect(rect, 2.2f, 2.2f, paint);
                rect.set(13.6f, 3.8f, 20.2f, 10.4f);
                canvas.drawRoundRect(rect, 2.2f, 2.2f, paint);
                rect.set(3.8f, 13.6f, 10.4f, 20.2f);
                canvas.drawRoundRect(rect, 2.2f, 2.2f, paint);
                rect.set(13.6f, 13.6f, 20.2f, 20.2f);
                canvas.drawRoundRect(rect, 2.2f, 2.2f, paint);
                break;

            case ALERTS:
                path.reset();
                path.moveTo(6.2f, 15.8f);
                path.lineTo(6.2f, 10.6f);
                rect.set(6.2f, 4.6f, 17.8f, 16.2f);
                path.arcTo(rect, 180f, 180f, false);
                path.lineTo(17.8f, 15.8f);
                path.lineTo(19.6f, 17.6f);
                path.lineTo(4.4f, 17.6f);
                path.close();
                canvas.drawPath(path, paint);
                rect.set(9.8f, 17.6f, 14.2f, 20.8f);
                canvas.drawArc(rect, 0f, 180f, false, paint);
                canvas.drawLine(12f, 3.2f, 12f, 4.6f, paint);
                break;

            case API:
                path.reset();
                path.moveTo(6.5f, 16.2f);
                path.lineTo(17.3f, 16.2f);
                rect.set(14.3f, 9.6f, 20.3f, 16.2f);
                path.arcTo(rect, 90f, -170f, false);
                rect.set(7.2f, 4.6f, 16.6f, 14.0f);
                path.arcTo(rect, -25f, -155f, false);
                rect.set(3.6f, 9.4f, 10.0f, 16.2f);
                path.arcTo(rect, -145f, -125f, false);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(8.5f, 16.2f, 8.5f, 19.6f, paint);
                canvas.drawLine(12.0f, 16.2f, 12.0f, 20.4f, paint);
                canvas.drawLine(15.5f, 16.2f, 15.5f, 19.6f, paint);
                break;

            case GENERAL:
                drawSliderRow(canvas, 6.2f, 9.0f);
                drawSliderRow(canvas, 12.0f, 15.0f);
                drawSliderRow(canvas, 17.8f, 10.2f);
                break;

            case SEARCH:
                canvas.drawCircle(10.6f, 10.6f, 5.8f, paint);
                canvas.drawLine(14.9f, 14.9f, 19.8f, 19.8f, paint);
                break;

            case WARNING:
                path.reset();
                path.moveTo(12f, 4.0f);
                path.lineTo(20.4f, 19.2f);
                path.lineTo(3.6f, 19.2f);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(12f, 9.6f, 12f, 13.6f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 16.4f, 1.0f, paint);
                break;

            case STAR:
                path.reset();
                for (int i = 0; i < 10; i++) {
                    double angle = -Math.PI / 2.0 + i * Math.PI / 5.0;
                    float radius = (i % 2 == 0) ? 8.6f : 3.9f;
                    float x = 12f + (float) Math.cos(angle) * radius;
                    float y = 12.3f + (float) Math.sin(angle) * radius;
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                path.close();
                canvas.drawPath(path, paint);
                break;
        }
        canvas.restoreToCount(save);
    }

    private void drawSliderRow(Canvas canvas, float y, float thumbX) {
        if (thumbX - 2.2f > 4.2f) canvas.drawLine(4.2f, y, thumbX - 2.2f, y, paint);
        if (thumbX + 2.2f < 19.8f) canvas.drawLine(thumbX + 2.2f, y, 19.8f, y, paint);
        canvas.drawCircle(thumbX, y, 2.2f, paint);
    }
}
