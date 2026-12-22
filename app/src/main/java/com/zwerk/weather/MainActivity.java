package com.zwerk.weather;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.PasswordTransformationMethod;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;


import org.json.JSONObject;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

public class MainActivity extends WeatherSettingsFlowActivity implements DeviceLocationRefreshCoordinator.Callback {
    static final String ACTION_WIDGET_REFRESH = "com.zwerk.weather.action.WIDGET_REFRESH_FORECAST";
    static final String ACTION_WIDGET_PRECIPITATION =
            "com.zwerk.weather.action.WIDGET_OPEN_PRECIPITATION";
    static final String ACTION_WIDGET_FORECAST =
            "com.zwerk.weather.action.WIDGET_OPEN_FORECAST";
    private static final int PAGE_OVERVIEW = 0;
    private static final int PAGE_DAILY = 1;
    private static final int PAGE_PRECIPITATION = 2;
    private static final int PAGE_RADAR = 3;
    private static final int PAGE_SETTINGS = 4;
    private static final String PREF_SUPPORT_FIRST_OPEN = "support_first_open_at";
    private static final String PREF_SUPPORT_LAUNCH_COUNT = "support_launch_count";
    private static final long PLACE_NAME_RETRY_MILLIS = 30_000L;
    private static final long SUPPORT_PROMPT_DELAY_MILLIS = 3L * 24L * 60L * 60L * 1000L;
    private final Handler supportPromptHandler = new Handler(Looper.getMainLooper());
    private final Runnable supportPromptTask = this::showSupportPromptIfEligible;
    private Dialog supportPromptDialog;
    private final Runnable widgetBackgroundPromptTask = this::showWidgetBackgroundPrompt;
    private Dialog widgetBackgroundPromptDialog;
    private ForecastSwipeLayout forecastSwipeLayout;
    private LinearLayout radarPageContent;
    private RadarPageView radarPageView;

    void refreshTimeFormat() {
        if (radarPageView != null) radarPageView.refreshTimeFormat();
    }
    private TextView radarModeButton;
    private TextView dailyModeTab;
    private TextView settingsModeTab;
    private LinearLayout settingsPageContent;
    private final LinearLayout[] weatherPageWrappers = new LinearLayout[4];
    private final TextView[] weatherPageStatus = new TextView[PAGE_PRECIPITATION + 1];
    private final ProgressBar[] weatherPageProgress = new ProgressBar[PAGE_PRECIPITATION + 1];
    private SettingsScreen settingsScreen;
    private Bundle restoredSettingsState;
    private Intent pendingSettingsAction;
    private boolean precipitationPageEnabled;
    private boolean radarPageEnabled;
    private boolean radarFullscreen;
    private LinearLayout cityIndicatorRow;
    private int selectedForecastPage = PAGE_OVERVIEW;
    private int transitionTargetPage = PAGE_OVERVIEW;
    private boolean activityPaused;
    private DevicePlaceNameLookup devicePlaceNames;
    private PlaceNameScope lastPlaceNameAttempt;
    private long lastPlaceNameAttemptAt;

    private final android.graphics.Rect systemBarInsets = new android.graphics.Rect();
    private boolean radarRefreshIndicatorActive;
    private boolean precipitationRefreshIndicatorActive;
    private FrameLayout modeSwitchHolder;
    private LinearLayout modeSwitchLabels;
    private View modeSwitchThumb;
    private float modeSwitchProgress;
    private static final long STATUS_AGE_REFRESH_INTERVAL_MILLIS = 60_000L;
    private int activeModalSheets;
    private float forecastSheetBackdropReveal;
    private final Handler statusAgeHandler = new Handler(Looper.getMainLooper());
    private boolean statusAgeRefreshRunning;
    private long deviceLocationChosenAt;
    private boolean returningFromLocationSettings;
    private final Runnable statusAgeRefresh = new Runnable() {
        @Override public void run() {
            if (!statusAgeRefreshRunning) return;
            Instant now = Instant.now();
            boolean hoursChanged = OpenMeteoForecastClient.pruneElapsedHourly(lastHourlyWeather, now);
            if (hoursChanged || (displayedForecastDate != null && !displayedForecastDate.equals(
                    now.atZone(responseZone(lastCurrentWeather, lastHourlyWeather, lastDailyWeather)).toLocalDate()))) {
                rerenderLastWeather();
            }
            if (radarPageView != null && selectedForecastPage == PAGE_RADAR) {
                radarPageView.updateMapTheme();
                radarPageView.refreshStatusLabel();
            }
            if (selectedForecastPage == PAGE_PRECIPITATION) refreshRainNowMarker();
            if (statusShowsDataAge()) notifyActiveForecastStatusChanged();
            statusAgeHandler.postDelayed(this, STATUS_AGE_REFRESH_INTERVAL_MILLIS);
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLocaleManager.wrap(newBase));
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        BlurTier.readDebugOverrides(getIntent());
        getWindow().getDecorView().post(() -> WidgetPreviews.publish(this));
        recordSupportPromptLaunch();
        RainAlertManager.reconcile(this);
        SevereAlertManager.reconcile(this);
        weatherPreferences = new WeatherPreferences(this);
        forecastDiskCache = new ForecastDiskCache(this);
        boolean widgetRefreshRequested = consumeWidgetRefreshIntent(getIntent());
        boolean widgetPrecipitationRequested = consumeWidgetPrecipitationIntent(getIntent());
        boolean widgetForecastRequested = consumeWidgetForecastIntent(getIntent());
        forceNextWeatherLoad |= widgetRefreshRequested;
        precipitationPageEnabled = weatherPreferences.precipitationPageEnabled();
        radarPageEnabled = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(SettingsActivity.PREF_RADAR_PAGE, true);
        configureWindow();
        locationRefreshCoordinator = new DeviceLocationRefreshCoordinator(this, LOCATION_REQUEST, this);

        latitude = getPreferences(MODE_PRIVATE).getFloat("lat", (float) latitude);
        longitude = getPreferences(MODE_PRIVATE).getFloat("lon", (float) longitude);
        locationName = getPreferences(MODE_PRIVATE).getString("name", locationName);
        CityManagerActivity.migrateLegacyMainActivityPreferences(this);
        CityManagerActivity.LocationSnapshot widgetCity = consumeWidgetCity(getIntent());
        if (widgetCity != null) CityManagerActivity.selectLocation(this, widgetCity.id);
        CityManagerActivity.LocationSnapshot selected = CityManagerActivity.getSelectedLocation(this);
        if (selected != null) {
            selectedLocationId = selected.id;
            latitude = selected.lat;
            longitude = selected.lon;
            locationName = selected.name;
            usingDeviceLocation = selected.isDevice;
            getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_EXPLICIT_NON_DEVICE_LOCATION, !selected.isDevice)
                    .apply();
        }
        activeTemperatureUnit = temperatureUnitPreference();
        cleanupForecastCaches();
        cleanupOptionalCaches();

        restoredSettingsState = state == null ? null : state.getBundle("settings_screen");
        buildShell();
        if (state != null && !widgetRefreshRequested && widgetCity == null) {
            int restoredPage = state.getInt("selected_page", PAGE_OVERVIEW);
            selectedForecastPage = forecastPageEnabled(restoredPage) ? restoredPage : PAGE_OVERVIEW;
            precipitationMode = selectedForecastPage == PAGE_PRECIPITATION;
            activePageContent = activeForecastPageContent();
            forecastSwipeLayout.resetPagePositions();
            updateForecastModeButtons();
        }
        updateWeatherPauseState();
        if (Build.VERSION.SDK_INT >= 33) MainBackNavigation.register(this, this::handleMainBack);
        content.postDelayed(() -> UpdateChecker.checkForUpdates(this, false), 1800L);
        if (!hasConfiguredActiveProviderKey()) {
            status.setText(UiTranslations.text(this, OpenMeteoConfig.isOpenWeather(this)
                    ? "OpenWeather API key required" : "Google API key required"));
            progress.setVisibility(View.GONE);
            showApiKeySetupDialog();
            return;
        }
        continueStartupAfterApiKey();
        if (widgetPrecipitationRequested) {
            if (precipitationPageEnabled) {
                switchForecastMode(PAGE_PRECIPITATION);
                forecastSwipeLayout.resetPagePositions();
            }
        } else if (widgetForecastRequested) {
            switchForecastMode(PAGE_DAILY);
            forecastSwipeLayout.resetPagePositions();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        CityManagerActivity.LocationSnapshot widgetCity = consumeWidgetCity(intent);
        boolean changedCity = widgetCity != null && !widgetCity.id.equals(selectedLocationId)
                && CityManagerActivity.selectLocation(this, widgetCity.id);
        if (changedCity) {
            suppressNextResumeWeatherLoad = true;
            applySelectedLocationResult(new Intent()
                    .putExtra(CityManagerActivity.EXTRA_LOCATION_ID, widgetCity.id)
                    .putExtra(CityManagerActivity.EXTRA_LOCATION_NAME, widgetCity.name)
                    .putExtra(CityManagerActivity.EXTRA_LATITUDE, widgetCity.lat)
                    .putExtra(CityManagerActivity.EXTRA_LONGITUDE, widgetCity.lon));
        } else if (widgetCity != null) {
            suppressNextResumeWeatherLoad = true;
        }
        if (consumeWidgetPrecipitationIntent(intent)) {
            suppressNextResumeWeatherLoad = true;
            if (precipitationPageEnabled) {
                cancelForecastSwipe();
                switchForecastMode(PAGE_PRECIPITATION);
                forecastSwipeLayout.resetPagePositions();
            }
            return;
        }
        if (consumeWidgetForecastIntent(intent)) {
            suppressNextResumeWeatherLoad = true;
            cancelForecastSwipe();
            rerenderDailyPage();
            switchForecastMode(PAGE_DAILY);
            forecastSwipeLayout.resetPagePositions();
            return;
        }
        if (!consumeWidgetRefreshIntent(intent)) {
            if (widgetCity != null) switchForecastMode(PAGE_OVERVIEW);
            return;
        }
        suppressNextResumeWeatherLoad = true;
        cancelForecastSwipe();
        switchForecastMode(PAGE_OVERVIEW);
        forecastSwipeLayout.resetPagePositions();
        if (!hasConfiguredActiveProviderKey()) {
            forceNextWeatherLoad = true;
            showApiKeySetupDialog();
        } else if (!changedCity) {
            performPullRefresh();
        }
    }

    private CityManagerActivity.LocationSnapshot consumeWidgetCity(Intent intent) {
        if (intent == null) return null;
        int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        intent.removeExtra(AppWidgetManager.EXTRA_APPWIDGET_ID);
        return WidgetConfiguration.owns(this, id) ? WidgetConfiguration.read(this, id).city(this) : null;
    }

    private static boolean consumeWidgetRefreshIntent(Intent intent) {
        if (intent == null || !ACTION_WIDGET_REFRESH.equals(intent.getAction())) return false;
        // A recreated activity must not replay a request the user already made.
        intent.setAction(Intent.ACTION_MAIN);
        return true;
    }

    private boolean consumeWidgetPrecipitationIntent(Intent intent) {
        if (intent == null || !ACTION_WIDGET_PRECIPITATION.equals(intent.getAction())) return false;
        minuteRangeHours = MINUTE_RANGE_SIX_HOURS;
        intent.setAction(Intent.ACTION_MAIN);
        return true;
    }

    private boolean consumeWidgetForecastIntent(Intent intent) {
        if (intent == null || !ACTION_WIDGET_FORECAST.equals(intent.getAction())) return false;
        getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                .putString(PREF_DAILY_MODE, "line").apply();
        intent.setAction(Intent.ACTION_MAIN);
        return true;
    }

    void configureWindow() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.setFlags(
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        WeatherSystemBars.applyAppearance(window);
    }

