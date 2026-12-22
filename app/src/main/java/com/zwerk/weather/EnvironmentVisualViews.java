package com.zwerk.weather;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;

import java.util.Locale;

/** Custom hardware-accelerated gauges, charts, bars, icons, and ambient hero backdrops. */
final class EnvironmentVisualViews {
    private static final PathInterpolator EASE_OUT_EXPO =
            new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private EnvironmentVisualViews() { }

    static int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    /** 240-degree animated circular gauge for AQI and Pollen UPI/concentration scores. */
    static final class GaugeView extends View {
        private static final float START_ANGLE = 150f;
        private static final float SWEEP_ANGLE = 240f;

        private final float density;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tipCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint scalePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF arcRect = new RectF();

        private float targetFraction;
        private float displayFraction;
        private double targetNumeric = Double.NaN;
        private double displayNumeric = Double.NaN;
        private boolean decimalNumeric;
        private String displayText = "—";
        private String scaleLabel = "";
        private int accentColor = Color.rgb(74, 222, 128);
        private ValueAnimator animator;

        GaugeView(Context context) {
            super(context);
            density = Math.max(1f, context.getResources().getDisplayMetrics().density);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeCap(Paint.Cap.ROUND);
            trackPaint.setColor(Color.argb(42, 255, 255, 255));

            glowPaint.setStyle(Paint.Style.STROKE);
            glowPaint.setStrokeCap(Paint.Cap.ROUND);

            progressPaint.setStyle(Paint.Style.STROKE);
            progressPaint.setStrokeCap(Paint.Cap.ROUND);

            tipPaint.setStyle(Paint.Style.FILL);
            tipCorePaint.setStyle(Paint.Style.FILL);
            tipCorePaint.setColor(Color.WHITE);

            valuePaint.setColor(Color.WHITE);
            valuePaint.setTextAlign(Paint.Align.CENTER);
            valuePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

            scalePaint.setColor(Color.argb(198, 255, 255, 255));
            scalePaint.setTextAlign(Paint.Align.CENTER);
            scalePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            scalePaint.setLetterSpacing(0.06f);
        }

        void setState(
                float fraction,
                int color,
                String text,
                double numeric,
                boolean decimal,
                String scale,
                boolean animate,
                long startDelayMs) {
            cancelAnimator();
            float clamped = Math.max(0f, Math.min(1f, Float.isFinite(fraction) ? fraction : 0f));
            accentColor = color;
            displayText = text == null || text.isEmpty() ? "—" : text;
            decimalNumeric = decimal;
            scaleLabel = scale == null ? "" : scale;

            if (!animate) {
                targetFraction = clamped;
                displayFraction = clamped;
                targetNumeric = numeric;
                displayNumeric = numeric;
                invalidate();
                return;
            }

            float fromFraction = 0f;
            double fromNumeric = Double.isFinite(numeric) ? 0d : Double.NaN;
            if (isAttachedToWindow() && (displayFraction > 0.01f || Double.isFinite(displayNumeric))) {
                fromFraction = displayFraction;
                fromNumeric = Double.isFinite(displayNumeric) ? displayNumeric : 0d;
            }
            targetFraction = clamped;
            targetNumeric = numeric;
            displayFraction = fromFraction;
            displayNumeric = fromNumeric;
            invalidate();

            final float startF = fromFraction;
            final double startN = fromNumeric;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(740L);
            animator.setStartDelay(Math.max(0L, startDelayMs));
            animator.setInterpolator(EASE_OUT_EXPO);
            AnimationPace.paceAnimator(getContext(), animator, this, anim -> {
                float t = (float) anim.getAnimatedValue();
                displayFraction = startF + (targetFraction - startF) * t;
                if (Double.isFinite(targetNumeric) && Double.isFinite(startN)) {
                    displayNumeric = startN + (targetNumeric - startN) * t;
                } else {
                    displayNumeric = targetNumeric;
                }
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimator();
            super.onDetachedFromWindow();
        }

        private void cancelAnimator() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float stroke = Math.max(6f * density, Math.min(w, h) * 0.088f);
            float pad = stroke * 0.95f;
            float size = Math.min(w, h) - pad * 2f;
            if (size <= 0f) return;
            float left = (w - size) * 0.5f;
            float top = (h - size) * 0.5f + 2f * density;
            arcRect.set(left, top, left + size, top + size);

            trackPaint.setStrokeWidth(stroke);
            canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE, false, trackPaint);

            float sweep = SWEEP_ANGLE * Math.max(0f, Math.min(1f, displayFraction));
            if (sweep > 0.5f) {
                glowPaint.setStrokeWidth(stroke * 1.95f);
                glowPaint.setColor(withAlpha(accentColor, 54));
                canvas.drawArc(arcRect, START_ANGLE, sweep, false, glowPaint);

                progressPaint.setStrokeWidth(stroke);
                progressPaint.setColor(accentColor);
                canvas.drawArc(arcRect, START_ANGLE, sweep, false, progressPaint);

                double endRad = Math.toRadians(START_ANGLE + sweep);
                float radius = size * 0.5f;
                float cx = arcRect.centerX() + (float) Math.cos(endRad) * radius;
                float cy = arcRect.centerY() + (float) Math.sin(endRad) * radius;
                tipPaint.setColor(withAlpha(accentColor, 140));
                canvas.drawCircle(cx, cy, stroke * 0.72f, tipPaint);
                canvas.drawCircle(cx, cy, stroke * 0.34f, tipCorePaint);
            }

            String centerLabel = formatCenterText();
            float textSize = centerLabel.length() >= 4 ? size * 0.25f : size * 0.31f;
            valuePaint.setTextSize(textSize);
            float valueY = arcRect.centerY() + textSize * 0.24f;
            canvas.drawText(centerLabel, arcRect.centerX(), valueY, valuePaint);

            if (!scaleLabel.isEmpty()) {
                scalePaint.setTextSize(Math.max(8.5f * density, size * 0.115f));
                canvas.drawText(scaleLabel, arcRect.centerX(),
                        arcRect.centerY() + size * 0.31f, scalePaint);
            }
        }

