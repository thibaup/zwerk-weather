package com.zwerk.weather;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.ClipData;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.DisplayContext;
import android.icu.text.RelativeDateTimeFormatter;
import android.icu.util.ULocale;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.List;
import java.util.function.IntConsumer;

abstract class WeatherOverviewRenderingActivity extends MinuteForecastRenderingActivity {
    static final int YESTERDAY_INDEX = -2;
    private static final int DETAIL_GLASS_OPACITY_BOOST = 14;
    private final HourlyWeatherHistory hourlyHistory = new HourlyWeatherHistory(this);
    private DayDetailCoordinator dailyDetails;
    private ForecastDaySheet forecastDaySheet;
    private OverviewDragState activeOverviewDragState;
    private LocalDate forecastDaySheetDate;
    private boolean renderingExpandedDay;
    private LinearLayout heroContainer;

    void setModalSheetVisible(boolean visible) { }

    void setForecastSheetBackdropReveal(float reveal) { }
    private ValueAnimator overviewReflowAnimator;
    private java.util.HashMap<View, float[]> overviewReflowFrom;
    private LinearLayout overviewReflowBoard;
    private TextView heroTemperatureView;
    private TextView heroSubtitleView;
    private String heroCurrentTempText = "—°";
    private String heroCurrentTempDescription = "";
    private String heroCurrentSubtitleText = "";
    private String heroCurrentSubtitleDescription = "";
    private static final int HOURLY_LABEL_COLOR = Color.rgb(230, 238, 247);
    static final String PREF_OVERVIEW_TILE_ORDER = "overview_information_tile_order_v1";
    static final String PREF_OVERVIEW_BLOCK_ORDER = "overview_top_level_order_v1";
    private static final String PREF_ENVIRONMENT_ORDER_MIGRATED =
            "environment_tiles_top_order_v1";
    static final String OVERVIEW_TILE_STREAM_PREFIX = "tile:";
    static final int ACCESSIBILITY_MOVE_TILE_EARLIER =
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
    static final int ACCESSIBILITY_MOVE_TILE_LATER =
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
    static final String[] DEFAULT_OVERVIEW_TILE_ORDER = new String[] {
            "air_quality",
            "pollen",
            "uv",
            "feels_like",
            "humidity",
            "wind",
            "air_pressure",
            "visibility",
            "cloud_cover",
            "wind_gust",
            "thunder_chance",
            "dew_point",
            "heat_index",
            "wind_chill",
            "temperature_change_24h",
            "precipitation_24h"
    };
    static final String[] DEFAULT_OVERVIEW_BLOCK_ORDER = new String[] {
            "hero",
            "alerts",
            "hourly",
            "details",
            "solar",
            "moon",
            "attribution"
    };

    static final int OVERVIEW_ID_HERO = 0x6f710001;
    static final int OVERVIEW_ID_ALERTS = 0x6f710002;
    static final int OVERVIEW_ID_HOURLY = 0x6f710003;
    static final int OVERVIEW_ID_DETAILS = 0x6f710005;
    static final int OVERVIEW_ID_SOLAR = 0x6f710006;
    static final int OVERVIEW_ID_MOON = 0x6f710007;
    static final int OVERVIEW_ID_ATTRIBUTION = 0x6f710008;

    static final String HOURLY_DETAIL_UNAVAILABLE = "Not available for this hour";
    static final String DAILY_DETAIL_UNAVAILABLE = "Not available for this day";
    final ArrayList<ForecastDetailBinding> forecastDetailBindings = new ArrayList<>();
    final ArrayList<OptionalTileBinding> optionalTileBindings = new ArrayList<>();

    static final class ForecastDetailBinding {
        final String id;
        final String currentLabel;
        final String currentValue;
        final LinearLayout tile;
        final TextView label;
        final TextView value;

        ForecastDetailBinding(String id, String currentLabel, String currentValue,
                LinearLayout tile) {
            this.id = id;
            this.currentLabel = currentLabel;
            this.currentValue = currentValue;
            this.tile = tile;
            label = (TextView) tile.getChildAt(1);
            value = (TextView) tile.getChildAt(2);
        }
    }

    // Let tiles grow for larger fonts while retaining a compact minimum height.
    static final int OVERVIEW_TILE_MIN_WIDTH_DP = 112;
    static final int OVERVIEW_TILE_MIN_HEIGHT_DP = 112;
    static final int OVERVIEW_TILE_GAP_DP = 8;

    static final class OverviewTileSpec {
        final String id;
        final View view;

        OverviewTileSpec(String id, View view) {
            this.id = id;
            this.view = view;
        }
    }

    static final class EqualHeightOverviewTileRow extends LinearLayout {
        EqualHeightOverviewTileRow(Context context) {
            super(context);
            setOrientation(LinearLayout.HORIZONTAL);
            setBaselineAligned(false);
            setClipChildren(false);
            setClipToPadding(false);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);