    void buildShell() {
        skyLayout = new SkyLayout(this);
        SkyLayout root = skyLayout;
        if (weatherPreferences != null) {
            skyLayout.setAnimationFrameIntervalMs(weatherPreferences.animationFrameIntervalMs());
        }

        mainScroll = new RefreshScrollView(this);
        RefreshScrollView scroll = mainScroll;
        scroll.setContentDrawListener(this::refreshForecastGlassCaptures);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroll.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (headerGlass != null) headerGlass.requestBlurRefresh();
            if (bottomGlass != null) bottomGlass.requestBlurRefresh();
            updateWeatherBackgroundBlur(scrollY);
            if (tileWeatherOverlay != null && tileWeatherOverlay.getVisibility() == View.VISIBLE) {
                tileWeatherOverlay.invalidate();
            }
        });
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot && forecastPageHost != null) forecastPageHost.requestLayout();
        });

        GlassSourceScrollView.OverlayHost scrollContentContainer =
                new GlassSourceScrollView.OverlayHost(this);
        scrollContentContainer.setClipChildren(false);
        scrollContentContainer.setClipToPadding(false);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scrollContentContainer.addView(content, new FrameLayout.LayoutParams(-1, -2));

        tileWeatherOverlay = new TileWeatherOverlayView(this, scrollContentContainer, scroll);
        if (weatherPreferences != null) {
            tileWeatherOverlay.setAnimationFrameIntervalMs(weatherPreferences.animationFrameIntervalMs());
        }
        scrollContentContainer.setOverlayChild(tileWeatherOverlay);
        scroll.setOverlayHost(scrollContentContainer);
        scrollContentContainer.addView(tileWeatherOverlay, new FrameLayout.LayoutParams(-1, -1));

        scroll.addView(scrollContentContainer, new ScrollView.LayoutParams(-1, -2));
        forecastSwipeLayout = new ForecastSwipeLayout(this);
        forecastSwipeLayout.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        root.addView(forecastSwipeLayout, new FrameLayout.LayoutParams(-1, -1));

        headerGlass = new HeaderGlassView(this, scroll);
        headerGlass.setOemBlurStateListener(this::updateOverviewOverScrollPolicy);
        headerGlass.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerGlass.setClickable(false);
        headerGlass.setFocusable(false);
        FrameLayout.LayoutParams glassLp = new FrameLayout.LayoutParams(-1, dp(68), Gravity.TOP);
        root.addView(headerGlass, glassLp);

        refreshIndicator = new RefreshIndicatorView(this);
        refreshIndicator.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams refreshLp = new FrameLayout.LayoutParams(
                Math.min(refreshIndicator.preferredWidth(), getResources().getDisplayMetrics().widthPixels - dp(48)),
                dp(42),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        refreshLp.topMargin = dp(72);
        root.addView(refreshIndicator, refreshLp);

        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(18), dp(2), dp(18), 0);
        toolbar.setBackgroundColor(Color.TRANSPARENT);

        locationArea = new LocationSwipeLayout(this);
        locationArea.setOrientation(LinearLayout.VERTICAL);
        locationArea.setGravity(Gravity.CENTER_VERTICAL);
        locationArea.setClickable(true);
        locationArea.setFocusable(true);
        locationArea.setOnClickListener(v -> {
            if (forecastPreview.isPreviewing()) {
                forecastPreview.restore(true);
                if (expandedDayIndex != -1) {
                    expandedDayIndex = -1;
                    rerenderDailyPage();
                }
            } else {
                openCityManager();
            }
        });

        locationTitle = text(locationName, 20, false, WHITE);
        locationTitle.setText(locationHeaderLabel(locationName));
        locationTitle.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        locationTitle.setGravity(Gravity.CENTER_VERTICAL);
        locationTitle.setSingleLine(true);
        locationTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        locationArea.addView(locationTitle, new LinearLayout.LayoutParams(-1, dp(29)));

        cityIndicatorRow = new LinearLayout(this);
        cityIndicatorRow.setOrientation(LinearLayout.HORIZONTAL);
        cityIndicatorRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        cityIndicatorRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams dotsLp = new LinearLayout.LayoutParams(-1, dp(10));
        dotsLp.topMargin = dp(2);
        locationArea.addView(cityIndicatorRow, dotsLp);

        makeChildrenUnimportant(locationArea);
        toolbar.addView(locationArea, new LinearLayout.LayoutParams(0, dp(52), 1));

        HeaderGlyphButton places = new HeaderGlyphButton(this, HeaderGlyphButton.MENU_PLUS);
        places.setContentDescription(UiTranslations.text(this, "Choose forecast location"));
        places.setOnClickListener(v -> openCityManager());
        toolbar.addView(places, new LinearLayout.LayoutParams(dp(44), dp(44)));

        FrameLayout.LayoutParams toolbarLp = new FrameLayout.LayoutParams(-1, dp(68), Gravity.TOP);
        root.addView(toolbar, toolbarLp);
        setContentView(root);

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Rect bars = WeatherSystemBars.safeInsets(insets);
            int top = bars.top;
            int bottom = bars.bottom;
            int pinnedHeaderBottom = top + dp(68);
            applyPageInsets(bars);
            toolbar.setPadding(dp(18), top, dp(18), 0);
            FrameLayout.LayoutParams toolbarParams = (FrameLayout.LayoutParams) toolbar.getLayoutParams();
            toolbarParams.height = pinnedHeaderBottom;
            toolbar.setLayoutParams(toolbarParams);
            if (headerGlass != null) {
                FrameLayout.LayoutParams glassParams = (FrameLayout.LayoutParams) headerGlass.getLayoutParams();
                glassParams.height = pinnedHeaderBottom;
                headerGlass.setLayoutParams(glassParams);
                headerGlass.requestBlurRefresh();
            }
            if (modeSwitchHolder != null) {
                FrameLayout.LayoutParams dock = (FrameLayout.LayoutParams) modeSwitchHolder.getLayoutParams();
                dock.bottomMargin = bottom + dp(10);
                modeSwitchHolder.setLayoutParams(dock);
                if (bottomGlass != null) bottomGlass.requestBlurRefresh();
            }
            if (refreshIndicator != null) {
                FrameLayout.LayoutParams refreshParams =
                        (FrameLayout.LayoutParams) refreshIndicator.getLayoutParams();
                refreshParams.topMargin = pinnedHeaderBottom + dp(6);
                refreshIndicator.setLayoutParams(refreshParams);
            }
            return insets;
        });

        // Keep the shared loading state, but render it inside each weather page.
        // Settings can then slide in at its final height without hiding a sibling row.
        status = text("Preparing Zwerk Weather…", 13, false, SOFT_WHITE);
        status.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                for (int page = PAGE_OVERVIEW; page <= PAGE_DAILY; page++) {
                    if (weatherPageStatus[page] != null) weatherPageStatus[page].setText(s);
                }
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        progress = new WeatherProgressIndicator(this);
        progress.setIndeterminate(true);

        addForecastModeSwitch();
        forecastPageHost = new ForecastPageHost(this);
        forecastPageHost.setClipChildren(true);
        forecastPageHost.setClipToPadding(true);

        overviewPageContent = forecastPage();
        dailyPageContent = forecastPage();
        precipitationPageContent = forecastPage();
        radarPageContent = forecastPage();
        settingsPageContent = forecastPage();
        settingsScreen = new SettingsScreen(this, settingsPageContent, result -> {
            pendingSettingsAction = result;
            forecastSwipeLayout.animateModeChange(PAGE_OVERVIEW);
        });
        settingsScreen.initialize(restoredSettingsState);
        radarPageView = new RadarPageView(this);
        radarPageView.setStatusChangedListener(this::notifyActiveForecastStatusChanged);
        radarPageView.setFullscreenToggleListener(this::applyRadarFullscreen);
        radarPageView.setLocation(latitude, longitude);
        radarPageContent.addView(radarPageView,
                new LinearLayout.LayoutParams(-1, -1));
        activePageContent = overviewPageContent;
        createWeatherPage(PAGE_OVERVIEW, overviewPageContent);
        createWeatherPage(PAGE_DAILY, dailyPageContent);
        createWeatherPage(PAGE_PRECIPITATION, precipitationPageContent);
        weatherPageWrappers[PAGE_RADAR] = radarPageContent;
        radarPageContent.setVisibility(View.INVISIBLE);
        forecastPageHost.addView(radarPageContent, new FrameLayout.LayoutParams(-1, -1));
        forecastPageHost.addView(settingsPageContent,
                new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        settingsPageContent.setVisibility(View.INVISIBLE);
        applyPageInsets(systemBarInsets);
        notifyActiveForecastStatusChanged();
        content.addView(forecastPageHost, new LinearLayout.LayoutParams(-1, -2));
        updateLocationAccessibility();
        updateCityPageIndicatorDots();
    }

    /** The header clicks to open locations and swipes to cycle through saved locations. */
    private final class LocationSwipeLayout extends LinearLayout {
        private final int touchSlop;
        private float startX;
        private float startY;
        private boolean gestureActive;

        LocationSwipeLayout(Context context) {
            super(context);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getX();
                    startY = event.getY();
                    gestureActive = true;
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    // Ignore multi-touch when deciding whether to swipe or activate the header.
                    gestureActive = false;
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!gestureActive) return true;
                    gestureActive = false;
                    float dx = event.getX() - startX;
                    float dy = event.getY() - startY;
                    if (Math.abs(dx) >= Math.max(dp(56), touchSlop * 2)
                            && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                        cycleSavedLocation(dx < 0 ? 1 : -1);
                    } else if (Math.abs(dx) <= touchSlop && Math.abs(dy) <= touchSlop) {
                        performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    gestureActive = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    return true;
                default:
                    return gestureActive;
            }
        }

        @Override public boolean performClick() {
            return super.performClick();
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            if (CityManagerActivity.getStoredLocations(MainActivity.this).size() < 2) return;
            info.setScrollable(true);
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.getId(),
                    UiTranslations.text(getContext(), "Next saved location")));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.getId(),
                    UiTranslations.text(getContext(), "Previous saved location")));
        }

        @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
            if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.getId()
                    || action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.getId()) {
                if (CityManagerActivity.getStoredLocations(MainActivity.this).size() < 2) return false;
                cycleSavedLocation(action
                        == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.getId()
                        ? 1 : -1);
                return true;
            }
            return super.performAccessibilityAction(action, arguments);
        }
    }

    private void cycleSavedLocation(int direction) {
        List<CityManagerActivity.LocationSnapshot> saved =
                CityManagerActivity.getStoredLocations(this);
        if (saved.size() < 2) return;

        int currentIndex = -1;
        for (int i = 0; i < saved.size(); i++) {
            if (saved.get(i).id.equals(selectedLocationId)) {
                currentIndex = i;
                break;
            }
        }
        if (currentIndex < 0) {
            CityManagerActivity.LocationSnapshot selected =
                    CityManagerActivity.getSelectedLocation(this);
            if (selected != null) {
                for (int i = 0; i < saved.size(); i++) {
                    if (saved.get(i).id.equals(selected.id)) {
                        currentIndex = i;
                        break;
                    }
                }
            }
        }
        if (currentIndex < 0) currentIndex = 0;
        int nextIndex = (currentIndex + direction) % saved.size();
        if (nextIndex < 0) nextIndex += saved.size();
        CityManagerActivity.LocationSnapshot next = saved.get(nextIndex);
        if (next.id.equals(selectedLocationId)) return;

        if (locationRefreshCoordinator != null) locationRefreshCoordinator.onSelectionChanged();
        // A header swipe is an explicit user selection for both saved cities and the saved
        // device entry. This also clears manual-location protection when returning to device.
        applyLocationSelection(next.lat, next.lon, next.name, next.isDevice, true);
        animateLocationHeader(direction);
        refreshWeather();
    }

    private void animateLocationHeader(int direction) {
        if (locationArea == null || !animationsAllowed()) return;
        ViewMotion.of(locationArea).cancel();
        locationArea.setAlpha(0.65f);
        locationArea.setTranslationX(direction > 0 ? -dp(14) : dp(14));
        ViewMotion.of(locationArea)
                .translationX(0f)
                .alpha(1f)
                .setDuration(180L)
                .start();
    }

    private LinearLayout forecastPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        return page;
    }

    /** Preserve weather spacing while keeping radar controls clear of the header and dock. */
    private void applyPageInsets(android.graphics.Rect bars) {
        systemBarInsets.set(bars);
        int headerBottom = bars.top + dp(68);
        int top = headerBottom + dp(8);
        int bottom = bars.bottom + dp(110);
        for (int page = PAGE_OVERVIEW; page <= PAGE_PRECIPITATION; page++) {
            LinearLayout wrapper = weatherPageWrappers[page];
            if (wrapper != null) wrapper.setPadding(dp(18), top, dp(18), bottom);
        }
        if (settingsPageContent != null) {
            settingsPageContent.setPadding(dp(18), top, dp(18), bottom);
        }
        applyRadarViewportInsets();
    }

    private void applyRadarViewportInsets() {
        if (radarPageView == null) return;
        if (radarFullscreen) {
            radarPageView.setViewportInsets(
                    systemBarInsets.left, systemBarInsets.top,
                    systemBarInsets.right, systemBarInsets.bottom);
        } else {
            radarPageView.setViewportInsets(
                    systemBarInsets.left, systemBarInsets.top + dp(68),
                    systemBarInsets.right, systemBarInsets.bottom + dp(72) + dp(10));
        }
    }

    private void applyRadarFullscreen(boolean fullscreen) {
        boolean next = fullscreen && selectedForecastPage == PAGE_RADAR;
        radarFullscreen = next;
        long duration = animationsAllowed() ? 180L : 0L;
        toggleChromeForFullscreen(toolbar, !next, duration);
        toggleChromeForFullscreen(modeSwitchHolder, !next, duration);
        if (headerGlass != null) {
            ViewMotion.of(headerGlass).cancel();
            headerGlass.setAlpha(1f);
            headerGlass.setVisibility(selectedForecastPage == PAGE_RADAR || next
                    ? View.GONE : View.VISIBLE);
        }
        applyRadarViewportInsets();
    }

    private void toggleChromeForFullscreen(View view, boolean visible, long duration) {
        if (view == null) return;
        ViewMotion.of(view).cancel();
        if (visible) {
            view.setVisibility(View.VISIBLE);
            if (duration <= 0L) {
                view.setAlpha(1f);
            } else {
                ViewMotion.of(view).alpha(1f).setDuration(duration).withEndAction(null).start();
            }
        } else if (duration <= 0L) {
            view.setAlpha(0f);
            view.setVisibility(View.GONE);
        } else {
            ViewMotion.of(view).alpha(0f).setDuration(duration)
                    .withEndAction(() -> view.setVisibility(View.GONE))
                    .start();
        }
    }

    @Override
    void setModalSheetVisible(boolean visible) {
        activeModalSheets = Math.max(0, activeModalSheets + (visible ? 1 : -1));
        updateWeatherPauseState();
    }

    @Override
    void setForecastSheetBackdropReveal(float reveal) {
        if (forecastSheetBackdropReveal == reveal) return;
        boolean wasRevealing = forecastSheetBackdropReveal > 0f;
        forecastSheetBackdropReveal = reveal;
        if (wasRevealing != (reveal > 0f)) {
            updateWeatherPauseState();
        } else if (skyLayout != null && isForecastDaySheetShowing()) {
            skyLayout.setSceneParticleOpacity(reveal);
        }
    }

    private boolean isModalPausedForWeather() {
        boolean forecastSheetShowing = isForecastDaySheetShowing();
        boolean revealingForecast = forecastSheetShowing && forecastSheetBackdropReveal > 0f;
        return activeModalSheets > (revealingForecast ? 1 : 0);
    }

    private void updateWeatherPauseState() {
        boolean forecastSheetShowing = isForecastDaySheetShowing();
        boolean modalPaused = isModalPausedForWeather();
        if (skyLayout != null) {
            skyLayout.setSceneParticleOpacity(forecastSheetShowing ? forecastSheetBackdropReveal : 1f);
            skyLayout.setScenePaused(activityPaused || modalPaused || selectedForecastPage == PAGE_RADAR);
        }
        updateTileWeatherPauseState();
    }

    private void updateTileWeatherPauseState() {
        if (tileWeatherOverlay == null) return;
        tileWeatherOverlay.setForecastPageActive(
                selectedForecastPage == PAGE_DAILY || transitionTargetPage == PAGE_DAILY);
        boolean currentHasTiles = selectedForecastPage <= PAGE_PRECIPITATION;
        boolean targetHasTiles = transitionTargetPage <= PAGE_PRECIPITATION;
        View weatherPage = currentHasTiles == targetHasTiles ? null
                : forecastPage(currentHasTiles ? selectedForecastPage : transitionTargetPage);
        tileWeatherOverlay.setTransitionClipPage(weatherPage);
        tileWeatherOverlay.setPaused(
                activityPaused || isModalPausedForWeather() || (!currentHasTiles && !targetHasTiles));
    }

    private void updateCityPageIndicatorDots() {
        if (cityIndicatorRow == null) return;
        List<CityManagerActivity.LocationSnapshot> saved =
                CityManagerActivity.getStoredLocations(this);
        if (saved.size() < 2) {
            cityIndicatorRow.removeAllViews();
            cityIndicatorRow.setVisibility(View.GONE);
            return;
        }
        int activeIndex = -1;
        for (int i = 0; i < saved.size(); i++) {
            if (saved.get(i).id.equals(selectedLocationId)) {
                activeIndex = i;
                break;
            }
        }
        if (activeIndex < 0) activeIndex = 0;
        cityIndicatorRow.removeAllViews();
        int dotCount = Math.min(saved.size(), 12);
        int clampedActive = Math.min(activeIndex, dotCount - 1);
        for (int i = 0; i < dotCount; i++) {
            boolean active = i == clampedActive;
            int size = dp(active ? 5 : 4);
            View dot = new View(this);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            dot.setBackground(roundedBg(
                    active ? Color.argb(235, 255, 255, 255) : Color.argb(105, 255, 255, 255),
                    size));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i < dotCount - 1) lp.setMarginEnd(dp(4));
            cityIndicatorRow.addView(dot, lp);
        }
        cityIndicatorRow.setVisibility(View.VISIBLE);
    }

    private void createWeatherPage(int page, LinearLayout pageContent) {
        LinearLayout wrapper = forecastPage();
        weatherPageWrappers[page] = wrapper;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, dp(7));
        StatusGlyphView glyph = new StatusGlyphView(this);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(glyph, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView caption = text(status.getText().toString(), 13, false, SOFT_WHITE);
        caption.setGravity(Gravity.CENTER_VERTICAL);
        caption.setOnClickListener(v -> performPullRefresh());
        caption.setTooltipText(UiTranslations.text(this, "Refresh forecast"));
        LinearLayout.LayoutParams captionLp = new LinearLayout.LayoutParams(0, dp(28), 1f);
        captionLp.leftMargin = dp(6);
        row.addView(caption, captionLp);
        weatherPageStatus[page] = caption;
        wrapper.addView(row);
        ProgressBar indicator = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        indicator.setIndeterminate(true);
        indicator.setAlpha(0.58f);
        indicator.setVisibility(progress.getVisibility());
        weatherPageProgress[page] = indicator;
        wrapper.addView(indicator, new LinearLayout.LayoutParams(-1, dp(1)));
        wrapper.addView(pageContent, new LinearLayout.LayoutParams(-1, -2));
        wrapper.setVisibility(page == selectedForecastPage ? View.VISIBLE : View.INVISIBLE);
        forecastPageHost.addView(wrapper, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
    }

    private final class WeatherProgressIndicator extends ProgressBar {
        WeatherProgressIndicator(Context context) {
            super(context, null, android.R.attr.progressBarStyleHorizontal);
        }

        @Override public void setVisibility(int visibility) {
            super.setVisibility(visibility);
            if (weatherPageProgress == null) return;
            for (ProgressBar indicator : weatherPageProgress) {
                if (indicator != null) indicator.setVisibility(visibility);
            }
        }
    }

    void cancelForecastSwipe() {
        if (forecastSwipeLayout != null) forecastSwipeLayout.cancelAndSnap();
    }

    private View forecastPage(int page) {
        if (page == PAGE_SETTINGS) return settingsPageContent;
        return weatherPageWrappers[page];
    }

    private boolean forecastPageEnabled(int page) {
        return page == PAGE_OVERVIEW || page == PAGE_DAILY || page == PAGE_SETTINGS
                || page == PAGE_PRECIPITATION && precipitationPageEnabled
                || page == PAGE_RADAR && radarPageEnabled;
    }

    private int adjacentForecastPage(int direction) {
        for (int page = selectedForecastPage + direction;
                page >= PAGE_OVERVIEW && page <= PAGE_SETTINGS; page += direction) {
            if (forecastPageEnabled(page)) return page;
        }
        return -1;
    }

    private int forecastPagePosition(int page) {
        int index = 0;
        for (int candidate = PAGE_OVERVIEW; candidate < page; candidate++) {
            if (forecastPageEnabled(candidate)) index++;
        }
        return index;
    }

    private int enabledForecastPageCount() {
        return 3 + (forecastPageEnabled(PAGE_PRECIPITATION) ? 1 : 0)
                + (forecastPageEnabled(PAGE_RADAR) ? 1 : 0);
    }

    /** Measures both prepared pages but gives the scroll view only the selected page's height. */
    private final class ForecastPageHost extends FrameLayout {
        private boolean transitioning;

        ForecastPageHost(Context context) {
            super(context);
        }

        void setTransitioning(boolean value) {
            if (transitioning == value) return;
            transitioning = value;
            requestLayout();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = View.MeasureSpec.getSize(widthMeasureSpec);
            int childWidth = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
            int childHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            int viewportHeight = mainScroll.getMeasuredHeight();
            if (viewportHeight == 0) viewportHeight = getResources().getDisplayMetrics().heightPixels;
            for (int page = PAGE_OVERVIEW; page <= PAGE_SETTINGS; page++) {
                forecastPage(page).measure(childWidth, page == PAGE_RADAR
                        ? View.MeasureSpec.makeMeasureSpec(viewportHeight, View.MeasureSpec.EXACTLY)
                        : childHeight);
            }
            int activeHeight = forecastPage(selectedForecastPage).getMeasuredHeight();
            int height = activeHeight;
            if (transitioning) {
                View incoming = forecastPage(transitionTargetPage);
                height = Math.max(height, incoming.getMeasuredHeight()
                        + Math.max(0, Math.round(incoming.getTranslationY())));
            }
            setMeasuredDimension(resolveSize(width, widthMeasureSpec),
                    resolveSize(height, heightMeasureSpec));
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int width = right - left;
            for (int page = PAGE_OVERVIEW; page <= PAGE_SETTINGS; page++) {
                View child = forecastPage(page);
                child.layout(0, 0, width, child.getMeasuredHeight());
            }
        }
    }

    /** Quick start and long, soft landing for page changes that begin at rest. */
    private static final android.view.animation.Interpolator PAGE_INTERPOLATOR =
            new android.view.animation.PathInterpolator(0.25f, 0.1f, 0.1f, 1f);

    /** Slides each complete page while keeping the location header and dock stationary. */
    private final class ForecastSwipeLayout extends FrameLayout {
        private final int touchSlop;
        private float startX;
        private float startY;
        private boolean candidate;
        private boolean swiping;
        private boolean settling;
        private int settleTarget;
        private float pageOffset;
        private ValueAnimator settleAnimator;
        private VelocityTracker velocity;
        private final float minimumFlingVelocity;

        void cancelAndSnap() {
            candidate = false;
            swiping = false;
            settling = false;
            recycleVelocity();
            cancelPageAnimations();
            if (forecastPageHost instanceof ForecastPageHost) {
                ((ForecastPageHost) forecastPageHost).setTransitioning(false);
            }
            resetPagePositions();
        }

        private void cancelPageAnimations() {
            ValueAnimator running = settleAnimator;
            settleAnimator = null;
            if (running != null) running.cancel();
        }

        ForecastSwipeLayout(Context context) {
            super(context);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            minimumFlingVelocity = 320f * getResources().getDisplayMetrics().density;
        }

        private void trackVelocity(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) recycleVelocity();
            if (velocity == null) velocity = VelocityTracker.obtain();
            velocity.addMovement(event);
        }

        private void recycleVelocity() {
            if (velocity != null) velocity.recycle();
            velocity = null;
        }

        private boolean isAdjacent(int page) {
            return page == adjacentForecastPage(1) || page == adjacentForecastPage(-1);
        }

        /** Catches a page that is still sliding, so quick swipes flow into each other. */
        private boolean grabSettlingPage(MotionEvent event) {
            if (!settling) return false;
            float width = Math.max(1, getWidth());
            if (settleTarget != selectedForecastPage && Math.abs(pageOffset) > width / 2f) {
                // Mostly there: this is the current page now, so the next flick goes one further.
                int arrived = settleTarget;
                float rest = pageOffset + (arrived > selectedForecastPage ? width : -width);
                boolean neighbours = isAdjacent(arrived);
                finishModeChange(arrived);
                if (!neighbours) return false;
                swiping = true;
                startX = event.getX() - rest;
                startY = event.getY();
                applyPageDrag(rest);
                return true;
            }
            if (!isAdjacent(transitionTargetPage)) return false;
            ValueAnimator running = settleAnimator;
            settleAnimator = null;
            if (running != null) running.cancel();
            settling = false;
            swiping = true;
            startX = event.getX() - pageOffset;
            startY = event.getY();
            return true;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            if (radarFullscreen) return false;
            trackVelocity(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (grabSettlingPage(event) || settling) return true;
                    startX = event.getX();
                    startY = event.getY();
                    swiping = false;
                    candidate = !hitsHorizontalControl(this, startX, startY);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!candidate) break;
                    float dx = event.getX() - startX;
                    float dy = event.getY() - startY;
                    if (Math.max(Math.abs(dx), Math.abs(dy)) <= touchSlop) break;
                    // Lock the gesture once its direction is clear; a vertical scroll
                    // must never turn into a page change later in the same gesture.
                    candidate = false;
                    swiping = Math.abs(dx) > Math.abs(dy) * 1.5f
                            && adjacentForecastPage(dx < 0f ? 1 : -1) >= 0;
                    // Start from here, or the page would jump by the touch slop.
                    if (swiping) startX = event.getX();
                    return swiping;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    candidate = false;
                    break;
            }
            return false;
        }

        // Gesture-only pager. Each destination is also an accessible button in the dock.
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (settling) return true;
            if (!swiping) return super.onTouchEvent(event);
            if (event.getActionMasked() != MotionEvent.ACTION_DOWN) trackVelocity(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    applyPageDrag(directionalTranslation(event.getX() - startX));
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    swiping = false;
                    recycleVelocity();
                    settleBack(0f);
                    break;
                case MotionEvent.ACTION_UP:
                    swiping = false;
                    float speed = 0f;
                    if (velocity != null) {
                        velocity.computeCurrentVelocity(1000);
                        speed = velocity.getXVelocity();
                    }
                    recycleVelocity();
                    float dx = directionalTranslation(event.getX() - startX);
                    int target = adjacentForecastPage(dx < 0f ? 1 : -1);
                    boolean flung = Math.abs(speed) >= minimumFlingVelocity;
                    boolean sameWay = speed < 0f == dx < 0f;
                    // A flick decides by direction; a slow release decides by distance.
                    boolean commit = target >= 0 && dx != 0f
                            && (flung ? sameWay : Math.abs(dx) >= Math.max(dp(64), touchSlop * 2));
                    if (commit) settleTo(target, speed);
                    else settleBack(speed);
                    break;
            }
            return true;
        }

        void animateModeChange(int targetPage) {
            if (!forecastPageEnabled(targetPage)
                    || overviewPageContent == null || precipitationPageContent == null
                    || radarPageContent == null) return;
            if (settling) {
                if (settleTarget == targetPage) return;
                // Finish the running slide at once, so a quick second tap is never lost.
                ValueAnimator running = settleAnimator;
                if (running != null) running.end();
            }
            if (settling || selectedForecastPage == targetPage) return;
            settleTo(targetPage, 0f);
        }

        private void settleTo(int targetPage, float speed) {
            candidate = false;
            swiping = false;
            if (forecastPage(targetPage).getVisibility() != View.VISIBLE
                    || transitionTargetPage != targetPage) preparePageDrag(targetPage);
            float width = Math.max(1, getWidth());
            animatePageOffset(targetPage, targetPage > selectedForecastPage ? -width : width, speed,
                    () -> finishModeChange(targetPage));
        }

        /** Slides both pages and the dock thumb from the current offset, keeping the finger's speed. */
        private void animatePageOffset(int target, float to, float speed, Runnable onEnd) {
            settling = true;
            settleTarget = target;
            float from = pageOffset;
            float distance = Math.abs(to - from);
            float width = Math.max(1, getWidth());
            boolean carried = Math.abs(speed) >= minimumFlingVelocity && speed < 0f == to < from;
            long duration;
            android.animation.TimeInterpolator interpolator;
            if (carried) {
                // The curve starts at twice its average speed, which matches the release speed.
                duration = Math.round(Math.max(140f, Math.min(320f, 2000f * distance / Math.abs(speed))));
                interpolator = new DecelerateInterpolator();
            } else {
                duration = Math.round(180f + 140f * Math.min(1f, distance / width));
                interpolator = PAGE_INTERPOLATOR;
            }
            if (!animationsAllowed() || distance < 1f) {
                applyPageOffset(to);
                onEnd.run();
                return;
            }
            ValueAnimator animator = ValueAnimator.ofFloat(from, to);
            settleAnimator = animator;
            animator.setDuration(duration);
            animator.setInterpolator(interpolator);
            AnimationPace.paceAnimator(getContext(), animator, this, animation -> {
                if (settleAnimator == animation) applyPageOffset((float) animation.getAnimatedValue());
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (settleAnimator != animation) return;
                    settleAnimator = null;
                    onEnd.run();
                }
            });
            animator.start();
        }

        private float directionalTranslation(float dx) {
            if (dx < 0f) return adjacentForecastPage(1) >= 0 ? dx : 0f;
            return adjacentForecastPage(-1) >= 0 ? dx : 0f;
        }

        private void settleBack(float speed) {
            if (overviewPageContent == null || transitionTargetPage == selectedForecastPage) {
                resetPagePositions();
                return;
            }
            View adjacent = forecastPage(transitionTargetPage);
            animatePageOffset(selectedForecastPage, 0f, speed, () -> {
                cancelPageAnimations();
                adjacent.setTranslationX(0f);
                adjacent.setTranslationY(0f);
                adjacent.setVisibility(View.INVISIBLE);
                ((ForecastPageHost) forecastPageHost).setTransitioning(false);
                transitionTargetPage = selectedForecastPage;
                pageOffset = 0f;
                updateTileWeatherPauseState();
                settling = false;
                setModeSwitchProgress(forecastPagePosition(selectedForecastPage));
                resetForecastGlassCaptures();
            });
        }

        private void preparePageDrag(int targetPage) {
            float width = Math.max(1, getWidth());
            if (transitionTargetPage != selectedForecastPage
                    && transitionTargetPage != targetPage) {
                View oldAdjacent = forecastPage(transitionTargetPage);
                oldAdjacent.setVisibility(View.INVISIBLE);
                oldAdjacent.setTranslationX(0f);
                oldAdjacent.setTranslationY(0f);
            }
            transitionTargetPage = targetPage;
            View current = forecastPage(selectedForecastPage);
            View adjacent = forecastPage(targetPage);
            current.setVisibility(View.VISIBLE);
            adjacent.setVisibility(View.VISIBLE);
            adjacent.setTranslationY(mainScroll == null ? 0f : mainScroll.getScrollY());
            ((ForecastPageHost) forecastPageHost).setTransitioning(true);
            pageOffset = 0f;
            current.setTranslationX(0f);
            adjacent.setTranslationX(targetPage > selectedForecastPage ? width : -width);
            updateTileWeatherPauseState();
            resetForecastGlassCaptures();
        }

        private void applyPageDrag(float dx) {
            if (dx == 0f) {
                // Dragged back past the start on an edge page: rest exactly at zero.
                applyPageOffset(0f);
                return;
            }
            int targetPage = adjacentForecastPage(dx < 0f ? 1 : -1);
            if (targetPage < 0) return;
            if (transitionTargetPage != targetPage
                    || forecastPage(targetPage).getVisibility() != View.VISIBLE) {
                preparePageDrag(targetPage);
            }
            applyPageOffset(dx);
        }

        // Pages keep full opacity: fading these tall, translucent pages needs a huge extra layer.
        private void applyPageOffset(float offset) {
            pageOffset = offset;
            int targetPage = transitionTargetPage;
            float width = Math.max(1, getWidth());
            float progress = Math.min(1f, Math.abs(offset) / width);
            forecastPage(selectedForecastPage).setTranslationX(offset);
            if (targetPage != selectedForecastPage) {
                forecastPage(targetPage).setTranslationX(
                        offset + (targetPage > selectedForecastPage ? width : -width));
            }
            float from = forecastPagePosition(selectedForecastPage);
            setModeSwitchProgress(from + (forecastPagePosition(targetPage) - from) * progress);
        }

        private void finishModeChange(int targetPage) {
            cancelPageAnimations();
            pageOffset = 0f;
            int previousPage = selectedForecastPage;
            switchForecastMode(targetPage);
            View active = forecastPage(targetPage);
            active.setTranslationX(0f);
            active.setTranslationY(0f);
            active.setAlpha(1f);
            active.setVisibility(View.VISIBLE);
            for (int page = PAGE_OVERVIEW; page <= PAGE_SETTINGS; page++) {
                if (page == targetPage) continue;
                View inactive = forecastPage(page);
                inactive.setTranslationX(0f);
                inactive.setTranslationY(0f);
                inactive.setAlpha(1f);
                inactive.setVisibility(View.INVISIBLE);
            }
            ((ForecastPageHost) forecastPageHost).setTransitioning(false);
            transitionTargetPage = targetPage;
            updateTileWeatherPauseState();
            setModeSwitchProgress(forecastPagePosition(targetPage));
            settling = false;
            resetForecastGlassCaptures();
            onForecastPageSettled(previousPage, targetPage);
        }

        void resetPagePositions() {
            if (overviewPageContent == null || precipitationPageContent == null
                    || radarPageContent == null || settling) return;
            pageOffset = 0f;
            for (int page = PAGE_OVERVIEW; page <= PAGE_SETTINGS; page++) {
                View candidate = forecastPage(page);
                candidate.setTranslationX(0f);
                candidate.setTranslationY(0f);
                candidate.setAlpha(1f);
                candidate.setVisibility(page == selectedForecastPage
                        ? View.VISIBLE : View.INVISIBLE);
            }
            ((ForecastPageHost) forecastPageHost).setTransitioning(false);
            transitionTargetPage = selectedForecastPage;
            updateTileWeatherPauseState();
            setModeSwitchProgress(forecastPagePosition(selectedForecastPage));
            resetForecastGlassCaptures();
        }

        private boolean hitsHorizontalControl(View view, float x, float y) {
            if (view instanceof HorizontalScrollView
                    || view instanceof SeekBar
                    || view instanceof MinutePrecipitationGraphView
                    || view instanceof ForecastChartView
                    || view instanceof HourlyDayChartView
                    || view instanceof RadarMapView) return true;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = group.getChildCount() - 1; i >= 0; i--) {
                    View child = group.getChildAt(i);
                    if (child.getVisibility() != View.VISIBLE) continue;
                    float childX = x + group.getScrollX() - child.getX();
                    float childY = y + group.getScrollY() - child.getY();
                    if (childX >= 0 && childX < child.getWidth()
                            && childY >= 0 && childY < child.getHeight()
                            && hitsHorizontalControl(child, childX, childY)) return true;
                }
            }
            return false;
        }
    }

    void addForecastModeSwitch() {
        modeSwitchHolder = new FrameLayout(this);
        GradientDrawable outline = roundedBg(Color.TRANSPARENT, dp(28));
        modeSwitchHolder.setBackground(outline);
        modeSwitchHolder.setClipToOutline(true);
        modeSwitchHolder.setElevation(dp(5));
        bottomGlass = new HeaderGlassView(this, mainScroll, true);
        bottomGlass.setScene(forecastPreview.currentScene(), false);
        modeSwitchHolder.addView(bottomGlass, new FrameLayout.LayoutParams(-1, -1));

        modeSwitchThumb = new View(this);
        GradientDrawable selected = roundedBg(Color.argb(48, 255, 255, 255), dp(23));
        selected.setStroke(Math.max(1, dp(0.5f)), Color.argb(34, 255, 255, 255));
        modeSwitchThumb.setBackground(selected);
        modeSwitchThumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams thumbLp = new FrameLayout.LayoutParams(1, dp(62));
        thumbLp.leftMargin = dp(5);
        thumbLp.topMargin = dp(5);
        modeSwitchHolder.addView(modeSwitchThumb, thumbLp);

        modeSwitchLabels = new LinearLayout(this);
        modeSwitchLabels.setGravity(Gravity.CENTER);
        modeSwitchLabels.setPadding(dp(5), dp(5), dp(5), dp(5));
        modeSwitchLabels.setBaselineAligned(false);
        overviewModeButton = addNavigationItem(UiTranslations.text(this, "Overview"),
                "Overview forecast view", NavigationIconView.OVERVIEW,
                () -> forecastSwipeLayout.animateModeChange(PAGE_OVERVIEW));
        dailyModeTab = addNavigationItem(UiTranslations.text(this, "Forecast"),
                "Multi-day forecast", NavigationIconView.FORECAST,
                () -> forecastSwipeLayout.animateModeChange(PAGE_DAILY));
        precipitationModeButton = null;
        if (forecastPageEnabled(PAGE_PRECIPITATION)) precipitationModeButton = addNavigationItem(
                UiTranslations.text(this, "Rain"), "Minute precipitation view", NavigationIconView.RAIN,
                () -> forecastSwipeLayout.animateModeChange(PAGE_PRECIPITATION));
        radarModeButton = null;
        if (forecastPageEnabled(PAGE_RADAR)) radarModeButton = addNavigationItem(
                UiTranslations.text(this, "Radar"), "Animated precipitation radar view", NavigationIconView.RADAR,
                () -> forecastSwipeLayout.animateModeChange(PAGE_RADAR));
        settingsModeTab = addNavigationItem(getString(R.string.settings_title), "Weather options",
                NavigationIconView.SETTINGS, this::openSettings);
        modeSwitchHolder.addView(modeSwitchLabels, new FrameLayout.LayoutParams(-1, -1));
        modeSwitchHolder.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            setModeSwitchProgress(modeSwitchProgress);
            bottomGlass.requestBlurRefresh();
        });
        int width = Math.min(dp(600), getResources().getDisplayMetrics().widthPixels - dp(32));
        FrameLayout.LayoutParams dock = new FrameLayout.LayoutParams(width, dp(72),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dock.bottomMargin = dp(10);
        skyLayout.addView(modeSwitchHolder, dock);
        skyLayout.requestApplyInsets();
        updateForecastModeButtons();
    }

    private TextView addNavigationItem(String title, String description, int icon, Runnable action) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription(UiTranslations.text(this, description));
        item.setOnClickListener(v -> action.run());
        NavigationIconView glyph = new NavigationIconView(this, icon);
        item.addView(glyph, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView label = text(title, 11, true, WHITE);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setAutoSizeTextTypeUniformWithConfiguration(9, 11, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(-1, dp(20));
        textLp.topMargin = dp(2);
        item.addView(label, textLp);
        makeChildrenUnimportant(item);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1f);
        modeSwitchLabels.addView(item, params);
        return label;
    }

    private void selectNavigationItem(TextView label, boolean selected, String description) {
        if (label == null) return;
        LinearLayout item = (LinearLayout) label.getParent();
        item.setSelected(selected);
        item.getChildAt(0).setSelected(selected);
        item.setContentDescription(UiTranslations.text(this, description) + ", "
                + UiTranslations.text(this, selected ? "selected" : "not selected"));
        if (Build.VERSION.SDK_INT >= 30) item.setStateDescription(
                UiTranslations.text(this, selected ? "Selected" : "Not selected"));
    }

    void updateForecastModeButtons() {
        if (headerGlass != null) headerGlass.setVisibility(
                selectedForecastPage == PAGE_RADAR ? View.GONE : View.VISIBLE);
        updateOverviewOverScrollPolicy();
        selectNavigationItem(overviewModeButton, selectedForecastPage == PAGE_OVERVIEW, "Overview forecast view");
        selectNavigationItem(dailyModeTab, selectedForecastPage == PAGE_DAILY, "Multi-day forecast");
        selectNavigationItem(precipitationModeButton, selectedForecastPage == PAGE_PRECIPITATION, "Minute precipitation view");
        selectNavigationItem(radarModeButton, selectedForecastPage == PAGE_RADAR, "Animated precipitation radar view");
        selectNavigationItem(settingsModeTab, selectedForecastPage == PAGE_SETTINGS, "Weather options");
        setModeSwitchProgress(forecastPagePosition(selectedForecastPage));
    }

    private void resetForecastGlassCaptures() {
        if (mainScroll != null) {
            mainScroll.markGlassContentDirty();
            mainScroll.invalidate();
        }
        if (headerGlass != null) headerGlass.resetBackdropCapture();
        if (bottomGlass != null) bottomGlass.resetBackdropCapture();
    }

    private void refreshForecastGlassCaptures() {
        if (headerGlass != null) headerGlass.requestBlurRefresh();
        if (bottomGlass != null) bottomGlass.requestBlurRefresh();
    }

    private void updateWeatherBackgroundBlur(int scrollY) {
        if (skyLayout == null) return;
        float depth = 0f;
        if (selectedForecastPage == PAGE_OVERVIEW
                || transitionTargetPage == PAGE_OVERVIEW) {
            float scrollDepth = Math.min(1f, Math.max(0, scrollY) / (float) dp(560));
            depth = 0.72f * scrollDepth * backgroundPagePresence(PAGE_OVERVIEW);
        }
        // Forecast and the separate Rain tab use the same blur throughout a swipe.
        float forecastPresence = backgroundPagePresence(PAGE_DAILY);
        if (forecastPageEnabled(PAGE_PRECIPITATION)) {
            forecastPresence += backgroundPagePresence(PAGE_PRECIPITATION);
        }
        skyLayout.setBackgroundBlurDepth(depth + FORECAST_BACKGROUND_BLUR_DEPTH * forecastPresence);
    }

    private float backgroundPagePresence(int page) {
        return Math.max(0f, 1f - Math.abs(modeSwitchProgress - forecastPagePosition(page)));
    }

    private void updateOverviewOverScrollPolicy() {
        if (mainScroll == null) return;
        boolean genericHeaderBlur = headerGlass == null || !headerGlass.isOemBackdropBlurActive();
        boolean suppressOverScroll = selectedForecastPage == PAGE_RADAR
                || (Build.VERSION.SDK_INT >= 31
                && selectedForecastPage == PAGE_OVERVIEW && genericHeaderBlur);
        mainScroll.setOverScrollMode(suppressOverScroll
                ? View.OVER_SCROLL_NEVER : View.OVER_SCROLL_ALWAYS);
    }

    void setModeSwitchProgress(float value) {
        modeSwitchProgress = Math.max(0f,
                Math.min(enabledForecastPageCount() - 1f, value));
        updateWeatherBackgroundBlur(mainScroll == null ? 0 : mainScroll.getScrollY());
        // Both strips follow page properties throughout a swipe or animation,
        // including frames that do not change the ScrollView's layout.
        if (mainScroll != null) mainScroll.markGlassContentDirty();
        refreshForecastGlassCaptures();
        if (tileWeatherOverlay != null && tileWeatherOverlay.needsPageScrollSync()) {
            tileWeatherOverlay.invalidate();
        }
        if (modeSwitchHolder == null || modeSwitchThumb == null) return;
        int gap = 0;
        int count = enabledForecastPageCount();
        int innerWidth = modeSwitchHolder.getWidth() - dp(10);
        if (innerWidth <= 0) return;
        int thumbWidth = (innerWidth - gap * (count - 1)) / count;
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) modeSwitchThumb.getLayoutParams();
        if (params.width != thumbWidth) {
            params.width = thumbWidth;
            modeSwitchThumb.setLayoutParams(params);
        }
        modeSwitchThumb.setTranslationX((thumbWidth + gap) * modeSwitchProgress);
        overviewModeButton.setAlpha(1f - 0.25f * Math.min(1f,
                Math.abs(modeSwitchProgress - forecastPagePosition(PAGE_OVERVIEW))));
        if (dailyModeTab != null) dailyModeTab.setAlpha(1f - 0.25f * Math.min(1f,
                Math.abs(modeSwitchProgress - forecastPagePosition(PAGE_DAILY))));
        if (settingsModeTab != null) settingsModeTab.setAlpha(1f - 0.25f * Math.min(1f,
                Math.abs(modeSwitchProgress - forecastPagePosition(PAGE_SETTINGS))));
        if (precipitationModeButton != null) precipitationModeButton.setAlpha(
                1f - 0.25f * Math.min(1f,
                        Math.abs(modeSwitchProgress - forecastPagePosition(PAGE_PRECIPITATION))));
        if (radarModeButton != null) radarModeButton.setAlpha(
                1f - 0.25f * Math.min(1f,
                        Math.abs(modeSwitchProgress - forecastPagePosition(PAGE_RADAR))));
    }

    LinearLayout activeForecastPageContent() {
        if (selectedForecastPage == PAGE_SETTINGS) return settingsPageContent;
        if (selectedForecastPage == PAGE_DAILY) return dailyPageContent;
        if (selectedForecastPage == PAGE_PRECIPITATION) return precipitationPageContent;
        if (selectedForecastPage == PAGE_RADAR) return radarPageContent;
        return overviewPageContent;
    }

    void switchForecastMode(int targetPage) {
        if (selectedForecastPage == targetPage) return;
        if (targetPage != PAGE_DAILY) dismissForecastDaySheet();
        if (targetPage != PAGE_RADAR && (radarFullscreen
                || (radarPageView != null && radarPageView.isFullscreen()))) {
            if (radarPageView != null) radarPageView.setFullscreen(false);
            applyRadarFullscreen(false);
        }
        if (targetPage != PAGE_RADAR && radarRefreshIndicatorActive) {
            radarRefreshIndicatorActive = false;
            finishRefreshIndicator();
        }
        if (targetPage != PAGE_PRECIPITATION && precipitationRefreshIndicatorActive) {
            precipitationRefreshIndicatorActive = false;
            finishRefreshIndicator();
        }
        forecastPreview.restore(false);
        selectedForecastPage = targetPage;
        precipitationMode = targetPage == PAGE_PRECIPITATION;
        activePageContent = activeForecastPageContent();
        moveForecastErrorToPage();
        if (radarPageView != null) {
            radarPageView.setActive(targetPage == PAGE_RADAR);
            if (targetPage == PAGE_RADAR) radarPageView.refreshStatusLabel();
        }
        updateWeatherPauseState();
        if (targetPage == PAGE_SETTINGS) settingsScreen.onShown();
        if (targetPage == PAGE_DAILY) updateDailyHistory();
        notifyActiveForecastStatusChanged();
        updateForecastModeButtons();
        if (mainScroll != null) {
            mainScroll.scrollTo(0, 0);
            mainScroll.post(() -> {
                mainScroll.scrollTo(0, 0);
                if (selectedForecastPage == PAGE_PRECIPITATION) ensureMinuteForecast(false);
            });
        } else if (targetPage == PAGE_PRECIPITATION) {
            ensureMinuteForecast(false);
        }
    }

    private void moveForecastErrorToPage() {
        if (globalErrorView == null || selectedForecastPage > PAGE_PRECIPITATION) return;
        LinearLayout page = activeForecastPageContent();
        if (globalErrorView.getParent() == page) return;
        ViewGroup parent = (ViewGroup) globalErrorView.getParent();
        if (parent != null) parent.removeView(globalErrorView);
        page.addView(globalErrorView);
    }

    void applyForecastPagePreferences() {
        boolean nextPrecipitation = weatherPreferences.precipitationPageEnabled();
        boolean nextRadar = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(SettingsActivity.PREF_RADAR_PAGE, true);
        if (nextPrecipitation == precipitationPageEnabled && nextRadar == radarPageEnabled) return;
        precipitationPageEnabled = nextPrecipitation;
        radarPageEnabled = nextRadar;
        cancelForecastSwipe();
        if (!forecastPageEnabled(selectedForecastPage)) {
            switchForecastMode(PAGE_OVERVIEW);
            forecastSwipeLayout.resetPagePositions();
        }
        if (modeSwitchHolder != null) {
            skyLayout.removeView(modeSwitchHolder);
            if (bottomGlass != null) bottomGlass.release();
            addForecastModeSwitch();
        }
        if (forecastPageHost != null) forecastPageHost.requestLayout();
    }

    @Override
    void performPullRefresh() {
        if (selectedForecastPage == PAGE_SETTINGS) { finishRefreshIndicator(); return; }
        if (selectedForecastPage == PAGE_RADAR && radarPageView != null) {
            radarPageView.refresh();
            radarRefreshIndicatorActive = true;
            notifyActiveForecastStatusChanged();
            return;
        }
        if (selectedForecastPage == PAGE_PRECIPITATION) {
            forecastPreview.restore(false);
            if (refreshIndicator != null) refreshIndicator.setRefreshing(true);
            precipitationRefreshIndicatorActive = true;
            ensureMinuteForecast(true);
            notifyActiveForecastStatusChanged();
            return;
        }
        super.performPullRefresh();
    }

    @Override
    void notifyActiveForecastStatusChanged() {
        if (status == null) return;
        if (weatherPageStatus[PAGE_PRECIPITATION] != null) {
            weatherPageStatus[PAGE_PRECIPITATION].setText(minuteForecastStatusLabel());
        }
        if (selectedForecastPage == PAGE_RADAR) {
            if (radarRefreshIndicatorActive
                    && (radarPageView == null || !radarPageView.isLoading())) {
                radarRefreshIndicatorActive = false;
                finishRefreshIndicator();
            }
            return;
        }
        if (selectedForecastPage == PAGE_PRECIPITATION) {
            if (precipitationRefreshIndicatorActive) {
                MinuteForecastState state = minuteForecastStateForCurrentScope();
                if (state == null || !state.loading) {
                    precipitationRefreshIndicatorActive = false;
                    finishRefreshIndicator();
                }
            }
            return;
        }
        if (locationRefreshCoordinator != null && locationRefreshCoordinator.isCheckingLocation()) {
            status.setText(UiTranslations.text(this, "Finding your location…"));
        } else if (lastCurrentWeather != null && weatherLoadActive) {
            status.setText(UiTranslations.text(this, "Updating forecast…"));
        } else if (lastCurrentWeather != null && forecastRefreshFailed) {
            status.setText(String.format(Locale.getDefault(), "%1$s · %2$s",
                    UiTranslations.text(this, "Could not update forecast"), dataAgeLabel(lastCurrentWeather)));
        } else if (lastCurrentWeather != null) {
            status.setText(dataAgeLabel(lastCurrentWeather));
        } else if (weatherLoadActive) {
            status.setText(UiTranslations.text(this, OpenMeteoConfig.isOpenMeteo(this)
                    ? "Loading Open-Meteo forecast…"
                    : OpenMeteoConfig.isOpenWeather(this)
                    ? "Loading OpenWeather 4.0 data…"
                    : "Loading Google Weather data…"));
        } else {
            status.setText(UiTranslations.text(this, "Weather data not loaded"));
        }
    }

    @Override
    void finishWeatherLoadSuccess(
            JSONObject current,
            JSONObject hourly,
            JSONObject daily,
            HourlyPageState pageState,
            int generation,
            long fetchedAtMillis) {
        super.finishWeatherLoadSuccess(
                current, hourly, daily, pageState, generation, fetchedAtMillis);
        notifyActiveForecastStatusChanged();
        if (generation != weatherRequestGeneration || weatherLoadActive) return;
        if (!current.optBoolean(SavedForecast.FALLBACK, false)
                && RainAlertManager.isEnabled(this)) ensureMinuteForecast(false);
    }

    @Override
    void finishWeatherLoadFailure(Exception error, int generation) {
        super.finishWeatherLoadFailure(error, generation);
        moveForecastErrorToPage();
        if (selectedForecastPage != PAGE_OVERVIEW) {
            notifyActiveForecastStatusChanged();
        }
    }

    void applyAnimationPerformance() {
        long intervalMs = weatherPreferences == null ? 0L : weatherPreferences.animationFrameIntervalMs();
        float renderScale = weatherPreferences == null
                ? WeatherPreferences.DEFAULT_SKY_RENDER_SCALE
                : weatherPreferences.skyRenderScale();
        if (skyLayout != null) {
            skyLayout.setAnimationFrameIntervalMs(intervalMs);
            skyLayout.setSkyRenderScale(renderScale);
        }
        if (tileWeatherOverlay != null) tileWeatherOverlay.setAnimationFrameIntervalMs(intervalMs);
        setForecastDaySheetAnimationFrameIntervalMs(intervalMs);
        setForecastDaySheetSkyRenderScale(renderScale);
    }

    private void startStatusAgeRefresh() {
        statusAgeRefreshRunning = true;
        statusAgeHandler.removeCallbacks(statusAgeRefresh);
        statusAgeRefresh.run();
    }

    private boolean statusShowsDataAge() {
        if (selectedForecastPage == PAGE_PRECIPITATION) {
            MinuteForecastState state = minuteForecastStateForCurrentScope();
            return state != null && !state.loading && state.response != null;
        }
        return (selectedForecastPage == PAGE_OVERVIEW || selectedForecastPage == PAGE_DAILY)
                && lastCurrentWeather != null
                && (!lastCurrentWeather.has("_openMeteo")
                        || lastCurrentWeather.optBoolean(SavedForecast.FALLBACK, false))
                && parseInstant(lastCurrentWeather.optString("currentTime", null)) != null;
    }

    @Override
    boolean isRainPageVisible() {
        return statusAgeRefreshRunning && selectedForecastPage == PAGE_PRECIPITATION;
    }

    private void stopStatusAgeRefresh() {
        statusAgeRefreshRunning = false;
        statusAgeHandler.removeCallbacks(statusAgeRefresh);
    }

    void continueStartupAfterApiKey() {
        progress.setVisibility(View.VISIBLE);
        restoreSavedForecastBeforeLocationCheck();
        boolean forceNetwork = forceNextWeatherLoad;
        forceNextWeatherLoad = false;
        // Ask once. After a refusal, only choosing the device location asks again.
        boolean mayAsk = !getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(PREF_LOCATION_DECLINED, false);
        locationRefreshCoordinator.refresh(forceNetwork, mayAsk);
    }

    void showApiKeySetupDialog() {
        showApiKeySetupDialog(OpenMeteoConfig.provider(this));
    }

    void showApiKeySetupDialog(String targetProvider) {
        showApiKeySetupDialog(targetProvider, false);
    }

    private void finishRainSetup() {
        invalidateRainOnly();
        WidgetRefreshManager.reconcile(this);
        RainAlertManager.checkSoon(this);
        if (precipitationMode) ensureMinuteForecast(true);
    }

    void showApiKeySetupDialog(String targetProvider, boolean rainOnly) {
        if (apiKeySetupDialog != null && apiKeySetupDialog.isShowing()) return;
        final boolean forOpenWeather = OpenMeteoConfig.OPEN_WEATHER.equals(targetProvider);
        final ApiKeyPool.Provider poolProvider = forOpenWeather
                ? ApiKeyPool.Provider.OPEN_WEATHER : ApiKeyPool.Provider.GOOGLE;

        final Dialog dialog = new Dialog(this);
        apiKeySetupDialog = dialog;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);

        ScrollView scroller = new ScrollView(this);
        scroller.setFillViewport(false);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setClipToPadding(false);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(20), dp(20), dp(18));
        GradientDrawable panelBackground = new GradientDrawable();
        panelBackground.setColor(Color.argb(246, 12, 23, 39));
        panelBackground.setCornerRadius(dp(24));
        panelBackground.setStroke(dp(1), Color.argb(54, 255, 255, 255));
        panel.setBackground(panelBackground);
        scroller.addView(panel, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text(rainOnly ? "Rain source" : "Set up Zwerk Weather", 23, false, WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        panel.addView(title);

        String keyFreeTitle = UiTranslations.text(this, "Use Zwerk Weather without a key");
        SpannableString keyFreeLabel = new SpannableString(keyFreeTitle + "\nOpen-Meteo");
        int providerLabelStart = keyFreeTitle.length() + 1;
        keyFreeLabel.setSpan(new RelativeSizeSpan(0.8f), providerLabelStart,
                keyFreeLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        keyFreeLabel.setSpan(new ForegroundColorSpan(SOFT_WHITE), providerLabelStart,
                keyFreeLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        Button useOpenMeteo = coordinateDialogButton("Use Zwerk Weather without a key", true);
        useOpenMeteo.setText(keyFreeLabel);
        useOpenMeteo.setTextSize(15);
        useOpenMeteo.setPadding(dp(12), dp(12), dp(12), dp(12));
        useOpenMeteo.setMinHeight(dp(72));
        LinearLayout.LayoutParams openMeteoLp = new LinearLayout.LayoutParams(-1, -2);
        openMeteoLp.topMargin = dp(16);
        openMeteoLp.bottomMargin = dp(14);
        panel.addView(useOpenMeteo, openMeteoLp);

        TextView explanation = text(
                forOpenWeather
                        ? "OpenWeather One Call 4.0 uses your OpenWeather API key. Your keys are encrypted on this device and are never shown after saving."
                        : "Zwerk Weather uses Google Weather. Your key is saved only in this app's private storage and is never shown after saving.",
                13,
                false,
                SOFT_WHITE);
        explanation.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams explanationLp = new LinearLayout.LayoutParams(-1, -2);
        explanationLp.topMargin = dp(5);
        panel.addView(explanation, explanationLp);

        if (forOpenWeather) {
            Button owmLink = coordinateDialogButton("OpenWeather API keys ↗", false);
            owmLink.setOnClickListener(v -> openExternalUrl("https://home.openweathermap.org/api_keys"));
            LinearLayout.LayoutParams owmLinkLp = new LinearLayout.LayoutParams(-1, dp(44));
            owmLinkLp.topMargin = dp(12);
            panel.addView(owmLink, owmLinkLp);
        } else {
            addApiKeySetupGuide(panel);
        }

        TextView label = text(forOpenWeather ? "OpenWeather API key" : "Google API key", 13, true, WHITE);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(-1, -2);
        labelLp.topMargin = dp(18);
        panel.addView(label, labelLp);

        EditText field = apiKeyEditText();
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(-1, dp(52));
        fieldLp.topMargin = dp(7);
        panel.addView(field, fieldLp);

        TextView error = text("", 12, false, Color.rgb(255, 191, 191));
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams errorLp = new LinearLayout.LayoutParams(-1, -2);
        errorLp.topMargin = dp(8);
        panel.addView(error, errorLp);

        Button save = coordinateDialogButton("Save & continue", false);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-1, dp(48));
        saveLp.topMargin = dp(16);
        panel.addView(save, saveLp);

        useOpenMeteo.setOnClickListener(v -> {
            field.getText().clear();
            dialog.dismiss();
            OpenMeteoConfig.selectKeyFreeProvider(this, rainOnly);
            if (rainOnly) finishRainSetup();
            else continueStartupAfterApiKey();
        });

        View.OnClickListener saveAction = v -> {
            String candidate = validatedApiKeyInput(field);
            if (candidate.isEmpty()) {
                showApiKeySaveFailure(error);
                return;
            }
            try {
                ApiKeyPool.addKey(this, poolProvider, "Key 1", candidate);
                field.getText().clear();
                error.setVisibility(View.GONE);
                if (rainOnly) {
                    dialog.dismiss();
                    finishRainSetup();
                    return;
                }
                status.setText(UiTranslations.text(this, "Preparing Zwerk Weather…"));
                progress.setVisibility(View.VISIBLE);
                forceNextWeatherLoad = true;
                dialog.dismiss();
                continueStartupAfterApiKey();
            } catch (Exception ignored) {
                showApiKeySaveFailure(error);
            }
        };
        save.setOnClickListener(saveAction);
        field.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                save.performClick();
                return true;
            }
            return false;
        });

        dialog.setOnDismissListener(ignored -> {
            if (apiKeySetupDialog == dialog) apiKeySetupDialog = null;
        });
        dialog.setContentView(scroller);
        ActivityChrome.trackDialog(this, dialog);
        dialog.show();

        Window dialogWindow = dialog.getWindow();
        if (dialogWindow != null) {
            dialogWindow.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = dialogWindow.getAttributes();
            attributes.dimAmount = 0.78f;
            dialogWindow.setAttributes(attributes);
            dialogWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            dialogWindow.setGravity(Gravity.CENTER);
            dialogWindow.getDecorView().setPadding(0, 0, 0, 0);

            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            int dialogWidth = Math.min(screenWidth - dp(32), dp(420));
            dialogWindow.setLayout(
                    Math.max(1, dialogWidth),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    void addApiKeySetupGuide(LinearLayout panel) {
        TextView heading = text("Get a key in 3 steps", 14, true, WHITE);
        LinearLayout.LayoutParams headingLp = new LinearLayout.LayoutParams(-1, -2);
        headingLp.topMargin = dp(16);
        panel.addView(heading, headingLp);

        TextView steps = text(
                UiTranslations.text(this,
                        "1. Create or select a Google Cloud project and enable billing.")
                        + "\n" + UiTranslations.text(this,
                                "2. Enable Weather API. Enable Air Quality API and Pollen API too if you want those optional tiles.")
                        + "\n" + UiTranslations.text(this,
                                "3. Create a key. Add an Android app restriction with the package and SHA-1 below. Under API restrictions, allow every API you enabled, then paste the key below."),
                12,
                false,
                SOFT_WHITE);
        steps.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams stepsLp = new LinearLayout.LayoutParams(-1, -2);
        stepsLp.topMargin = dp(5);
        panel.addView(steps, stepsLp);

        TextView identity = text(androidRestrictionIdentity(), 11, false, FAINT_WHITE);
        identity.setTextIsSelectable(true);
        identity.setContentDescription(UiTranslations.text(this,
                "Android API key restriction identity.") + " "
                + androidRestrictionIdentity().replace("\n", ". "));
        LinearLayout.LayoutParams identityLp = new LinearLayout.LayoutParams(-1, -2);
        identityLp.topMargin = dp(8);
        panel.addView(identity, identityLp);

        LinearLayout links = new LinearLayout(this);
        links.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams linksLp = new LinearLayout.LayoutParams(-1, dp(44));
        linksLp.topMargin = dp(10);
        panel.addView(links, linksLp);

        Button guide = coordinateDialogButton("Setup guide ↗", false);
        guide.setOnClickListener(v -> openExternalUrl(API_KEY_GUIDE_URL));
        links.addView(guide, new LinearLayout.LayoutParams(0, dp(44), 1f));

        Button console = coordinateDialogButton("Cloud Console ↗", false);
        console.setOnClickListener(v -> openExternalUrl(GOOGLE_CLOUD_CREDENTIALS_URL));
        LinearLayout.LayoutParams consoleLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        consoleLp.leftMargin = dp(8);
        links.addView(console, consoleLp);
    }

    void openExternalUrl(String address) {
        if (!UpdateChecker.isSafeWebUrl(address, true)) {
            Toast.makeText(this, UiTranslations.text(this,
                    "No browser is available to open this link."), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address.trim())));
        } catch (Exception ignored) {
            Toast.makeText(this, UiTranslations.text(this,
                    "No browser is available to open this link."), Toast.LENGTH_SHORT).show();
        }
    }

    String androidRestrictionIdentity() {
        String fingerprint = signingCertificateSha1();
        return UiTranslations.text(this, "Android restriction") + "\n"
                + UiTranslations.text(this, "Package") + ": " + getPackageName()
                + (fingerprint.isEmpty() ? "" : "\nSHA-1: " + fingerprint);
    }

    String signingCertificateSha1() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(
                    getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.signingInfo == null) return "";
            android.content.pm.Signature[] signatures = info.signingInfo.getApkContentsSigners();
            if (signatures == null || signatures.length == 0) return "";
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(signatures[0].toByteArray());
            StringBuilder value = new StringBuilder();
            for (byte part : digest) {
                if (value.length() > 0) value.append(':');
                value.append(String.format(Locale.US, "%02X", part & 0xff));
            }
            return value.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    EditText apiKeyEditText() {
        EditText field = new EditText(this);
        field.setHint(UiTranslations.text(this, "API key"));
        field.setTextColor(WHITE);
        field.setHintTextColor(Color.argb(110, 255, 255, 255));
        field.setTextSize(16);
        field.setSingleLine(true);
        field.setPadding(dp(14), 0, dp(14), 0);
        field.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setTransformationMethod(PasswordTransformationMethod.getInstance());
        int imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        field.setImeOptions(imeOptions);
        field.setBackground(coordinateFieldBackground());
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (Build.VERSION.SDK_INT >= 30) {
            field.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        }
        return field;
    }

    static String validatedApiKeyInput(EditText field) {
        if (field == null || field.getText() == null) return "";
        String value = field.getText().toString().trim();
        if (value.length() < 8 || value.length() > 512) return "";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) return "";
        }
        return value;
    }

    void showApiKeySaveFailure(TextView error) {
        error.setText(UiTranslations.text(this,
                "Could not save the key. Check the value and try again."));
        error.setVisibility(View.VISIBLE);
    }

    boolean hasConfiguredApiKey() {
        try {
            return ApiKeyPool.hasKeys(this, ApiKeyPool.Provider.GOOGLE);
        } catch (Exception ignored) {
            return false;
        }
    }

    boolean hasConfiguredActiveProviderKey() {
        if (OpenMeteoConfig.isOpenMeteo(this)) return true;
        if (OpenMeteoConfig.isOpenWeather(this)) {
            return ApiKeyPool.hasKeys(this, ApiKeyPool.Provider.OPEN_WEATHER);
        }
        return hasConfiguredApiKey();
    }

    void selectDeviceLocationAndRefresh() {
        deviceLocationChosenAt = SystemClock.uptimeMillis();
        locationRefreshCoordinator.selectDeviceLocation(false);
    }

    boolean shouldProtectSelectedLocation() {
        if (getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(PREF_EXPLICIT_NON_DEVICE_LOCATION, false)) {
            return true;
        }
        CityManagerActivity.LocationSnapshot selected = CityManagerActivity.getSelectedLocation(this);
        return selected != null && !selected.isDevice;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (settingsScreen != null) settingsScreen.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == LOCATION_REQUEST && results.length > 0) {
            getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(PREF_LOCATION_DECLINED,
                            results[0] != PackageManager.PERMISSION_GRANTED)
                    .apply();
            openLocationSettingsIfBlocked(results[0] == PackageManager.PERMISSION_GRANTED);
        }
        if (locationRefreshCoordinator != null) {
            locationRefreshCoordinator.onPermissionResult(requestCode, results);
        }
    }

    /** Android answers at once, without asking, after the permission was refused repeatedly. */
    private void openLocationSettingsIfBlocked(boolean granted) {
        boolean answeredWithoutAsking =
                SystemClock.uptimeMillis() - deviceLocationChosenAt < 500L;
        deviceLocationChosenAt = 0L;
        if (granted || !answeredWithoutAsking
                || shouldShowRequestPermissionRationale(
                        android.Manifest.permission.ACCESS_COARSE_LOCATION)) return;
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", getPackageName(), null)));
            returningFromLocationSettings = true;
        } catch (android.content.ActivityNotFoundException ignored) { }
    }

    @Override
    public boolean isManualLocationProtected() {
        return shouldProtectSelectedLocation();
    }

    @Override
    public int locationSelectionGeneration() {
        return locationSelectionGeneration;
    }

    @Override
    public void onLocationCheckStarted() {
        if (status != null) status.setText(UiTranslations.text(this,
                "Finding your location…"));
    }

    @Override
    public void onDeviceLocationResolved(
            Location location,
            boolean explicitDeviceSelection,
            boolean forceNetwork,
            int selectionGeneration) {
        if (location == null) {
            startWeatherAfterLocationCheck(forceNetwork);
            return;
        }
        if (!explicitDeviceSelection
                && (shouldProtectSelectedLocation()
                        || selectionGeneration != locationSelectionGeneration)) {
            startWeatherAfterLocationCheck(forceNetwork);
            return;
        }

        float[] distance = new float[1];
        Location.distanceBetween(
                latitude,
                longitude,
                location.getLatitude(),
                location.getLongitude(),
                distance);
        boolean locationChangedEnough = !usingDeviceLocation
                || distance[0] >= DeviceLocationRefreshCoordinator.LOCATION_CHANGE_THRESHOLD_METERS;
        if (!explicitDeviceSelection && !locationChangedEnough) {
            startWeatherAfterLocationCheck(forceNetwork);
            return;
        }

        applyLocationSelection(
                location.getLatitude(),
                location.getLongitude(),
                locationChangedEnough ? null : locationName,
                true,
                explicitDeviceSelection);
        startWeatherAfterLocationCheck(forceNetwork);
    }

    @Override
    public void onLocationCheckUnavailable(boolean forceNetwork) {
        startWeatherAfterLocationCheck(forceNetwork);
    }

    void startWeatherAfterLocationCheck(boolean forceNetwork) {
        resolveDevicePlaceName();
        startWeatherLoad(forceNetwork);
        boolean forceMinuteReload = minuteReloadAfterLocationCheckPending;
        minuteReloadAfterLocationCheckPending = false;
        if (precipitationMode) ensureMinuteForecast(forceMinuteReload);
    }

    void openCityManager() {
        startActivityForResult(new Intent(this, CityManagerActivity.class), CITY_MANAGER_REQUEST);
    }

    void openSettings() {
        forecastSwipeLayout.animateModeChange(PAGE_SETTINGS);
    }

    boolean allowsPullRefresh() { return selectedForecastPage <= PAGE_PRECIPITATION; }

    private void onForecastPageSettled(int previous, int target) {
        if (previous != PAGE_SETTINGS || target == PAGE_SETTINGS || settingsScreen == null) return;
        settingsScreen.onPause();
        Intent result = pendingSettingsAction;
        pendingSettingsAction = null;
        if (result == null) result = settingsScreen.takeChanges();
        else settingsScreen.acceptChanges();
        onActivityResult(SETTINGS_REQUEST, RESULT_OK, result);
        // Inline preferences do not cause an Activity resume; consume that suppression here.
        suppressNextResumeWeatherLoad = false;
        boolean enabled = animationsAllowed();
        if (skyLayout != null) skyLayout.setAnimationRunning(enabled);
        for (SunTrackView track : sunTrackViews) if (track != null) track.setAnimationRunning(enabled);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (settingsScreen != null) settingsScreen.onActivityResult(request, result, data);
        super.onActivityResult(request, result, data);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("selected_page", selectedForecastPage);
        if (settingsScreen != null) {
            Bundle settingsState = new Bundle();
            settingsScreen.onSaveInstanceState(settingsState);
            state.putBundle("settings_screen", settingsState);
        }
        super.onSaveInstanceState(state);
    }

    // API 33+ uses MainBackNavigation; this override handles API 28-32.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { handleMainBack(); }

    private void handleMainBack() {
        if (selectedForecastPage == PAGE_RADAR && radarPageView != null && radarPageView.isFullscreen()) {
            radarPageView.setFullscreen(false);
            applyRadarFullscreen(false);
            return;
        }
        if (selectedForecastPage != PAGE_OVERVIEW) forecastSwipeLayout.animateModeChange(PAGE_OVERVIEW);
        else finish();
    }

    @androidx.annotation.RequiresApi(33)
    private static final class MainBackNavigation {
        static void register(Activity activity, Runnable action) {
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, action::run);
        }
    }

    StateListDrawable coordinateFieldBackground() {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.argb(44, 255, 255, 255));
        focused.setCornerRadius(dp(14));
        focused.setStroke(dp(1), Color.argb(220, 151, 211, 255));

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.argb(25, 255, 255, 255));
        normal.setCornerRadius(dp(14));
        normal.setStroke(dp(1), Color.argb(50, 255, 255, 255));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    Button coordinateDialogButton(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(UiTranslations.text(this, label));
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTextColor(WHITE);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setMinHeight(dp(48));

        int normalColor = primary
                ? Color.rgb(45, 112, 214)
                : Color.argb(34, 255, 255, 255);
        int pressedColor = primary
                ? Color.rgb(58, 132, 232)
                : Color.argb(58, 255, 255, 255);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(normalColor);
        normal.setCornerRadius(dp(14));

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(pressedColor);
        pressed.setCornerRadius(dp(14));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{android.R.attr.state_focused}, pressed);
        states.addState(new int[]{}, normal);
        button.setBackground(states);
        return button;
    }

    void acceptLocation(double lat, double lon, String explicitName, boolean isDevice) {
        if (locationRefreshCoordinator != null) locationRefreshCoordinator.onSelectionChanged();
        applyLocationSelection(lat, lon, explicitName, isDevice, !isDevice);
        refreshWeather();
        resolveDevicePlaceName();
    }

    void applyLocationSelection(
            double lat,
            double lon,
            String explicitName,
            boolean isDevice,
            boolean explicitSelection) {
        if (explicitSelection) {
            locationSelectionGeneration++;
        }
        expandedDayIndex = -1;
        invalidateMinuteForecastState();
        latitude = lat;
        longitude = lon;
        usingDeviceLocation = isDevice;
        locationName = explicitName != null
                ? explicitName
                : String.format(Locale.US, "%.3f°, %.3f°", lat, lon);
        locationTitle.setText(locationHeaderLabel(lastCurrentWeather == null ? locationName : forecastLocationName()));
        getPreferences(MODE_PRIVATE).edit()
                .putFloat("lat", (float) lat)
                .putFloat("lon", (float) lon)
                .putString("name", locationName)
                .apply();

        android.content.SharedPreferences.Editor selectionEditor =
                getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit();
        if (!isDevice) {
            selectionEditor.putBoolean(PREF_EXPLICIT_NON_DEVICE_LOCATION, true);
        } else if (explicitSelection) {
            selectionEditor.putBoolean(PREF_EXPLICIT_NON_DEVICE_LOCATION, false);
        }
        selectionEditor.apply();

        selectedLocationId = isDevice
                ? CityManagerActivity.upsertDeviceLocation(
                        this, locationName, lat, lon, "", "", true)
                : CityManagerActivity.upsertLocation(
                        this, null, locationName, lat, lon, false, "", "", true);
        updateCityPageIndicatorDots();
        if (radarPageView != null) radarPageView.setLocation(lat, lon);
    }

    @Override
    void onForecastLocationChanged(double lat, double lon, String name) {
        dismissForecastDaySheet();
        updateCityPageIndicatorDots();
        if (radarPageView != null) radarPageView.setLocation(lat, lon);
    }

    @Override
    void applyScenePalette(String scene) {
        super.applyScenePalette(scene);
        if (radarPageView != null) radarPageView.applyTileTransparency();
    }

    @Override
    void applyTileTransparency() {
        super.applyTileTransparency();
        if (radarPageView != null) radarPageView.applyTileTransparency();
    }

    private record PlaceNameScope(double latitude, double longitude, String locationId, int generation) { }

    private PlaceNameScope placeNameScope() {
        return new PlaceNameScope(latitude, longitude, selectedLocationId, locationSelectionGeneration);
    }

    private void resolveDevicePlaceName() {
        if (!usingDeviceLocation || LocationNaming.isPlaceName(locationName)) return;
        PlaceNameScope scope = placeNameScope();
        long now = SystemClock.elapsedRealtime();
        if (scope.equals(lastPlaceNameAttempt) && now - lastPlaceNameAttemptAt < PLACE_NAME_RETRY_MILLIS) {
            return;
        }
        lastPlaceNameAttempt = scope;
        lastPlaceNameAttemptAt = now;
        if (devicePlaceNames == null) devicePlaceNames = new DevicePlaceNameLookup(this, optionalExecutor);
        boolean allowPlatform = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        devicePlaceNames.lookup(scope.latitude(), scope.longitude(), AppLocaleManager.activeLocale(this),
                allowPlatform, name -> applyDevicePlaceName(scope, name));
    }

    private void applyDevicePlaceName(PlaceNameScope scope, String name) {
        if (!LocationNaming.isPlaceName(name) || isFinishing() || isDestroyed()
                || !usingDeviceLocation || !scope.equals(placeNameScope())
                || LocationNaming.isPlaceName(locationName)) {
            return;
        }
        locationName = name;
        getPreferences(MODE_PRIVATE).edit().putString("name", name).apply();
        selectedLocationId = CityManagerActivity.updateSelectedLocationSnapshot(
                this, name, scope.latitude(), scope.longitude(), true, "", "");
        if (displayedForecastMatchesSelection()) {
            displayedForecastLocationName = name;
            android.content.SharedPreferences widgetPrefs = getSharedPreferences(
                    WeatherWidgetProvider.PREFS_NAME, MODE_PRIVATE);
            if (widgetPrefs.getBoolean(WeatherWidgetProvider.KEY_HAS_SNAPSHOT, false)) {
                widgetPrefs.edit().putString(WeatherWidgetProvider.KEY_CITY, name).apply();
                WeatherWidgetProvider.requestRefresh(this);
            }
        }
        locationTitle.setText(locationHeaderLabel(lastCurrentWeather == null ? name : forecastLocationName()));
        updateLocationAccessibility();
    }

    void refreshWeather() {
        boolean forceNetwork = forceNextWeatherLoad;
        forceNextWeatherLoad = false;
        refreshWeather(forceNetwork);
    }

    void refreshWeather(boolean forceNetwork) {
        if (locationRefreshCoordinator == null) {
            startWeatherLoad(forceNetwork);
            return;
        }
        locationRefreshCoordinator.refresh(forceNetwork, false);
    }

    void refreshWeather(boolean forceNetwork, boolean refreshMinuteForecast) {
        minuteReloadAfterLocationCheckPending |= refreshMinuteForecast;
        refreshWeather(forceNetwork);
    }

    @Override
    void render(JSONObject current, JSONObject hourly, JSONObject daily, String responseUnit) {
        super.render(current, hourly, daily, responseUnit);
        if (radarPageView != null) radarPageView.refreshTimeFormat();
        scheduleSupportPrompt();
    }

    private void recordSupportPromptLaunch() {
        android.content.SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(SettingsActivity.PREF_SUPPORT_PROMPT_HANDLED, false)) return;
        long firstOpen = prefs.getLong(PREF_SUPPORT_FIRST_OPEN, 0L);
        android.content.SharedPreferences.Editor editor = prefs.edit();
        if (firstOpen <= 0L) editor.putLong(PREF_SUPPORT_FIRST_OPEN, System.currentTimeMillis());
        editor.putInt(PREF_SUPPORT_LAUNCH_COUNT,
                Math.min(3, prefs.getInt(PREF_SUPPORT_LAUNCH_COUNT, 0) + 1)).apply();
    }

    private void scheduleSupportPrompt() {
        supportPromptHandler.removeCallbacks(supportPromptTask);
        android.content.SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        long firstOpen = prefs.getLong(PREF_SUPPORT_FIRST_OPEN, 0L);
        if (prefs.getBoolean(SettingsActivity.PREF_SUPPORT_PROMPT_HANDLED, false)
                || firstOpen <= 0L
                || WidgetBackgroundAccess.popupDue(this)
                || System.currentTimeMillis() - firstOpen < SUPPORT_PROMPT_DELAY_MILLIS
                || prefs.getInt(PREF_SUPPORT_LAUNCH_COUNT, 0) < 3) return;
        supportPromptHandler.postDelayed(supportPromptTask, 3500L);
    }

    private void showSupportPromptIfEligible() {
        if (isFinishing() || isDestroyed() || !hasWindowFocus()
                || lastCurrentWeather == null || lastDailyWeather == null
                || apiKeySetupDialog != null
                || (widgetBackgroundPromptDialog != null && widgetBackgroundPromptDialog.isShowing())
                || (supportPromptDialog != null && supportPromptDialog.isShowing())) return;
        android.content.SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(SettingsActivity.PREF_SUPPORT_PROMPT_HANDLED, false)) return;

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(22), dp(22), dp(18));
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(22, 48, 77), Color.rgb(11, 25, 43)});
        background.setCornerRadius(dp(24));
        background.setStroke(dp(1), Color.argb(65, 255, 255, 255));
        panel.setBackground(background);

        TextView star = text("★", 25, true, ACCENT_YELLOW);
        star.setGravity(Gravity.CENTER);
        star.setBackground(roundedBg(Color.argb(32, 255, 194, 24), dp(14)));
        star.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(star, new LinearLayout.LayoutParams(dp(48), dp(48)));

        TextView title = text("Enjoying Zwerk Weather?", 22, true, WHITE);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(15);
        panel.addView(title, titleLp);

        TextView description = text(
                "Zwerk Weather is ad-free and open source. A GitHub star helps more people discover the project.",
                14, false, SOFT_WHITE);
        description.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams descriptionLp = new LinearLayout.LayoutParams(-1, -2);
        descriptionLp.topMargin = dp(8);
        panel.addView(description, descriptionLp);

        Button starButton = coordinateDialogButton("Star on GitHub ↗", true);
        LinearLayout.LayoutParams starLp = new LinearLayout.LayoutParams(-1, dp(48));
        starLp.topMargin = dp(22);
        panel.addView(starButton, starLp);
        starButton.setOnClickListener(v -> {
            dialog.dismiss();
            openExternalUrl(SettingsActivity.PROJECT_GITHUB_URL);
        });

        Button close = coordinateDialogButton("Close", false);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(-1, dp(48));
        closeLp.topMargin = dp(8);
        panel.addView(close, closeLp);
        close.setOnClickListener(v -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> {
            if (supportPromptDialog == dialog) supportPromptDialog = null;
        });
        dialog.setContentView(panel);
        ActivityChrome.trackDialog(this, dialog);
        dialog.show();
        supportPromptDialog = dialog;
        prefs.edit().putBoolean(SettingsActivity.PREF_SUPPORT_PROMPT_HANDLED, true).apply();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.dimAmount = 0.62f;
            window.setAttributes(attributes);
            window.setGravity(Gravity.CENTER);
            window.getDecorView().setPadding(0, 0, 0, 0);
            int width = Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(420));
            window.setLayout(Math.max(1, width), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void showWidgetBackgroundPrompt() {
        if (isFinishing() || isDestroyed() || !hasWindowFocus()
                || selectedForecastPage == PAGE_SETTINGS || apiKeySetupDialog != null
                || (supportPromptDialog != null && supportPromptDialog.isShowing())
                || (widgetBackgroundPromptDialog != null && widgetBackgroundPromptDialog.isShowing())
                || !WidgetBackgroundAccess.popupDue(this)) return;
        widgetBackgroundPromptDialog = WidgetBackgroundAccess.showDialog(this,
                () -> widgetBackgroundPromptDialog = null);
    }

    private boolean reconcileSelectedLocationOnResume() {
        CityManagerActivity.LocationSnapshot stored = CityManagerActivity.getSelectedLocation(this);
        if (stored == null) return false;
        String currentId = selectedLocationId == null ? "" : selectedLocationId;
        boolean sameId = stored.id.equals(currentId);
        boolean sameCoords = Math.abs(stored.lat - latitude) <= WEATHER_CACHE_COORDINATE_TOLERANCE
                && Math.abs(stored.lon - longitude) <= WEATHER_CACHE_COORDINATE_TOLERANCE;
        if (sameId && sameCoords) return false;

        if (locationRefreshCoordinator != null) locationRefreshCoordinator.onSelectionChanged();
        expandedDayIndex = -1;
        invalidateMinuteForecastState();
        selectedLocationId = stored.id;
        latitude = stored.lat;
        longitude = stored.lon;
        locationName = stored.name == null || stored.name.trim().isEmpty()
                ? String.format(Locale.US, "%.3f°, %.3f°", stored.lat, stored.lon) : stored.name;
        usingDeviceLocation = stored.isDevice;
        locationTitle.setText(locationHeaderLabel(locationName));
        updateLocationAccessibility();
        getPreferences(MODE_PRIVATE).edit()
                .putFloat("lat", (float) latitude)
                .putFloat("lon", (float) longitude)
                .putString("name", locationName)
                .apply();
        getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_EXPLICIT_NON_DEVICE_LOCATION, !usingDeviceLocation)
                .apply();
        locationSelectionGeneration++;
        onForecastLocationChanged(latitude, longitude, locationName);
        return true;
    }

    protected void onResume() {
        super.onResume();
        activityPaused = false;
        if (settingsScreen != null && selectedForecastPage == PAGE_SETTINGS) settingsScreen.onResume();
        if (AppLocaleManager.isContextStale(this)) {
            recreate();
            return;
        }
        boolean locationReconciled = reconcileSelectedLocationOnResume();
        if (returningFromLocationSettings) {
            returningFromLocationSettings = false;
            if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED) {
                selectDeviceLocationAndRefresh();
            }
        }
        resolveDevicePlaceName();
        updateCityPageIndicatorDots();
        if (radarPageView != null && selectedForecastPage == PAGE_RADAR) {
            radarPageView.setActive(true);
        }
        startStatusAgeRefresh();
        refreshExpiredAlerts();
        boolean enabled = animationsAllowed();
        applyAnimationPerformance();
        setForecastDaySheetPaused(false);
        if (skyLayout != null) {
            skyLayout.setAnimationRunning(enabled);
        }
        updateWeatherPauseState();
        for (SunTrackView track : sunTrackViews) {
            if (track != null) track.setAnimationRunning(enabled);
        }
        scheduleSupportPrompt();
        supportPromptHandler.removeCallbacks(widgetBackgroundPromptTask);
        supportPromptHandler.postDelayed(widgetBackgroundPromptTask, 1800L);

        if (locationReconciled) {
            suppressNextResumeWeatherLoad = false;
            refreshWeather();
        } else if (!hasResumedOnce) {
            hasResumedOnce = true;
        } else if (suppressNextResumeWeatherLoad) {
            suppressNextResumeWeatherLoad = false;
        } else if (selectedForecastPage != PAGE_SETTINGS
                && lastCurrentWeather != null
                && hasConfiguredActiveProviderKey()
                && apiKeySetupDialog == null
                && !weatherLoadActive) {
            refreshWeather();
        }
    }

    @Override
    protected void onPause() {
        activityPaused = true;
        setForecastDaySheetPaused(true);
        updateWeatherPauseState();
        if (settingsScreen != null) settingsScreen.onPause();
        supportPromptHandler.removeCallbacks(supportPromptTask);
        stopStatusAgeRefresh();
        supportPromptHandler.removeCallbacks(widgetBackgroundPromptTask);
        if (widgetBackgroundPromptDialog != null) widgetBackgroundPromptDialog.dismiss();
        forecastPreview.restore(false);
        if (radarPageView != null) radarPageView.setActive(false);
        if (skyLayout != null) {
            skyLayout.setAnimationRunning(false);
        }
        for (SunTrackView track : sunTrackViews) {
            if (track != null) track.setAnimationRunning(false);
        }
        super.onPause();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            if (radarPageView != null) radarPageView.trimMemory();
            SkyAssetCache.trimMemory();
        }
    }

    @Override
    protected void onDestroy() {
        cancelAlertExpiryRefresh();
        cancelActiveOverviewDrag();
        dismissForecastDaySheet();
        ActivityChrome.dismissTrackedDialogs(this);
        supportPromptHandler.removeCallbacks(supportPromptTask);
        if (supportPromptDialog != null) supportPromptDialog.dismiss();
        supportPromptHandler.removeCallbacks(widgetBackgroundPromptTask);
        if (widgetBackgroundPromptDialog != null) widgetBackgroundPromptDialog.dismiss();
        stopStatusAgeRefresh();
        if (radarPageView != null) radarPageView.dispose();
        if (locationRefreshCoordinator != null) locationRefreshCoordinator.destroy();
        weatherRequestGeneration++;
        hourlyPageState = null;
        synchronized (minuteForecastLock) {
            minuteForecastState = null;
        }
        synchronized (optionalDataLock) {
            airQualityRequestSerial++;
            pollenRequestSerial++;
            airQualityState = null;
            pollenState = null;
        }
        hourlyCoverageQueue.reset();
        hourlyCoverageCoordinators.clear();
        forecastPreview.dispose();
        if (skyLayout != null) skyLayout.release();
        if (headerGlass != null) headerGlass.release();
        if (bottomGlass != null) bottomGlass.release();
        if (devicePlaceNames != null) devicePlaceNames.close();
        glassDrawables.clear();
        sunTrackViews.clear();
        releaseTrackMarkerBitmaps();
        cancelMinuteExpiration();
        optionalExecutor.shutdownNow();
        cacheExecutor.shutdownNow();
        executor.shutdownNow();
        super.onDestroy();
    }

}