        private String formatCenterText() {
            if (!Double.isFinite(targetNumeric) || !Double.isFinite(displayNumeric)) {
                return displayText;
            }
            if (decimalNumeric) {
                return displayNumeric < 10d
                        ? String.format(Locale.getDefault(), "%.1f", displayNumeric)
                        : Long.toString(Math.round(displayNumeric));
            }
            return Long.toString(Math.round(displayNumeric));
        }
    }

    /** Five-stop AQI spectrum gradient bar with an animated position marker. */
    static final class SpectrumBarView extends View {
        private static final int[] SPECTRUM_COLORS = new int[]{
                Color.rgb(74, 222, 128),
                Color.rgb(163, 230, 53),
                Color.rgb(250, 204, 21),
                Color.rgb(251, 146, 60),
                Color.rgb(192, 132, 252)
        };
        private static final float[] SPECTRUM_STOPS = new float[]{0f, 0.24f, 0.48f, 0.74f, 1f};

        private final float density;
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF barRect = new RectF();

        private LinearGradient barShader;
        private int shaderWidth = -1;
        private float targetPosition;
        private float displayPosition;
        private int indicatorColor = SPECTRUM_COLORS[0];
        private ValueAnimator animator;

        SpectrumBarView(Context context) {
            super(context);
            density = Math.max(1f, context.getResources().getDisplayMetrics().density);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

            dotRingPaint.setStyle(Paint.Style.STROKE);
            dotRingPaint.setColor(Color.WHITE);
            dotRingPaint.setStrokeWidth(1.8f * density);
        }