            // Match shorter tiles to the tallest child without constraining its natural height.
            int contentHeight = Math.max(0, getMeasuredHeight()
                    - getPaddingTop() - getPaddingBottom());
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == View.GONE) continue;
                ViewGroup.LayoutParams raw = child.getLayoutParams();
                int topMargin = 0;
                int bottomMargin = 0;
                if (raw instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) raw;
                    topMargin = margins.topMargin;
                    bottomMargin = margins.bottomMargin;
                }
                int targetHeight = Math.max(0, contentHeight - topMargin - bottomMargin);
                if (targetHeight > 0 && child.getMeasuredHeight() != targetHeight) {
                    child.measure(
                            View.MeasureSpec.makeMeasureSpec(
                                    Math.max(0, child.getMeasuredWidth()),
                                    View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(targetHeight, View.MeasureSpec.EXACTLY));
                }
            }
        }
    }

    static final class OverviewStreamSpec {
        final String id;
        final View view;
        final boolean tile;

        OverviewStreamSpec(String id, View view, boolean tile) {
            this.id = id;
            this.view = view;
            this.tile = tile;
        }
    }

    static final class OverviewDragState {
        final String id;
        final View source;
        final boolean tile;
        View placeholder;
        ValueAnimator placeholderAnimator;
        int insertionIndex;
        boolean dragActive;
        boolean dropHandled;
        float latestPointerScreenX = Float.NaN;
        float latestPointerScreenY = Float.NaN;
        ScrollView autoScrollViewport;
        Runnable autoScrollRunnable;
        boolean autoScrollFrameScheduled;
        long autoScrollFrameMs;

        OverviewDragState(String id, View source, boolean tile, int insertionIndex) {
            this.id = id;
            this.source = source;
            this.tile = tile;
            this.insertionIndex = insertionIndex;
        }
    }

    @Override
    void installOverviewTopLevelBoard(LinearLayout staging) {
        if (staging == null || overviewPageContent == null) return;
        removePageGlassDrawables(overviewPageContent);
        overviewPageContent.removeAllViews();

        ArrayList<OverviewStreamSpec> available = new ArrayList<>();
        while (staging.getChildCount() > 0) {
            View child = staging.getChildAt(0);
            staging.removeViewAt(0);
            Object tag = child.getTag();
            String id = tag instanceof String ? ((String) tag).trim() : "";
            if (!"hourly".equals(id) && child.getBackground() instanceof GlassDrawable glass) {
                glass.markOverviewCard();
                applyGlassPalette(glass);
            }
            if (id.isEmpty()) id = "overview_block_" + available.size();
            boolean tile = isOverviewTileStreamId(id);
            available.add(new OverviewStreamSpec(id, child, tile));
        }
        if (available.isEmpty()) return;

        ArrayList<OverviewStreamSpec> stream = orderedOverviewStream(available);
        LinearLayout board = new LinearLayout(this);
        board.setOrientation(LinearLayout.VERTICAL);
        board.setClipChildren(false);
        board.setClipToPadding(false);

        for (OverviewStreamSpec spec : stream) {
            configureOverviewStreamReordering(board, stream, spec);
        }
        rebuildOverviewStreamBoard(board, stream, null);
        board.setOnDragListener((target, event) -> handleOverviewStreamDrag(board, stream, event));
        overviewPageContent.addView(board, new LinearLayout.LayoutParams(-1, -2));
    }

    String overviewTileStreamId(String tileId) {
        return OVERVIEW_TILE_STREAM_PREFIX + (tileId == null ? "" : tileId.trim());
    }

    boolean isOverviewTileStreamId(String id) {
        return id != null && id.startsWith(OVERVIEW_TILE_STREAM_PREFIX)
                && id.length() > OVERVIEW_TILE_STREAM_PREFIX.length();
    }

    String overviewTileIdFromStreamId(String id) {
        return isOverviewTileStreamId(id)
                ? id.substring(OVERVIEW_TILE_STREAM_PREFIX.length()) : "";
    }

    ArrayList<OverviewStreamSpec> orderedOverviewStream(ArrayList<OverviewStreamSpec> available) {
        ArrayList<OverviewStreamSpec> ordered = new ArrayList<>();
        ArrayList<String> saved = overviewStreamFullOrder();
        for (String id : saved) {
            OverviewStreamSpec spec = findOverviewStreamSpec(available, id);
            if (spec != null && findOverviewStreamSpec(ordered, id) == null) ordered.add(spec);
        }
        for (OverviewStreamSpec spec : available) {
            if (findOverviewStreamSpec(ordered, spec.id) == null) ordered.add(spec);
        }
        return ordered;
    }

    ArrayList<String> overviewSavedBlockOrderRaw() {
        ArrayList<String> order = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        String saved = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getString(PREF_OVERVIEW_BLOCK_ORDER, "");
        if (saved != null && !saved.trim().isEmpty()) {
            try {
                JSONArray array = new JSONArray(saved);
                for (int i = 0; i < array.length() && order.size() < 128; i++) {
                    String id = array.optString(i, "").trim();
                    if (!id.isEmpty() && seen.add(id)) order.add(id);
                }
            } catch (Exception ignored) { }
        }
        return order;
    }

    ArrayList<String> overviewLegacyBlockFullOrder() {
        ArrayList<String> order = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (String id : overviewSavedBlockOrderRaw()) {
            if (isOverviewTileStreamId(id)) continue;
            if (seen.add(id)) order.add(id);
        }
        for (String id : DEFAULT_OVERVIEW_BLOCK_ORDER) {
            if (seen.add(id)) order.add(id);
        }
        return order;
    }

    ArrayList<String> overviewStreamFullOrder() {
        ArrayList<String> raw = overviewSavedBlockOrderRaw();
        boolean hasCombinedOrder = false;
        for (String id : raw) {
            if (isOverviewTileStreamId(id)) {
                hasCombinedOrder = true;
                break;
            }
        }

        ArrayList<String> tileOrder = overviewTileFullOrder();
        ArrayList<String> order = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        if (!hasCombinedOrder) {
            boolean insertedTiles = false;
            for (String id : overviewLegacyBlockFullOrder()) {
                if ("details".equals(id)) {
                    for (String tileId : tileOrder) {
                        String streamId = overviewTileStreamId(tileId);
                        if (seen.add(streamId)) order.add(streamId);
                    }
                    insertedTiles = true;
                } else if (seen.add(id)) {
                    order.add(id);
                }
            }
            if (!insertedTiles) {
                for (String tileId : tileOrder) {
                    String streamId = overviewTileStreamId(tileId);
                    if (seen.add(streamId)) order.add(streamId);
                }
            }
            return order;
        }

        for (String id : raw) {
            if ("details".equals(id)) continue;
            if (seen.add(id)) order.add(id);
        }

        int tileInsert = -1;
        for (int i = 0; i < order.size(); i++) {
            if (isOverviewTileStreamId(order.get(i))) tileInsert = i + 1;
        }
        if (tileInsert < 0) {
            tileInsert = order.indexOf("solar");
            if (tileInsert < 0) tileInsert = order.size();
        }
        for (String tileId : tileOrder) {
            String streamId = overviewTileStreamId(tileId);
            if (seen.add(streamId)) order.add(tileInsert++, streamId);
        }
        for (String id : DEFAULT_OVERVIEW_BLOCK_ORDER) {
            if ("details".equals(id)) continue;
            if (seen.add(id)) order.add(id);
        }
        return order;
    }

    void persistOverviewStreamOrder(ArrayList<OverviewStreamSpec> visibleStream) {
        if (visibleStream == null || visibleStream.isEmpty()) return;
        ArrayList<String> fullOrder = overviewStreamFullOrder();
        HashSet<String> visibleIds = new HashSet<>();
        for (OverviewStreamSpec spec : visibleStream) visibleIds.add(spec.id);

        int nextVisible = 0;
        for (int i = 0; i < fullOrder.size() && nextVisible < visibleStream.size(); i++) {
            if (!visibleIds.contains(fullOrder.get(i))) continue;
            fullOrder.set(i, visibleStream.get(nextVisible++).id);
        }
        while (nextVisible < visibleStream.size()) {
            String id = visibleStream.get(nextVisible++).id;
            if (!fullOrder.contains(id)) fullOrder.add(id);
        }

        JSONArray serialized = new JSONArray();
        for (String id : fullOrder) serialized.put(id);
        getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .edit()
                .putString(PREF_OVERVIEW_BLOCK_ORDER, serialized.toString())
                .apply();

        ArrayList<String> visibleTileIds = new ArrayList<>();
        for (OverviewStreamSpec spec : visibleStream) {
            if (spec.tile) visibleTileIds.add(overviewTileIdFromStreamId(spec.id));
        }
        persistOverviewTileIds(visibleTileIds);
    }

    void persistOverviewTileIds(ArrayList<String> visibleTileIds) {
        if (visibleTileIds == null || visibleTileIds.isEmpty()) return;
        ArrayList<String> fullOrder = overviewTileFullOrder();
        HashSet<String> visibleIds = new HashSet<>(visibleTileIds);
        int nextVisible = 0;
        for (int i = 0; i < fullOrder.size() && nextVisible < visibleTileIds.size(); i++) {
            if (!visibleIds.contains(fullOrder.get(i))) continue;
            fullOrder.set(i, visibleTileIds.get(nextVisible++));
        }
        while (nextVisible < visibleTileIds.size()) {
            String id = visibleTileIds.get(nextVisible++);
            if (!fullOrder.contains(id)) fullOrder.add(id);
        }
        JSONArray serialized = new JSONArray();
        for (String id : fullOrder) serialized.put(id);
        getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .edit()
                .putString(PREF_OVERVIEW_TILE_ORDER, serialized.toString())
                .apply();
    }

    void configureOverviewStreamReordering(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            OverviewStreamSpec spec) {
        View source = spec.view;
        if (!spec.tile) source.setId(overviewBlockViewId(spec.id));
        source.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        CharSequence existingDescription = source.getContentDescription();
        String accessibleBase = existingDescription == null
                ? "" : existingDescription.toString().trim();
        if (accessibleBase.isEmpty() && source instanceof TextView) {
            CharSequence sourceText = ((TextView) source).getText();
            accessibleBase = sourceText == null ? "" : sourceText.toString().trim();
        }
        if (accessibleBase.isEmpty()) {
            accessibleBase = UiTranslations.text(this,
                    spec.tile ? "Weather information" : overviewBlockLabel(spec.id));
        }
        source.setContentDescription(accessibleBase);
        source.setTooltipText(UiTranslations.text(this, "Reorder"));
        source.setLongClickable(true);

        View.OnLongClickListener longClick = v -> startOverviewStreamDrag(board, stream, spec);
        source.setOnLongClickListener(longClick);
        if (!spec.tile) installOverviewLongPressOnDescendants(source, longClick);

        source.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(
                    View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                int index = indexOfOverviewStream(stream, spec.id);
                info.setLongClickable(true);
                info.setTooltipText(host.getTooltipText());
                if (index > 0) {
                    info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                            spec.tile ? ACCESSIBILITY_MOVE_TILE_EARLIER
                                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                            UiTranslations.text(host.getContext(), "Move earlier")));
                }
                if (index >= 0 && index < stream.size() - 1) {
                    info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                            spec.tile ? ACCESSIBILITY_MOVE_TILE_LATER
                                    : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
                            UiTranslations.text(host.getContext(), "Move later")));
                }
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == (spec.tile ? ACCESSIBILITY_MOVE_TILE_EARLIER
                        : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                    return moveOverviewStreamByOffset(board, stream, spec.id, -1);
                }
                if (action == (spec.tile ? ACCESSIBILITY_MOVE_TILE_LATER
                        : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    return moveOverviewStreamByOffset(board, stream, spec.id, 1);
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    void installOverviewLongPressOnDescendants(
            View root, View.OnLongClickListener listener) {
        if (!(root instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.isClickable() || child.isLongClickable()
                    || child instanceof HorizontalScrollView || child instanceof ScrollView) {
                child.setOnLongClickListener(listener);
            }
            if (child instanceof ViewGroup) {
                installOverviewLongPressOnDescendants(child, listener);
            }
        }
    }

    boolean startOverviewStreamDrag(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            OverviewStreamSpec spec) {
        int index = indexOfOverviewStream(stream, spec.id);
        if (index < 0 || spec.view.getParent() == null) return false;
        OverviewDragState state = new OverviewDragState(spec.id, spec.view, spec.tile, index);
        ClipData data = ClipData.newPlainText(
                spec.tile ? "overview_tile_id" : "overview_block_id", spec.id);
        boolean started = spec.view.startDragAndDrop(
                data, new View.DragShadowBuilder(spec.view), state, 0);
        if (!started) {
            state.dragActive = false;
            clearOverviewAutoScroll(state);
            removeOverviewPlaceholder(state);
            rebuildOverviewStreamBoard(board, stream, null);
            restoreOverviewStreamDragVisuals(stream);
        }
        return started;
    }

    boolean handleOverviewStreamDrag(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            DragEvent event) {
        Object local = event.getLocalState();
        if (!(local instanceof OverviewDragState)) return false;
        OverviewDragState state = (OverviewDragState) local;
        OverviewStreamSpec dragged = findOverviewStreamSpec(stream, state.id);
        if (dragged == null || dragged.view != state.source) {
            state.dragActive = false;
            clearOverviewAutoScroll(state);
            removeOverviewPlaceholder(state);
            rebuildOverviewStreamBoard(board, stream, null);
            restoreOverviewStreamDragVisuals(stream);
            return false;
        }

        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                activeOverviewDragState = state;
                state.dragActive = true;
                state.dropHandled = false;
                ViewMotion.of(state.source).cancel();
                state.source.setAlpha(0.38f);
                state.source.setScaleX(0.985f);
                state.source.setScaleY(0.985f);
                if (state.placeholder == null) {
                    state.placeholder = createOverviewPlaceholder(state.source, state.tile);
                    startOverviewPlaceholderAnimation(state);
                }
                rebuildOverviewStreamBoard(board, stream, state);
                return true;
            case DragEvent.ACTION_DRAG_LOCATION:
                updateOverviewDragLocation(board, stream, state, event.getX(), event.getY());
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
                // EXITED at a clipped edge is not termination. The self-rescheduling frame loop
                // continues from the last screen coordinate until scrolling reaches its limit.
                return true;
            case DragEvent.ACTION_DROP:
                updateOverviewDragLocation(board, stream, state, event.getX(), event.getY());
                state.dragActive = false;
                boolean changed = moveOverviewStreamToInsertion(
                        stream, state.id, state.insertionIndex);
                state.dropHandled = true;
                if (changed) persistOverviewStreamOrder(stream);
                clearOverviewAutoScroll(state);
                removeOverviewPlaceholder(state);
                rebuildOverviewStreamBoard(board, stream, null);
                restoreOverviewStreamDragVisuals(stream);
                settleDroppedOverviewCard(state.source);
                if (changed) {
                    announceOverviewMove(state.source);
                }
                return true;
            case DragEvent.ACTION_DRAG_ENDED:
                state.dragActive = false;
                if (activeOverviewDragState == state) activeOverviewDragState = null;
                clearOverviewAutoScroll(state);
                removeOverviewPlaceholder(state);
                if (!state.dropHandled) {
                    rebuildOverviewStreamBoard(board, stream, null);
                    restoreOverviewStreamDragVisuals(stream);
                }
                return true;
            default:
                return true;
        }
    }

    void updateOverviewDragLocation(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            OverviewDragState state,
            float boardX,
            float boardY) {
        if (state == null || !state.dragActive || board == null) return;
        int[] boardLocation = new int[2];
        board.getLocationOnScreen(boardLocation);
        state.latestPointerScreenX = boardLocation[0] + boardX;
        state.latestPointerScreenY = boardLocation[1] + boardY;
        moveOverviewPlaceholder(board, stream, state, boardX, boardY);
        updateOverviewAutoScroll(board, stream, state);
    }

    private void moveOverviewPlaceholder(LinearLayout board, ArrayList<OverviewStreamSpec> stream,
            OverviewDragState state, float boardX, float boardY) {
        // Cards that were just re-added have no usable position until the next layout.
        if (board.isLayoutRequested()) return;
        int insertion = overviewInsertionIndexForPosition(
                board, stream, state.id, boardX, boardY);
        if (insertion == state.insertionIndex) return;
        state.insertionIndex = insertion;
        board.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        rebuildOverviewStreamBoard(board, stream, state);
    }

    /** Finds where a card rests inside the board, ignoring a slide that is still running. */
    private static boolean overviewBoardPosition(LinearLayout board, View view, int[] position) {
        int x = 0;
        int y = 0;
        View current = view;
        while (current != board) {
            x += current.getLeft();
            y += current.getTop();
            ViewParent parent = current.getParent();
            if (!(parent instanceof View)) return false;
            current = (View) parent;
        }
        position[0] = x;
        position[1] = y;
        return true;
    }

    int overviewInsertionIndexForPosition(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            String draggedId,
            float boardX,
            float boardY) {
        ArrayList<OverviewStreamSpec> remaining = new ArrayList<>();
        for (OverviewStreamSpec spec : stream) {
            if (!spec.id.equals(draggedId)) remaining.add(spec);
        }
        if (remaining.isEmpty()) return 0;

        int i = 0;
        while (i < remaining.size()) {
            OverviewStreamSpec first = remaining.get(i);
            ViewParent firstParent = first.view.getParent();
            int end = i + 1;
            if (first.tile && firstParent instanceof ViewGroup && firstParent != board) {
                while (end < remaining.size()) {
                    OverviewStreamSpec next = remaining.get(end);
                    if (!next.tile || next.view.getParent() != firstParent) break;
                    end++;
                }
            }

            int groupTop = Integer.MAX_VALUE;
            int groupBottom = Integer.MIN_VALUE;
            for (int j = i; j < end; j++) {
                int[] location = new int[2];
                View view = remaining.get(j).view;
                overviewBoardPosition(board, view, location);
                int top = location[1];
                groupTop = Math.min(groupTop, top);
                groupBottom = Math.max(groupBottom, top + Math.max(1, view.getHeight()));
            }
            if (boardY < groupTop) return i;
            if (boardY <= groupBottom) {
                if (first.tile) {
                    for (int j = i; j < end; j++) {
                        View view = remaining.get(j).view;
                        int[] location = new int[2];
                        overviewBoardPosition(board, view, location);
                        float left = location[0];
                        float midpoint = left + view.getWidth() / 2f;
                        if (boardX < midpoint) return j;
                    }
                    return end;
                }
                View view = first.view;
                int[] location = new int[2];
                overviewBoardPosition(board, view, location);
                float midpoint = location[1] + view.getHeight() / 2f;
                return boardY < midpoint ? i : end;
            }

            if (end < remaining.size()) {
                int[] nextLocation = new int[2];
                overviewBoardPosition(board, remaining.get(end).view, nextLocation);
                float nextTop = nextLocation[1];
                if (boardY < nextTop) return end;
            }
            i = end;
        }
        return remaining.size();
    }

    boolean moveOverviewStreamToInsertion(
            ArrayList<OverviewStreamSpec> stream, String draggedId, int insertionIndex) {
        int from = indexOfOverviewStream(stream, draggedId);
        if (from < 0) return false;
        OverviewStreamSpec moving = stream.remove(from);
        int insertion = Math.max(0, Math.min(insertionIndex, stream.size()));
        stream.add(insertion, moving);
        return insertion != from;
    }

    boolean moveOverviewStreamByOffset(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            String id,
            int offset) {
        int from = indexOfOverviewStream(stream, id);
        int to = from + offset;
        if (from < 0 || to < 0 || to >= stream.size()) return false;
        OverviewStreamSpec moving = stream.remove(from);
        stream.add(to, moving);
        persistOverviewStreamOrder(stream);
        rebuildOverviewStreamBoard(board, stream, null);
        announceOverviewMove(moving.view);
        return true;
    }

    private void announceOverviewMove(View card) {
        CharSequence label = card.getContentDescription();
        String moved = UiTranslations.text(this, "Moved");
        card.announceForAccessibility(label == null || label.length() == 0
                ? moved : moved + ": " + label);
    }

    void rebuildOverviewStreamBoard(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            OverviewDragState dragState) {
        if (board == null || stream == null) return;
        captureOverviewReflow(board, stream);
        for (OverviewStreamSpec spec : stream) {
            ViewParent parent = spec.view.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(spec.view);
        }
        if (dragState != null && dragState.placeholder != null) {
            ViewParent parent = dragState.placeholder.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(dragState.placeholder);
        }
        board.removeAllViews();

        ArrayList<View> views = new ArrayList<>();
        ArrayList<Boolean> tiles = new ArrayList<>();
        if (dragState == null || dragState.placeholder == null) {
            for (OverviewStreamSpec spec : stream) {
                views.add(spec.view);
                tiles.add(spec.tile);
            }
        } else {
            ArrayList<OverviewStreamSpec> remaining = new ArrayList<>();
            for (OverviewStreamSpec spec : stream) {
                if (!dragState.id.equals(spec.id)) remaining.add(spec);
            }
            int insertion = Math.max(0, Math.min(dragState.insertionIndex, remaining.size()));
            for (int i = 0; i <= remaining.size(); i++) {
                if (i == insertion) {
                    views.add(dragState.placeholder);
                    tiles.add(dragState.tile);
                }
                if (i < remaining.size()) {
                    views.add(remaining.get(i).view);
                    tiles.add(remaining.get(i).tile);
                }
            }
        }

        int columns = overviewTileColumnCount(board);
        int index = 0;
        boolean previousWasTileRow = false;
        while (index < views.size()) {
            if (!tiles.get(index)) {
                View view = views.get(index);
                ViewGroup.LayoutParams existing = view.getLayoutParams();
                LinearLayout.LayoutParams lp = existing instanceof LinearLayout.LayoutParams
                        ? new LinearLayout.LayoutParams((LinearLayout.LayoutParams) existing)
                        : new LinearLayout.LayoutParams(-1, -2);
                if (lp.width == 0) lp.width = -1;
                board.addView(view, lp);
                previousWasTileRow = false;
                index++;
                continue;
            }

            int runEnd = index;
            while (runEnd < views.size() && tiles.get(runEnd)) runEnd++;
            for (int rowStart = index; rowStart < runEnd; rowStart += columns) {
                LinearLayout row = new EqualHeightOverviewTileRow(this);
                int count = Math.min(columns, runEnd - rowStart);
                for (int column = 0; column < count; column++) {
                    int left = column == 0 ? 0 : dp(4);
                    int right = column == count - 1 ? 0 : dp(4);
                    addWeightedTile(row, views.get(rowStart + column), left, right);
                }
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                rowLp.topMargin = previousWasTileRow ? dp(8) : dp(12);
                board.addView(row, rowLp);
                previousWasTileRow = true;
            }
            index = runEnd;
        }
        board.requestLayout();
        board.invalidate();
    }

    /** Remembers where every visible card is now, so it can slide to its place in the next layout. */
    private void captureOverviewReflow(LinearLayout board, ArrayList<OverviewStreamSpec> stream) {
        // Still waiting for a layout: the first capture holds the last positions on screen.
        if (overviewReflowFrom != null && overviewReflowBoard == board) return;
        java.util.HashMap<View, float[]> from = new java.util.HashMap<>();
        if (animationsAllowed() && board.isShown() && board.getWidth() > 0
                && !board.isLayoutRequested()) {
            int[] position = new int[2];
            for (OverviewStreamSpec spec : stream) {
                View view = spec.view;
                if (view.getWidth() <= 0 || !overviewBoardPosition(board, view, position)) continue;
                from.put(view, new float[]{position[0] + view.getTranslationX(),
                        position[1] + view.getTranslationY()});
            }
        }
        if (overviewReflowAnimator != null) overviewReflowAnimator.cancel();
        if (from.isEmpty()) return;
        overviewReflowFrom = from;
        overviewReflowBoard = board;
        board.getViewTreeObserver().addOnPreDrawListener(
                new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (board.getViewTreeObserver().isAlive()) {
                    board.getViewTreeObserver().removeOnPreDrawListener(this);
                }
                if (overviewReflowFrom == from) {
                    overviewReflowFrom = null;
                    overviewReflowBoard = null;
                    slideOverviewCards(board, from);
                }
                return true;
            }
        });
    }

    private void slideOverviewCards(LinearLayout board, java.util.HashMap<View, float[]> from) {
        ArrayList<View> moving = new ArrayList<>();
        ArrayList<float[]> offsets = new ArrayList<>();
        int[] position = new int[2];
        for (java.util.Map.Entry<View, float[]> entry : from.entrySet()) {
            View view = entry.getKey();
            if (!overviewBoardPosition(board, view, position)) continue;
            float dx = entry.getValue()[0] - position[0];
            float dy = entry.getValue()[1] - position[1];
            if (Math.abs(dx) < 1f && Math.abs(dy) < 1f) continue;
            view.setTranslationX(dx);
            view.setTranslationY(dy);
            moving.add(view);
            offsets.add(new float[]{dx, dy});
        }
        if (moving.isEmpty()) return;
        ValueAnimator slide = ValueAnimator.ofFloat(1f, 0f);
        overviewReflowAnimator = slide;
        slide.setDuration(260L);
        slide.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        AnimationPace.paceAnimator(this, slide, board, animation -> {
            float left = (float) animation.getAnimatedValue();
            for (int i = 0; i < moving.size(); i++) {
                moving.get(i).setTranslationX(offsets.get(i)[0] * left);
                moving.get(i).setTranslationY(offsets.get(i)[1] * left);
            }
            if (tileWeatherOverlay != null) tileWeatherOverlay.invalidate();
        });
        slide.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (overviewReflowAnimator == slide) overviewReflowAnimator = null;
                for (View view : moving) {
                    view.setTranslationX(0f);
                    view.setTranslationY(0f);
                }
                if (tileWeatherOverlay != null) tileWeatherOverlay.markExposureDirty();
            }
        });
        slide.start();
    }

    private void settleDroppedOverviewCard(View card) {
        if (card == null || !animationsAllowed()) return;
        card.setAlpha(0.6f);
        card.setScaleX(0.97f);
        card.setScaleY(0.97f);
        ViewMotion.of(card).alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    View createOverviewPlaceholder(View source, boolean tile) {
        FrameLayout placeholder = new FrameLayout(this);
        placeholder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        placeholder.setClickable(false);
        placeholder.setFocusable(false);
        GradientDrawable ghost = new GradientDrawable();
        ghost.setColor(Color.argb(78,
                Color.red(cardColor), Color.green(cardColor), Color.blue(cardColor)));
        ghost.setCornerRadius(dp(tile ? 20 : 22));
        ghost.setStroke(dp(2), Color.argb(190,
                Color.red(ACCENT_BLUE), Color.green(ACCENT_BLUE), Color.blue(ACCENT_BLUE)));
        placeholder.setBackground(ghost);
        if (tile) {
            int sourceHeight = Math.max(source.getHeight(), source.getMeasuredHeight());
            placeholder.setMinimumHeight(Math.max(dp(OVERVIEW_TILE_MIN_HEIGHT_DP), sourceHeight));
        }
        if (!tile) {
            int height = Math.max(dp(48), Math.max(source.getHeight(), source.getMeasuredHeight()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, height);
            ViewGroup.LayoutParams sourceParams = source.getLayoutParams();
            if (sourceParams instanceof LinearLayout.LayoutParams) {
                lp = new LinearLayout.LayoutParams((LinearLayout.LayoutParams) sourceParams);
                lp.width = -1;
                lp.height = height;
            }
            placeholder.setLayoutParams(lp);
        }
        return placeholder;
    }

    void startOverviewPlaceholderAnimation(OverviewDragState state) {
        if (state == null || state.placeholder == null) return;
        ValueAnimator pulse = ValueAnimator.ofFloat(0.62f, 0.92f);
        pulse.setDuration(520L);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        AnimationPace.paceAnimator(this, pulse, state.placeholder, animation -> {
            if (state.placeholder != null) {
                state.placeholder.setAlpha((Float) animation.getAnimatedValue());
            }
        });
        if (state.placeholderAnimator != null) state.placeholderAnimator.cancel();
        state.placeholderAnimator = pulse;
        state.placeholder.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                // Moving the placeholder detaches it for a moment; only stop once it stays away.
                getWindow().getDecorView().post(() -> {
                    if (v.isAttachedToWindow()) return;
                    v.removeOnAttachStateChangeListener(this);
                    if (state.placeholderAnimator == pulse) {
                        pulse.cancel();
                        state.placeholderAnimator = null;
                    }
                });
            }
        });
        pulse.start();
    }

    void removeOverviewPlaceholder(OverviewDragState state) {
        if (state == null) return;
        if (activeOverviewDragState == state && !state.dragActive) {
            activeOverviewDragState = null;
        }
        if (state.placeholderAnimator != null) {
            state.placeholderAnimator.cancel();
            state.placeholderAnimator = null;
        }
        if (state.placeholder != null) {
            ViewParent parent = state.placeholder.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(state.placeholder);
            state.placeholder = null;
        }
    }

    void cancelActiveOverviewDrag() {
        OverviewDragState state = activeOverviewDragState;
        activeOverviewDragState = null;
        if (state == null) return;
        state.dragActive = false;
        clearOverviewAutoScroll(state);
        removeOverviewPlaceholder(state);
    }

    void restoreOverviewStreamDragVisuals(ArrayList<OverviewStreamSpec> stream) {
        if (stream == null) return;
        for (OverviewStreamSpec spec : stream) {
            ViewMotion.of(spec.view).cancel();
            spec.view.setAlpha(1f);
            spec.view.setScaleX(1f);
            spec.view.setScaleY(1f);
        }
    }

    void updateOverviewAutoScroll(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            OverviewDragState state) {
        if (state == null || !state.dragActive || board == null || !board.isAttachedToWindow()
                || Float.isNaN(state.latestPointerScreenY)) return;
        ScrollView viewport = overviewAutoScrollViewport(board);
        if (viewport == null) return;
        int direction = overviewAutoScrollDirection(viewport, state.latestPointerScreenY);
        if (direction == 0 || !overviewCanAutoScroll(viewport, direction)) return;
        if (state.autoScrollRunnable == null) {
            state.autoScrollRunnable = () -> runOverviewAutoScrollFrame(board, stream, state);
        }
        scheduleOverviewAutoScrollFrame(state, viewport);
    }

    void scheduleOverviewAutoScrollFrame(OverviewDragState state, ScrollView viewport) {
        if (state == null || viewport == null || state.autoScrollRunnable == null
                || state.autoScrollFrameScheduled || !state.dragActive) return;
        state.autoScrollViewport = viewport;
        state.autoScrollFrameScheduled = true;
        viewport.postOnAnimation(state.autoScrollRunnable);
    }

    void runOverviewAutoScrollFrame(
            LinearLayout board,
            ArrayList<OverviewStreamSpec> stream,
            OverviewDragState state) {
        if (state == null) return;
        state.autoScrollFrameScheduled = false;
        if (!state.dragActive || state.autoScrollRunnable == null || board == null
                || !board.isAttachedToWindow() || Float.isNaN(state.latestPointerScreenY)) return;

        ScrollView viewport = overviewAutoScrollViewport(board);
        if (viewport == null || !viewport.isAttachedToWindow()) return;
        state.autoScrollViewport = viewport;
        int direction = overviewAutoScrollDirection(viewport, state.latestPointerScreenY);
        if (direction == 0 || !overviewCanAutoScroll(viewport, direction)) return;

        float depth = overviewAutoScrollDepth(viewport, state.latestPointerScreenY, direction);
        // The speed is set for 60 Hz frames; scale it so faster displays do not scroll faster.
        long frameMs = android.os.SystemClock.uptimeMillis();
        long elapsed = frameMs - state.autoScrollFrameMs;
        state.autoScrollFrameMs = frameMs;
        float frames = elapsed <= 0L || elapsed > 100L ? 1f : elapsed * 60f / 1000f;
        int step = Math.max(1, Math.round(dp(18) * Math.max(0.18f, depth) * frames));
        int before = Math.max(0, viewport.getScrollY());
        int maxScrollY = overviewMaxScrollY(viewport);
        int target = Math.max(0, Math.min(maxScrollY, before + direction * step));
        if (target != before) {
            viewport.scrollTo(viewport.getScrollX(), target);
        } else if (viewport.canScrollVertically(direction)) {
            viewport.scrollBy(0, direction * step);
        }

        int after = Math.max(0, viewport.getScrollY());
        if (after != before) {
            int[] boardLocation = new int[2];
            board.getLocationOnScreen(boardLocation);
            float clippedY = overviewClippedPointerScreenY(viewport, state.latestPointerScreenY);
            if (!Float.isNaN(clippedY)) {
                float boardX = Float.isNaN(state.latestPointerScreenX)
                        ? board.getWidth() / 2f : state.latestPointerScreenX - boardLocation[0];
                float boardY = clippedY - boardLocation[1];
                moveOverviewPlaceholder(board, stream, state, boardX, boardY);
            }
        }

        ScrollView liveViewport = overviewAutoScrollViewport(board);
        if (state.dragActive && liveViewport != null) {
            int liveDirection = overviewAutoScrollDirection(
                    liveViewport, state.latestPointerScreenY);
            if (liveDirection != 0 && overviewCanAutoScroll(liveViewport, liveDirection)) {
                scheduleOverviewAutoScrollFrame(state, liveViewport);
            }
        }
    }

    ScrollView overviewAutoScrollViewport(LinearLayout board) {
        ViewParent parent = board == null ? null : board.getParent();
        while (parent instanceof View) {
            View candidate = (View) parent;
            if (candidate instanceof ScrollView && overviewViewportIsVisible(candidate)) {
                return (ScrollView) candidate;
            }
            parent = candidate.getParent();
        }
        if (mainScroll instanceof ScrollView && overviewViewportIsVisible(mainScroll)) {
            return (ScrollView) mainScroll;
        }
        return null;
    }

    boolean overviewViewportIsVisible(View viewport) {
        if (viewport == null || !viewport.isShown() || !viewport.isAttachedToWindow()) return false;
        Rect visible = new Rect();
        return viewport.getGlobalVisibleRect(visible) && visible.height() > 0;
    }

    boolean overviewCanAutoScroll(ScrollView viewport, int direction) {
        if (viewport == null || direction == 0) return false;
        int scrollY = Math.max(0, viewport.getScrollY());
        int maxScrollY = overviewMaxScrollY(viewport);
        boolean platformCanScroll = viewport.canScrollVertically(direction);
        if (direction < 0) return platformCanScroll || scrollY > 0;
        return platformCanScroll || scrollY < maxScrollY;
    }

    int overviewMaxScrollY(ScrollView viewport) {
        if (viewport == null || viewport.getChildCount() == 0) return 0;
        View child = viewport.getChildAt(0);
        int bottomMargin = 0;
        ViewGroup.LayoutParams params = child.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            bottomMargin = ((ViewGroup.MarginLayoutParams) params).bottomMargin;
        }
        int childBottom = Math.max(child.getBottom(),
                child.getTop() + Math.max(child.getHeight(), child.getMeasuredHeight()));
        int visibleBottom = Math.max(viewport.getPaddingTop(),
                viewport.getHeight() - viewport.getPaddingBottom());
        int laidOutRange = Math.max(0, childBottom + bottomMargin - visibleBottom);
        return Math.max(Math.max(0, viewport.getScrollY()), laidOutRange);
    }

    boolean overviewAutoScrollBoundsOnScreen(View viewport, Rect outBounds) {
        if (viewport == null || outBounds == null || !viewport.getGlobalVisibleRect(outBounds)
                || outBounds.height() <= 0) return false;
        int[] viewportLocation = new int[2];
        viewport.getLocationOnScreen(viewportLocation);
        int contentTop = viewportLocation[1] + viewport.getPaddingTop();
        int contentBottom = viewportLocation[1] + viewport.getHeight()
                - viewport.getPaddingBottom();
        outBounds.top = Math.max(outBounds.top, contentTop);
        outBounds.bottom = Math.min(outBounds.bottom, contentBottom);
        return outBounds.bottom > outBounds.top;
    }

    float overviewClippedPointerScreenY(View viewport, float pointerScreenY) {
        Rect bounds = new Rect();
        if (!overviewAutoScrollBoundsOnScreen(viewport, bounds) || Float.isNaN(pointerScreenY)) {
            return Float.NaN;
        }
        return Math.max(bounds.top, Math.min(pointerScreenY, bounds.bottom));
    }

    int overviewAutoScrollDirection(View viewport, float pointerScreenY) {
        if (Float.isNaN(pointerScreenY)) return 0;
        Rect bounds = new Rect();
        if (!overviewAutoScrollBoundsOnScreen(viewport, bounds)) return 0;
        float clippedY = Math.max(bounds.top, Math.min(pointerScreenY, bounds.bottom));
        int band = Math.min(dp(120), Math.max(1, bounds.height() / 2));
        float topDepth = Math.max(0f, Math.min(1f,
                (bounds.top + band - clippedY) / band));
        float bottomDepth = Math.max(0f, Math.min(1f,
                (clippedY - (bounds.bottom - band)) / band));
        if (topDepth <= 0f && bottomDepth <= 0f) return 0;
        return topDepth >= bottomDepth ? -1 : 1;
    }

    float overviewAutoScrollDepth(View viewport, float pointerScreenY, int direction) {
        if (Float.isNaN(pointerScreenY)) return 0f;
        Rect bounds = new Rect();
        if (!overviewAutoScrollBoundsOnScreen(viewport, bounds)) return 0f;
        float clippedY = Math.max(bounds.top, Math.min(pointerScreenY, bounds.bottom));
        int band = Math.min(dp(120), Math.max(1, bounds.height() / 2));
        float depth = direction < 0
                ? (bounds.top + band - clippedY) / band
                : (clippedY - (bounds.bottom - band)) / band;
        return Math.max(0f, Math.min(1f, depth));
    }

    void clearOverviewAutoScroll(OverviewDragState state) {
        if (state == null) return;
        if (state.autoScrollViewport != null && state.autoScrollRunnable != null) {
            state.autoScrollViewport.removeCallbacks(state.autoScrollRunnable);
        }
        state.autoScrollFrameScheduled = false;
        state.autoScrollRunnable = null;
        state.autoScrollViewport = null;
        state.latestPointerScreenX = Float.NaN;
        state.latestPointerScreenY = Float.NaN;
    }

    OverviewStreamSpec findOverviewStreamSpec(ArrayList<OverviewStreamSpec> stream, String id) {
        if (stream == null || id == null) return null;
        for (OverviewStreamSpec spec : stream) {
            if (id.equals(spec.id)) return spec;
        }
        return null;
    }

    int indexOfOverviewStream(ArrayList<OverviewStreamSpec> stream, String id) {
        if (stream == null || id == null) return -1;
        for (int i = 0; i < stream.size(); i++) {
            if (id.equals(stream.get(i).id)) return i;
        }
        return -1;
    }

    int overviewBlockViewId(String id) {
        if ("hero".equals(id)) return OVERVIEW_ID_HERO;
        if ("alerts".equals(id)) return OVERVIEW_ID_ALERTS;
        if ("hourly".equals(id)) return OVERVIEW_ID_HOURLY;
        if ("details".equals(id)) return OVERVIEW_ID_DETAILS;
        if ("solar".equals(id)) return OVERVIEW_ID_SOLAR;
        if ("moon".equals(id)) return OVERVIEW_ID_MOON;
        if ("attribution".equals(id)) return OVERVIEW_ID_ATTRIBUTION;
        int hash = id == null ? 1 : id.hashCode();
        return 0x6f720000 | (hash & 0xffff);
    }

    String overviewBlockLabel(String id) {
        if ("hero".equals(id)) return "Current weather";
        if ("alerts".equals(id)) return "Severe weather alert";
        if ("hourly".equals(id)) return "Hourly forecast";
        if ("daily".equals(id)) return "Multi-day forecast";
        if ("precipitation".equals(id)) return "Precipitation";
        if ("details".equals(id)) return "Weather information";
        if ("solar".equals(id)) return "Next solar event";
        if ("moon".equals(id)) return "Moon";
        if ("attribution".equals(id)) return "Attribution";
        return "Overview section";
    }

    void render(JSONObject current, JSONObject hourly, JSONObject daily, String responseUnit) {
        activeTemperatureUnit = WeatherPreferences.normalizeTemperatureUnit(responseUnit);
        lastCurrentWeather = current;
        lastHourlyWeather = hourly;
        lastDailyWeather = daily;
        progress.setVisibility(View.GONE);
        status.setText(dataAgeLabel(current));

        displayedDaytime = safeBoolean(current, "isDaytime", true);
        SceneSpec currentScene = BlurTier.demoScene(SceneSpec.fromWeather(current, displayedDaytime));
        forecastPreview.setCurrentScene(currentScene);
        if (skyLayout != null) skyLayout.setScene(currentScene);
        if (headerGlass != null) headerGlass.setScene(currentScene, animationsAllowed());
        if (bottomGlass != null) bottomGlass.setScene(currentScene, animationsAllowed());
        applyScenePalette(currentScene.paletteScene());
        displayedScene = settingsSceneKey(current, displayedDaytime);
        persistSettingsSceneSnapshot();

        ZoneId zone = responseZone(current, hourly, daily);
        JSONArray days = daily == null ? null : daily.optJSONArray("forecastDays");
        displayedForecastDate = LocalDate.now(zone);
        SavedForecast.prunePastDays(days, zone, displayedForecastDate);
        JSONObject today = SavedForecast.dayForDate(days, zone, displayedForecastDate);
        JSONObject currentTempObj = current == null ? null : current.optJSONObject("temperature");
        Double snapshotTempC = numberValue(currentTempObj, "degrees");
        if (snapshotTempC == null) snapshotTempC = numberValue(currentTempObj, "value");
        if (displayedForecastMatchesSelection()) {
            CityManagerActivity.updateSelectedLocationSnapshot(
                    this,
                    snapshotTempC == null ? Double.NaN : snapshotTempC,
                    description(current));
            persistWidgetSnapshot(current, today, hourly, zone);
        }

        renderCurrentMode();
        if (headerGlass != null) headerGlass.requestBlurRefresh();
        if (bottomGlass != null) bottomGlass.requestBlurRefresh();
    }

    void addHero(JSONObject current, JSONObject today) {
        String condition = UiTranslations.text(this, description(current));
        Integer temp = degreesOrNull(current == null ? null : current.optJSONObject("temperature"));
        Integer min = degreesOrNull(today == null ? null : today.optJSONObject("minTemperature"));
        Integer max = degreesOrNull(today == null ? null : today.optJSONObject("maxTemperature"));

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(dp(4), dp(18), dp(4), dp(62));

        heroCurrentTempText = temp == null ? "—°" : temp + "°";
        heroCurrentTempDescription = temp == null
                ? UiTranslations.text(this, "Temperature unavailable")
                : temp + temperatureUnitSymbol();
        TextView temperature = text(heroCurrentTempText, 100, false, WHITE);
        temperature.setContentDescription(heroCurrentTempDescription);
        temperature.setGravity(Gravity.CENTER);
        temperature.setIncludeFontPadding(false);
        temperature.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        temperature.setLetterSpacing(-0.025f);
        hero.addView(temperature);

        String range = (min == null || max == null) ? "" : "  " + min + "° / " + max + "°";
        heroCurrentSubtitleText = condition + range;
        TextView subtitle = text(heroCurrentSubtitleText, 18, false, WHITE);
        StringBuilder heroSummaryDescription = new StringBuilder(condition);
        if (min != null) {
            heroSummaryDescription.append(", ").append(min).append(temperatureUnitSymbol());
        }
        if (max != null) {
            heroSummaryDescription.append(" / ").append(max).append(temperatureUnitSymbol());
        }
        heroCurrentSubtitleDescription = heroSummaryDescription.toString();
        subtitle.setContentDescription(heroCurrentSubtitleDescription);
        subtitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setMaxLines(3);
        subtitle.setLineSpacing(0, 1.06f);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(-1, -2);
        subtitleLp.topMargin = dp(8);
        hero.addView(subtitle, subtitleLp);

        heroContainer = hero;
        heroTemperatureView = temperature;
        heroSubtitleView = subtitle;

        pageContent().addView(hero);
    }

    private final android.os.Handler alertHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private long nextAlertExpiry = Long.MAX_VALUE;
    private final Runnable alertExpiryRefresh = () -> {
        if (!isFinishing() && !isDestroyed()) rerenderOverviewPreservingScroll();
    };

    void refreshExpiredAlerts() {
        if (nextAlertExpiry <= System.currentTimeMillis()) alertExpiryRefresh.run();
    }

    void cancelAlertExpiryRefresh() {
        alertHandler.removeCallbacks(alertExpiryRefresh);
        nextAlertExpiry = Long.MAX_VALUE;
    }

    void addWeatherAlertsCard() {
        cancelAlertExpiryRefresh();
        if (!severeAlertsEnabled() || !OpenMeteoConfig.provider(this).equals(severeAlertsProvider)) return;
        OptionalDataState state;
        synchronized (optionalDataLock) {
            state = severeAlertsState;
        }
        String language = Locale.getDefault().toLanguageTag();
        if (state == null || !state.matches(
                weatherRequestGeneration, latitude, longitude, language)
                || state.loading || !state.available || state.details == null) return;
        long now = System.currentTimeMillis();
        JSONArray alerts = WeatherAlerts.active(state.details.optJSONArray("weatherAlerts"), now);
        if (alerts.length() == 0) return;
        nextAlertExpiry = WeatherAlerts.nextExpiryMillis(alerts, now);
        if (nextAlertExpiry != Long.MAX_VALUE) {
            alertHandler.postDelayed(alertExpiryRefresh, nextAlertExpiry - now);
        }
        JSONObject alert = alerts.optJSONObject(0);
        if (alert == null) return;

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(15), dp(18), dp(15));
        TextView eyebrow = text("OFFICIAL WEATHER ALERT", 11, true, Color.rgb(255, 220, 150));
        body.addView(eyebrow);
        String titleValue = alertTitle(alert);
        if (titleValue.isEmpty()) titleValue = prettyEnum(alert.optString("eventType", "Weather alert"));
        TextView title = text(titleValue, 19, true, WHITE);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(4);
        body.addView(title, titleLp);
        String severity = prettyEnum(alert.optString("severity", ""));
        String area = alert.optString("areaName", "").trim();
        String summary = firstNonEmpty(severity, area);
        if (!severity.isEmpty() && !area.isEmpty()) summary = severity + " · " + area;
        if (alerts.length() > 1) summary += (summary.isEmpty() ? "" : " · ") + String.format(Locale.getDefault(),
                UiTranslations.text(this, "%d active alerts"), alerts.length());
        TextView subtitle = text(summary, 12, false, SOFT_WHITE);
        subtitle.setMaxLines(3);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(-1, -2);
        subtitleLp.topMargin = dp(5);
        if (!summary.isEmpty()) body.addView(subtitle, subtitleLp);
        JSONObject source = alert.optJSONObject("dataSource");
        String sourceName = source == null ? "" : source.optString("name", "").trim();
        String sourceUrl = source == null ? "" : source.optString("authorityUri", "").trim();
        if (!sourceName.isEmpty()) {
            TextView sourceLink = text(String.format(Locale.getDefault(),
                    UiTranslations.text(this, "Source: %s"), sourceName)
                    + (sourceUrl.isEmpty() ? "" : " ↗"),
                    11, true, ACCENT_BLUE);
            sourceLink.setPadding(0, dp(7), 0, 0);
            if (!sourceUrl.isEmpty()) {
                sourceLink.setClickable(true);
                sourceLink.setFocusable(true);
                sourceLink.setOnClickListener(v -> openExternalUrl(sourceUrl));
                sourceLink.setContentDescription(String.format(Locale.getDefault(),
                        UiTranslations.text(this, "Open alert source %s"), sourceName));
            }
            body.addView(sourceLink);
        }
        body.setClickable(true);
        body.setFocusable(true);
        body.setContentDescription(titleValue + ", " + summary + ". "
                + UiTranslations.text(this, "Tap for official details."));
        body.setOnClickListener(v -> showWeatherAlertsDialog(alerts));
        View alertCard = card(body, dp(24));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        pageContent().addView(alertCard, lp);
    }

    void showWeatherAlertsDialog(JSONArray items) {
        JSONArray alerts = WeatherAlerts.active(items, System.currentTimeMillis());
        if (alerts.length() == 0) return;
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        ScrollView scroller = new ScrollView(this);
        scroller.setVerticalScrollBarEnabled(false);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(20), dp(20), dp(18));
        panel.setBackground(roundedBg(Color.rgb(15, 48, 81), dp(24)));
        scroller.addView(panel, new ScrollView.LayoutParams(-1, -2));
        panel.addView(text("Official weather alerts", 23, true, WHITE));
        TextView intro = text(String.format(Locale.getDefault(), UiTranslations.text(this,
                "Warnings for %s. Follow the issuing authority's instructions."), forecastLocationName()),
                12, false, SOFT_WHITE);
        intro.setPadding(0, dp(5), 0, dp(8));
        panel.addView(intro);
        for (int i = 0; i < alerts.length(); i++) {
            JSONObject alert = alerts.optJSONObject(i);
            if (alert == null) continue;
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(dp(14), dp(13), dp(14), dp(13));
            block.setBackground(roundedBg(Color.argb(42, 255, 255, 255), dp(16)));
            String heading = alertTitle(alert);
            if (heading.isEmpty()) heading = prettyEnum(alert.optString("eventType", "Weather alert"));
            block.addView(text(heading, 17, true, WHITE));
            String meta = prettyEnum(alert.optString("severity", ""));
            String certainty = prettyEnum(alert.optString("certainty", ""));
            String urgency = prettyEnum(alert.optString("urgency", ""));
            if (!certainty.isEmpty()) meta += (meta.isEmpty() ? "" : " · ") + certainty;
            if (!urgency.isEmpty()) meta += (meta.isEmpty() ? "" : " · ") + urgency;
            String area = alert.optString("areaName", "").trim();
            if (!area.isEmpty()) meta += (meta.isEmpty() ? "" : "\n") + area;
            String expiry = formatAlertTime(alert.optString("expirationTime", ""));
            if (!expiry.isEmpty()) meta += (meta.isEmpty() ? "" : "\n")
                    + String.format(Locale.getDefault(), UiTranslations.text(this, "Until %s"), expiry);
            TextView metaView = text(meta, 12, false, Color.rgb(255, 220, 150));
            metaView.setPadding(0, dp(4), 0, 0);
            block.addView(metaView);
            String description = alert.optString("description", "").trim();
            if (!description.isEmpty()) {
                TextView descriptionView = text(description, 13, false, SOFT_WHITE);
                descriptionView.setPadding(0, dp(9), 0, 0);
                block.addView(descriptionView);
            }
            JSONArray instructions = alert.optJSONArray("instruction");
            if (instructions != null) {
                for (int j = 0; j < instructions.length(); j++) {
                    String instruction = instructions.optString(j, "").trim();
                    if (!instruction.isEmpty()) {
                        TextView item = text("• " + instruction, 13, false, WHITE);
                        item.setPadding(0, dp(8), 0, 0);
                        block.addView(item);
                    }
                }
            }
            JSONArray safety = alert.optJSONArray("safetyRecommendations");
            if (safety != null) {
                for (int j = 0; j < safety.length(); j++) {
                    JSONObject recommendation = safety.optJSONObject(j);
                    if (recommendation == null) continue;
                    String directive = recommendation.optString("directive", "").trim();
                    String subtext = recommendation.optString("subtext", "").trim();
                    String combined = directive + (subtext.isEmpty() ? "" : "\n" + subtext);
                    if (!combined.trim().isEmpty()) {
                        TextView item = text("• " + combined, 13, false, WHITE);
                        item.setPadding(0, dp(8), 0, 0);
                        block.addView(item);
                    }
                }
            }
            JSONObject source = alert.optJSONObject("dataSource");
            String sourceName = source == null ? "" : source.optString("name", "").trim();
            String sourceUrl = source == null ? "" : source.optString("authorityUri", "").trim();
            if (!sourceName.isEmpty()) {
                Button sourceButton = button(String.format(Locale.getDefault(),
                        UiTranslations.text(this, "Source: %s"), sourceName)
                        + (sourceUrl.isEmpty() ? "" : " ↗"));
                sourceButton.setEnabled(!sourceUrl.isEmpty());
                if (!sourceUrl.isEmpty()) sourceButton.setOnClickListener(v -> openExternalUrl(sourceUrl));
                LinearLayout.LayoutParams sourceLp = new LinearLayout.LayoutParams(-1, dp(44));
                sourceLp.topMargin = dp(10);
                block.addView(sourceButton, sourceLp);
            }
            LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(-1, -2);
            blockLp.topMargin = dp(10);
            panel.addView(block, blockLp);
            Long expiresAt = WeatherAlerts.expirationMillis(alert);
            if (expiresAt != null) {
                alertHandler.postAtTime(() -> {
                    block.setVisibility(View.GONE);
                    if (WeatherAlerts.active(alerts, System.currentTimeMillis()).length() == 0) dialog.dismiss();
                }, dialog, android.os.SystemClock.uptimeMillis() + Math.max(0L, expiresAt - System.currentTimeMillis()));
            }
        }
        dialog.setOnDismissListener(ignored -> alertHandler.removeCallbacksAndMessages(dialog));
        Button close = button("Close");
        close.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(-1, dp(46));
        closeLp.topMargin = dp(12);
        panel.addView(close, closeLp);
        dialog.setContentView(scroller);
        ActivityChrome.trackDialog(this, dialog);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.dimAmount = 0.76f;
            window.setAttributes(attributes);
            window.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - dp(30), dp(460)),
                    Math.min(getResources().getDisplayMetrics().heightPixels - dp(70), dp(720)));
        }
    }

    String formatAlertTime(String value) {
        Instant instant = parseInstant(value);
        if (instant == null) return "";
        try {
            ZoneId zone = responseZone(lastCurrentWeather, lastHourlyWeather, lastDailyWeather);
            return AppLocaleManager.capitalize(
                    WeatherTimeFormat.dated(this, instant, zone, "EEE d MMM,"),
                    AppLocaleManager.activeLocale(this));
        } catch (Exception ignored) {
            return value;
        }
    }

    void addHourlyCard(JSONObject hourly, ZoneId zone) {
        JSONArray hours = hourly == null ? null : hourly.optJSONArray("forecastHours");
        String diagnostic = hourlyDiagnostic(hourly);

        LinearLayout cardBody = new LinearLayout(this);
        cardBody.setOrientation(LinearLayout.VERTICAL);

        GestureHorizontalScrollView scroller = new GestureHorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroller.setFillViewport(true);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(5), dp(12), dp(5), dp(12));

        if (hours != null && hours.length() > 0) {
            for (int i = 0; i < Math.min(TOP_HOURLY_STRIP_HOURS, hours.length()); i++) {
                JSONObject hour = hours.optJSONObject(i);
                if (hour == null) continue;

                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(5), dp(4), dp(5), dp(4));

                TextView when = text(i == 0 ? "Now" : hourLabel(hour, zone), 13, false, SOFT_WHITE);
                when.setGravity(Gravity.CENTER);
                cell.addView(when, new LinearLayout.LayoutParams(-1, dp(24)));

                WeatherGlyphView icon = new WeatherGlyphView(
                        this, SceneSpec.glyphCondition(hour), safeBoolean(hour, "isDaytime", true));
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(42), dp(42));
                iconLp.topMargin = dp(5);
                cell.addView(icon, iconLp);

                Integer temperature = degreesOrNull(hour.optJSONObject("temperature"));
                TextView t = text(temperature == null ? "—°" : temperature + "°", 19, true, WHITE);
                t.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-1, -2);
                tLp.topMargin = dp(4);
                cell.addView(t, tLp);

                int p = probability(hour);
                TextView precip = text(p > 0 ? p + "%" : " ", 11, false, ACCENT_BLUE);
                precip.setGravity(Gravity.CENTER);
                cell.addView(precip);
                StringBuilder hourlyDescription = new StringBuilder(
                        i == 0 ? UiTranslations.text(this, "Now") : hourLabel(hour, zone));
                if (temperature != null) {
                    hourlyDescription.append(", ").append(temperature)
                            .append(temperatureUnitSymbol());
                }
                if (p > 0) hourlyDescription.append(", ")
                        .append(UiTranslations.text(this, "Precipitation")).append(' ').append(p).append('%');
                configureHourPreviewCell(
                        cell,
                        hour,
                        zone,
                        i == 0,
                        hourlyDescription.toString());

                row.addView(cell, new LinearLayout.LayoutParams(dp(74), -2));
            }
        } else {
            LinearLayout fallback = new LinearLayout(this);
            fallback.setOrientation(LinearLayout.HORIZONTAL);
            fallback.setGravity(Gravity.CENTER_VERTICAL);
            fallback.setPadding(dp(12), dp(8), dp(8), dp(8));

            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView empty = text("Hourly unavailable", 15, false, SOFT_WHITE);
            labels.addView(empty);
            String reason = diagnostic.isEmpty()
                    ? "No forecastHours array returned"
                    : diagnostic;
            TextView detail = text(reason, 10, false, FAINT_WHITE);
            detail.setMaxLines(3);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            detail.setPadding(0, dp(2), dp(8), 0);
            labels.addView(detail);
            fallback.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));

            Button retry = button("Retry");
            retry.setContentDescription(retry.getText() + ", "
                    + UiTranslations.text(this, "Hourly forecast"));
            retry.setOnClickListener(v -> retryHourlyPageOne());
            fallback.addView(retry, new LinearLayout.LayoutParams(dp(78), dp(44)));

            int fallbackWidth = Math.max(
                    dp(292), getResources().getDisplayMetrics().widthPixels - dp(58));
            row.addView(fallback, new LinearLayout.LayoutParams(fallbackWidth, -2));
        }

        scroller.addView(row);
        cardBody.addView(scroller, new LinearLayout.LayoutParams(-1, -2));

        if (hours != null && hours.length() > 0
                && hourly != null
                && hourly.optBoolean(HOURLY_LOAD_ERROR, false)
                && !diagnostic.isEmpty()) {
            TextView partial = text(String.format(Locale.getDefault(),
                    UiTranslations.text(this, "Hourly data is partial · %s"), diagnostic),
                    10, false, FAINT_WHITE);
            partial.setPadding(dp(14), 0, dp(14), dp(10));
            partial.setMaxLines(3);
            partial.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cardBody.addView(partial);
        }

        LinearLayout.LayoutParams cardLp = defaultCardParams();
        cardLp.topMargin = dp(8);
        View card = card(cardBody, dp(24));
        card.setLayoutParams(cardLp);
        pageContent().addView(card);
    }

    static String hourlyDiagnostic(JSONObject hourly) {
        if (hourly == null) return "";
        return boundedDiagnostic(hourly.optString(HOURLY_DIAGNOSTIC, ""));
    }

    void renderDailyContent() {
        ZoneId zone = responseZone(lastCurrentWeather, lastHourlyWeather, lastDailyWeather);
        JSONArray days = lastDailyWeather == null ? null : lastDailyWeather.optJSONArray("forecastDays");
        addMultiDayCard(days, lastHourlyWeather, zone);
        addAttribution(false);
    }

    void addMultiDayCard(JSONArray days, JSONObject hourly, ZoneId zone) {
        JSONArray hours = hourly == null ? null : hourly.optJSONArray("forecastHours");
        TextView title = text("Multi-day forecast", 26, false, WHITE);
        title.setPadding(dp(2), dp(17), dp(2), dp(15));
        pageContent().addView(title);
        FrameLayout segmented = new FrameLayout(this);
        segmented.setPadding(dp(4), dp(4), dp(4), dp(4));
        segmented.setBackground(newGlassDrawable(dp(25), true));
        registerWeatherSurfaceTile(segmented, dp(25));

        View modeIndicator = new View(this);
        modeIndicator.setBackground(roundedBg(Color.argb(66, 255, 255, 255), dp(19)));
        modeIndicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        segmented.addView(modeIndicator,
                new FrameLayout.LayoutParams(0, dp(48), Gravity.LEFT | Gravity.CENTER_VERTICAL));

        LinearLayout buttonRow = new LinearLayout(this);
        TextView lineButton = dailyModeButton("Line", "Line forecast");
        TextView listButton = dailyModeButton("List", "List forecast");
        buttonRow.addView(lineButton, new LinearLayout.LayoutParams(0, dp(48), 1f));
        buttonRow.addView(listButton, new LinearLayout.LayoutParams(0, dp(48), 1f));
        segmented.addView(buttonRow, new FrameLayout.LayoutParams(-1, dp(48)));
        pageContent().addView(segmented, new LinearLayout.LayoutParams(-1, dp(56)));

        LinearLayout linePanel = new LinearLayout(this);
        linePanel.setOrientation(LinearLayout.VERTICAL);
        linePanel.setPadding(dp(12), dp(12), dp(12), dp(12));
        linePanel.setBackground(newGlassDrawable(dp(26), false));
        registerWeatherSurfaceTile(linePanel, dp(26));
        DayDetailCoordinator details = new DayDetailCoordinator(days, hours, zone);
        dailyDetails = details;
        int count = days == null ? 0 : Math.min(ForecastChartView.MAX_FORECAST_DAYS, days.length());
        int columns = count + (details.showYesterday ? 1 : 0);
        int width = Math.max(getResources().getDisplayMetrics().widthPixels - dp(60),
                dp(82) * Math.max(1, columns));

        int height = dp(316);
        ForecastChartView chart = new ForecastChartView(this, days, zone,
                details.showYesterday ? yesterdayLabel() : null, details.yesterdayDateLabel,
                width, height, details::openDay);
        chart.setUseInches(isPrecipitationInches());
        details.lineChart = chart;
        forecastPreview.registerChart(chart);

        GestureHorizontalScrollView chartScroller = new GestureHorizontalScrollView(this);
        chartScroller.setHorizontalScrollBarEnabled(false);
        chartScroller.setFillViewport(true);
        chartScroller.setContentDescription(UiTranslations.text(this, "Line forecast"));
        chartScroller.addView(chart, new FrameLayout.LayoutParams(width, height));
        linePanel.addView(chartScroller, new LinearLayout.LayoutParams(-1, height));
        LinearLayout list = buildTenDayList(days, zone, details);
        FrameLayout modes = new FrameLayout(this);
        modes.addView(linePanel, new FrameLayout.LayoutParams(-1, -2));
        modes.addView(list, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams modesLp = new LinearLayout.LayoutParams(-1, -2);
        modesLp.topMargin = dp(12);
        pageContent().addView(modes, modesLp);
        String savedMode = normalizeDailyMode(getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getString(PREF_DAILY_MODE, "list"));
        applyDailyMode(lineButton, listButton, modeIndicator, linePanel, list, chart,
                savedMode, false);
        buttonRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            View selected = lineButton.isSelected() ? lineButton : listButton;
            ViewGroup.LayoutParams params = modeIndicator.getLayoutParams();
            if (params.width != selected.getWidth()) {
                params.width = selected.getWidth();
                modeIndicator.setLayoutParams(params);
            }
            ViewMotion.of(modeIndicator).cancel();
            modeIndicator.setTranslationX(selected.getLeft());
        });
        if (isDailyForecastVisible()) details.loadVisibleHistory();
        if (isDailyForecastVisible()) details.restoreOpenDay();
        View.OnClickListener selectMode = v -> {
            if (v.isSelected()) return;
            String nextMode = v == lineButton ? "line" : "list";
            getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                    .putString(PREF_DAILY_MODE, nextMode).apply();
            applyDailyMode(lineButton, listButton, modeIndicator, linePanel, list, chart,
                    nextMode, animationsAllowed());
            modes.requestLayout();
            if (forecastPageHost != null) forecastPageHost.requestLayout();
        };
        lineButton.setOnClickListener(selectMode);
        listButton.setOnClickListener(selectMode);
    }

    private static String normalizeDailyMode(String mode) {
        if ("line".equals(mode) || "combined".equals(mode)) return "line";
        return "list";
    }

    private boolean isDailyForecastVisible() {
        return dailyPageContent != null && this instanceof MainActivity
                && ((MainActivity) this).activeForecastPageContent() == dailyPageContent;
    }

    private boolean shouldShowYesterday() {
        boolean openMeteo = lastCurrentWeather == null ? OpenMeteoConfig.isOpenMeteo(this)
                : lastCurrentWeather.has("_openMeteo");
        boolean openWeather = lastCurrentWeather == null ? OpenMeteoConfig.isOpenWeather(this)
                : lastCurrentWeather.has(OpenWeatherClient.META_KEY);
        return !openMeteo && !openWeather && weatherPreferences.showYesterday();
    }

    void updateDailyHistory() {
        if (dailyDetails == null) return;
        if (dailyDetails.showYesterday != shouldShowYesterday()) {
            rerenderDailyPage();
        } else if (isDailyForecastVisible()) {
            dailyDetails.loadVisibleHistory();
            dailyDetails.refreshExpandedDay();
        }
    }

    TextView dailyModeButton(String label, String accessibilityLabel) {
        TextView button = text(label, 12, true, WHITE);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        button.setMinWidth(0);
        button.setMinHeight(dp(42));
        button.setMaxLines(1);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setPadding(dp(6), 0, dp(6), 0);
        button.setContentDescription(UiTranslations.text(this, accessibilityLabel));
        return button;
    }

    private void applyDailyMode(
            TextView lineButton,
            TextView listButton,
            View indicator,
            View linePanel,
            View list,
            ForecastChartView chart,
            String mode,
            boolean animate) {
        boolean line = "line".equals(mode);
        updateForecastModeButton(lineButton, line, "Line forecast");
        updateForecastModeButton(listButton, !line, "List forecast");

        View incoming = line ? linePanel : list;
        View outgoing = line ? list : linePanel;
        boolean changed = incoming.getVisibility() != View.VISIBLE;
        ViewMotion.of(outgoing).cancel();
        ViewMotion.of(incoming).cancel();
        outgoing.setVisibility(View.GONE);
        incoming.setVisibility(View.VISIBLE);
        if (tileWeatherOverlay != null) tileWeatherOverlay.markExposureDirty();

        View selected = line ? lineButton : listButton;
        ViewGroup.LayoutParams params = indicator.getLayoutParams();
        if (selected.getWidth() > 0 && params.width != selected.getWidth()) {
            params.width = selected.getWidth();
            indicator.setLayoutParams(params);
        }
        float targetX = selected.getLeft();
        ViewMotion.of(indicator).cancel();
        if (animate) {
            ViewMotion.of(indicator)
                    .translationX(targetX)
                    .setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
            if (changed) {
                // Come in from the side of the tapped button, following the indicator.
                incoming.setAlpha(0f);
                incoming.setTranslationX(line ? -dp(28) : dp(28));
            }
            incoming.setTranslationY(0f);
            ViewMotion.of(incoming)
                    .alpha(1f)
                    .translationX(0f)
                    .setUpdateListener(animation -> {
                        if (tileWeatherOverlay != null && tileWeatherOverlay.needsPageScrollSync()) {
                            tileWeatherOverlay.invalidate();
                        }
                    })
                    .setDuration(200L)
                    .setInterpolator(new DecelerateInterpolator(1.5f))
                    .start();
        } else {
            indicator.setTranslationX(targetX);
            incoming.setAlpha(1f);
            incoming.setTranslationX(0f);
            incoming.setTranslationY(0f);
        }
        chart.playRevealAnimation(line && animate);
    }

    void updateDailyModeButton(TextView button, boolean selected, String label) {
        button.setSelected(selected);
        button.setAlpha(selected ? 1f : 0.72f);
        button.setTextColor(selected ? WHITE : Color.argb(210, 255, 255, 255));
        button.setBackground(null);
        String state = getString(selected ? R.string.settings_selected : R.string.settings_not_selected);
        button.setContentDescription(UiTranslations.text(this, label) + ", " + state);
        if (Build.VERSION.SDK_INT >= 30) button.setStateDescription(state);
    }

    LinearLayout buildTenDayList(
            JSONArray days,
            ZoneId zone,
            DayDetailCoordinator details) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(3), 0, dp(3));
        if (details.showYesterday) {
            addDailyListItem(list, null, YESTERDAY_INDEX, zone, details);
        }

        if (days == null || days.length() == 0) {
            TextView empty = text("Daily forecast unavailable", 14, false, SOFT_WHITE);
            empty.setPadding(dp(4), dp(18), dp(4), dp(18));
            list.addView(empty);
            return list;
        }

        int count = Math.min(ForecastChartView.MAX_FORECAST_DAYS, days.length());
        for (int i = 0; i < count; i++) {
            JSONObject day = days.optJSONObject(i);
            if (day != null) addDailyListItem(list, day, i, zone, details);
        }
        return list;
    }

    private void addDailyListItem(LinearLayout list, JSONObject day, int dayIndex,
            ZoneId zone, DayDetailCoordinator details) {
        boolean yesterday = dayIndex == YESTERDAY_INDEX;
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setBackground(newGlassDrawable(dp(25), false));
        registerWeatherSurfaceTile(item, dp(25));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(76));
        row.setPadding(dp(19), dp(14), dp(17), dp(14));
        row.setFocusable(true);
        row.setBackground(previewTargetBackground(dp(25)));

        boolean isToday = !yesterday && LocalDate.now(zone).equals(displayDate(day, zone));
        String dayText = yesterday ? yesterdayLabel()
                : isToday ? "Today" : capitalizedDayLabel(day, zone);
        TextView label = text(dayText, 17, isToday, WHITE);
        TextView date = text(yesterday ? details.yesterdayDateLabel : dayDateLabel(day, zone),
                12, false, SOFT_WHITE);
        LinearLayout dayLabels = new LinearLayout(this);
        dayLabels.setOrientation(LinearLayout.VERTICAL);
        dayLabels.addView(label);
        dayLabels.addView(date);
        row.addView(dayLabels, new LinearLayout.LayoutParams(0, -2, 1));

        DayGlyphSpec glyphSpec = yesterday ? null : resolveDayGlyph(day);
        View glyph = yesterday ? new FrameLayout(this)
                : new WeatherGlyphView(this,
                        SceneSpec.glyphCondition(glyphSpec == null ? null : glyphSpec.weather),
                        glyphSpec == null || glyphSpec.daytime);
        row.addView(glyph, new LinearLayout.LayoutParams(dp(34), dp(34)));

        int probability = dayProbability(day);
        TextView rain = text(probability >= 0 ? probability + "%" : "—", 12, false, ACCENT_BLUE);
        rain.setGravity(Gravity.END);
        row.addView(rain, new LinearLayout.LayoutParams(dp(48), -2));

        Integer high = degreesOrNull(day == null ? null : day.optJSONObject("maxTemperature"));
        Integer low = degreesOrNull(day == null ? null : day.optJSONObject("minTemperature"));
        TextView temperatures = text(dayTemperatureRange(high, low), 16, true, WHITE);
        temperatures.setGravity(Gravity.END);
        row.addView(temperatures, new LinearLayout.LayoutParams(dp(88), -2));

        ForecastDisclosureView disclosure = new ForecastDisclosureView(this);
        disclosure.setRotation(getResources().getConfiguration().getLayoutDirection()
                == View.LAYOUT_DIRECTION_RTL ? 90f : -90f);
        LinearLayout.LayoutParams disclosureLp = new LinearLayout.LayoutParams(dp(32), dp(40));
        disclosureLp.setMarginStart(dp(4));
        row.addView(disclosure, disclosureLp);

        row.setOnClickListener(v -> details.openDay(dayIndex));
        makeChildrenUnimportant(row);
        item.addView(row, new LinearLayout.LayoutParams(-1, -2));

        if (yesterday) {
            details.yesterdayTile = new YesterdayTile(row, date, (FrameLayout) glyph, temperatures);
            row.setContentDescription(dayText + ", " + UiTranslations.text(this, "Show hourly details"));
        } else {
            row.setContentDescription(dailyRowDescription(UiTranslations.text(this, dayText),
                    sceneForForecastDay(day, dayIndex).condition, high, low, probability)
                    + ". " + UiTranslations.text(this, "Show hourly details"));
            forecastPreview.registerTarget(row, dayPreviewKey(dayIndex));
        }

        LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(-1, -2);
        itemLp.bottomMargin = dp(10);
        list.addView(item, itemLp);
    }

    private String dayTemperatureRange(Integer high, Integer low) {
        return (high == null ? "—" : high + "°") + "  " + (low == null ? "—" : low + "°");
    }

    private record DayGlyphSpec(JSONObject weather, boolean daytime) { }

    private DayGlyphSpec resolveDayGlyph(JSONObject day) {
        if (day == null) return null;
        JSONObject daytime = day.optJSONObject("daytimeForecast");
        if (daytime != null && !"Unknown".equals(SceneSpec.glyphCondition(daytime))) {
            return new DayGlyphSpec(daytime, safeBoolean(daytime, "isDaytime", true));
        }
        if (!"Unknown".equals(SceneSpec.glyphCondition(day))) {
            return new DayGlyphSpec(day, safeBoolean(day, "isDaytime", true));
        }
        JSONObject nighttime = day.optJSONObject("nighttimeForecast");
        if (nighttime != null && !"Unknown".equals(SceneSpec.glyphCondition(nighttime))) {
            return new DayGlyphSpec(nighttime, safeBoolean(nighttime, "isDaytime", false));
        }
        if (daytime != null) return new DayGlyphSpec(daytime, safeBoolean(daytime, "isDaytime", true));
        if (nighttime != null) return new DayGlyphSpec(nighttime, safeBoolean(nighttime, "isDaytime", false));
        return new DayGlyphSpec(day, safeBoolean(day, "isDaytime", true));
    }

    private record YesterdayTile(View row, TextView caption, FrameLayout glyph, TextView temperatures) { }

    private String capitalizedDayLabel(JSONObject day, ZoneId zone) {
        return AppLocaleManager.capitalize(dayLabel(day, zone), AppLocaleManager.activeLocale(this));
    }

    private String yesterdayLabel() {
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        return RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale), null,
                RelativeDateTimeFormatter.Style.LONG, DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE)
                .format(RelativeDateTimeFormatter.Direction.LAST, RelativeDateTimeFormatter.AbsoluteUnit.DAY);
    }

    /** Clips detail content to the height it occupies in the page during expansion. */
    static final class ForecastExpansionHost extends LinearLayout {
        private ValueAnimator heightAnimator;
        private boolean expanded;
        private int startHeight;
        private float heightProgress;

        ForecastExpansionHost(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setVisibility(GONE);
        }

        boolean isAnimatingHeight() {
            return heightAnimator != null;
        }

        boolean isExpanded() {
            return expanded;
        }

        void setExpanded(boolean value, boolean animate, Runnable onCollapsed) {
            int visibleHeight = getVisibility() == VISIBLE ? getHeight() : 0;
            ValueAnimator previous = heightAnimator;
            heightAnimator = null;
            if (previous != null) previous.cancel();

            expanded = value;
            setImportantForAccessibility(value ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if (!animate || !isAttachedToWindow() || (!value && visibleHeight == 0)) {
                finishHeightChange(onCollapsed);
                return;
            }

            startHeight = visibleHeight;
            heightProgress = 0f;
            setVisibility(VISIBLE);
            ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
            heightAnimator = next;
            next.setDuration(value ? 270L : 230L);
            next.setInterpolator(new DecelerateInterpolator(1.45f));
            AnimationPace.paceAnimator(getContext(), next, this, animation -> {
                heightProgress = (float) animation.getAnimatedValue();
                requestLayout();
            });
            next.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (animation != heightAnimator) return;
                    heightAnimator = null;
                    finishHeightChange(onCollapsed);
                }
            });
            next.start();
        }

        private void finishHeightChange(Runnable onCollapsed) {
            setVisibility(expanded ? VISIBLE : GONE);
            if (!expanded && onCollapsed != null) onCollapsed.run();
            requestLayout();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            if (heightAnimator != null) {
                int endHeight = expanded ? getMeasuredHeight() : 0;
                int height = Math.round(startHeight + (endHeight - startHeight) * heightProgress);
                setMeasuredDimension(getMeasuredWidthAndState(), height);
            }
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            return expanded && super.dispatchTouchEvent(event);
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (heightAnimator != null) heightAnimator.end();
        }
    }

    final class DayDetailCoordinator implements HourlyCoverageCoordinator {
        private final JSONArray days;
        private final JSONArray hours;
        private final ZoneId zone;
        private final boolean showYesterday = shouldShowYesterday();
        private final LocalDate yesterdayDate;
        private final String yesterdayDateLabel;
        private HourlyWeatherHistory.Result history;
        private JSONObject yesterdayWeather;
        private YesterdayTile yesterdayTile;
        private ForecastChartView lineChart;
        private boolean selectingDay;
        private int expandedDay = -1;

        DayDetailCoordinator(JSONArray days, JSONArray hours, ZoneId zone) {
            this.days = days;
            this.hours = hours;
            this.zone = zone;
            yesterdayDate = LocalDate.now(zone).minusDays(1);
            yesterdayDateLabel = yesterdayDate.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()));
        }

        void openDay(int index) {
            if (!hasDay(index) || !isDailyForecastVisible() || forecastDaySheet != null) return;
            expandedDayIndex = index;
            restoreOpenDay();
        }

        private boolean hasDay(int index) {
            return index == YESTERDAY_INDEX ? showYesterday && yesterdayTile != null
                    : index >= 0 && days != null && days.optJSONObject(index) != null;
        }

        private LocalDate dateForDay(int index) {
            if (index == YESTERDAY_INDEX) return yesterdayDate;
            return days == null ? null : displayDate(days.optJSONObject(index), zone);
        }

        private int requestedDay() {
            if (forecastDaySheetDate == null) return expandedDayIndex;
            if (showYesterday && forecastDaySheetDate.equals(yesterdayDate)) return YESTERDAY_INDEX;
            if (days == null) return -1;
            int count = Math.min(days.length(), ForecastChartView.MAX_FORECAST_DAYS);
            for (int i = 0; i < count; i++) {
                if (forecastDaySheetDate.equals(dateForDay(i))) return i;
            }
            return -1;
        }

        void restoreOpenDay() {
            int index = expandedDayIndex == -1 ? -1 : requestedDay();
            if (!hasDay(index)) {
                if (forecastDaySheet != null) dismissForecastDaySheet();
                return;
            }
            expandedDay = index;
            expandedDayIndex = index;
            LocalDate target = dateForDay(index);
            boolean yesterday = index == YESTERDAY_INDEX;
            boolean today = LocalDate.now(zone).equals(target);
            boolean opening = forecastDaySheet == null;
            JSONObject day = yesterday ? null : days.optJSONObject(index);
            String title = yesterday ? yesterdayLabel()
                    : today
                    ? UiTranslations.text(WeatherOverviewRenderingActivity.this, "Today")
                    : capitalizedDayLabel(day, zone);
            if (!today || !BuildConfig.FORECAST_WEATHER_DEMO) {
                prepareDayDetails(yesterday ? null : target, yesterday || today);
            }
            if (opening) {
                DayGlyphSpec glyphSpec = yesterday ? null : resolveDayGlyph(day);
                JSONObject weather = yesterday ? yesterdayWeather
                        : (glyphSpec == null ? null : glyphSpec.weather);
                boolean glyphDaytime = yesterday
                        ? safeBoolean(weather, "isDaytime", true)
                        : (glyphSpec == null || glyphSpec.daytime);
                View glyph = weather == null ? null : new WeatherGlyphView(
                        WeatherOverviewRenderingActivity.this, SceneSpec.glyphCondition(weather),
                        glyphDaytime);
                Integer high = degreesOrNull(day == null ? null : day.optJSONObject("maxTemperature"));
                Integer low = degreesOrNull(day == null ? null : day.optJSONObject("minTemperature"));
                String subtitle = target == null ? "" : target.format(DateTimeFormatter.ofPattern(
                        "d MMMM", AppLocaleManager.activeLocale(WeatherOverviewRenderingActivity.this)));
                if (high != null || low != null) {
                    if (!subtitle.isEmpty()) subtitle += "  ·  ";
                    subtitle += dayTemperatureRange(high, low);
                }
                forecastDaySheetDate = target;
                forecastDaySheet = new ForecastDaySheet(WeatherOverviewRenderingActivity.this,
                        title, subtitle, glyph, daySheetScene(index),
                        WeatherOverviewRenderingActivity.this::onForecastDaySheetDismissed);
                forecastDaySheet.show();
                if (isForecastDaySheetShowing() && !yesterday) {
                    forecastPreview.select(dayPreviewKey(index), title, daySheetScene(index),
                            forecastDayUvIndex(day), true, day);
                }
            }
            refreshExpandedDay();
        }

        private SceneSpec daySheetScene(int index) {
            if (index != YESTERDAY_INDEX) return sceneForForecastDay(days.optJSONObject(index), index);
            return yesterdayWeather == null ? forecastPreview.currentScene() : sceneForHour(yesterdayWeather);
        }

        private void prepareDayDetails(LocalDate target, boolean includeHistory) {
            selectingDay = true;
            try {
                if (includeHistory) loadHistory(false);
                // Requests may report cached coverage before the tapped day is rendered.
                if (target != null) ensureHourlyCoverage(target, this);
            } finally {
                selectingDay = false;
            }
        }

        public void onHourlyCoverageChanged() {
            if (selectingDay || expandedDay < 0 || dailyDetails != this) return;
            refreshExpandedDay();
        }

        private boolean isTodayExpanded() {
            return expandedDay >= 0 && days != null && expandedDay < days.length()
                    && LocalDate.now(zone).equals(displayDate(days.optJSONObject(expandedDay), zone));
        }

        private void loadVisibleHistory() {
            if (showYesterday || (isTodayExpanded() && !BuildConfig.FORECAST_WEATHER_DEMO)) loadHistory(false);
        }

        private void loadHistory(boolean retry) {
            history = hourlyHistory.load(retry, this::onHistoryChanged);
            if (showYesterday && history != null) bindHistorySummary();
        }

        private void bindHistorySummary() {
            List<JSONObject> recorded = HourlyWeatherHistory.dayHours(null, history.hours,
                    yesterdayDate, zone, Instant.now());
            HourlyWeatherHistory.Summary summary = HourlyWeatherHistory.summarize(recorded,
                    WeatherOverviewRenderingActivity.this::degreesOrNull);
            long dayHours = Duration.between(yesterdayDate.atStartOfDay(zone),
                    yesterdayDate.plusDays(1).atStartOfDay(zone)).toHours();
            String status = UiTranslations.text(WeatherOverviewRenderingActivity.this,
                    history.loading ? "Loading…" : recorded.isEmpty() ? "Unavailable"
                            : recorded.size() < dayHours ? "Partial" : "Recorded");
            if (lineChart != null) lineChart.updateYesterday(summary, status);
            YesterdayTile tile = yesterdayTile;
            String caption = yesterdayDateLabel + " · " + status;
            tile.caption().setText(caption);
            tile.temperatures().setText(dayTemperatureRange(summary.high(), summary.low()));
            tile.glyph().removeAllViews();
            yesterdayWeather = summary.representativeHour();
            if (yesterdayWeather != null) {
                tile.glyph().addView(new WeatherGlyphView(WeatherOverviewRenderingActivity.this,
                        SceneSpec.glyphCondition(yesterdayWeather),
                        safeBoolean(yesterdayWeather, "isDaytime", true)),
                        new FrameLayout.LayoutParams(-1, -1));
            }
            tile.row().setContentDescription(dailyRowDescription(yesterdayLabel() + ", " + caption,
                    description(yesterdayWeather), summary.high(), summary.low(), -1)
                    + ". " + UiTranslations.text(WeatherOverviewRenderingActivity.this, "Show hourly details"));
        }

        private void onHistoryChanged() {
            if (dailyDetails != this) return;
            if (showYesterday) bindHistorySummary();
            if (!selectingDay && (expandedDay == YESTERDAY_INDEX
                    || (isTodayExpanded() && !BuildConfig.FORECAST_WEATHER_DEMO))) {
                refreshExpandedDay();
            }
        }

        private void refreshExpandedDay() {
            ForecastDaySheet sheet = forecastDaySheet;
            if (dailyDetails != this || sheet == null || !sheet.isShowing()
                    || expandedDay == -1 || renderingExpandedDay) return;

            int scrollY = sheet.scroller().getScrollY();
            renderingExpandedDay = true;
            try {
                if (lineChart != null) lineChart.setExpandedDay(expandedDay);
                clearForecastSheetContent(sheet);
                View detail = buildDayHourlyDetail(expandedDay, days, hours, zone,
                        hourlyDiagnostic(lastHourlyWeather), this, sheet);
                sheet.content().addView(detail, new LinearLayout.LayoutParams(-1, -2));
                if (scrollY > 0) {
                    sheet.scroller().post(() -> {
                        if (sheet == forecastDaySheet) sheet.scroller().scrollTo(0, scrollY);
                    });
                }
            } finally {
                renderingExpandedDay = false;
            }
        }
    }

    boolean isForecastDaySheetShowing() {
        return forecastDaySheet != null && forecastDaySheet.isShowing();
    }

    void setForecastDaySheetPaused(boolean paused) {
        if (forecastDaySheet != null) forecastDaySheet.setActivityPaused(paused);
    }

    void setForecastDaySheetAnimationFrameIntervalMs(long intervalMs) {
        if (forecastDaySheet != null) forecastDaySheet.setAnimationFrameIntervalMs(intervalMs);
    }

    void setForecastDaySheetSkyRenderScale(float scale) {
        if (forecastDaySheet != null) forecastDaySheet.setSkyRenderScale(scale);
    }

    void dismissForecastDaySheet() {
        if (forecastDaySheet == null) {
            expandedDayIndex = -1;
            return;
        }
        forecastDaySheet.dismiss();
    }

    private void onForecastDaySheetDismissed(ForecastDaySheet sheet) {
        if (sheet != forecastDaySheet) return;
        clearForecastSheetContent(sheet);
        LocalDate target = forecastDaySheetDate;
        forecastDaySheet = null;
        forecastDaySheetDate = null;
        expandedDayIndex = -1;
        if (dailyDetails != null) {
            dailyDetails.expandedDay = -1;
            if (dailyDetails.lineChart != null) dailyDetails.lineChart.setExpandedDay(-1);
        }
        if (target != null) hourlyCoverageQueue.cancel(hourlyPageState, target);
        if (!isFinishing() && !isDestroyed() && forecastPreview.isPreviewing()) {
            forecastPreview.restore(false);
        }
    }

    private void clearForecastSheetContent(ForecastDaySheet sheet) {
        LinearLayout content = sheet.content();
        if (content == null) return;
        forecastPreview.removeViewBindings(content);
        if (sheet.overlay() != null) sheet.overlay().unregisterSubtree(content);
        removePageGlassDrawables(content);
        content.removeAllViews();
    }

    View buildDayHourlyDetail(
            int dayIndex,
            JSONArray days,
            JSONArray hours,
            ZoneId zone,
            String hourlyDiagnostic,
            DayDetailCoordinator coordinator,
            ForecastDaySheet sheet) {
        TileWeatherOverlayView overlay = sheet.overlay();
        SceneSpec dayScene = coordinator.daySheetScene(dayIndex);
        LinearLayout detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPadding(0, 0, 0, dp(4));

        boolean yesterday = dayIndex == YESTERDAY_INDEX;
        Instant now = Instant.now();
        LocalDate today = now.atZone(zone).toLocalDate();
        JSONObject day = yesterday || days == null ? null : days.optJSONObject(dayIndex);
        LocalDate targetDate = yesterday ? coordinator.yesterdayDate : displayDate(day, zone);
        boolean isToday = today.equals(targetDate);
        boolean demoToday = BuildConfig.FORECAST_WEATHER_DEMO && isToday;
        String dayName = yesterday ? yesterdayLabel()
                : isToday ? UiTranslations.text(this, "Today") : capitalizedDayLabel(day, zone);
        HourlyWeatherHistory.Result history = !demoToday && (yesterday || isToday) ? coordinator.history : null;
        List<JSONObject> matches = demoToday ? ForecastWeatherDemo.todayHours(today, zone)
                : HourlyWeatherHistory.dayHours(yesterday ? null : hours,
                        history == null ? null : history.hours, targetDate, zone, now);
        HourlyPageState state = hourlyPageState;
        boolean covered = demoToday || (!yesterday && state != null
                && isHourlyStateCurrent(state)
                && hourlyDateCovered(state, targetDate, zone));
        boolean loadingTarget = !yesterday && !covered && isHourlyCoverageLoadingFor(targetDate);
        if (matches.isEmpty()) sheet.setScene(dayScene);

        if (yesterday) {
            TextView range = text("Available hours from the past 24 hours", 12, false, HOURLY_LABEL_COLOR);
            range.setPadding(0, dp(5), 0, 0);
            detail.addView(range);
            if (matches.isEmpty()) {
                addHistoryStatus(detail, history, coordinator, true);
                return detail;
            }
        }

        if (loadingTarget && matches.isEmpty()) {
            LinearLayout loading = new LinearLayout(this);
            loading.setOrientation(LinearLayout.HORIZONTAL);
            loading.setGravity(Gravity.CENTER_VERTICAL);
            loading.setPadding(0, dp(11), 0, dp(3));

            ProgressBar spinner = new ProgressBar(this);
            spinner.setIndeterminate(true);
            spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            loading.addView(spinner, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView label = text("Loading hourly details…", 12, false, HOURLY_LABEL_COLOR);
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(-2, -2);
            labelLp.leftMargin = dp(9);
            loading.addView(label, labelLp);
            loading.setContentDescription(dayName + ", " + label.getText());
            detail.addView(loading, new LinearLayout.LayoutParams(-1, dp(46)));
            return detail;
        }

        if (matches.isEmpty()) {
            if (history != null && history.loading) {
                addHistoryStatus(detail, history, coordinator, false);
                return detail;
            }
            boolean failed = state != null
                    && isHourlyStateCurrent(state)
                    && state.aggregate.optBoolean(HOURLY_LOAD_ERROR, false);
            boolean terminal = state != null
                    && isHourlyStateCurrent(state)
                    && state.terminal
                    && !failed;

            String headline = failed
                    ? "Couldn’t load hourly details."
                    : "No returned hourly data covers this day.";
            TextView unavailable = text(headline, 12, false, HOURLY_LABEL_COLOR);
            unavailable.setPadding(0, dp(10), 0, dp(2));
            detail.addView(unavailable);

            String diagnostic = hourlyDiagnostic == null ? "" : hourlyDiagnostic.trim();
            if (failed && !diagnostic.isEmpty()) {
                TextView reason = text(diagnostic, 12, false, HOURLY_LABEL_COLOR);
                reason.setMaxLines(4);
                reason.setEllipsize(android.text.TextUtils.TruncateAt.END);
                detail.addView(reason);
            } else if (terminal) {
                detail.addView(text("The returned hourly pages ended before this date.", 12, false, HOURLY_LABEL_COLOR));
            }

            if (hourlyRetryPossible(state) && !outsideHourlyHorizon(state, targetDate, zone)) {
                Button retry = button("Retry hourly details");
                retry.setContentDescription(retry.getText() + ", " + dayName);
                retry.setOnClickListener(v -> ensureHourlyCoverage(targetDate, coordinator, true));
                LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, dp(40));
                retryLp.topMargin = dp(8);
                detail.addView(retry, retryLp);
            }
            addHistoryStatus(detail, history, coordinator, false);
            return detail;
        }

        int count = matches.size();
        int currentHour = isToday && !demoToday ? HourlyWeatherHistory.currentHour(matches, now) : -1;
        int defaultHour = yesterday ? count - 1 : currentHour;
        double[] temperatures = new double[count];
        double[] rainAmounts = new double[count];
        String[] times = new String[count];
        String[] temperatureLabels = new String[count];
        String[] rainLabels = new String[count];
        String[] descriptions = new String[count];
        String[] keys = new String[count];
        boolean useInches = isPrecipitationInches();
        for (int i = 0; i < count; i++) {
            JSONObject hour = matches.get(i);
            Integer temperature = degreesOrNull(hour.optJSONObject("temperature"));
            temperatures[i] = temperature == null ? Double.NaN : temperature;
            JSONObject precipitation = hour.optJSONObject("precipitation");
            JSONObject qpf = precipitation == null ? null : precipitation.optJSONObject("qpf");
            Double quantity = numberValue(qpf, "quantity");
            boolean inches = qpf != null && qpf.optString("unit", "")
                    .toUpperCase(Locale.ROOT).contains("INCH");
            double millimeters = quantity == null || quantity < 0 ? Double.NaN
                    : inches ? quantity * 25.4d : quantity;
            rainAmounts[i] = useInches ? millimeters / 25.4d : millimeters;
            rainLabels[i] = precipitationAmountLabel(rainAmounts[i]);
            times[i] = i == currentHour ? UiTranslations.text(this, "Now") : hourLabel(hour, zone);
            temperatureLabels[i] = temperature == null ? "—" : temperature + "°";
            keys[i] = (demoToday ? "demo:" : "") + hourPreviewKey(hour);
            descriptions[i] = (i == currentHour ? times[i] + ", " : "")
                    + hourPreviewLabel(hour, zone) + ", " + UiTranslations.text(this, description(hour))
                    + ", " + (temperature == null ? "—" : temperature + temperatureUnitSymbol())
                    + ", " + UiTranslations.text(this, "Precipitation") + " " + formatQpf(qpf);
        }

        int selectedHour = defaultHour;
        String activeKey = forecastPreview.selectionKey();
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(activeKey)) {
                selectedHour = i;
                break;
            }
        }

        ForecastExpansionHost selectedDetails = new ForecastExpansionHost(this);
        selectedDetails.setPadding(0, dp(4), 0, 0);
        int chartRadius = dp(14);
        LinearLayout chartCard = new LinearLayout(this);
        chartCard.setOrientation(LinearLayout.VERTICAL);
        chartCard.setPadding(dp(7), dp(8), dp(7), dp(2));
        chartCard.setBackground(roundedBg(Color.argb(26, 6, 21, 43), chartRadius));

        ArrayList<ForecastDisclosureView> hourDisclosures = new ArrayList<>();
        ArrayList<LinearLayout> hourDetailCells = new ArrayList<>();
        GestureHorizontalScrollView hourlyScroller = new GestureHorizontalScrollView(this);
        hourlyScroller.setHorizontalScrollBarEnabled(false);
        hourlyScroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hourlyScroller.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (overlay.needsPageScrollSync()) overlay.invalidate();
        });
        final HourlyDayChartView[] chartRef = new HourlyDayChartView[1];
        IntConsumer selectHour = index -> {
            HourlyDayChartView activeChart = chartRef[0];
            if (activeChart != null && index == activeChart.selectedHour() && index == defaultHour) {
                if (forecastPreview.isPreviewing()
                        && keys[index].equals(forecastPreview.selectionKey())) {
                    forecastPreview.restore(true);
                }
                activeChart.collapseSelection();
                return;
            }
            if (index == currentHour) {
                forecastPreview.restore(true);
            } else {
                JSONObject hour = matches.get(index);
                String label = hourPreviewLabel(hour, zone);
                if (demoToday) label = UiTranslations.text(this, "Weather demo") + " · " + label;
                forecastPreview.select(keys[index], label,
                        sceneForHour(hour), safeInt(hour, "uvIndex", -1), false, hour);
            }
        };
        IntConsumer applySelectedHourUi = index -> {
            for (int i = 0; i < hourDisclosures.size(); i++) {
                boolean selected = i == index;
                String action = UiTranslations.text(this,
                        selected ? "Hide details ↑" : "Show details ↓");
                hourDisclosures.get(i).setExpanded(selected);
                hourDetailCells.get(i).setSelected(selected);
                hourDetailCells.get(i).setContentDescription(descriptions[i] + ". " + action);
            }
            JSONObject selected = index < 0 ? null : matches.get(index);
            SceneSpec selectedScene = selected == null ? dayScene : sceneForHour(selected);
            sheet.setScene(selectedScene);
            overlay.registerForecastTile(chartCard, chartRadius, selectedScene);
            updateSelectedHourDetails(selectedDetails, selected, zone, overlay);
            if (index >= 0) {
                View cell = hourDetailCells.get(index);
                hourlyScroller.post(() -> hourlyScroller.smoothScrollTo(
                        cell.getLeft() + (cell.getWidth() - hourlyScroller.getWidth()) / 2, 0));
            }
        };
        HourlyDayChartView chart = new HourlyDayChartView(this, temperatures, rainAmounts,
                times, temperatureLabels, rainLabels, descriptions, keys, defaultHour, selectHour,
                applySelectedHourUi);
        chartRef[0] = chart;
        String legend = getString(R.string.forecast_temperature) + " " + temperatureUnitSymbol();
        if (chart.hasRain()) legend += "   ·   " + UiTranslations.text(this, "Precipitation")
                + " " + (useInches ? "in" : "mm");
        TextView legendView = text(legend, 12, false, HOURLY_LABEL_COLOR);
        legendView.setMaxLines(1);
        legendView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        legendView.setPadding(dp(8), 0, dp(8), 0);
        chartCard.addView(legendView);
        chartCard.addView(chart, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams chartLp = new LinearLayout.LayoutParams(-1, -2);
        chartLp.topMargin = dp(9);
        detail.addView(chartCard, chartLp);

        LinearLayout hourlyRow = new LinearLayout(this);
        hourlyRow.setOrientation(LinearLayout.HORIZONTAL);
        hourlyRow.setPadding(dp(3), dp(11), dp(3), dp(15));
        int hourWidth = dp(84);
        int hourSidePadding = dp(7);
        for (int i = 0; i < count; i++) {
            JSONObject hour = matches.get(i);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(hourSidePadding, dp(8), hourSidePadding, dp(9));
            TextView time = text(times[i], 13, true, HOURLY_LABEL_COLOR);
            time.setGravity(Gravity.CENTER);
            LinearLayout hourHeading = new LinearLayout(this);
            hourHeading.setGravity(Gravity.CENTER_VERTICAL);
            hourHeading.addView(time, new LinearLayout.LayoutParams(0, dp(25), 1f));
            ForecastDisclosureView disclosure = new ForecastDisclosureView(this, true);
            LinearLayout.LayoutParams disclosureLp = new LinearLayout.LayoutParams(dp(12), dp(24));
            disclosureLp.leftMargin = dp(2);
            hourHeading.addView(disclosure, disclosureLp);
            cell.addView(hourHeading, new LinearLayout.LayoutParams(-1, dp(25)));
            hourDisclosures.add(disclosure);
            WeatherGlyphView glyph = new WeatherGlyphView(this,
                    SceneSpec.glyphCondition(hour), safeBoolean(hour, "isDaytime", true));
            LinearLayout.LayoutParams glyphLp = new LinearLayout.LayoutParams(dp(26), dp(26));
            glyphLp.topMargin = dp(4);
            glyphLp.bottomMargin = dp(4);
            cell.addView(glyph, glyphLp);
            TextView temperature = text(temperatureLabels[i], 17, true, WHITE);
            temperature.setGravity(Gravity.CENTER);
            cell.addView(temperature);
            int chance = probability(hour);
            TextView caption = demoToday ? text(description(hour), 11, true, WHITE)
                    : text(chance < 0 ? "—" : chance + "%", 12, false, ACCENT_BLUE);
            caption.setGravity(Gravity.CENTER);
            caption.setPadding(0, dp(3), 0, 0);
            if (demoToday) {
                int captionHeight = caption.getLineHeight() * 2 + caption.getCompoundPaddingTop()
                        + caption.getCompoundPaddingBottom();
                fitCaptionWords(caption, hourWidth - 2 * hourSidePadding);
                caption.setMinHeight(captionHeight);
                caption.setMaxLines(2);
                caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            cell.addView(caption, new LinearLayout.LayoutParams(-1, -2));
            hourDetailCells.add(cell);
            int hourIndex = i;
            cell.setFocusable(true);
            cell.setOnClickListener(v -> selectHour.accept(hourIndex));
            makeChildrenUnimportant(cell);
            cell.setContentDescription(descriptions[i]
                    + ". " + UiTranslations.text(this, "Show details ↓"));
            SceneSpec scene = sceneForHour(hour);
            cell.setBackground(forecastHourBackground(scene));
            overlay.registerForecastTile(cell, dp(11), scene, false);
            LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(hourWidth, -2);
            if (i < count - 1) cellLp.setMarginEnd(dp(6));
            hourlyRow.addView(cell, cellLp);
        }
        hourlyScroller.addView(hourlyRow, new HorizontalScrollView.LayoutParams(-2, -2));
        LinearLayout.LayoutParams hourlyLp = new LinearLayout.LayoutParams(-1, -2);
        hourlyLp.topMargin = dp(13);
        detail.addView(hourlyScroller, hourlyLp);
        detail.addView(selectedDetails, new LinearLayout.LayoutParams(-1, -2));
        if (selectedHour < 0) {
            sheet.setScene(dayScene);
            overlay.registerForecastTile(chartCard, chartRadius, dayScene);
        }
        forecastPreview.registerHourlyChart(chart);

        if (!yesterday && !covered && state != null && isHourlyStateCurrent(state)) {
            boolean failed = state.aggregate.optBoolean(HOURLY_LOAD_ERROR, false);
            String message = UiTranslations.text(this, loadingTarget ? "Loading hourly details…"
                    : "Hourly data for this day is incomplete.");
            if (failed) message += " " + UiTranslations.text(this, "Couldn’t load hourly details.");
            TextView partial = text(message, 12, false, HOURLY_LABEL_COLOR);
            LinearLayout.LayoutParams partialLp = new LinearLayout.LayoutParams(-1, -2);
            partialLp.topMargin = dp(6);
            detail.addView(partial, partialLp);
            if (!loadingTarget && hourlyRetryPossible(state)) {
                Button retry = button("Retry hourly details");
                retry.setContentDescription(retry.getText() + ", " + dayName);
                retry.setOnClickListener(v -> ensureHourlyCoverage(targetDate, coordinator, true));
                LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, dp(40));
                retryLp.topMargin = dp(7);
                detail.addView(retry, retryLp);
            }
        }
        addHistoryStatus(detail, history, coordinator, false);
        return detail;
    }

    private static Instant hourlyPointInstant(JSONObject hour, ZoneId zone) {
        if (hour == null) return null;
        JSONObject interval = firstJSONObject(hour, "interval", "timeInterval", "time_interval");
        if (interval != null) {
            Instant parsed = parseInstant(firstNonEmpty(
                    interval.optString("startTime", ""),
                    firstNonEmpty(interval.optString("start_time", ""), interval.optString("start", ""))));
            if (parsed != null) return parsed;
        }
        JSONObject display = firstJSONObject(
                hour, "displayDateTime", "display_date_time", "displayTime", "display_time");
        if (display != null && zone != null) {
            int year = safeInt(display, "year", -1);
            int month = safeInt(display, "month", -1);
            int day = safeInt(display, "day", -1);
            int hours = safeInt(display, "hours", safeInt(display, "hour", -1));
            int minutes = safeInt(display, "minutes", safeInt(display, "minute", 0));
            if (year >= 1 && month >= 1 && day >= 1 && hours >= 0 && hours <= 23
                    && minutes >= 0 && minutes <= 59) {
                try {
                    return ZonedDateTime.of(year, month, day, hours, minutes, 0, 0, zone).toInstant();
                } catch (Exception ignored) { }
            }
        }
        return null;
    }

    private void addHistoryStatus(LinearLayout detail, HourlyWeatherHistory.Result history,
            DayDetailCoordinator coordinator, boolean showEmpty) {
        if (history == null) return;
        String message = history.loading ? "Loading weather history…" : history.error;
        if (message == null && showEmpty) message = HourlyWeatherHistory.UNAVAILABLE;
        if (message == null) return;
        TextView label = text(message, 12, false, HOURLY_LABEL_COLOR);
        label.setPadding(0, dp(10), 0, dp(2));
        detail.addView(label);
        if (history.error != null) {
            Button retry = button("Retry weather history");
            retry.setOnClickListener(v -> {
                coordinator.loadHistory(true);
                coordinator.refreshExpandedDay();
            });
            detail.addView(retry, new LinearLayout.LayoutParams(-2, dp(44)));
        }
    }

    static final class OptionalTileBinding {
        final String label;
        final boolean airQuality;
        final OptionalDataState state;
        final LinearLayout tile;
        final TextView value;

        OptionalTileBinding(String label, boolean airQuality, OptionalDataState state,
                LinearLayout tile) {
            this.label = label;
            this.airQuality = airQuality;
            this.state = state;
            this.tile = tile;
            this.value = tile != null && tile.getChildCount() > 2
                    && tile.getChildAt(2) instanceof TextView
                    ? (TextView) tile.getChildAt(2) : null;
        }
    }

    private static void fitCaptionWords(TextView caption, int width) {
        float longestWord = 0f;
        for (String word : caption.getText().toString().split("\\s+")) {
            longestWord = Math.max(longestWord, caption.getPaint().measureText(word));
        }
        // Keep a small allowance for text rasterization at fractional pixel sizes.
        int available = width - caption.getCompoundPaddingLeft() - caption.getCompoundPaddingRight() - 1;
        if (available > 0 && longestWord > available) {
            caption.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                    caption.getTextSize() * available / longestWord);
        }
    }

    private static SceneSpec sceneForHour(JSONObject hour) {
        return SceneSpec.fromWeather(hour, safeBoolean(hour, "isDaytime", true));
    }

    record ForecastTileColors(int top, int bottom, int edge) {
        private static final ForecastTileColors DAY =
                new ForecastTileColors(0xA94176A3, 0xB22A547C, 0x729DC2DE);
        private static final ForecastTileColors NIGHT =
                new ForecastTileColors(0x70243B5B, 0x8314243F, 0x547594B2);
        private static final ForecastTileColors[] DAY_RAIN = {
                new ForecastTileColors(0xAA6093B9, 0xBF406A93, 0x68B7D5ED),
                new ForecastTileColors(0xBF49769F, 0xCE31557C, 0x659DBEDB),
                new ForecastTileColors(0xD4375574, 0xEA243D59, 0x64819EBA)
        };
        private static final ForecastTileColors[] NIGHT_RAIN = {
                new ForecastTileColors(0xA41B2D47, 0xBC0F1C31, 0x506886A8),
                new ForecastTileColors(0xC0142338, 0xD40A1424, 0x545D7B9B),
                new ForecastTileColors(0xDE0E1828, 0xEE060B16, 0x5C55708E)
        };
        private static final ForecastTileColors[] DAY_SNOW = {
                new ForecastTileColors(0x93A7C7DF, 0xA5658BA9, 0x79D7EBF9),
                new ForecastTileColors(0xA9B9D5E7, 0xA96A90AE, 0x86E0F0FE),
                new ForecastTileColors(0xB9CEE4F2, 0xA97097B3, 0x93EAF7FF)
        };
        private static final ForecastTileColors[] NIGHT_SNOW = {
                new ForecastTileColors(0x849AB6CD, 0x91506880, 0x6DCEDFF0),
                new ForecastTileColors(0x9EB0CBDF, 0x98516D86, 0x7AD6E8F8),
                new ForecastTileColors(0xAFC4D9E8, 0x9B526F88, 0x8CE5F3FF)
        };
        private static final ForecastTileColors DAY_THUNDER =
                new ForecastTileColors(0xCD615B82, 0xE038395E, 0x7BC5BAE8);
        private static final ForecastTileColors NIGHT_THUNDER =
                new ForecastTileColors(0xCD2B2945, 0xE0111226, 0x6E8D83B8);

        static ForecastTileColors from(SceneSpec scene) {
            float intensity = TileWeatherPhysics.intensityForSpec(scene);
            int tier = intensity >= 1.15f ? 2 : intensity < 0.8f ? 0 : 1;
            return switch (scene.effect) {
                case "rain" -> (scene.daytime ? DAY_RAIN : NIGHT_RAIN)[tier];
                case "snow" -> (scene.daytime ? DAY_SNOW : NIGHT_SNOW)[tier];
                case "thunder" -> scene.daytime ? DAY_THUNDER : NIGHT_THUNDER;
                default -> scene.daytime ? DAY : NIGHT;
            };
        }
    }

    private StateListDrawable forecastHourBackground(SceneSpec scene) {
        ForecastTileColors colors = ForecastTileColors.from(scene);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, forecastHourSurface(colors, 24));
        states.addState(new int[]{android.R.attr.state_selected}, forecastHourSurface(colors, 16));
        states.addState(new int[]{android.R.attr.state_focused}, forecastHourSurface(colors, 16));
        states.addState(new int[]{}, forecastHourSurface(colors, 0));
        return states;
    }

    private Drawable forecastHourSurface(ForecastTileColors colors, int emphasis) {
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{forecastHourTint(colors.top(), emphasis), forecastHourTint(colors.bottom(), emphasis)});
        fill.setCornerRadius(dp(11));
        if (emphasis > 0) fill.setStroke(dp(1), colors.edge());
        return fill;
    }

    private static int forecastHourTint(int color, int emphasis) {
        int alpha = Color.alpha(color) / 4 + emphasis;
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private int overviewBackdropOpacityBoost() {
        SceneSpec backdrop = forecastPreview.activeScene();
        if (!backdrop.daytime) return 0;
        return switch (backdrop.effect) {
            case "none" -> 28;
            case "partly" -> 14;
            default -> 0;
        };
    }

    private void addForecastDetailDivider(LinearLayout detail, int bottomMarginDp) {
        View divider = new View(this);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        divider.setBackgroundColor(Color.argb(38, 218, 237, 255));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        params.bottomMargin = dp(bottomMarginDp);
        detail.addView(divider, params);
    }

    private void updateSelectedHourDetails(ForecastExpansionHost host, JSONObject hour, ZoneId zone,
            TileWeatherOverlayView overlay) {
        boolean animate = !renderingExpandedDay && animationsAllowed() && isDailyForecastVisible();
        if (hour == null) {
            if (host.isExpanded()) host.setExpanded(false, animate, () -> clearSelectedHourDetails(host, overlay));
            return;
        }

        clearSelectedHourDetails(host, overlay);
        host.addView(buildSelectedDayHourDetail(hour, zone, overlay), new LinearLayout.LayoutParams(-1, -2));
        if (!host.isExpanded()) host.setExpanded(true, animate, null);
    }

    private void clearSelectedHourDetails(ForecastExpansionHost host,
            TileWeatherOverlayView overlay) {
        overlay.unregisterSubtree(host);
        removePageGlassDrawables(host.getChildAt(0));
        host.removeAllViews();
    }

    private View buildSelectedDayHourDetail(JSONObject hour, ZoneId zone,
            TileWeatherOverlayView overlay) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(0, 0, 0, dp(10));
        addForecastDetailDivider(panel, 12);
        overlay.registerSelectedHourTile(panel, dp(4), sceneForHour(hour));
        Integer temperature = degreesOrNull(hour.optJSONObject("temperature"));
        String heading = hourPreviewLabel(hour, zone) + "  ·  "
                + (temperature == null ? "—" : temperature + temperatureUnitSymbol());
        TextView summary = text(heading, 17, true, WHITE);
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(dp(12), dp(4), dp(12), 0);
        panel.addView(summary, new LinearLayout.LayoutParams(-1, -2));

        TextView condition = text(description(hour), 14, false, HOURLY_LABEL_COLOR);
        condition.setGravity(Gravity.CENTER);
        condition.setPadding(dp(12), dp(3), dp(12), dp(13));
        panel.addView(condition, new LinearLayout.LayoutParams(-1, -2));
        int uv = safeInt(hour, "uvIndex", -1);
        JSONObject precipitation = hour.optJSONObject("precipitation");
        int chance = probability(hour);
        String[] labels = {"UV index", "Feels like", "Wind", "Wind gust", "Air pressure",
                "Cloud cover", UiTranslations.text(this, "Chance"), "Precipitation"};
        String[] values = {
                uv < 0 ? HOURLY_DETAIL_UNAVAILABLE : uvDisplayValue(uv),
                hourlyDetailValue("feels_like", hour), hourlyDetailValue("wind", hour),
                hourlyDetailValue("wind_gust", hour), hourlyDetailValue("air_pressure", hour),
                hourlyDetailValue("cloud_cover", hour),
                chance < 0 ? HOURLY_DETAIL_UNAVAILABLE : chance + "%",
                hourlyAvailable(formatQpf(precipitation == null ? null : precipitation.optJSONObject("qpf")))};
        for (int i = 0; i < labels.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setBaselineAligned(false);
            row.setPaddingRelative(dp(8), 0, dp(8), 0);
            for (int column = 0; column < 2 && i + column < labels.length; column++) {
                int index = i + column;
                LinearLayout metric = new LinearLayout(this);
                metric.setOrientation(LinearLayout.VERTICAL);
                metric.setPaddingRelative(dp(8), dp(5), dp(8), dp(6));

                TextView label = text(labels[index], 12, false, HOURLY_LABEL_COLOR);
                label.setGravity(Gravity.CENTER_HORIZONTAL);
                metric.addView(label, new LinearLayout.LayoutParams(-1, -2));

                boolean unavailable = HOURLY_DETAIL_UNAVAILABLE.equals(values[index]);
                TextView value = text(values[index], unavailable ? 13 : 16, !unavailable, WHITE);
                value.setGravity(Gravity.CENTER_HORIZONTAL);
                value.setPadding(0, dp(2), 0, 0);
                metric.addView(value, new LinearLayout.LayoutParams(-1, -2));
                row.addView(metric, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        return panel;
    }

    String aqiDisplayValue(JSONObject index) {
        return EnvironmentDetailsDialog.aqiDisplayValue(index);
    }

    void addDetailTiles(JSONObject current) {
        forecastDetailBindings.clear();
        optionalTileBindings.clear();
        Integer feels = degreesOrNull(current == null ? null : current.optJSONObject("feelsLikeTemperature"));
        int humidity = safeInt(current, "relativeHumidity", -1);
        int uv = safeInt(current, "uvIndex", -1);

        JSONObject wind = current == null ? null : current.optJSONObject("wind");
        JSONObject speed = wind == null ? null : wind.optJSONObject("speed");
        String windValue = formatWindSpeed(speed);

        JSONObject pressureObject = current == null ? null : current.optJSONObject("airPressure");
        String pressureValue = formatPressure(pressureObject);
        String visibilityValue = formatVisibility(
                current == null ? null : current.optJSONObject("visibility"));

        ArrayList<OverviewTileSpec> tiles = new ArrayList<>();
        if (airQualityEnabled()) {
            OptionalDataState state = optionalDataStateForCurrentScope(true);
            addOptionalOverviewTile(tiles, "air_quality", "Air quality", state,
                    "air", "Air quality loading", true);
        }
        if (pollenEnabled()) {
            OptionalDataState state = optionalDataStateForCurrentScope(false);
            addOptionalOverviewTile(tiles, "pollen", "Pollen", state,
                    "pollen", "Pollen forecast loading", false);
        }
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_UV_INDEX, true)) {
            addForecastDetailTile(tiles, "uv", "UV", uvDisplayValue(uv), "uv");
        }
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_FEELS_LIKE, true)) {
            addForecastDetailTile(tiles, "feels_like", "Feels like",
                    feels == null ? "—" : feels + temperatureUnitSymbol(), "temperature");
        }
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_HUMIDITY, true)) {
            addForecastDetailTile(tiles, "humidity", "Humidity",
                    humidity < 0 ? "—" : humidity + "%", "humidity");
        }
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_WIND, true)) {
            addForecastDetailTile(tiles, "wind", forecastWindLabel(current), windValue, "wind");
        }
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_AIR_PRESSURE, true)) {
            addForecastDetailTile(tiles, "air_pressure", "Air pressure", pressureValue,
                    "pressure");
        }
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_VISIBILITY, true)) {
            addForecastDetailTile(tiles, "visibility", "Visibility", visibilityValue,
                    "visibility");
        }

        int cloudCover = safeInt(current, "cloudCover", -1);
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_CLOUD_COVER, true)) {
            addForecastDetailTile(tiles, "cloud_cover", "Cloud cover",
                    cloudCover < 0 ? "—" : cloudCover + "%", "visibility");
        }
        String gustValue = formatWindSpeed(wind == null ? null : wind.optJSONObject("gust"));
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_WIND_GUST, true)) {
            addForecastDetailTile(tiles, "wind_gust", "Wind gust", gustValue, "wind");
        }
        int thunder = safeInt(current, "thunderstormProbability", -1);
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_THUNDERSTORM_CHANCE, true)) {
            addForecastDetailTile(tiles, "thunder_chance", "Thunder chance",
                    thunder < 0 ? "—" : thunder + "%", "thunder");
        }
        addTemperatureDetailTile(tiles, "dew_point", current, "Dew point", "dewPoint",
                WeatherDetailSettingsActivity.PREF_DEW_POINT, false);
        addTemperatureDetailTile(tiles, "heat_index", current, "Heat index", "heatIndex",
                WeatherDetailSettingsActivity.PREF_HEAT_INDEX, false);
        addTemperatureDetailTile(tiles, "wind_chill", current, "Wind chill", "windChill",
                WeatherDetailSettingsActivity.PREF_WIND_CHILL, false);

        JSONObject history = current == null ? null : current.optJSONObject("currentConditionsHistory");
        JSONObject temperatureChangeObject = history == null
                ? null : history.optJSONObject("temperatureChange");
        Double temperatureChangeCelsius = numberValue(temperatureChangeObject, "degrees");
        if (temperatureChangeCelsius == null) {
            temperatureChangeCelsius = numberValue(temperatureChangeObject, "value");
        }
        Integer temperatureChange = temperatureChangeCelsius == null ? null
                : (int) Math.round(isFahrenheitUnit()
                        ? temperatureChangeCelsius * 9d / 5d : temperatureChangeCelsius);
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_TEMPERATURE_CHANGE_24H, false)
                && temperatureChange != null) {
            addOverviewTile(tiles, "temperature_change_24h", detailTile("24h temperature",
                    (temperatureChange > 0 ? "+" : "") + temperatureChange + temperatureUnitSymbol(),
                    "temperature"));
        }
        String precipitation24h = formatQpf(history == null ? null : history.optJSONObject("qpf"));
        if (detailEnabled(WeatherDetailSettingsActivity.PREF_PRECIPITATION_24H, false)
                && !"—".equals(precipitation24h)) {
            addOverviewTile(tiles, "precipitation_24h",
                    detailTile("24h precipitation", precipitation24h, "humidity"));
        }

        addDetailTileRows(tiles);
        onForecastPreviewChanged();
    }

    @Override
    void onForecastPreviewChanged() {
        applyScenePalette(forecastPreview.activeScene().paletteScene());
        boolean preview = forecastPreview.isPreviewing();
        boolean dayPreview = preview && forecastPreview.previewUvDaily();
        JSONObject weather = forecastPreview.previewWeather();
        updateHeroForPreview(preview, dayPreview, weather);
        for (ForecastDetailBinding binding : forecastDetailBindings) {
            String label = binding.currentLabel;
            String value = binding.currentValue;
            if (preview) {
                if ("uv".equals(binding.id)) {
                    label = dayPreview ? "Peak UV" : "UV";
                    value = uvDisplayValue(forecastPreview.previewUvIndex());
                } else if (dayPreview) {
                    value = DAILY_DETAIL_UNAVAILABLE;
                } else {
                    if ("wind".equals(binding.id)) label = forecastWindLabel(weather);
                    value = hourlyDetailValue(binding.id, weather);
                }
                if ("—".equals(value)) {
                    value = dayPreview ? DAILY_DETAIL_UNAVAILABLE : HOURLY_DETAIL_UNAVAILABLE;
                }
            }
            String translatedLabel = UiTranslations.text(this, label);
            String translatedValue = UiTranslations.text(this, value);
            binding.label.setText(translatedLabel);
            binding.value.setText(translatedValue);
            binding.tile.setContentDescription(preview
                    ? translatedLabel + " forecast for " + forecastPreview.previewLabel()
                            + ", " + translatedValue
                    : translatedLabel + ", " + ("—".equals(value)
                            ? UiTranslations.text(this, "Unavailable") : translatedValue));
        }
        for (OptionalTileBinding binding : optionalTileBindings) {
            if (binding.value == null) continue;
            if (binding.state != null && !binding.state.loading && !binding.state.available) {
                continue;
            }
            String value = binding.state == null || binding.state.loading
                    ? "Loading…" : binding.state.value;
            if (preview && !dayPreview && binding.state != null
                    && binding.state.available && binding.state.details != null && weather != null) {
                String selected = optionalPreviewValue(
                        binding.airQuality, binding.state.details, weather);
                if (selected != null && !selected.trim().isEmpty()) value = selected;
            }
            if (value == null || value.trim().isEmpty()) value = "Unavailable";
            String translatedValue = UiTranslations.text(this, value);
            binding.value.setText(translatedValue);
            String translatedLabel = UiTranslations.text(this, binding.label);
            binding.tile.setContentDescription(preview
                    ? translatedLabel + " forecast for " + forecastPreview.previewLabel()
                            + ", " + translatedValue
                    : translatedLabel + ", " + translatedValue);
        }
    }

    private void updateHeroForPreview(boolean preview, boolean dayPreview, JSONObject weather) {
        if (heroTemperatureView == null || heroSubtitleView == null) return;
        if (preview && !dayPreview && weather != null) {
            Integer previewTemp = degreesOrNull(weather.optJSONObject("temperature"));
            String tempText = previewTemp == null ? "—°" : previewTemp + "°";
            heroTemperatureView.setText(tempText);
            heroTemperatureView.setContentDescription(previewTemp == null
                    ? UiTranslations.text(this, "Temperature unavailable")
                    : previewTemp + temperatureUnitSymbol());
            String previewCondition = UiTranslations.text(this, description(weather));
            String previewLabel = forecastPreview.previewLabel();
            String sub = previewLabel.isEmpty()
                    ? previewCondition
                    : previewCondition + "  ·  " + previewLabel;
            heroSubtitleView.setText(sub);
            heroSubtitleView.setContentDescription(sub);
            if (heroContainer != null) heroContainer.setPadding(dp(4), dp(18), dp(4), dp(62));
        } else {
            heroTemperatureView.setText(heroCurrentTempText);
            heroTemperatureView.setContentDescription(heroCurrentTempDescription);
            heroSubtitleView.setText(heroCurrentSubtitleText);
            heroSubtitleView.setContentDescription(heroCurrentSubtitleDescription);
            if (heroContainer != null) heroContainer.setPadding(dp(4), dp(18), dp(4), dp(62));
        }
    }

    String optionalPreviewValue(boolean airQuality, JSONObject details,
            JSONObject selectedWeather) {
        if (details == null || selectedWeather == null) return null;
        ZoneId zone = responseZone(lastCurrentWeather, lastHourlyWeather, lastDailyWeather);
        return details.optBoolean("_openMeteo", false)
                ? (airQuality
                        ? openMeteoAirQualityPreviewValue(details.optJSONObject("raw"),
                                selectedWeather, zone)
                        : openMeteoPollenPreviewValue(details.optJSONObject("raw"),
                                selectedWeather, zone))
                : (airQuality
                        ? googleAirQualityPreviewValue(details, selectedWeather, zone)
                        : googlePollenPreviewValue(details, selectedWeather, zone));
    }

    String googleAirQualityPreviewValue(JSONObject details, JSONObject selectedWeather,
            ZoneId zone) {
        JSONObject forecast = details.optJSONObject("forecast");
        JSONArray hours = forecast == null ? null : forecast.optJSONArray("hourlyForecasts");
        if (hours == null) return null;
        LocalDate date = hourLocalDate(selectedWeather, zone);
        String clock = rawHourLabel(selectedWeather, zone);
        Instant start = hourlyPointInstant(selectedWeather, zone);
        for (int i = 0; i < hours.length(); i++) {
            JSONObject hour = hours.optJSONObject(i);
            if (hour == null || !ForecastClock.matchesHour(hour.optString("dateTime", ""),
                    date, clock, zone, start)) continue;
            JSONObject index = universalAqiIndex(hour.optJSONArray("indexes"));
            if (index == null) return null;
            String score = aqiDisplayValue(index);
            String category = stringValue(index, "category");
            return category.isEmpty() ? score : score + "\n" + category;
        }
        return null;
    }

    String googlePollenPreviewValue(JSONObject details, JSONObject selectedWeather,
            ZoneId zone) {
        JSONArray days = details.optJSONArray("dailyInfo");
        if (days == null) return null;
        LocalDate selectedDate = hourLocalDate(selectedWeather, zone);
        for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.optJSONObject(i);
            if (day == null || !selectedDateEquals(day.optJSONObject("date"), selectedDate)) {
                continue;
            }
            return GooglePollenParser.summarizeDayValue(day);
        }
        return null;
    }

    String openMeteoAirQualityPreviewValue(JSONObject raw, JSONObject selectedWeather,
            ZoneId zone) {
        JSONObject hourly = raw == null ? null : raw.optJSONObject("hourly");
        int index = openMeteoHourIndex(hourly, selectedWeather, zone);
        if (index < 0) return null;
        Double european = OpenMeteoEnvironmentClient.numberAt(hourly, "european_aqi", index);
        boolean useEuropean = european != null;
        Double score = useEuropean ? european
                : OpenMeteoEnvironmentClient.numberAt(hourly, "us_aqi", index);
        if (score == null) return null;
        int rounded = (int) Math.round(score);
        String category = useEuropean
                ? OpenMeteoEnvironmentClient.europeanCategory(rounded)
                : OpenMeteoEnvironmentClient.usCategory(rounded);
        return rounded + "\n" + UiTranslations.text(this, category);
    }

    String openMeteoPollenPreviewValue(JSONObject raw, JSONObject selectedWeather,
            ZoneId zone) {
        JSONObject hourly = raw == null ? null : raw.optJSONObject("hourly");
        int index = openMeteoHourIndex(hourly, selectedWeather, zone);
        if (index < 0) return null;
        String[] keys = OpenMeteoEnvironmentClient.pollenKeys();
        String[] labels = OpenMeteoEnvironmentClient.pollenLabels();
        double highest = -1d;
        String dominant = "";
        for (int i = 0; i < keys.length; i++) {
            Double value = OpenMeteoEnvironmentClient.numberAt(hourly, keys[i], index);
            if (value != null && value > highest) {
                highest = value;
                dominant = labels[i];
            }
        }
        if (highest < 0d) return null;
        return UiTranslations.text(this, dominant) + "\n"
                + OpenMeteoEnvironmentClient.format(highest) + " "
                + UiTranslations.text(this, "grains/m³");
    }

    int openMeteoHourIndex(JSONObject hourly, JSONObject selectedWeather, ZoneId zone) {
        JSONArray times = hourly == null ? null : hourly.optJSONArray("time");
        if (times == null) return -1;
        LocalDate date = hourLocalDate(selectedWeather, zone);
        String clock = rawHourLabel(selectedWeather, zone);
        for (int i = 0; i < times.length(); i++) {
            String time = times.optString(i, "");
            if (ForecastClock.matchesHour(time, date, clock, zone, null)) return i;
        }
        return -1;
    }

    boolean selectedDateEquals(JSONObject dateObject, LocalDate selectedDate) {
        return selectedDate != null && selectedDate.equals(localDateFields(dateObject));
    }

    String forecastWindLabel(JSONObject weather) {
        JSONObject wind = weather == null ? null : weather.optJSONObject("wind");
        JSONObject direction = wind == null ? null : wind.optJSONObject("direction");
        String cardinal = direction == null ? "" : direction.optString("cardinal", "");
        Double degrees = direction == null ? null : numberValue(direction, "degrees");
        String shortDirection = shortCardinal(cardinal, degrees);
        String windLabel = UiTranslations.text(this, "Wind");
        return shortDirection.isEmpty() ? windLabel : windLabel + " " + shortDirection;
    }

    String hourlyDetailValue(String id, JSONObject hour) {
        if (hour == null) return HOURLY_DETAIL_UNAVAILABLE;
        switch (id) {
            case "feels_like":
                return hourlyTemperatureValue(hour, "feelsLikeTemperature");
            case "humidity":
                return hourlyPercentValue(hour, "relativeHumidity");
            case "wind": {
                JSONObject wind = hour.optJSONObject("wind");
                return hourlyAvailable(formatWindSpeed(
                        wind == null ? null : wind.optJSONObject("speed")));
            }
            case "air_pressure":
                return hourlyAvailable(formatPressure(hour.optJSONObject("airPressure")));
            case "visibility":
                return hourlyAvailable(formatVisibility(hour.optJSONObject("visibility")));
            case "cloud_cover":
                return hourlyPercentValue(hour, "cloudCover");
            case "wind_gust": {
                JSONObject wind = hour.optJSONObject("wind");
                return hourlyAvailable(formatWindSpeed(
                        wind == null ? null : wind.optJSONObject("gust")));
            }
            case "thunder_chance":
                return hourlyPercentValue(hour, "thunderstormProbability");
            case "dew_point":
                return hourlyTemperatureValue(hour, "dewPoint");
            case "heat_index":
                return hourlyTemperatureValue(hour, "heatIndex");
            case "wind_chill":
                return hourlyTemperatureValue(hour, "windChill");
            default:
                return HOURLY_DETAIL_UNAVAILABLE;
        }
    }

    String hourlyTemperatureValue(JSONObject hour, String key) {
        Integer temperature = degreesOrNull(hour.optJSONObject(key));
        return temperature == null
                ? HOURLY_DETAIL_UNAVAILABLE : temperature + temperatureUnitSymbol();
    }

    String hourlyPercentValue(JSONObject hour, String key) {
        int percent = safeInt(hour, key, -1);
        return percent < 0 ? HOURLY_DETAIL_UNAVAILABLE : percent + "%";
    }

    String hourlyAvailable(String value) {
        return value == null || "—".equals(value)
                ? HOURLY_DETAIL_UNAVAILABLE : value;
    }

    String uvDisplayValue(int uv) {
        if (uv < 0) return "—";
        String category = uvHint(uv);
        if (category == null || category.trim().isEmpty()) return Integer.toString(uv);
        String english = category.trim();
        String key = "UV: " + english;
        String translated = UiTranslations.text(this, key);
        return Integer.toString(uv) + " · " + (key.equals(translated) ? english : translated);
    }

    boolean detailEnabled(String key, boolean defaultValue) {
        return getSharedPreferences(UI_PREFS, MODE_PRIVATE).getBoolean(key, defaultValue);
    }

    void addOverviewTile(ArrayList<OverviewTileSpec> tiles, String id, View view) {
        if (tiles == null || id == null || id.isEmpty() || view == null) return;
        tiles.add(new OverviewTileSpec(id, view));
    }

    void addOptionalOverviewTile(ArrayList<OverviewTileSpec> tiles, String id, String label,
            OptionalDataState state, String glyph, String loadingDescription,
            boolean airQuality) {
        View tile = optionalDetailTile(label, state, glyph, loadingDescription, airQuality);
        addOverviewTile(tiles, id, tile);
        if (tile instanceof LinearLayout) {
            optionalTileBindings.add(new OptionalTileBinding(
                    label, airQuality, state, (LinearLayout) tile));
        }
    }

    void addForecastDetailTile(ArrayList<OverviewTileSpec> tiles, String id,
            String label, String value, String glyph) {
        LinearLayout tile = (LinearLayout) detailTile(label, value, glyph);
        forecastDetailBindings.add(new ForecastDetailBinding(id, label, value, tile));
        addOverviewTile(tiles, id, tile);
    }

    void addTemperatureDetailTile(
            ArrayList<OverviewTileSpec> tiles,
            String tileId,
            JSONObject current,
            String label,
            String responseKey,
            String preferenceKey,
            boolean defaultValue) {
        if (!detailEnabled(preferenceKey, defaultValue)) return;
        Integer value = degreesOrNull(current == null ? null : current.optJSONObject(responseKey));
        addForecastDetailTile(tiles, tileId, label,
                value == null ? "—" : value + temperatureUnitSymbol(), "temperature");
    }

    void addDetailTileRows(ArrayList<OverviewTileSpec> availableTiles) {
        if (availableTiles == null || availableTiles.isEmpty()) return;
        ArrayList<OverviewTileSpec> tiles = orderedOverviewTiles(availableTiles);
        for (OverviewTileSpec tile : tiles) {
            tile.view.setTag(overviewTileStreamId(tile.id));
            pageContent().addView(tile.view, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    ArrayList<OverviewTileSpec> orderedOverviewTiles(ArrayList<OverviewTileSpec> availableTiles) {
        ArrayList<OverviewTileSpec> ordered = new ArrayList<>();
        ArrayList<String> savedOrder = overviewTileFullOrder();
        for (String id : savedOrder) {
            OverviewTileSpec tile = findOverviewTileSpec(availableTiles, id);
            if (tile != null && findOverviewTileSpec(ordered, id) == null) ordered.add(tile);
        }
        for (OverviewTileSpec tile : availableTiles) {
            if (findOverviewTileSpec(ordered, tile.id) == null) ordered.add(tile);
        }
        return ordered;
    }

    ArrayList<String> overviewTileFullOrder() {
        migrateEnvironmentTilesToTop();
        ArrayList<String> order = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        String saved = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getString(PREF_OVERVIEW_TILE_ORDER, "");
        if (saved != null && !saved.trim().isEmpty()) {
            try {
                JSONArray array = new JSONArray(saved);
                for (int i = 0; i < array.length() && order.size() < 64; i++) {
                    String id = array.optString(i, "").trim();
                    if (!id.isEmpty() && seen.add(id)) order.add(id);
                }
            } catch (Exception ignored) { }
        }
        for (String id : DEFAULT_OVERVIEW_TILE_ORDER) {
            if (seen.add(id)) order.add(id);
        }
        return order;
    }

    /** Move the former default trailing pair once, while retaining every other saved position. */
    private void migrateEnvironmentTilesToTop() {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(PREF_ENVIRONMENT_ORDER_MIGRATED, false)) return;
        SharedPreferences.Editor editor = prefs.edit()
                .putBoolean(PREF_ENVIRONMENT_ORDER_MIGRATED, true);
        try {
            JSONArray oldTiles = new JSONArray(prefs.getString(PREF_OVERVIEW_TILE_ORDER, ""));
            int count = oldTiles.length();
            if (count >= 2 && "air_quality".equals(oldTiles.optString(count - 2))
                    && "pollen".equals(oldTiles.optString(count - 1))) {
                JSONArray movedTiles = new JSONArray().put("air_quality").put("pollen");
                for (int i = 0; i < count - 2; i++) movedTiles.put(oldTiles.optString(i));
                editor.putString(PREF_OVERVIEW_TILE_ORDER, movedTiles.toString());

                JSONArray oldBlocks = new JSONArray(
                        prefs.getString(PREF_OVERVIEW_BLOCK_ORDER, ""));
                int firstTile = -1;
                int penultimateTile = -1;
                int lastTile = -1;
                for (int i = 0; i < oldBlocks.length(); i++) {
                    if (!isOverviewTileStreamId(oldBlocks.optString(i))) continue;
                    if (firstTile < 0) firstTile = i;
                    penultimateTile = lastTile;
                    lastTile = i;
                }
                if (firstTile >= 0 && penultimateTile >= 0
                        && "tile:air_quality".equals(oldBlocks.optString(penultimateTile))
                        && "tile:pollen".equals(oldBlocks.optString(lastTile))) {
                    JSONArray movedBlocks = new JSONArray();
                    for (int i = 0; i < oldBlocks.length(); i++) {
                        if (i == firstTile) {
                            movedBlocks.put("tile:air_quality").put("tile:pollen");
                        }
                        if (i != penultimateTile && i != lastTile)
                            movedBlocks.put(oldBlocks.optString(i));
                    }
                    editor.putString(PREF_OVERVIEW_BLOCK_ORDER, movedBlocks.toString());
                }
            }
        } catch (Exception ignored) {
            // No saved order to migrate; the new default order already starts with these tiles.
        }
        editor.apply();
    }

    int overviewTileColumnCount(LinearLayout board) {
        int width = board == null ? 0 : board.getWidth();
        if (width <= 0 && pageContent() != null) width = pageContent().getWidth();
        if (width <= 0) {
            width = Math.max(1, getResources().getDisplayMetrics().widthPixels - dp(36));
        }

        // Include gaps when fitting columns, especially with larger fonts.
        int minimumTileWidth = Math.max(1, dp(OVERVIEW_TILE_MIN_WIDTH_DP));
        int gap = Math.max(0, dp(OVERVIEW_TILE_GAP_DP));
        for (int columns = 3; columns >= 2; columns--) {
            int usableWidth = width - gap * (columns - 1);
            if (usableWidth > 0 && usableWidth / columns >= minimumTileWidth) {
                return columns;
            }
        }
        return 1;
    }

    OverviewTileSpec findOverviewTileSpec(ArrayList<OverviewTileSpec> tiles, String id) {
        if (tiles == null || id == null) return null;
        for (OverviewTileSpec tile : tiles) {
            if (id.equals(tile.id)) return tile;
        }
        return null;
    }

    String formatQpf(JSONObject qpf) {
        Double quantity = numberValue(qpf, "quantity");
        if (quantity == null || quantity < 0) return "—";
        String unit = qpf == null ? "" : qpf.optString("unit", "");
        if (isPrecipitationInches()) {
            double inches = unit.toUpperCase(Locale.ROOT).contains("INCH")
                    ? quantity : quantity / 25.4d;
            return precipitationAmountLabel(inches) + " in";
        }
        double millimeters = unit.toUpperCase(Locale.ROOT).contains("INCH")
                ? quantity * 25.4d : quantity;
        return precipitationAmountLabel(millimeters) + " mm";
    }

    String precipitationAmountLabel(double amount) {
        if (!Double.isFinite(amount) || amount < 0) return "—";
        boolean useInches = isPrecipitationInches();
        double threshold = useInches ? .01d : .1d;
        Locale locale = AppLocaleManager.activeLocale(this);
        if (amount > 0 && amount < threshold) {
            return "<" + String.format(locale, useInches ? "%.2f" : "%.1f", threshold);
        }
        return useInches && amount > 0
                ? String.format(locale, "%.2f", amount) : trimNumber(amount);
    }

    OptionalDataState optionalDataStateForCurrentScope(boolean airQuality) {
        synchronized (optionalDataLock) {
            OptionalDataState state = airQuality ? airQualityState : pollenState;
            if (state == null) return null;
            String language = Locale.getDefault().toLanguageTag();
            return state.matches(weatherRequestGeneration, latitude, longitude, language) ? state : null;
        }
    }

    View optionalDetailTile(
            String label,
            OptionalDataState state,
            String glyph,
            String loadingDescription,
            boolean airQuality) {
        String value = state == null || state.loading ? "Loading…" : state.value;
        if (value == null || value.trim().isEmpty()) value = "Unavailable";
        boolean actionableError = state != null && !state.loading && !state.available;
        boolean keyBlocked = actionableError && "Key blocked".equals(state.value);
        if (keyBlocked) value = "Key blocked\nTap to fix";
        else if (actionableError) value = "No data\nTap for help";
        View tile = detailTile(label, value, glyph);
        String translatedLabel = UiTranslations.text(this, label);
        if (tile instanceof LinearLayout) {
            LinearLayout layout = (LinearLayout) tile;
            View labelView = layout.getChildAt(1);
            if (labelView instanceof TextView) {
                CharSequence existing = ((TextView) labelView).getText();
                CharSequence baseLabel = existing != null && existing.length() > 0
                        ? existing : translatedLabel;
                ((TextView) labelView).setText(String.format(
                        AppLocaleManager.activeLocale(this), "%s  ›", baseLabel));
            }
            View valueView = layout.getChildAt(2);
            if (valueView instanceof TextView) {
                ((TextView) valueView).setTextSize(actionableError ? 12.5f : 14f);
                ((TextView) valueView).setEllipsize(
                        android.text.TextUtils.TruncateAt.END);
            }
        }
        if (state == null || state.loading) {
            tile.setContentDescription(UiTranslations.text(this, loadingDescription));
        } else if (state.accessibility != null && !state.accessibility.trim().isEmpty()) {
            tile.setContentDescription(translatedLabel + ", " + state.accessibility);
        }
        if (actionableError) {
            tile.setClickable(true);
            tile.setFocusable(true);
            tile.setContentDescription(translatedLabel + ", " + state.accessibility + ". "
                    + UiTranslations.text(this, "Tap for help."));
            tile.setOnClickListener(v -> showOptionalDataHelpDialog(label, airQuality, state));
        } else if (state != null && !state.loading && state.available && state.details != null) {
            tile.setClickable(true);
            tile.setFocusable(true);
            tile.setContentDescription(translatedLabel + ", " + state.accessibility + ". "
                    + UiTranslations.text(this, "Tap for forecast details."));
            tile.setOnClickListener(v -> showEnvironmentalDetailsDialog(label, airQuality, state));
        }
        return tile;
    }

    void showEnvironmentalDetailsDialog(
            String label, boolean airQuality, OptionalDataState state) {
        EnvironmentDetailsDialog.show(this, label, airQuality, state);
    }

    void showOptionalDataHelpDialog(
            String label, boolean airQuality, OptionalDataState state) {
        EnvironmentDetailsDialog.showHelp(this, label, airQuality, state);
    }

    static JSONObject universalAqiIndex(JSONArray indexes) {
        return EnvironmentDetailsDialog.universalAqiIndex(indexes);
    }

    void addWeightedTile(LinearLayout row, View tile, int left, int right) {
        tile.setMinimumHeight(dp(OVERVIEW_TILE_MIN_HEIGHT_DP));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = left;
        lp.rightMargin = right;
        row.addView(tile, lp);
    }

    View detailTile(String label, String value, String glyphName) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.START);
        box.setPadding(dp(14), dp(15), dp(10), dp(12));
        box.setMinimumHeight(dp(OVERVIEW_TILE_MIN_HEIGHT_DP));
        box.setBackground(newGlassDrawable(dp(20), true));
        registerWeatherSurfaceTile(box, dp(20));

        DetailGlyphView icon = new DetailGlyphView(this, glyphName);
        box.addView(icon, new LinearLayout.LayoutParams(dp(31), dp(31)));

        TextView l = text(label, 12, false, SOFT_WHITE);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-1, -2);
        lLp.topMargin = dp(9);
        box.addView(l, lLp);

        TextView v = text(value, 17, false, WHITE);
        v.setSingleLine(false);
        v.setHorizontallyScrolling(false);
        v.setIncludeFontPadding(false);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(-1, -2);
        vLp.topMargin = dp(3);
        box.addView(v, vLp);
        box.setContentDescription(UiTranslations.text(this, label) + ", "
                + UiTranslations.text(this,
                        value == null || value.isEmpty() ? "unavailable" : value));
        return box;
    }

    void addSunCard(JSONArray days, JSONObject current, ZoneId zone) {
        Instant currentTime = parseInstant(current == null ? null : current.optString("currentTime", null));
        if (currentTime == null) currentTime = Instant.now();

        LocalDate currentDate;
        try {
            currentDate = currentTime.atZone(zone).toLocalDate();
        } catch (Exception ignored) {
            currentDate = LocalDate.now();
        }

        int currentIndex = findForecastDayIndex(days, currentDate, zone);
        if (currentIndex < 0 && days != null && days.length() > 0) currentIndex = 0;
        JSONObject currentDay = days == null || currentIndex < 0
                ? null : days.optJSONObject(currentIndex);
        Instant sunrise = sunEvent(currentDay, "sunriseTime");
        Instant sunset = sunEvent(currentDay, "sunsetTime");

        Instant nextSunrise = null;
        LocalDate nextSunriseDate = null;
        if (days != null) {
            for (int i = Math.max(0, currentIndex + 1); i < days.length(); i++) {
                JSONObject day = days.optJSONObject(i);
                Instant candidate = sunEvent(day, "sunriseTime");
                if (candidate != null && candidate.isAfter(currentTime)) {
                    nextSunrise = candidate;
                    nextSunriseDate = displayDate(day, zone);
                    if (nextSunriseDate == null) {
                        try {
                            nextSunriseDate = candidate.atZone(zone).toLocalDate();
                        } catch (Exception ignored) { }
                    }
                    break;
                }
            }
        }

        if (sunrise == null && sunset == null && nextSunrise == null) return;

        String nextLabel;
        Instant nextEvent;
        LocalDate nextEventDate;
        if (sunrise != null && currentTime.isBefore(sunrise)) {
            nextLabel = "Sunrise";
            nextEvent = sunrise;
            nextEventDate = currentDate;
        } else if (sunset != null && currentTime.isBefore(sunset)) {
            nextLabel = "Sunset";
            nextEvent = sunset;
            nextEventDate = currentDate;
        } else if (nextSunrise != null) {
            nextLabel = "Sunrise";
            nextEvent = nextSunrise;
            nextEventDate = nextSunriseDate;
        } else if (sunset != null && !currentTime.isBefore(sunset)) {
            nextLabel = "Sunrise";
            nextEvent = null;
            nextEventDate = currentDate.plusDays(1);
        } else {
            nextLabel = sunrise != null ? "Sunrise" : "Sunset";
            nextEvent = sunrise != null ? sunrise : sunset;
            nextEventDate = currentDate;
        }

        Instant trackStart = null;
        Instant trackEnd = null;
        boolean moonTrack = false;
        if (sunrise != null && sunset != null
                && !currentTime.isBefore(sunrise) && currentTime.isBefore(sunset)) {
            trackStart = sunrise;
            trackEnd = sunset;
        } else if (sunset != null && nextSunrise != null && !currentTime.isBefore(sunset)) {
            trackStart = sunset;
            trackEnd = nextSunrise;
            moonTrack = true;
        } else if (sunrise != null && currentTime.isBefore(sunrise)) {
            trackEnd = sunrise;
            if (sunset != null) {
                trackStart = sunset.minus(Duration.ofDays(1));
            } else {
                trackStart = sunrise.minus(Duration.ofHours(12));
            }
            moonTrack = true;
        } else if (sunrise != null && sunset != null) {
            trackStart = sunrise;
            trackEnd = sunset;
        }

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(16), dp(18), dp(18));

        TextView eyebrow = text("Next solar event", 12, true, SOFT_WHITE);
        body.addView(eyebrow);

        LinearLayout prominent = new LinearLayout(this);
        prominent.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams prominentLp = new LinearLayout.LayoutParams(-1, -2);
        prominentLp.topMargin = dp(3);
        body.addView(prominent, prominentLp);

        LinearLayout eventLabels = new LinearLayout(this);
        eventLabels.setOrientation(LinearLayout.VERTICAL);
        TextView eventName = text(nextLabel, 20, true, WHITE);
        eventLabels.addView(eventName);
        String context = solarDateContext(nextEventDate, currentDate, zone);
        TextView eventContext = text(context, 11, false, FAINT_WHITE);
        if (!context.isEmpty()) {
            LinearLayout.LayoutParams contextLp = new LinearLayout.LayoutParams(-1, -2);
            contextLp.topMargin = dp(1);
            eventLabels.addView(eventContext, contextLp);
        }
        prominent.addView(eventLabels, new LinearLayout.LayoutParams(0, -2, 1));

        TextView eventTime = text(formatTime(nextEvent, zone), 27, false, WHITE);
        eventTime.setGravity(Gravity.END);
        eventTime.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        eventTime.setContentDescription(
                UiTranslations.text(this, nextLabel) + " " + formatTime(nextEvent, zone)
                        + (context.isEmpty() ? "" : ", "
                                + UiTranslations.text(this, context)));
        prominent.addView(eventTime, new LinearLayout.LayoutParams(dp(112), -2));

        if (trackStart != null && trackEnd != null && trackEnd.isAfter(trackStart)) {
            boolean animate = animationsAllowed();
            SunTrackView track = new SunTrackView(
                    this, trackStart, trackEnd, currentTime, moonTrack, animate);
            sunTrackViews.add(track);
            LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(-1, dp(54));
            trackLp.topMargin = dp(9);
            body.addView(track, trackLp);
        }

        String staticTimes = solarStaticText(
                sunrise, sunset, nextSunrise, currentTime, zone);
        if (!staticTimes.isEmpty()) {
            TextView times = text(staticTimes, 12, false, SOFT_WHITE);
            times.setGravity(Gravity.CENTER_HORIZONTAL);
            times.setContentDescription(staticTimes);
            LinearLayout.LayoutParams timesLp = new LinearLayout.LayoutParams(-1, -2);
            timesLp.topMargin = dp(6);
            body.addView(times, timesLp);
        }

        LinearLayout.LayoutParams lp = defaultCardParams();
        lp.topMargin = dp(12);
        View card = card(body, dp(24));
        card.setLayoutParams(lp);
        pageContent().addView(card);
    }

    int findForecastDayIndex(JSONArray days, LocalDate target, ZoneId zone) {
        if (days == null || target == null) return -1;
        for (int i = 0; i < days.length(); i++) {
            if (target.equals(displayDate(days.optJSONObject(i), zone))) return i;
        }
        return -1;
    }

    static Instant sunEvent(JSONObject day, String key) {
        if (day == null) return null;
        JSONObject sunEvents = day.optJSONObject("sunEvents");
        return sunEvents == null ? null : parseInstant(sunEvents.optString(key, null));
    }

    static String solarDateContext(LocalDate eventDate, LocalDate currentDate, ZoneId zone) {
        if (eventDate == null || currentDate == null) return "";
        if (eventDate.equals(currentDate)) return "Today";
        if (eventDate.equals(currentDate.plusDays(1))) return "Tomorrow";
        try {
            return eventDate.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()));
        } catch (Exception ignored) {
            return "";
        }
    }

    String solarStaticText(
            Instant sunrise,
            Instant sunset,
            Instant nextSunrise,
            Instant currentTime,
            ZoneId zone) {
        String sunriseLabel = UiTranslations.text(this, "Sunrise");
        String sunsetLabel = UiTranslations.text(this, "Sunset");
        String tomorrowSunriseLabel = UiTranslations.text(this, "Sunrise tomorrow");
        if (currentTime != null && sunset != null && !currentTime.isBefore(sunset)
                && nextSunrise != null) {
            return sunsetLabel + " " + formatTime(sunset, zone)
                    + "  •  " + tomorrowSunriseLabel + " " + formatTime(nextSunrise, zone);
        }
        if (sunrise != null && sunset != null) {
            return sunriseLabel + " " + formatTime(sunrise, zone)
                    + "  •  " + sunsetLabel + " " + formatTime(sunset, zone);
        }
        if (sunrise != null) return sunriseLabel + " " + formatTime(sunrise, zone);
        if (sunset != null) return sunsetLabel + " " + formatTime(sunset, zone);
        if (nextSunrise != null) return tomorrowSunriseLabel + " "
                + formatTime(nextSunrise, zone);
        return "";
    }

    void addMoonCard(JSONObject today, ZoneId zone) {
        JSONObject moon = today == null ? null : today.optJSONObject("moonEvents");
        if (moon == null) return;

        String phase = moon.optString("moonPhase", "");
        Instant rise = firstInstant(moon.optJSONArray("moonriseTimes"));
        Instant set = firstInstant(moon.optJSONArray("moonsetTimes"));
        if (phase.isEmpty() && rise == null && set == null) return;

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.CENTER_VERTICAL);
        body.setPadding(dp(18), dp(17), dp(14), dp(17));

        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        textColumn.addView(text(prettyPhase(phase), 14, false, SOFT_WHITE));

        if (rise != null) {
            textColumn.addView(moonEventRow("Moonrise", formatTime(rise, zone)));
        }
        if (set != null) {
            textColumn.addView(moonEventRow("Moonset", formatTime(set, zone)));
        }
        body.addView(textColumn, new LinearLayout.LayoutParams(0, -2, 1));

        MoonPhaseView moonView = new MoonPhaseView(this, phase);
        body.addView(moonView, new LinearLayout.LayoutParams(dp(110), dp(110)));

        LinearLayout.LayoutParams lp = defaultCardParams();
        lp.topMargin = dp(12);
        View card = card(body, dp(24));
        card.setLayoutParams(lp);
        pageContent().addView(card);
    }

    View moonEventRow(String label, String time) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(13), dp(2), 0);
        TextView l = text(label, 16, false, WHITE);
        TextView t = text(time, 16, false, WHITE);
        t.setGravity(Gravity.END);
        row.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(t, new LinearLayout.LayoutParams(dp(76), -2));
        return row;
    }

    void addAttribution(boolean includeEnvironment) {
        boolean openWeather = lastCurrentWeather == null ? OpenMeteoConfig.isOpenWeather(this)
                : lastCurrentWeather.has(OpenWeatherClient.META_KEY);
        boolean openMeteo = !openWeather && (lastCurrentWeather == null
                ? OpenMeteoConfig.isOpenMeteo(this) : lastCurrentWeather.has("_openMeteo"));
        OptionalDataState air = includeEnvironment && airQualityEnabled()
                ? optionalDataStateForCurrentScope(true) : null;
        OptionalDataState pollen = includeEnvironment && pollenEnabled()
                ? optionalDataStateForCurrentScope(false) : null;
        boolean showAirSource = air != null && air.available && !air.loading;
        boolean showPollenSource = pollen != null && pollen.available && !pollen.loading;
        boolean meteoAir = showAirSource && air.details != null && air.details.has("_openMeteo");
        boolean meteoPollen = showPollenSource && pollen.details != null && pollen.details.has("_openMeteo");
        boolean googleWeather = !openMeteo && !openWeather;
        boolean googleAir = showAirSource && !meteoAir;
        boolean googlePollen = showPollenSource && !meteoPollen;
        if (openWeather) addOpenWeatherAttribution(pageContent());
        if (openMeteo || meteoAir || meteoPollen) {
            JSONObject source = lastCurrentWeather == null ? null : lastCurrentWeather.optJSONObject("_openMeteo");
            String model = source == null ? "" : source.optString("modelLabel", "");
            if (model.isEmpty()) model = OpenMeteoConfig.modelLabel(OpenMeteoConfig.model(this));
            addDataAttribution(pageContent(), true, openMeteo, meteoAir, meteoPollen,
                    openMeteo ? "Open-Meteo · " + model : null);
        }
        if (googleWeather || googleAir || googlePollen) {
            addDataAttribution(pageContent(), false, googleWeather, googleAir, googlePollen, null);
        }
    }

    void makeChildrenUnimportant(ViewGroup parent) {
        if (parent == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (child instanceof ViewGroup) makeChildrenUnimportant((ViewGroup) child);
        }
    }

    String dayPreviewKey(int index) {
        return "day:" + index;
    }

    int forecastDayUvIndex(JSONObject day) {
        int uv = safeInt(day, "uvIndex", -1);
        if (uv >= 0) return uv;
        return safeInt(day == null ? null : day.optJSONObject("daytimeForecast"),
                "uvIndex", -1);
    }

    String hourPreviewKey(JSONObject hour) {
        String identity = hourlyIdentity(hour);
        return identity.isEmpty() ? "hour:" + System.identityHashCode(hour) : "hour:" + identity;
    }

    String hourPreviewLabel(JSONObject hour, ZoneId zone) {
        LocalDate date = hourLocalDate(hour, zone);
        String day = "";
        if (date != null) {
            try {
                Locale locale = AppLocaleManager.activeLocale(this);
                day = AppLocaleManager.capitalize(
                        date.format(DateTimeFormatter.ofPattern("EEE", locale)), locale);
            } catch (Exception ignored) { }
        }
        String time = hourLabel(hour, zone);
        return day.isEmpty() ? time : day + " " + time;
    }

    void configureHourPreviewCell(
            LinearLayout cell,
            JSONObject hour,
            ZoneId zone,
            boolean nowCell,
            String detailDescription) {
        if (cell == null) return;
        cell.setClickable(true);
        cell.setFocusable(true);
        cell.setBackground(previewTargetBackground(dp(14)));
        makeChildrenUnimportant(cell);
        String condition = description(hour);
        if (nowCell) {
            cell.setContentDescription((detailDescription == null ? "Now" : detailDescription)
                    + ", " + condition + ". Tap to restore current weather.");
            cell.setOnClickListener(v -> forecastPreview.restore(true));
            applyPreviewSelectionVisual(cell, false);
            return;
        }
        String key = hourPreviewKey(hour);
        String label = hourPreviewLabel(hour, zone);
        SceneSpec scene = SceneSpec.fromWeather(hour, safeBoolean(hour, "isDaytime", true));
        cell.setContentDescription((detailDescription == null ? label : detailDescription)
                + ", " + condition + ". Tap to preview this hour; tap again to return to now.");
        int uv = safeInt(hour, "uvIndex", -1);
        cell.setOnClickListener(v -> forecastPreview.select(key, label, scene, uv, false, hour));
        forecastPreview.registerTarget(cell, key);
    }

    void applyScenePalette(String scene) {
        if ("night".equals(scene)) {
            cardColor = Color.rgb(12, 26, 54);
            glassCardTop = GlassDrawable.NIGHT_CARD_TOP;
            glassCardBottom = GlassDrawable.NIGHT_CARD_BOTTOM;
            glassTileTop = GlassDrawable.NIGHT_TILE_TOP;
            glassTileBottom = GlassDrawable.NIGHT_TILE_BOTTOM;
            glassEdge = Color.argb(26, 255, 255, 255);
        } else if ("rain".equals(scene)) {
            cardColor = Color.argb(104, 40, 65, 87);
            glassCardTop = Color.argb(96, 49, 70, 89);
            glassCardBottom = Color.argb(54, 23, 40, 56);
            glassTileTop = Color.argb(84, 51, 73, 94);
            glassTileBottom = Color.argb(46, 24, 43, 60);
            glassEdge = Color.argb(26, 255, 255, 255);
        } else if ("snow".equals(scene)) {
            cardColor = Color.argb(98, 67, 101, 132);
            glassCardTop = Color.argb(90, 82, 112, 138);
            glassCardBottom = Color.argb(50, 52, 80, 105);
            glassTileTop = Color.argb(78, 84, 116, 144);
            glassTileBottom = Color.argb(44, 54, 83, 110);
            glassEdge = Color.argb(26, 255, 255, 255);
        } else {
            cardColor = Color.rgb(45, 91, 142);
            glassCardTop = GlassDrawable.DAY_CARD_TOP;
            glassCardBottom = GlassDrawable.DAY_CARD_BOTTOM;
            glassTileTop = GlassDrawable.DAY_TILE_TOP;
            glassTileBottom = GlassDrawable.DAY_TILE_BOTTOM;
            glassEdge = Color.argb(26, 255, 255, 255);
        }
        for (GlassDrawable drawable : glassDrawables) {
            applyGlassPalette(drawable);
        }
        if (refreshIndicator != null) {
            refreshIndicator.setPalette(glassCardTop, glassCardBottom, settingsAccent(scene));
        }
    }

    void applyGlassPalette(GlassDrawable drawable) {
        if (drawable == null) return;
        drawable.setTransparency(weatherPreferences.tileTransparency());
        if (drawable.hasFixedColors()) return;
        if (drawable.isOverviewCard()) drawable.setFillOpacityBoost(overviewBackdropOpacityBoost());
        if (drawable.isTile()) {
            drawable.setColors(glassTileTop, glassTileBottom, glassEdge);
        } else {
            drawable.setColors(glassCardTop, glassCardBottom, glassEdge);
        }
    }

    void showError(Exception e) {
        if (lastCurrentWeather != null && lastDailyWeather != null) {
            // Keep the last published forecast through a failed location/network update.
            forecastRefreshFailed = true;
            progress.setVisibility(View.GONE);
            status.setText(String.format(Locale.getDefault(), "%1$s · %2$s",
                    UiTranslations.text(this, "Could not update forecast"), dataAgeLabel(lastCurrentWeather)));
            return;
        }
        if (forecastDaySheet != null) dismissForecastDaySheet();
        clearDynamicContent();
        progress.setVisibility(View.GONE);
        status.setText(UiTranslations.text(this, "Could not load forecast"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));

        String message;
        if (e instanceof WeatherRequestException) {
            message = e.getMessage();
        } else if (e instanceof IllegalStateException
                && "API key is not configured".equals(e.getMessage())) {
            message = "API key is not configured";
        } else {
            message = "Weather data could not be loaded. Please retry.";
        }
        if (message == null || message.trim().isEmpty()) {
            message = "Weather data could not be loaded. Please retry.";
        }
        box.addView(text(message, 14, false, WHITE));

        Button retry = button("Retry");
        retry.setOnClickListener(v -> refreshWeather(true));
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, dp(44));
        retryLp.topMargin = dp(14);
        box.addView(retry, retryLp);

        globalErrorView = card(box, dp(24));
        overviewPageContent.addView(globalErrorView);
    }

    void clearDynamicContent() {
        if (forecastDaySheet != null && lastDailyWeather == null) dismissForecastDaySheet();
        dailyDetails = null;
        heroContainer = null;
        heroTemperatureView = null;
        heroSubtitleView = null;
        if (globalErrorView != null) {
            ViewGroup parent = (ViewGroup) globalErrorView.getParent();
            if (parent != null) parent.removeView(globalErrorView);
            globalErrorView = null;
        }
        cancelActiveOverviewDrag();
        forecastPreview.clearViewBindings();
        if (overviewPageContent != null) overviewPageContent.removeAllViews();
        if (dailyPageContent != null) dailyPageContent.removeAllViews();
        if (precipitationPageContent != null) precipitationPageContent.removeAllViews();
        activePageContent = this instanceof MainActivity
                ? ((MainActivity) this).activeForecastPageContent()
                : (precipitationMode ? precipitationPageContent : overviewPageContent);
        glassDrawables.clear();
        clearWeatherSurfaceTiles();
        sunTrackViews.clear();
        clearPrecipitationModeViews();
    }

    View card(View child, int radiusPx) {
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setBackground(newGlassDrawable(radiusPx, false));
        registerWeatherSurfaceTile(holder, radiusPx);
        holder.addView(child, new LinearLayout.LayoutParams(-1, -2));
        return holder;
    }

    GlassDrawable newGlassDrawable(int radiusPx, boolean tile) {
        GlassDrawable drawable = new GlassDrawable(
                radiusPx,
                Math.max(1f, getResources().getDisplayMetrics().density),
                tile);
        applyGlassPalette(drawable);
        glassDrawables.add(drawable);
        return drawable;
    }

    GlassDrawable newEnvironmentalGlassDrawable(int radiusPx, boolean tile) {
        GlassDrawable drawable = newGlassDrawable(radiusPx, tile);
        drawable.setFillOpacityBoost(DETAIL_GLASS_OPACITY_BOOST);
        return drawable;
    }

    void applyTileTransparency() {
        for (GlassDrawable drawable : glassDrawables) applyGlassPalette(drawable);
        if (headerGlass != null) headerGlass.requestBlurRefresh();
        if (bottomGlass != null) bottomGlass.requestBlurRefresh();
    }

    LinearLayout.LayoutParams defaultCardParams() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    GradientDrawable roundedBg(int color, int radiusPx) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radiusPx);
        return bg;
    }

    Button button(String label) {
        Button b = new Button(this);
        b.setText(UiTranslations.text(this, label));
        b.setTextColor(WHITE);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setPadding(dp(15), 0, dp(15), 0);
        b.setBackground(roundedBg(Color.argb(36, 255, 255, 255), dp(22)));
        return b;
    }

    TextView text(String value, int sp, boolean bold, int color) {
        TextView view = new TextView(this);
        view.setText(value == null ? "" : UiTranslations.text(this, value));
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setFontFeatureSettings("kern");
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return view;
    }

    TextView text(String value, float sp, boolean bold, int color) {
        TextView view = new TextView(this);
        view.setText(value == null ? "" : UiTranslations.text(this, value));
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setFontFeatureSettings("kern");
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return view;
    }

    String windUnitPreference() {
        return weatherPreferences.windUnit(isFahrenheitUnit());
    }

    String pressureUnitPreference() {
        return weatherPreferences.pressureUnit();
    }

    String visibilityUnitPreference() {
        return weatherPreferences.visibilityUnit(isFahrenheitUnit());
    }

    String formatWindSpeed(JSONObject speed) {
        Double kmh = speedKilometersPerHour(speed);
        if (kmh == null) return "—";
        String unit = windUnitPreference();
        double value;
        if (WIND_MPH.equals(unit)) value = kmh / 1.609344d;
        else if (WIND_MS.equals(unit)) value = kmh / 3.6d;
        else if (WIND_KNOTS.equals(unit)) value = kmh / 1.852d;
        else value = kmh;
        return trimNumber(value) + " " + unit;
    }

    static Double speedKilometersPerHour(JSONObject speed) {
        Double value = numberValue(speed, "value");
        if (value == null) return null;
        String unit = safeUnitString(speed);
        if (unit.contains("MILE") || "MPH".equals(unit) || "MI/H".equals(unit)) {
            return value * 1.609344d;
        }
        if (unit.contains("METER") && unit.contains("SECOND")
                || "M/S".equals(unit) || "MPS".equals(unit)) {
            return value * 3.6d;
        }
        if (unit.contains("KNOT") || "KT".equals(unit) || "KTS".equals(unit)) {
            return value * 1.852d;
        }
        if (unit.contains("KILOMETER") || "KM/H".equals(unit) || "KPH".equals(unit)) {
            return value;
        }
        // Unit metadata is optional. WeatherNext always requests METRIC from Google Weather.
        return value;
    }

    String formatPressure(JSONObject pressure) {
        Double hpa = pressureHpa(pressure);
        if (hpa == null) return "—";
        String unit = pressureUnitPreference();
        if (PRESSURE_INHG.equals(unit)) {
            return String.format(Locale.getDefault(), "%.2f %s", hpa * 0.0295299830714d, unit);
        }
        if (PRESSURE_MMHG.equals(unit)) {
            return String.format(Locale.getDefault(), "%.1f %s", hpa * 0.750061683d, unit);
        }
        return Math.round(hpa) + " " + PRESSURE_HPA;
    }

    static Double pressureHpa(JSONObject pressure) {
        if (pressure == null) return null;
        Double value = numberValue(pressure, "meanSeaLevelMillibars");
        if (value != null) return value;
        value = numberValue(pressure, "meanSeaLevelHectopascals");
        if (value != null) return value;
        value = numberValue(pressure, "value");
        if (value == null) return null;
        String unit = safeUnitString(pressure);
        if (unit.contains("INHG") || unit.contains("INCH")) return value / 0.0295299830714d;
        if (unit.contains("MMHG") || unit.contains("MILLIMETER")) return value / 0.750061683d;
        if (unit.contains("KILOPASCAL") || "KPA".equals(unit)) return value * 10d;
        if ((unit.contains("PASCAL") || "PA".equals(unit))
                && !unit.contains("HECTO")) return value / 100d;
        return value;
    }

    String formatVisibility(JSONObject visibility) {
        Double km = visibilityKilometers(visibility);
        if (km == null) return "—";
        String unit = visibilityUnitPreference();
        double value = VISIBILITY_MI.equals(unit) ? km / 1.609344d : km;
        return trimNumber(value) + " " + unit;
    }

    static Double visibilityKilometers(JSONObject visibility) {
        if (visibility == null) return null;
        Double value = numberValue(visibility, "distance");
        if (value == null) value = numberValue(visibility, "value");
        if (value == null) return null;
        String unit = safeUnitString(visibility);
        if (unit.contains("MILE") || "MI".equals(unit)) return value * 1.609344d;
        if (unit.contains("KILOMETER") || "KM".equals(unit)) return value;
        // Missing unit metadata follows the METRIC API request.
        return value;
    }

    static String safeUnitString(JSONObject object) {
        if (object == null) return "";
        String value = object.optString("unit", "");
        if (value == null) return "";
        return value.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    static int settingsAccent(String scene) {
        if ("night".equals(scene)) return Color.rgb(154, 202, 255);
        if ("thunder".equals(scene)) return Color.rgb(176, 213, 255);
        if ("rain".equals(scene) || "fog".equals(scene)) return Color.rgb(168, 218, 244);
        if ("snow".equals(scene)) return Color.rgb(220, 242, 255);
        return Color.rgb(151, 211, 255);
    }

    static String settingsSceneKey(JSONObject current, boolean daytime) {
        String key = conditionKey(SceneSpec.glyphCondition(current));
        if ("thunder".equals(key) || "rain".equals(key)
                || "fog".equals(key) || "snow".equals(key)) {
            return key;
        }
        return daytime ? "day" : "night";
    }

    String dataAgeLabel(JSONObject current) {
        if (current != null && current.optBoolean(SavedForecast.FALLBACK, false)) {
            long fetchedAt = current.optLong(SavedForecast.FETCHED_AT, 0L);
            String savedAt = WeatherTimeFormat.saved(this, fetchedAt, ZoneId.systemDefault());
            return getString(R.string.forecast_saved_status, savedAt);
        }
        boolean openMeteo = current != null && current.has("_openMeteo");
        if (openMeteo) return UiTranslations.text(this, "Open-Meteo forecast loaded");
        boolean openWeather = current != null && current.has(OpenWeatherClient.META_KEY);
        Instant published = parseInstant(current == null ? null : current.optString("currentTime", null));
        if (published == null) {
            return UiTranslations.text(this, openWeather
                    ? "OpenWeather 4.0 data loaded" : "Google Weather data loaded");
        }
        long minutes;
        try {
            minutes = Duration.between(published, Instant.now()).toMinutes();
        } catch (Exception ignored) {
            return openWeather ? "OpenWeather 4.0 data loaded" : "Google Weather data loaded";
        }
        if (minutes < 0) minutes = 0;
        if (minutes == 0) return UiTranslations.text(this, "Data published just now");
        if (minutes == 1) return UiTranslations.text(this, "Data published 1 minute ago");
        String age = RelativeDateTimeFormatter.getInstance(Locale.getDefault())
                .formatNumeric(-minutes, RelativeDateTimeFormatter.RelativeDateTimeUnit.MINUTE);
        return UiTranslations.text(this, "Updated") + " · " + age;
    }

}