        void setPosition(float position01, int dotColor, boolean animate, long startDelayMs) {
            cancelAnimator();
            float clamped = Math.max(0f, Math.min(1f, Float.isFinite(position01) ? position01 : 0f));
            indicatorColor = dotColor;
            targetPosition = clamped;
            if (!animate) {
                displayPosition = clamped;
                invalidate();
                return;
            }
            displayPosition = 0f;
            animator = ValueAnimator.ofFloat(0f, clamped);
            animator.setDuration(600L);
            animator.setStartDelay(Math.max(0L, startDelayMs));
            animator.setInterpolator(EASE_OUT_EXPO);
            AnimationPace.paceAnimator(getContext(), animator, this, anim -> {
                displayPosition = (float) anim.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            updateShader(w);
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimator();
            super.onDetachedFromWindow();
        }

        private void cancelAnimator() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        private void updateShader(int w) {
            if (w <= 0 || shaderWidth == w) return;
            shaderWidth = w;
            float margin = 6f * density;
            barShader = new LinearGradient(
                    margin, 0f, Math.max(margin + 1f, w - margin), 0f,
                    SPECTRUM_COLORS, SPECTRUM_STOPS, Shader.TileMode.CLAMP);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (barShader == null || shaderWidth != w) updateShader(w);

            float margin = 6f * density;
            float barHeight = 5.5f * density;
            float cy = h * 0.5f;
            barRect.set(margin, cy - barHeight * 0.5f, Math.max(margin + 1f, w - margin),
                    cy + barHeight * 0.5f);
            barPaint.setShader(barShader);
            barPaint.setAlpha(218);
            canvas.drawRoundRect(barRect, barHeight * 0.5f, barHeight * 0.5f, barPaint);

            float markerX = barRect.left + (barRect.width()) * Math.max(0f, Math.min(1f, displayPosition));
            dotHaloPaint.setColor(withAlpha(indicatorColor, 95));
            canvas.drawCircle(markerX, cy, 6.4f * density, dotHaloPaint);
            dotFillPaint.setColor(indicatorColor);
            canvas.drawCircle(markerX, cy, 4.1f * density, dotFillPaint);
            canvas.drawCircle(markerX, cy, 4.1f * density, dotRingPaint);
        }
    }

    /** Interactive 24-hour trajectory curve with animated reveal and touch scrub readout. */
    static final class TrendChartView extends View {
        private final float density;
        private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pointHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pointCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint scrubLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint readoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path curvePath = new Path();
        private final Path fillPath = new Path();
        private final RectF pillRect = new RectF();

        private float[] values = new float[0];
        private String[] timeLabels = new String[0];
        private String[] categoryLabels = new String[0];
        private int[] pointColors = new int[0];
        private boolean decimalValues;
        private String unitSuffix = "";
        private int accentColor = Color.rgb(151, 211, 255);
        private String defaultSummary = "";

        private float[] ptsX = new float[0];
        private float[] ptsY = new float[0];
        private LinearGradient curveShader;
        private LinearGradient fillShader;
        private int layoutW = -1;
        private int layoutH = -1;
        private int peakIdx = -1;
        private int selectedIdx = -1;
        private float revealProgress = 1f;
        private ValueAnimator revealAnimator;

        TrendChartView(Context context) {
            super(context);
            density = Math.max(1f, context.getResources().getDisplayMetrics().density);
            setClickable(true);
            setFocusable(false);

            guidePaint.setStyle(Paint.Style.STROKE);
            guidePaint.setStrokeWidth(Math.max(1f, density));
            guidePaint.setColor(Color.argb(36, 255, 255, 255));

            curvePaint.setStyle(Paint.Style.STROKE);
            curvePaint.setStrokeWidth(2.6f * density);
            curvePaint.setStrokeCap(Paint.Cap.ROUND);
            curvePaint.setStrokeJoin(Paint.Join.ROUND);

            fillPaint.setStyle(Paint.Style.FILL);
            pointHaloPaint.setStyle(Paint.Style.FILL);
            pointCorePaint.setStyle(Paint.Style.FILL);

            scrubLinePaint.setStyle(Paint.Style.STROKE);
            scrubLinePaint.setStrokeWidth(1.25f * density);
            scrubLinePaint.setColor(Color.argb(128, 255, 255, 255));

            labelPaint.setColor(Color.argb(175, 255, 255, 255));
            labelPaint.setTextSize(10f * density);
            labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

            readoutPaint.setColor(Color.WHITE);
            readoutPaint.setTextSize(11f * density);
            readoutPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

            pillBgPaint.setStyle(Paint.Style.FILL);
        }

        void setData(
                float[] values,
                String[] timeLabels,
                String[] categoryLabels,
                int[] pointColors,
                boolean decimalValues,
                String unitSuffix,
                int fallbackAccent,
                String summaryText,
                boolean animate) {
            cancelAnimator();
            this.values = values == null ? new float[0] : values;
            this.timeLabels = timeLabels == null ? new String[0] : timeLabels;
            this.categoryLabels = categoryLabels == null ? new String[0] : categoryLabels;
            this.pointColors = pointColors == null ? new int[0] : pointColors;
            this.decimalValues = decimalValues;
            this.unitSuffix = unitSuffix == null ? "" : unitSuffix;
            this.accentColor = fallbackAccent;
            this.defaultSummary = summaryText == null ? "" : summaryText;
            this.selectedIdx = -1;

            layoutW = -1;
            rebuildGeometry(getWidth(), getHeight());

            if (!animate || this.values.length < 2) {
                revealProgress = 1f;
                invalidate();
                return;
            }
            revealProgress = 0f;
            revealAnimator = ValueAnimator.ofFloat(0f, 1f);
            revealAnimator.setDuration(660L);
            revealAnimator.setStartDelay(180L);
            revealAnimator.setInterpolator(EASE_OUT_EXPO);
            AnimationPace.paceAnimator(getContext(), revealAnimator, this, anim -> {
                revealProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            revealAnimator.start();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            rebuildGeometry(w, h);
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimator();
            super.onDetachedFromWindow();
        }

        private void cancelAnimator() {
            if (revealAnimator != null) {
                revealAnimator.cancel();
                revealAnimator = null;
            }
        }

        private void rebuildGeometry(int w, int h) {
            if (w <= 0 || h <= 0) return;
            if (layoutW == w && layoutH == h) return;
            layoutW = w;
            layoutH = h;

            int n = values.length;
            if (n < 2) {
                ptsX = new float[0];
                ptsY = new float[0];
                peakIdx = -1;
                return;
            }
            ptsX = new float[n];
            ptsY = new float[n];

            float left = 10f * density;
            float right = w - 10f * density;
            float top = 30f * density;
            float bottom = h - 22f * density;
            if (right <= left || bottom <= top) return;

            float minV = Float.POSITIVE_INFINITY;
            float maxV = Float.NEGATIVE_INFINITY;
            peakIdx = 0;
            for (int i = 0; i < n; i++) {
                float v = values[i];
                if (v < minV) minV = v;
                if (v > maxV) {
                    maxV = v;
                    peakIdx = i;
                }
            }
            float span = maxV - minV;
            if (span < 1e-3f) {
                minV = minV - 1f;
                maxV = maxV + 1f;
                span = 2f;
            }
            float chartPad = (bottom - top) * 0.12f;
            float plotTop = top + chartPad;
            float plotBottom = bottom - chartPad * 0.6f;

            for (int i = 0; i < n; i++) {
                float t = (float) i / (float) (n - 1);
                ptsX[i] = left + (right - left) * t;
                float norm = (values[i] - minV) / span;
                ptsY[i] = plotBottom - (plotBottom - plotTop) * norm;
            }

            curvePath.reset();
            fillPath.reset();
            curvePath.moveTo(ptsX[0], ptsY[0]);
            fillPath.moveTo(ptsX[0], bottom);
            fillPath.lineTo(ptsX[0], ptsY[0]);
            for (int i = 1; i < n; i++) {
                float midX = (ptsX[i - 1] + ptsX[i]) * 0.5f;
                curvePath.cubicTo(midX, ptsY[i - 1], midX, ptsY[i], ptsX[i], ptsY[i]);
                fillPath.cubicTo(midX, ptsY[i - 1], midX, ptsY[i], ptsX[i], ptsY[i]);
            }
            fillPath.lineTo(ptsX[n - 1], bottom);
            fillPath.close();

            int colorCount = Math.min(n, pointColors.length);
            if (colorCount >= 2) {
                int[] gradColors = new int[colorCount];
                float[] gradPos = new float[colorCount];
                for (int i = 0; i < colorCount; i++) {
                    gradColors[i] = pointColors[i];
                    gradPos[i] = (float) i / (float) (colorCount - 1);
                }
                curveShader = new LinearGradient(left, 0f, right, 0f,
                        gradColors, gradPos, Shader.TileMode.CLAMP);
            } else {
                int c = colorCount == 1 ? pointColors[0] : accentColor;
                curveShader = new LinearGradient(left, 0f, right, 0f, c, c, Shader.TileMode.CLAMP);
            }
            int fillColor = (peakIdx >= 0 && peakIdx < pointColors.length)
                    ? pointColors[peakIdx] : accentColor;
            fillShader = new LinearGradient(0f, plotTop, 0f, bottom,
                    withAlpha(fillColor, 82), withAlpha(fillColor, 0), Shader.TileMode.CLAMP);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (ptsX.length < 2) return super.onTouchEvent(event);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                selectNearest(event.getX());
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                selectNearest(event.getX());
                performClick();
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private void selectNearest(float touchX) {
            int best = 0;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < ptsX.length; i++) {
                float d = Math.abs(ptsX[i] - touchX);
                if (d < bestDist) {
                    bestDist = d;
                    best = i;
                }
            }
            if (selectedIdx != best) {
                selectedIdx = best;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (layoutW != w || layoutH != h) rebuildGeometry(w, h);
            if (ptsX.length < 2) return;

            float left = 10f * density;
            float right = w - 10f * density;
            float top = 30f * density;
            float bottom = h - 22f * density;

            canvas.drawLine(left, top + 6f * density, right, top + 6f * density, guidePaint);
            canvas.drawLine(left, (top + bottom) * 0.5f, right, (top + bottom) * 0.5f, guidePaint);
            canvas.drawLine(left, bottom, right, bottom, guidePaint);

            // Top readout pill (selected scrub point or peak/range summary)
            String readout = buildReadoutText();
            if (!readout.isEmpty()) {
                int badgeColor = (selectedIdx >= 0 && selectedIdx < pointColors.length)
                        ? pointColors[selectedIdx]
                        : (peakIdx >= 0 && peakIdx < pointColors.length ? pointColors[peakIdx] : accentColor);
                float textWidth = readoutPaint.measureText(readout);
                float pillW = Math.min(w - 12f * density, textWidth + 18f * density);
                float pillH = 21f * density;
                pillRect.set(6f * density, 3f * density, 6f * density + pillW, 3f * density + pillH);
                pillBgPaint.setColor(withAlpha(badgeColor, selectedIdx >= 0 ? 78 : 48));
                canvas.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, pillBgPaint);
                Paint.FontMetrics fm = readoutPaint.getFontMetrics();
                float textBaseline = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
                canvas.drawText(readout, pillRect.left + 9f * density, textBaseline, readoutPaint);
            }

            // Animated horizontal clip reveal for curve & fill
            int clipSave = canvas.save();
            float clipRight = left + (right - left + 6f * density) * revealProgress;
            canvas.clipRect(left - 4f * density, top - 4f * density, clipRight, bottom + 6f * density);

            fillPaint.setShader(fillShader);
            canvas.drawPath(fillPath, fillPaint);

            curvePaint.setShader(curveShader);
            canvas.drawPath(curvePath, curvePaint);
            canvas.restoreToCount(clipSave);

            // Peak and active scrub markers (fade in near end of reveal)
            if (revealProgress > 0.72f) {
                int highlight = selectedIdx >= 0 ? selectedIdx : peakIdx;
                if (highlight >= 0 && highlight < ptsX.length) {
                    int markerColor = highlight < pointColors.length
                            ? pointColors[highlight] : accentColor;
                    if (selectedIdx >= 0) {
                        canvas.drawLine(ptsX[highlight], top, ptsX[highlight], bottom, scrubLinePaint);
                    }
                    pointHaloPaint.setColor(withAlpha(markerColor, selectedIdx >= 0 ? 128 : 88));
                    canvas.drawCircle(ptsX[highlight], ptsY[highlight],
                            (selectedIdx >= 0 ? 8.5f : 6.5f) * density, pointHaloPaint);
                    pointCorePaint.setColor(Color.WHITE);
                    canvas.drawCircle(ptsX[highlight], ptsY[highlight],
                            (selectedIdx >= 0 ? 4.2f : 3.2f) * density, pointCorePaint);
                }
            }

            // Bottom start / mid / end time labels
            int lastIdx = timeLabels.length - 1;
            if (lastIdx >= 1) {
                float labelY = h - 4f * density;
                labelPaint.setTextAlign(Paint.Align.LEFT);
                canvas.drawText(shortLabel(timeLabels[0]), left, labelY, labelPaint);
                int midIdx = lastIdx / 2;
                if (midIdx > 0 && midIdx < lastIdx) {
                    labelPaint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(shortLabel(timeLabels[midIdx]), (left + right) * 0.5f, labelY, labelPaint);
                }
                labelPaint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(shortLabel(timeLabels[lastIdx]), right, labelY, labelPaint);
            }
        }

        private String buildReadoutText() {
            if (selectedIdx < 0 || selectedIdx >= values.length) return defaultSummary;
            String time = selectedIdx < timeLabels.length ? timeLabels[selectedIdx] : "";
            String valueStr = decimalValues
                    ? (values[selectedIdx] < 10f
                            ? String.format(Locale.getDefault(), "%.1f", values[selectedIdx])
                            : Long.toString(Math.round(values[selectedIdx])))
                    : Long.toString(Math.round(values[selectedIdx]));
            if (!unitSuffix.isEmpty()) valueStr += " " + unitSuffix;
            String cat = selectedIdx < categoryLabels.length ? categoryLabels[selectedIdx] : "";
            StringBuilder sb = new StringBuilder();
            if (!time.isEmpty()) sb.append(time).append(" · ");
            sb.append(valueStr);
            if (!cat.isEmpty()) sb.append(" · ").append(cat);
            return sb.toString();
        }

        private static String shortLabel(String full) {
            if (full == null) return "";
            String trimmed = full.trim();
            int space = trimmed.lastIndexOf(' ');
            return space > 0 ? trimmed.substring(space + 1) : trimmed;
        }
    }

    /** Animated track supporting either continuous proportional fills or discrete pill segments. */
    @SuppressLint("ViewConstructor")
    static final class SegmentedTrackView extends View {
        private final int discreteSegments;
        private final float density;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF segRect = new RectF();

        private float targetFraction;
        private float displayFraction;
        private int targetFilledSegments;
        private float displayFilledSegments;
        private int accentColor = Color.rgb(74, 222, 128);
        private ValueAnimator animator;

        SegmentedTrackView(Context context, int discreteSegments) {
            super(context);
            this.discreteSegments = Math.max(0, discreteSegments);
            this.density = Math.max(1f, context.getResources().getDisplayMetrics().density);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            trackPaint.setColor(Color.argb(38, 255, 255, 255));
        }

        void setFill(float fraction, int filledCount, int color, boolean animate, long startDelayMs) {
            cancelAnimator();
            accentColor = color;
            float clampedFraction = Math.max(0f, Math.min(1f, Float.isFinite(fraction) ? fraction : 0f));
            int clampedCount = discreteSegments <= 0
                    ? 0 : Math.max(0, Math.min(discreteSegments, filledCount));
            targetFraction = clampedFraction;
            targetFilledSegments = clampedCount;

            if (!animate) {
                displayFraction = clampedFraction;
                displayFilledSegments = clampedCount;
                invalidate();
                return;
            }
            displayFraction = 0f;
            displayFilledSegments = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(520L);
            animator.setStartDelay(Math.max(0L, startDelayMs));
            animator.setInterpolator(EASE_OUT_EXPO);
            AnimationPace.paceAnimator(getContext(), animator, this, anim -> {
                float t = (float) anim.getAnimatedValue();
                displayFraction = targetFraction * t;
                displayFilledSegments = targetFilledSegments * t;
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimator();
            super.onDetachedFromWindow();
        }

        private void cancelAnimator() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float radius = h * 0.5f;
            if (discreteSegments <= 0) {
                segRect.set(0f, 0f, w, h);
                canvas.drawRoundRect(segRect, radius, radius, trackPaint);
                float fillW = w * Math.max(0f, Math.min(1f, displayFraction));
                if (fillW > 0.5f) {
                    fillPaint.setColor(accentColor);
                    segRect.set(0f, 0f, Math.max(h, fillW), h);
                    canvas.drawRoundRect(segRect, radius, radius, fillPaint);
                }
                return;
            }

            float gap = 4f * density;
            float segW = (w - gap * (discreteSegments - 1)) / discreteSegments;
            if (segW <= 1f) return;
            for (int i = 0; i < discreteSegments; i++) {
                float left = i * (segW + gap);
                segRect.set(left, 0f, left + segW, h);
                canvas.drawRoundRect(segRect, radius, radius, trackPaint);

                float segFill = Math.max(0f, Math.min(1f, displayFilledSegments - i));
                if (segFill > 0.02f) {
                    fillPaint.setColor(accentColor);
                    segRect.set(left, 0f, left + segW * segFill, h);
                    canvas.drawRoundRect(segRect, radius, radius, fillPaint);
                }
            }
        }
    }

    /** Soft tinted radial halo plus calm drifting air streams or floating pollen motes. */
    @SuppressLint("ViewConstructor")
    static final class AmbientHeroBackdropView extends View {
        private static final int PARTICLE_COUNT = 12;

        private final boolean pollenMode;
        private final float density;
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint particlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private RadialGradient haloShader;
        private int shaderW = -1;
        private int shaderH = -1;
        private int accentColor = Color.rgb(74, 222, 128);
        private boolean muted;
        private boolean animationsAllowed = true;
        private long startUptimeMs;
        private boolean tickerScheduled;
        private final Rect visibleBounds = new Rect();

        private final Runnable tickRunnable = new Runnable() {
            @Override
            public void run() {
                tickerScheduled = false;
                if (!animationsAllowed || !isAttachedToWindow() || getVisibility() != VISIBLE) return;
                boolean onScreen = getGlobalVisibleRect(visibleBounds);
                if (onScreen) invalidate();
                scheduleNextFrame(onScreen);
            }
        };

        AmbientHeroBackdropView(Context context, boolean pollenMode) {
            super(context);
            this.pollenMode = pollenMode;
            this.density = Math.max(1f, context.getResources().getDisplayMetrics().density);
            this.startUptimeMs = SystemClock.uptimeMillis();
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            particlePaint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setAccent(int accentColor, boolean muted) {
            if (this.accentColor == accentColor && this.muted == muted) return;
            this.accentColor = accentColor;
            this.muted = muted;
            shaderW = -1;
            invalidate();
        }

        void setAnimationsAllowed(boolean allowed) {
            if (this.animationsAllowed == allowed) return;
            this.animationsAllowed = allowed;
            if (!allowed) {
                removeCallbacks(tickRunnable);
                tickerScheduled = false;
            } else {
                scheduleNextFrame(true);
            }
            invalidate();
        }

        /** Follows the Animation performance setting, and only looks for its return off screen. */
        private void scheduleNextFrame(boolean onScreen) {
            if (!animationsAllowed || tickerScheduled || !isAttachedToWindow()) return;
            tickerScheduled = true;
            long interval = AnimationPace.frameIntervalMs(getContext());
            postOnAnimationDelayed(tickRunnable, onScreen
                    ? AnimationPace.nextAlignedDelayMs(SystemClock.uptimeMillis(), interval) : 250L);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            scheduleNextFrame(true);
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(tickRunnable);
            tickerScheduled = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            shaderW = -1;
        }

        private void ensureShader(int w, int h) {
            if (w <= 0 || h <= 0) return;
            if (shaderW == w && shaderH == h && haloShader != null) return;
            shaderW = w;
            shaderH = h;
            float radius = Math.max(w, h) * 0.72f;
            int innerAlpha = muted ? 24 : 52;
            haloShader = new RadialGradient(
                    w * 0.22f, h * 0.28f, Math.max(1f, radius),
                    new int[]{withAlpha(accentColor, innerAlpha), withAlpha(accentColor, 0)},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            ensureShader(w, h);
            if (haloShader != null) {
                haloPaint.setShader(haloShader);
                canvas.drawRect(0f, 0f, w, h, haloPaint);
            }

            double elapsedSec = animationsAllowed
                    ? Math.max(0d, (SystemClock.uptimeMillis() - startUptimeMs) / 1000.0)
                    : 1.5d;
            int baseAlpha = muted ? 28 : 68;
            for (int i = 0; i < PARTICLE_COUNT; i++) {
                float seedA = frac(Math.sin(i * 19.73 + 1.3) * 43758.5453);
                float seedB = frac(Math.sin(i * 41.17 + 4.1) * 29713.2197);
                float seedC = frac(Math.sin(i * 73.91 + 7.7) * 19231.9183);

                if (pollenMode) {
                    double vx = 0.018 + seedC * 0.024;
                    double vy = 0.022 + seedB * 0.028;
                    float x = (float) positiveMod(seedA + elapsedSec * vx
                            + 0.025 * Math.sin(elapsedSec * 1.1 + i), 1.0) * w;
                    float y = (float) (1.0 - positiveMod(seedB + elapsedSec * vy, 1.0)) * h;
                    float radius = (1.6f + seedC * 2.2f) * density;
                    int alpha = Math.round(baseAlpha * (0.45f + 0.55f * (float) Math.sin(
                            elapsedSec * 1.6 + i * 1.2) * 0.5f + 0.275f));
                    particlePaint.setStyle(Paint.Style.FILL);
                    particlePaint.setColor(withAlpha(accentColor, Math.max(12, Math.min(92, alpha))));
                    canvas.drawCircle(x, y, radius, particlePaint);
                } else {
                    double speed = 0.045 + seedC * 0.055;
                    float x = (float) positiveMod(seedA + elapsedSec * speed, 1.18) * w - w * 0.09f;
                    float y = (0.12f + seedB * 0.78f) * h
                            + (float) Math.sin(elapsedSec * 1.4 + i) * 4f * density;
                    float streakLen = (12f + seedA * 18f) * density;
                    particlePaint.setStyle(Paint.Style.STROKE);
                    particlePaint.setStrokeWidth((1.1f + seedC * 0.9f) * density);
                    particlePaint.setColor(withAlpha(accentColor, (int) (baseAlpha * (0.5f + 0.5f * seedB))));
                    canvas.drawLine(x, y, x + streakLen, y - 1.5f * density, particlePaint);
                }
            }
        }

        private static float frac(double v) {
            return (float) (v - Math.floor(v));
        }

        private static double positiveMod(double value, double mod) {
            double r = value % mod;
            return r < 0 ? r + mod : r;
        }
    }

    /** Crisp 24x24 procedural stroke icons matching SettingsIconView geometry. */
    @SuppressLint("ViewConstructor")
    static final class CategoryIconView extends View {
        static final int ICON_TREE = 0;
        static final int ICON_GRASS = 1;
        static final int ICON_WEED = 2;
        static final int ICON_HEART_SHIELD = 3;
        static final int ICON_CLOSE_X = 4;
        static final int ICON_INFO = 5;

        private final int kind;
        private int tintColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        CategoryIconView(Context context, int kind, int tintColor) {
            super(context);
            this.kind = kind;
            this.tintColor = tintColor;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setTintColor(int color) {
            if (this.tintColor == color) return;
            this.tintColor = color;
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
            paint.setStrokeWidth(1.8f);

            switch (kind) {
                case ICON_TREE:
                    path.reset();
                    path.moveTo(12f, 3.6f);
                    path.cubicTo(7.4f, 6.4f, 6.2f, 11.4f, 6.8f, 15.2f);
                    path.cubicTo(9.2f, 16.4f, 14.8f, 16.4f, 17.2f, 15.2f);
                    path.cubicTo(17.8f, 11.4f, 16.6f, 6.4f, 12f, 3.6f);
                    path.close();
                    canvas.drawPath(path, paint);
                    canvas.drawLine(12f, 11f, 12f, 20.6f, paint);
                    canvas.drawLine(12f, 13.8f, 9.5f, 11.8f, paint);
                    break;

                case ICON_GRASS:
                    path.reset();
                    path.moveTo(7.2f, 20f);
                    path.quadTo(7.2f, 10.5f, 4.8f, 6.2f);
                    path.moveTo(12f, 20f);
                    path.quadTo(12f, 9f, 12.6f, 4.2f);
                    path.moveTo(16.8f, 20f);
                    path.quadTo(17f, 11.2f, 19.4f, 7.2f);
                    canvas.drawPath(path, paint);
                    canvas.drawLine(5.5f, 20f, 18.5f, 20f, paint);
                    break;

                case ICON_WEED:
                    canvas.drawCircle(12f, 10.5f, 2.3f, paint);
                    for (int i = 0; i < 6; i++) {
                        double a = Math.toRadians(i * 60 - 90);
                        canvas.drawLine(
                                12f + (float) Math.cos(a) * 4.4f,
                                10.5f + (float) Math.sin(a) * 4.4f,
                                12f + (float) Math.cos(a) * 6.8f,
                                10.5f + (float) Math.sin(a) * 6.8f, paint);
                    }
                    canvas.drawLine(12f, 13f, 12f, 20.5f, paint);
                    break;

                case ICON_HEART_SHIELD:
                    path.reset();
                    path.moveTo(12f, 20.4f);
                    path.cubicTo(6.4f, 18f, 4.6f, 13.4f, 4.6f, 7.6f);
                    path.lineTo(12f, 4.2f);
                    path.lineTo(19.4f, 7.6f);
                    path.cubicTo(19.4f, 13.4f, 17.6f, 18f, 12f, 20.4f);
                    path.close();
                    canvas.drawPath(path, paint);
                    canvas.drawLine(9.5f, 11.8f, 14.5f, 11.8f, paint);
                    canvas.drawLine(12f, 9.3f, 12f, 14.3f, paint);
                    break;

                case ICON_CLOSE_X:
                    canvas.drawLine(6.8f, 6.8f, 17.2f, 17.2f, paint);
                    canvas.drawLine(17.2f, 6.8f, 6.8f, 17.2f, paint);
                    break;

                case ICON_INFO:
                    canvas.drawCircle(12f, 12f, 8.2f, paint);
                    canvas.drawLine(12f, 11.2f, 12f, 16f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12f, 8.2f, 1.0f, paint);
                    break;
            }
            canvas.restoreToCount(save);
        }
    }
}
