package com.zwerk.weather;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class SettingsScreen extends android.content.ContextWrapper {
    public static final String EXTRA_ACTION = "com.zwerk.weather.extra.SETTINGS_ACTION";
    public static final String EXTRA_SCENE = "com.zwerk.weather.extra.SETTINGS_SCENE";
    public static final String EXTRA_DAYTIME = "com.zwerk.weather.extra.SETTINGS_DAYTIME";
    public static final String EXTRA_CARD_TOP = "com.zwerk.weather.extra.SETTINGS_CARD_TOP";
    public static final String EXTRA_CARD_BOTTOM = "com.zwerk.weather.extra.SETTINGS_CARD_BOTTOM";
    public static final String EXTRA_TILE_TOP = "com.zwerk.weather.extra.SETTINGS_TILE_TOP";
    public static final String EXTRA_TILE_BOTTOM = "com.zwerk.weather.extra.SETTINGS_TILE_BOTTOM";
    public static final String EXTRA_ACCENT = "com.zwerk.weather.extra.SETTINGS_ACCENT";
    public static final String EXTRA_UNIT_CHANGED = "com.zwerk.weather.extra.UNIT_CHANGED";
    public static final String EXTRA_DISPLAY_UNIT_CHANGED = "com.zwerk.weather.extra.DISPLAY_UNIT_CHANGED";
    static final String EXTRA_AIR_QUALITY_CHANGED = "com.zwerk.weather.extra.AIR_QUALITY_CHANGED";
    static final String EXTRA_POLLEN_CHANGED = "com.zwerk.weather.extra.POLLEN_CHANGED";
    static final String EXTRA_SEVERE_ALERTS_CHANGED = "com.zwerk.weather.extra.SEVERE_ALERTS_CHANGED";
    static final String EXTRA_WEATHER_DETAILS_CHANGED = "com.zwerk.weather.extra.WEATHER_DETAILS_CHANGED";
    static final String EXTRA_FORECAST_PAGES_CHANGED = "com.zwerk.weather.extra.FORECAST_PAGES_CHANGED";
    static final String EXTRA_PROVIDER_CHANGED = "com.zwerk.weather.extra.PROVIDER_CHANGED";
    static final String EXTRA_PRECIPITATION_PROVIDER_CHANGED =
            "com.zwerk.weather.extra.PRECIPITATION_PROVIDER_CHANGED";
    public static final String ACTION_REFRESH = "refresh";
    public static final String ACTION_PREFERENCES_CHANGED = "preferences_changed";
    public static final String ACTION_API_KEY_CHANGED = "api_key_changed";
    public static final String ACTION_OPEN_METEO_KEY_CHANGED = "open_meteo_key_changed";
    public static final String ACTION_OPEN_WEATHER_KEY_CHANGED = "open_weather_key_changed";

    private static final String UI_PREFS = "WEATHER_UI";
    private static final String API_KEY_GUIDE_URL =
            "https://developers.google.com/maps/documentation/weather/get-api-key";
    private static final String GOOGLE_CLOUD_CREDENTIALS_URL =
            "https://console.cloud.google.com/apis/credentials";
    private static final String OPENWEATHER_API_KEYS_URL =
            "https://home.openweathermap.org/api_keys";
    static final String PROJECT_GITHUB_URL =
            "https://github.com/thibaup/zwerk-weather";
    static final String PREF_SUPPORT_PROMPT_HANDLED = "support_prompt_handled";
    private static final String PREF_ANIMATIONS = "weather_animations";
    private static final String PREF_RAIN_ALERTS = "rain_alerts";
    private static final String PREF_SEVERE_ALERTS = "severe_weather_alerts";
    private static final String PREF_TEMPERATURE_UNIT = "temperature_unit";
    private static final String PREF_WIND_UNIT = "wind_unit";
    private static final String PREF_PRESSURE_UNIT = "pressure_unit";
    private static final String PREF_VISIBILITY_UNIT = "visibility_unit";
    private static final String PREF_AIR_QUALITY = "google_air_quality_enabled";
    private static final String PREF_POLLEN = "google_pollen_enabled";
    private static final String PREF_PRECIPITATION_PAGE = WeatherPreferences.PREF_PRECIPITATION_PAGE;
    static final String PREF_RADAR_PAGE = "radar_page_enabled";
    private static final String PREF_SETTINGS_SCENE = "settings_scene";
    private static final String PREF_SETTINGS_DAYTIME = "settings_daytime";
    private static final String PREF_SETTINGS_CARD_TOP = "settings_card_top";
    private static final String PREF_SETTINGS_CARD_BOTTOM = "settings_card_bottom";
    private static final String PREF_SETTINGS_TILE_TOP = "settings_tile_top";
    private static final String PREF_SETTINGS_TILE_BOTTOM = "settings_tile_bottom";
    private static final String PREF_SETTINGS_ACCENT = "settings_accent";
    private static final String STATE_INITIAL_AIR = "state_initial_air";
    private static final String STATE_INITIAL_POLLEN = "state_initial_pollen";
    private static final String STATE_INITIAL_ALERTS = "state_initial_alerts";
    private static final String STATE_INITIAL_DETAILS = "state_initial_details";
    private static final String STATE_INITIAL_PRECIPITATION_PAGE = "state_initial_precipitation_page";
    private static final String STATE_INITIAL_RADAR_PAGE = "state_initial_radar_page";
    private static final String STATE_API_KEY_CHANGED = "state_api_key_changed";
    private static final String STATE_TEMPERATURE_CHANGED = "state_temperature_changed";
    private static final String STATE_DISPLAY_CHANGED = "state_display_changed";
    private static final String EXTRA_SECTION = "com.zwerk.weather.extra.SETTINGS_SECTION";
    private static final String SECTION_APPEARANCE = "appearance";
    private static final String SECTION_UNITS = "units";
    private static final String SECTION_WIDGETS = "widgets";
    private static final String SECTION_ALERTS = "alerts";
    private static final String SECTION_API = "api";
    private static final String SECTION_GENERAL = "general";
    private static final int REQUEST_DIAGNOSTIC_EXPORT = 93;
    private static final int REQUEST_SECTION_PAGE = 94;
    private static final String TEMP_CELSIUS = "C";
    private static final String TEMP_FAHRENHEIT = "F";
    private static final String WIND_KMH = "km/h";
    private static final String WIND_MPH = "mph";
    private static final String WIND_MS = "m/s";
    private static final String WIND_KNOTS = "knots";
    private static final String PRESSURE_HPA = "hPa";
    private static final String PRESSURE_INHG = "inHg";
    private static final String PRESSURE_MMHG = "mmHg";
    private static final String VISIBILITY_KM = "km";
    private static final String VISIBILITY_MI = "mi";

    private static final int PRIMARY = Color.rgb(247, 249, 253);
    private static final int SECONDARY = Color.rgb(204, 216, 230);

    private LinearLayout page;
    private LinearLayout activeSection;
    private int activeSectionRows;
    private final java.util.ArrayList<SurfaceStyle> surfaceStyles = new java.util.ArrayList<>();
    private SkySceneView backdrop;
    private String scene = "day";
    private boolean daytime = true;
    private int surfaceTop = opaqueEnough(GlassDrawable.DAY_CARD_TOP, 154);
    private int surfaceBottom = opaqueEnough(GlassDrawable.DAY_CARD_BOTTOM, 126);
    private int tileTop = opaqueEnough(GlassDrawable.DAY_TILE_TOP, 146);
    private int tileBottom = opaqueEnough(GlassDrawable.DAY_TILE_BOTTOM, 118);
    private int accent = Color.rgb(151, 211, 255);
    private int scrimBase = Color.rgb(8, 55, 120);
    private boolean temperatureUnitChanged;
    private boolean displayUnitChanged;
    private String activeSectionPage = "";
    private boolean initialAirQualityEnabled;
    private boolean initialPollenEnabled;
    private boolean initialSevereAlertsEnabled;
    private boolean initialPrecipitationPageEnabled;
    private boolean initialRadarPageEnabled;
    private boolean initialAnimationsEnabled;
    private String initialAnimationPerformance;
    private String initialSkyRenderQuality;
    private boolean initialShowYesterday;
    private String initialRadarTheme;
    private String initialProvider;
    private String initialPrecipitationProvider;
    private String initialModel;
    private boolean apiKeyChanged;
    private boolean openMeteoKeyChanged;
    private boolean openWeatherKeyChanged;
    private boolean settingsReset;
    private String initialWeatherDetailsSignature;
    private String displayedBudgetProfile;
    private String displayedProvider;
    private boolean displayedNotificationsBlocked;
    private boolean displayedWidgetBackgroundReminder;
    private Dialog widgetBackgroundDialog;

    private final Activity activity;
    private final LinearLayout embeddedContainer;
    private final java.util.function.Consumer<Intent> actionCallback;
    private Intent pendingResult;
    private static final int RESULT_OK = Activity.RESULT_OK;

    SettingsScreen(Activity activity, LinearLayout container,
            java.util.function.Consumer<Intent> actionCallback) {
        super(activity);
        this.activity = activity;
        this.embeddedContainer = container;
        this.actionCallback = actionCallback;
    }

    void initialize(Bundle savedInstanceState) {
        Intent intent = getIntent();
        String explicitSection = intent.getStringExtra(EXTRA_SECTION);
        if (explicitSection != null && !explicitSection.trim().isEmpty()) {
            activeSectionPage = explicitSection.trim();
        } else {
            activeSectionPage = "";
        }
        readSceneStyle();
        normalizeUnitPreferences();
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        initialProvider = savedInstanceState == null
                ? OpenMeteoConfig.provider(this)
                : savedInstanceState.getString("initial_provider", OpenMeteoConfig.provider(this));
        initialPrecipitationProvider = savedInstanceState == null
                ? OpenMeteoConfig.precipitationProvider(this)
                : savedInstanceState.getString("initial_precipitation_provider",
                        OpenMeteoConfig.precipitationProvider(this));
        initialModel = savedInstanceState == null
                ? OpenMeteoConfig.model(this)
                : savedInstanceState.getString("initial_model", OpenMeteoConfig.model(this));
        apiKeyChanged = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_API_KEY_CHANGED, false);
        openMeteoKeyChanged = savedInstanceState != null
                && savedInstanceState.getBoolean("open_meteo_key_changed", false);
        openWeatherKeyChanged = savedInstanceState != null
                && savedInstanceState.getBoolean("open_weather_key_changed", false);
        settingsReset = savedInstanceState != null
                && savedInstanceState.getBoolean("state_settings_reset", false);
        RainAlertManager.reconcile(this);
        SevereAlertManager.reconcile(this);
        if (savedInstanceState == null) {
            initialAirQualityEnabled = prefs.getBoolean(PREF_AIR_QUALITY, true);
            initialPollenEnabled = prefs.getBoolean(PREF_POLLEN, true);
            initialSevereAlertsEnabled = prefs.getBoolean(PREF_SEVERE_ALERTS, false);
            initialPrecipitationPageEnabled = prefs.getBoolean(PREF_PRECIPITATION_PAGE, WeatherPreferences.DEFAULT_PRECIPITATION_PAGE);
            initialRadarPageEnabled = prefs.getBoolean(PREF_RADAR_PAGE, true);
            initialAnimationsEnabled = prefs.getBoolean(PREF_ANIMATIONS, true);
            initialAnimationPerformance = new WeatherPreferences(this).animationPerformance();
            initialSkyRenderQuality = new WeatherPreferences(this).skyRenderQuality();
            initialShowYesterday = prefs.getBoolean(WeatherPreferences.PREF_SHOW_YESTERDAY, false);
            initialRadarTheme = new WeatherPreferences(this).radarMapTheme();
            initialWeatherDetailsSignature = weatherDetailsSignature(prefs);
        } else {
            initialAirQualityEnabled = savedInstanceState.getBoolean(
                    STATE_INITIAL_AIR, prefs.getBoolean(PREF_AIR_QUALITY, true));
            initialPollenEnabled = savedInstanceState.getBoolean(
                    STATE_INITIAL_POLLEN, prefs.getBoolean(PREF_POLLEN, true));
            initialSevereAlertsEnabled = savedInstanceState.getBoolean(
                    STATE_INITIAL_ALERTS, prefs.getBoolean(PREF_SEVERE_ALERTS, false));
            initialPrecipitationPageEnabled = savedInstanceState.getBoolean(
                    STATE_INITIAL_PRECIPITATION_PAGE,
                    prefs.getBoolean(PREF_PRECIPITATION_PAGE, WeatherPreferences.DEFAULT_PRECIPITATION_PAGE));
            initialRadarPageEnabled = savedInstanceState.getBoolean(
                    STATE_INITIAL_RADAR_PAGE, prefs.getBoolean(PREF_RADAR_PAGE, true));
            initialAnimationsEnabled = savedInstanceState.getBoolean(
                    "state_initial_animations", prefs.getBoolean(PREF_ANIMATIONS, true));
            initialAnimationPerformance = savedInstanceState.getString(
                    "state_initial_animation_performance",
                    new WeatherPreferences(this).animationPerformance());
            initialSkyRenderQuality = savedInstanceState.getString(
                    "state_initial_sky_render_quality",
                    new WeatherPreferences(this).skyRenderQuality());
            initialShowYesterday = savedInstanceState.getBoolean(
                    "state_initial_show_yesterday",
                    prefs.getBoolean(WeatherPreferences.PREF_SHOW_YESTERDAY, false));
            initialRadarTheme = savedInstanceState.getString(
                    "state_initial_radar_theme", new WeatherPreferences(this).radarMapTheme());
            initialWeatherDetailsSignature = savedInstanceState.getString(
                    STATE_INITIAL_DETAILS, weatherDetailsSignature(prefs));
            temperatureUnitChanged = savedInstanceState.getBoolean(
                    STATE_TEMPERATURE_CHANGED, false);
            displayUnitChanged = savedInstanceState.getBoolean(
                    STATE_DISPLAY_CHANGED, false);
        }
        if (embeddedContainer == null) configureWindow();
        buildUi();
        if (embeddedContainer == null && Build.VERSION.SDK_INT >= 33) {
            Api33BackNavigation.register(activity, this::handleBack);
        }
    }

    private void normalizeUnitPreferences() {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        WeatherPreferences preferences = new WeatherPreferences(this);
        String temperature = preferences.temperatureUnit();
        boolean fahrenheit = TEMP_FAHRENHEIT.equals(temperature);
        SharedPreferences.Editor editor = prefs.edit();
        boolean changed = false;
        if (prefs.contains(PREF_TEMPERATURE_UNIT)) {
            editor.putString(PREF_TEMPERATURE_UNIT, temperature);
            changed = true;
        }
        if (prefs.contains(PREF_WIND_UNIT)) {
            editor.putString(PREF_WIND_UNIT, preferences.windUnit(fahrenheit));
            changed = true;
        }
        if (prefs.contains(PREF_PRESSURE_UNIT)) {
            editor.putString(PREF_PRESSURE_UNIT, preferences.pressureUnit());
            changed = true;
        }
        if (prefs.contains(PREF_VISIBILITY_UNIT)) {
            editor.putString(PREF_VISIBILITY_UNIT, preferences.visibilityUnit(fahrenheit));
            changed = true;
        }
        if (prefs.contains(WeatherPreferences.PREF_PRECIPITATION_UNIT)) {
            editor.putString(WeatherPreferences.PREF_PRECIPITATION_UNIT,
                    preferences.precipitationUnit(fahrenheit));
            changed = true;
        }
        if (changed) editor.apply();
    }

    private void readSceneStyle() {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        Intent intent = getIntent();
        scene = intent == null ? null : intent.getStringExtra(EXTRA_SCENE);
        if (scene == null || scene.trim().isEmpty()) {
            scene = prefs.getString(PREF_SETTINGS_SCENE, "day");
        }
        if (!isKnownScene(scene)) scene = "day";

        daytime = intent != null && intent.hasExtra(EXTRA_DAYTIME)
                ? intent.getBooleanExtra(EXTRA_DAYTIME, true)
                : prefs.getBoolean(PREF_SETTINGS_DAYTIME, !"night".equals(scene));

        int fallbackTop;
        int fallbackBottom;
        int fallbackTileTop;
        int fallbackTileBottom;
        if ("night".equals(scene)) {
            fallbackTop = opaqueEnough(GlassDrawable.NIGHT_CARD_TOP, 164);
            fallbackBottom = opaqueEnough(GlassDrawable.NIGHT_CARD_BOTTOM, 136);
            fallbackTileTop = opaqueEnough(GlassDrawable.NIGHT_TILE_TOP, 154);
            fallbackTileBottom = opaqueEnough(GlassDrawable.NIGHT_TILE_BOTTOM, 124);
            scrimBase = Color.rgb(3, 13, 31);
        } else if ("rain".equals(scene) || "thunder".equals(scene) || "fog".equals(scene)) {
            fallbackTop = Color.argb(166, 49, 70, 89);
            fallbackBottom = Color.argb(138, 23, 40, 56);
            fallbackTileTop = Color.argb(154, 51, 73, 94);
            fallbackTileBottom = Color.argb(124, 24, 43, 60);
            scrimBase = "thunder".equals(scene)
                    ? Color.rgb(8, 16, 30) : Color.rgb(26, 42, 55);
        } else if ("snow".equals(scene)) {
            fallbackTop = Color.argb(158, 82, 112, 138);
            fallbackBottom = Color.argb(130, 52, 80, 105);
            fallbackTileTop = Color.argb(148, 84, 116, 144);
            fallbackTileBottom = Color.argb(120, 54, 83, 110);
            scrimBase = Color.rgb(58, 84, 108);
        } else {
            fallbackTop = opaqueEnough(GlassDrawable.DAY_CARD_TOP, 154);
            fallbackBottom = opaqueEnough(GlassDrawable.DAY_CARD_BOTTOM, 126);
            fallbackTileTop = opaqueEnough(GlassDrawable.DAY_TILE_TOP, 146);
            fallbackTileBottom = opaqueEnough(GlassDrawable.DAY_TILE_BOTTOM, 118);
            scrimBase = Color.rgb(8, 55, 120);
        }

        surfaceTop = opaqueEnough(readColor(intent, prefs, EXTRA_CARD_TOP, PREF_SETTINGS_CARD_TOP, fallbackTop), 150);
        surfaceBottom = opaqueEnough(readColor(intent, prefs, EXTRA_CARD_BOTTOM, PREF_SETTINGS_CARD_BOTTOM, fallbackBottom), 120);
        tileTop = opaqueEnough(readColor(intent, prefs, EXTRA_TILE_TOP, PREF_SETTINGS_TILE_TOP, fallbackTileTop), 142);
        tileBottom = opaqueEnough(readColor(intent, prefs, EXTRA_TILE_BOTTOM, PREF_SETTINGS_TILE_BOTTOM, fallbackTileBottom), 112);
        accent = readColor(intent, prefs, EXTRA_ACCENT, PREF_SETTINGS_ACCENT, defaultAccent(scene));
    }

    private static boolean isKnownScene(String value) {
        return "day".equals(value)
                || "night".equals(value)
                || "rain".equals(value)
                || "thunder".equals(value)
                || "fog".equals(value)
                || "snow".equals(value);
    }

    private static int readColor(
            Intent intent,
            SharedPreferences prefs,
            String extraKey,
            String prefKey,
            int fallback) {
        if (intent != null && intent.hasExtra(extraKey)) {
            return intent.getIntExtra(extraKey, fallback);
        }
        return prefs.getInt(prefKey, fallback);
    }

    private static int opaqueEnough(int color, int minimumAlpha) {
        return Color.argb(
                Math.max(minimumAlpha, Color.alpha(color)),
                Color.red(color),
                Color.green(color),
                Color.blue(color));
    }

    private static int defaultAccent(String scene) {
        if ("night".equals(scene)) return Color.rgb(154, 202, 255);
        if ("thunder".equals(scene)) return Color.rgb(176, 213, 255);
        if ("rain".equals(scene) || "fog".equals(scene)) return Color.rgb(168, 218, 244);
        if ("snow".equals(scene)) return Color.rgb(220, 242, 255);
        return Color.rgb(151, 211, 255);
    }

    private void configureWindow() {
        Window window = getWindow();
        ActivityChrome.configureEdgeToEdge(window, Color.TRANSPARENT, false);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void buildUi() {
        surfaceStyles.clear();
        displayedBudgetProfile = ApiRequestBudgetManager.profile(this);
        displayedProvider = OpenMeteoConfig.provider(this);
        displayedNotificationsBlocked = alertNotificationsBlocked();
        displayedWidgetBackgroundReminder = WidgetBackgroundAccess.needsReminder(this);
        FrameLayout root = null;
        ScrollView scroll = null;
        if (embeddedContainer == null) {
            root = new FrameLayout(this);
            root.setBackgroundColor(scrimBase);

            backdrop = new SkySceneView(this, SkySceneView.Style.SETTINGS_BACKDROP,
                    SkySceneView.sceneForKey(scene, daytime), true, scrimBase);
            backdrop.setAnimationRunning(getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                    .getBoolean(PREF_ANIMATIONS, true));
            root.addView(backdrop, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            View scrim = new View(this);
            GradientDrawable scrimBackground = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                            Color.argb(104, Color.red(scrimBase), Color.green(scrimBase), Color.blue(scrimBase)),
                            Color.argb(142, 4, 12, 25),
                            Color.argb(178, 3, 9, 19)
                    });
            scrim.setBackground(scrimBackground);
            root.addView(scrim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
            root.addView(scroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }

        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setFocusableInTouchMode(true);
        page.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        if (embeddedContainer == null) {
            page.setPadding(dp(18), 0, dp(18), dp(32));
            scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        }

        activeSection = null;
        activeSectionRows = 0;
        if (SECTION_APPEARANCE.equals(activeSectionPage)) {
            buildSubPageHeader("Appearance & Display", "Pages, animations, glass opacity, and map style");
            buildAppearancePage();
        } else if (SECTION_UNITS.equals(activeSectionPage)) {
            buildSubPageHeader(getString(R.string.settings_units_title), "Measurements and time format");
            buildUnitsPage();
        } else if (SECTION_WIDGETS.equals(activeSectionPage)) {
            buildSubPageHeader("Widgets", "Home-screen style, colour, and refresh access");
            buildWidgetsPage();
        } else if (SECTION_ALERTS.equals(activeSectionPage)) {
            buildSubPageHeader(getString(R.string.settings_alerts), "Rain and severe weather notifications");
            buildAlertsPage();
        } else if (SECTION_API.equals(activeSectionPage)) {
            buildSubPageHeader("Data Sources & API", "Providers, keys, and request limits");
            buildApiPage();
        } else if (SECTION_GENERAL.equals(activeSectionPage)) {
            buildSubPageHeader("General & Diagnostics", "Language, updates, logs, and reset");
            buildGeneralPage();
        } else {
            buildHubUi();
        }

        if (embeddedContainer != null) {
            embeddedContainer.removeAllViews();
            embeddedContainer.addView(page, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        activity.setContentView(root);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Rect safe = WeatherSystemBars.safeInsets(insets);
            int bottom = safe.bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                bottom = Math.max(bottom, ime.bottom);
            }
            page.setPadding(dp(18) + safe.left, safe.top, dp(18) + safe.right, bottom + dp(32));
            return insets;
        });
        root.requestApplyInsets();
    }

    private void buildSubPageHeader(String pageTitle, String subtitleText) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(6), 0, dp(4));
        page.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (embeddedContainer == null) {
            SettingsBackButton back = new SettingsBackButton(this);
            back.setContentDescription(getString(R.string.settings_back));
            back.setClickable(true);
            back.setFocusable(true);
            back.setOnClickListener(v -> handleBack());
            header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(52)));
        }

        LinearLayout titleColumn = new LinearLayout(this);
        titleColumn.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(pageTitle, 24f, PRIMARY, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleColumn.addView(title);
        if (subtitleText != null && !subtitleText.isEmpty()) {
            TextView sub = text(subtitleText, 12.5f, SECONDARY, false);
            sub.setPadding(0, dp(2), 0, 0);
            titleColumn.addView(sub);
        }
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        titleLp.setMarginStart(embeddedContainer == null ? dp(8) : 0);
        header.addView(titleColumn, titleLp);
    }

    private void buildHubUi() {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(4), 0, dp(6));
        page.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (embeddedContainer == null) {
            SettingsBackButton back = new SettingsBackButton(this);
            back.setContentDescription(getString(R.string.settings_back));
            back.setClickable(true);
            back.setFocusable(true);
            back.setOnClickListener(v -> handleBack());
            header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(52)));
        }

        TextView title = text(getString(R.string.settings_title), 28f, PRIMARY, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (embeddedContainer == null) titleLp.setMarginStart(dp(8));
        header.addView(title, titleLp);

        if (displayedNotificationsBlocked) {
            int warnTint = Color.rgb(255, 198, 92);
            addAttentionBanner(page, warnTint,
                    "Alert notifications are turned off",
                    "Tap to enable notifications in Android settings",
                    this::openSystemNotificationSettings);
        }
        if (displayedWidgetBackgroundReminder) {
            addAttentionBanner(page, accent,
                    getString(R.string.widget_background_title),
                    getString(R.string.widget_background_summary),
                    this::openWidgetBackgroundReminderDialog);
        }

        addCategoryGroupHeading(page, "WEATHER & DISPLAY");
        LinearLayout displayCard = createCardContainer(page);
        addHubCategoryRow(displayCard, false, SettingsIconView.APPEARANCE, Color.rgb(122, 206, 255),
                "Appearance & Display", "",
                () -> openSection(SECTION_APPEARANCE));
        addHubCategoryRow(displayCard, true, SettingsIconView.UNITS, Color.rgb(112, 226, 212),
                "Units & Format", "",
                () -> openSection(SECTION_UNITS));
        addHubCategoryRow(displayCard, true, SettingsIconView.WIDGETS, Color.rgb(160, 184, 255),
                "Widgets", "",
                () -> openSection(SECTION_WIDGETS));
        addHubCategoryRow(displayCard, true, SettingsIconView.ALERTS, Color.rgb(255, 202, 114),
                "Alerts & Notifications", "",
                () -> openSection(SECTION_ALERTS));

        addCategoryGroupHeading(page, "SOURCES & APP");
        LinearLayout appCard = createCardContainer(page);
        addHubCategoryRow(appCard, false, SettingsIconView.API, Color.rgb(186, 174, 255),
                "Data Sources & API", "",
                () -> openSection(SECTION_API));
        addHubCategoryRow(appCard, true, SettingsIconView.GENERAL, Color.rgb(198, 214, 232),
                "General & Diagnostics", "",
                () -> openSection(SECTION_GENERAL));

        addCompactGitHubStarCard(page);

        String versionName = "";
        try {
            versionName = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            // Keep the footer usable if package metadata is unavailable.
        }
        TextView footer = text(getString(R.string.settings_version_format,
                versionName == null ? "" : versionName),
                12f, Color.argb(170, 210, 222, 236), false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(4), dp(22), dp(4), dp(24));
        page.addView(footer);
    }

    private void buildAppearancePage() {
        addCategoryGroupHeading(page, "PAGES & LAYOUT");
        startSectionCard();
        addSwitchRow(
                getString(R.string.settings_precipitation_page),
                getString(R.string.settings_precipitation_page_summary),
                PREF_PRECIPITATION_PAGE,
                WeatherPreferences.DEFAULT_PRECIPITATION_PAGE);
        addSwitchRow(
                getString(R.string.settings_radar_page),
                getString(R.string.settings_radar_page_summary),
                PREF_RADAR_PAGE,
                true);
        if (OpenMeteoConfig.isGoogle(this)) {
            addSwitchRow("Show Yesterday",
                    "Add Yesterday to Forecast. Earlier hours today stay visible.",
                    WeatherPreferences.PREF_SHOW_YESTERDAY, false);
        }
        addActionRow(
                getString(R.string.settings_weather_details),
                getString(R.string.settings_weather_details_summary),
                () -> startActivity(new Intent(this, WeatherDetailSettingsActivity.class)));

        addCategoryGroupHeading(page, "VISUALS & MAP");
        startSectionCard();
        addSwitchRow(
                getString(R.string.settings_weather_animations),
                "Animated sky, clouds, rain, and snow",
                PREF_ANIMATIONS,
                true);
        addActionRow("Animation performance", animationPerformanceLabel(),
                this::showAnimationPerformanceDialog);
        addActionRow("Render detail", skyRenderQualityLabel(),
                this::showSkyRenderQualityDialog);
        addPercentSliderRow("Tile transparency", WeatherPreferences.PREF_TILE_TRANSPARENCY,
                WeatherPreferences.DEFAULT_TILE_TRANSPARENCY, () -> {
                    for (SurfaceStyle style : surfaceStyles) style.apply();
                    if (activity instanceof MainActivity) ((MainActivity) activity).applyTileTransparency();
                });
        addActionRow("Radar map appearance", radarMapThemeLabel(), this::showRadarMapThemeDialog);
        addActionRow(
                getString(R.string.settings_preview_weather_scenes),
                "Test day, night, rain, thunder, snow, and fog",
                this::showScenePreview);
    }

    private void buildUnitsPage() {
        addCategoryGroupHeading(page, getString(R.string.settings_measurement_units));
        startSectionCard();
        addUnitRows(page);

        addCategoryGroupHeading(page, "CLOCK");
        startSectionCard();
        addActionRow(getString(R.string.settings_hour_format),
                WeatherTimeFormat.label(this), this::showHourFormatDialog);
    }

    private void buildWidgetsPage() {
        addCategoryGroupHeading(page, "WIDGET STYLE");
        startSectionCard();
        addPercentSliderRow("Widget transparency", WeatherWidgetProvider.PREF_TRANSPARENCY,
                15, () -> WeatherWidgetProvider.requestRefresh(this));
        addSwitchRow("Background gradient", "Soft vertical shading behind widget content",
                WeatherWidgetProvider.PREF_GRADIENT, true);
        addActionRow("Widget background", widgetColourLabel(), this::showWidgetColourDialog);

        if (WidgetRefreshManager.hasWidgets(this) || displayedWidgetBackgroundReminder) {
            addCategoryGroupHeading(page, "HOME-SCREEN WIDGETS");
            startSectionCard();
            if (WidgetRefreshManager.hasWidgets(this)) {
                addActionRow("Configure home-screen widget",
                        "Choose location and layout for placed widgets",
                        this::showWidgetConfigurationPicker);
            }
            if (displayedWidgetBackgroundReminder) {
                addActionRow(getString(R.string.widget_background_title),
                        getString(R.string.widget_background_summary),
                        this::openWidgetBackgroundReminderDialog);
            }
        }
    }

    private void buildAlertsPage() {
        if (displayedNotificationsBlocked) {
            addAttentionBanner(page, Color.rgb(255, 198, 92),
                    getString(R.string.settings_enable_alert_notifications),
                    "Notifications are blocked by Android. Tap to allow alerts.",
                    this::openSystemNotificationSettings);
        }
        addCategoryGroupHeading(page, "WEATHER ALERTS");
        startSectionCard();
        addSwitchRow(
                getString(R.string.settings_rain_alerts),
                "Notify when rain is expected nearby",
                PREF_RAIN_ALERTS,
                false);
        if (!OpenMeteoConfig.isOpenMeteo(this)) {
            addSwitchRow(getString(R.string.settings_severe_weather_alerts),
                    "Official weather warnings for your location",
                    PREF_SEVERE_ALERTS, false);
        }
    }

    private void buildApiPage() {
        addCategoryGroupHeading(page, "PROVIDERS");
        startSectionCard();
        addActionRow(getString(R.string.settings_weather_source),
                OpenMeteoConfig.providerLabel(OpenMeteoConfig.provider(this)),
                this::showWeatherSourceDialog);
        addActionRow("Rain source",
                OpenMeteoConfig.providerLabel(OpenMeteoConfig.precipitationProvider(this)),
                this::showPrecipitationSourceDialog);
        if (OpenMeteoConfig.isOpenMeteo(this)
                || OpenMeteoConfig.isPrecipitationOpenMeteo(this)) {
            addActionRow(getString(R.string.settings_open_meteo_model),
                    OpenMeteoConfig.modelLabel(OpenMeteoConfig.model(this)),
                    this::showOpenMeteoModelDialog);
        }

        addCategoryGroupHeading(page, "CREDENTIALS");
        startSectionCard();
        addActionRow(
                "Google API keys",
                keyPoolSummary(ApiKeyPool.Provider.GOOGLE, getString(R.string.settings_not_configured_tap_add)),
                () -> showApiKeyPoolDialog(ApiKeyPool.Provider.GOOGLE));
        addActionRow(
                "OpenWeather 4.0 API keys",
                keyPoolSummary(ApiKeyPool.Provider.OPEN_WEATHER, "Tap to add one or more keys"),
                () -> showApiKeyPoolDialog(ApiKeyPool.Provider.OPEN_WEATHER));
        if (OpenMeteoConfig.isOpenMeteo(this)
                || OpenMeteoConfig.isPrecipitationOpenMeteo(this)
                || ApiKeyPool.hasKeys(this, ApiKeyPool.Provider.OPEN_METEO)) {
            addActionRow("Open-Meteo customer keys",
                    keyPoolSummary(ApiKeyPool.Provider.OPEN_METEO, getString(R.string.settings_optional_paid_plans)),
                    () -> showApiKeyPoolDialog(ApiKeyPool.Provider.OPEN_METEO));
        }

        addCategoryGroupHeading(page, "USAGE");
        startSectionCard();
        addActionRow(
                getString(R.string.settings_api_request_limits),
                getString(R.string.settings_api_request_limits_summary),
                () -> startActivity(new Intent(this, ApiUsageLimitsActivity.class)));
    }

    private void buildGeneralPage() {
        addCategoryGroupHeading(page, "APP");
        startSectionCard();
        addActionRow(
                getString(R.string.settings_app_language),
                AppLocaleManager.selectedLanguageLabel(this),
                this::showLanguageDialog);
        addActionRow(
                getString(R.string.settings_check_updates),
                getString(R.string.settings_check_updates_summary),
                () -> UpdateChecker.checkForUpdates(activity, true));

        addCategoryGroupHeading(page, "DIAGNOSTICS & RESET");
        startSectionCard();
        addActionRow(getString(R.string.settings_export_logs),
                getString(R.string.settings_export_logs_summary), this::exportDiagnosticLogs);
        addActionRow("Reset all settings",
                "Restore defaults. Saved cities and API keys are kept.",
                this::showResetSettingsDialog);
    }

    private void openSection(String section) {
        Intent intent = new Intent(this, SettingsActivity.class)
                .putExtra(EXTRA_SECTION, section)
                .putExtra(EXTRA_SCENE, scene)
                .putExtra(EXTRA_DAYTIME, daytime)
                .putExtra(EXTRA_CARD_TOP, surfaceTop)
                .putExtra(EXTRA_CARD_BOTTOM, surfaceBottom)
                .putExtra(EXTRA_TILE_TOP, tileTop)
                .putExtra(EXTRA_TILE_BOTTOM, tileBottom)
                .putExtra(EXTRA_ACCENT, accent);
        startActivityForResult(intent, REQUEST_SECTION_PAGE);
    }

    private void openSystemNotificationSettings() {
        Intent notificationSettings = new Intent(
                android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
        try {
            startActivity(notificationSettings);
        } catch (Exception ignored) {
            Toast.makeText(this,
                    UiTranslations.text(this, "Couldn’t open notification settings."),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void openWidgetBackgroundReminderDialog() {
        if (widgetBackgroundDialog == null) {
            widgetBackgroundDialog = WidgetBackgroundAccess.showDialog(activity, () -> {
                widgetBackgroundDialog = null;
                if (!activity.isFinishing() && !activity.isDestroyed()) onResume();
            });
        }
    }

    private void addCategoryGroupHeading(LinearLayout parent, String label) {
        TextView heading = text(label, 11.5f,
                Color.argb(235, Color.red(accent), Color.green(accent), Color.blue(accent)),
                true);
        heading.setAllCaps(true);
        heading.setLetterSpacing(0.08f);
        heading.setPadding(dp(6), dp(16), dp(6), dp(7));
        parent.addView(heading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout createCardContainer(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, dp(4), 0, dp(4));
        card.setBackground(sectionBackground());
        card.setElevation(dp(1.5f));
        card.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(card, lp);
        return card;
    }

    private void startSectionCard() {
        activeSection = createCardContainer(page);
        activeSectionRows = 0;
    }

    private void addAttentionBanner(LinearLayout parent, int tintColor, String titleText,
            String subtitleText, Runnable onClick) {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(14), dp(12), dp(12), dp(12));
        banner.setClickable(true);
        banner.setFocusable(true);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.argb(58, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor)),
                        Color.argb(36, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor))
                });
        bg.setCornerRadius(dp(20));
        bg.setStroke(Math.max(1, dp(1)),
                Color.argb(96, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor)));
        banner.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Color.argb(46, 255, 255, 255)), bg, null));
        banner.setOnClickListener(v -> onClick.run());

        FrameLayout badge = SettingsIconView.badge(this, SettingsIconView.WARNING, tintColor,
                dp(36), dp(8), dp(11));
        banner.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text(titleText, 15f, PRIMARY, true));
        if (subtitleText != null && !subtitleText.isEmpty()) {
            TextView sub = text(subtitleText, 12.5f, SECONDARY, false);
            sub.setPadding(0, dp(2), 0, 0);
            copy.addView(sub);
        }
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.setMarginStart(dp(12));
        banner.addView(copy, copyLp);

        TextView chevron = text("›", 24f, Color.argb(215, 240, 246, 255), false);
        chevron.setGravity(Gravity.CENTER);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        banner.addView(chevron, new LinearLayout.LayoutParams(dp(28), dp(36)));

        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.topMargin = dp(12);
        parent.addView(banner, bannerLp);
    }

    private void addHubCategoryRow(LinearLayout card, boolean withDivider, int iconKind,
            int iconTint, String titleText, String summaryText, Runnable onClick) {
        if (withDivider) {
            View divider = new View(this);
            divider.setBackgroundColor(Color.argb(28, 255, 255, 255));
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
            divLp.setMarginStart(dp(68));
            divLp.setMarginEnd(dp(16));
            card.addView(divider, divLp);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(12), dp(12));
        row.setMinimumHeight(dp(60));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(settingsActionBackground());
        String translatedTitle = UiTranslations.text(this, titleText);
        String translatedSummary = summaryText == null || summaryText.trim().isEmpty()
                ? "" : UiTranslations.text(this, summaryText.trim());
        row.setContentDescription(translatedSummary.isEmpty()
                ? translatedTitle : translatedTitle + ". " + translatedSummary);
        row.setOnClickListener(v -> onClick.run());

        FrameLayout badge = SettingsIconView.badge(this, iconKind, iconTint,
                dp(38), dp(9), dp(12));
        row.addView(badge, new LinearLayout.LayoutParams(dp(38), dp(38)));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = text(titleText, 16.5f, PRIMARY, false);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labels.addView(titleView);
        if (!translatedSummary.isEmpty()) {
            TextView summaryView = text(summaryText, 12.5f, SECONDARY, false);
            summaryView.setMaxLines(2);
            summaryView.setPadding(0, dp(2), dp(6), 0);
            labels.addView(summaryView);
        }
        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(0, -2, 1f);
        labelsLp.setMarginStart(dp(14));
        row.addView(labels, labelsLp);

        TextView chevron = text("›", 26f, Color.argb(190, 220, 231, 244), false);
        chevron.setGravity(Gravity.CENTER);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(28), dp(40)));
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addCompactGitHubStarCard(LinearLayout parent) {
        LinearLayout card = surface();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(13), dp(14), dp(13));

        FrameLayout badge = SettingsIconView.badge(this, SettingsIconView.STAR,
                Color.rgb(255, 214, 102), dp(36), dp(8), dp(11));
        card.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text("Enjoying Zwerk Weather?", 15.5f, PRIMARY, true));
        TextView sub = text("Open source and ad-free on GitHub", 12.5f, SECONDARY, false);
        sub.setPadding(0, dp(2), 0, 0);
        copy.addView(sub);
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.setMarginStart(dp(12));
        copyLp.setMarginEnd(dp(10));
        card.addView(copy, copyLp);

        TextView action = text("Star ↗", 13f, PRIMARY, true);
        action.setGravity(Gravity.CENTER);
        action.setPadding(dp(13), 0, dp(13), 0);
        action.setMinHeight(dp(38));
        action.setBackground(pillBadgeBackground(accent));
        action.setClickable(true);
        action.setFocusable(true);
        action.setOnClickListener(v -> {
            getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(PREF_SUPPORT_PROMPT_HANDLED, true).apply();
            openExternalUrl(PROJECT_GITHUB_URL);
        });
        card.addView(action, new LinearLayout.LayoutParams(-2, dp(38)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        parent.addView(card, lp);
    }

    private android.graphics.drawable.Drawable pillBadgeBackground(int tintColor) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.argb(66,
                Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor)));
        normal.setCornerRadius(dp(19));
        normal.setStroke(Math.max(1, dp(1)), Color.argb(115,
                Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor)));
        return new RippleDrawable(
                ColorStateList.valueOf(Color.argb(54, 255, 255, 255)), normal, null);
    }

    private String widgetColourLabel() {
        int index = widgetColourIndex();
        if (index == 1) return "Blue";
        if (index == 2) return "Dark";
        if (index == 3) return "Custom colour";
        return "Weather";
    }

    private void showHourFormatDialog() {
        String[] values = {WeatherTimeFormat.SYSTEM, WeatherTimeFormat.TWELVE,
                WeatherTimeFormat.TWENTY_FOUR};
        String selected = WeatherTimeFormat.selected(this);
        showGlassChoiceDialog(getString(R.string.settings_hour_format),
                new String[]{getString(R.string.language_system_default),
                        getString(R.string.settings_hour_format_12),
                        getString(R.string.settings_hour_format_24)},
                new String[]{"", "2:00 PM", "14:00"},
                WeatherTimeFormat.TWELVE.equals(selected) ? 1
                        : WeatherTimeFormat.TWENTY_FOUR.equals(selected) ? 2 : 0,
                false, index -> {
                    if (values[index].equals(WeatherTimeFormat.selected(this))) return;
                    getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                            .putString(WeatherTimeFormat.PREF, values[index]).apply();
                    displayUnitChanged = true;
                    WeatherWidgetProvider.requestRefresh(this);
                    if (activity instanceof MainActivity) ((MainActivity) activity).refreshTimeFormat();
                    buildUi();
                });
    }

    private void showLanguageDialog() {
        AppLocaleManager.LanguageOption[] options = AppLocaleManager.OPTIONS;
        String[] labels = new String[options.length];
        String[] subtitles = new String[options.length];
        for (int i = 0; i < options.length; i++) {
            labels[i] = getString(options[i].labelResId);
            subtitles[i] = "";
        }
        subtitles[0] = AppLocaleManager.systemLanguageNativeName();
        showGlassChoiceDialog(
                getString(R.string.settings_app_language),
                labels,
                subtitles,
                AppLocaleManager.selectedIndex(this),
                true,
                index -> {
                    String nextTag = options[index].tag;
                    if (!nextTag.equals(AppLocaleManager.selectedTag(this))) {
                        AppLocaleManager.setSelectedTag(this, nextTag);
                        WeatherWidgetProvider.requestRefresh(this);
                        getWindow().getDecorView().post(this::recreate);
                    }
                });
    }

    private int widgetColourIndex() {
        String colour = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getString(WeatherWidgetProvider.PREF_COLOUR, "weather");
        return "blue".equals(colour) ? 1 : "dark".equals(colour) ? 2 : "custom".equals(colour) ? 3 : 0;
    }

    private String radarMapThemeLabel() {
        String theme = new WeatherPreferences(this).radarMapTheme();
        return WeatherPreferences.MAP_DARK.equals(theme) ? "Dark"
                : WeatherPreferences.MAP_LIGHT.equals(theme)
                        ? UiTranslations.MAP_THEME_LIGHT_KEY : "Automatic";
    }

    private String animationPerformanceLabel() {
        String mode = new WeatherPreferences(this).animationPerformance();
        if (WeatherPreferences.ANIM_PERF_BATTERY.equals(mode)) {
            return UiTranslations.text(this, "Battery saver (20 FPS)");
        }
        if (WeatherPreferences.ANIM_PERF_BALANCED.equals(mode)) {
            return UiTranslations.text(this, "Balanced (30 FPS)");
        }
        return UiTranslations.text(this, "Smooth (Full FPS)");
    }

    private void showAnimationPerformanceDialog() {
        String mode = new WeatherPreferences(this).animationPerformance();
        int selected = WeatherPreferences.ANIM_PERF_BATTERY.equals(mode) ? 2
                : WeatherPreferences.ANIM_PERF_BALANCED.equals(mode) ? 1 : 0;
        showGlassChoiceDialog("Animation performance",
                new String[]{
                        "Smooth (Full FPS)",
                        "Balanced (30 FPS)",
                        "Battery saver (20 FPS)"
                },
                new String[]{
                        "Native display frame rate for all weather scenes",
                        "Lower animation frame rate to save battery",
                        "Reduced animation frame rate for maximum battery life"
                },
                selected,
                false,
                index -> {
                    String next = index == 2 ? WeatherPreferences.ANIM_PERF_BATTERY
                            : index == 1 ? WeatherPreferences.ANIM_PERF_BALANCED
                            : WeatherPreferences.ANIM_PERF_HIGH;
                    getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                            .putString(WeatherPreferences.PREF_ANIMATION_PERFORMANCE, next)
                            .apply();
                    if (backdrop != null) {
                        backdrop.setAnimationFrameIntervalMs(AnimationPace.frameIntervalMs(this));
                    }
                    if (activity instanceof MainActivity) {
                        ((MainActivity) activity).applyAnimationPerformance();
                    }
                    if (page != null) buildUi();
                });
    }

    private String skyRenderQualityLabel() {
        String quality = new WeatherPreferences(this).skyRenderQuality();
        if (WeatherPreferences.SKY_QUALITY_HIGH.equals(quality)) {
            return UiTranslations.text(this, "Full (Native)");
        }
        if (WeatherPreferences.SKY_QUALITY_LOW.equals(quality)) {
            return UiTranslations.text(this, "Performance (Quarter resolution)");
        }
        return UiTranslations.text(this, "Balanced (Half resolution)");
    }

    private void showSkyRenderQualityDialog() {
        String quality = new WeatherPreferences(this).skyRenderQuality();
        int selected = WeatherPreferences.SKY_QUALITY_HIGH.equals(quality) ? 0
                : WeatherPreferences.SKY_QUALITY_LOW.equals(quality) ? 2 : 1;
        showGlassChoiceDialog("Render detail",
                new String[]{
                        "Full (Native)",
                        "Balanced (Half resolution)",
                        "Performance (Quarter resolution)"
                },
                new String[]{
                        "Render sky effects at full display resolution",
                        "Half-resolution sky for smooth performance and lower power use",
                        "Quarter-resolution sky for older devices and best battery life"
                },
                selected,
                false,
                index -> {
                    String next = index == 0 ? WeatherPreferences.SKY_QUALITY_HIGH
                            : index == 2 ? WeatherPreferences.SKY_QUALITY_LOW
                            : WeatherPreferences.SKY_QUALITY_MEDIUM;
                    getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                            .putString(WeatherPreferences.PREF_SKY_RENDER_QUALITY, next)
                            .apply();
                    if (backdrop != null) {
                        backdrop.setSkyRenderScale(WeatherPreferences.skyRenderScaleFor(next));
                    }
                    if (activity instanceof MainActivity) {
                        ((MainActivity) activity).applyAnimationPerformance();
                    }
                    if (page != null) buildUi();
                });
    }

    private void showRadarMapThemeDialog() {
        String theme = new WeatherPreferences(this).radarMapTheme();
        showGlassChoiceDialog("Radar map appearance",
                new String[]{"Automatic", UiTranslations.MAP_THEME_LIGHT_KEY, "Dark"},
                new String[]{"Follows day and night", "Always a light map",
                        "Black map with the original rain colours"},
                WeatherPreferences.MAP_DARK.equals(theme) ? 2
                        : WeatherPreferences.MAP_LIGHT.equals(theme) ? 1 : 0,
                false, index -> {
                    getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                            .putString(WeatherPreferences.PREF_RADAR_MAP_THEME,
                                    index == 2 ? WeatherPreferences.MAP_DARK
                                            : index == 1 ? WeatherPreferences.MAP_LIGHT
                                            : WeatherPreferences.MAP_AUTOMATIC).apply();
                    if (activity instanceof MainActivity) ((MainActivity) activity).applyTileTransparency();
                });
    }

    private void showResetSettingsDialog() {
        Dialog dialog = glassSettingsDialog();
        ScrollView scroller = new ScrollView(this);
        LinearLayout panel = glassDialogPanel(scroller);
        panel.addView(text("Reset all settings?", 22f, PRIMARY, true));
        TextView explanation = text("Restore display, units, widgets, alerts, language, weather sources, "
                + "and request limits to their defaults. Saved cities, API keys, and usage counts are kept.",
                15f, SECONDARY, false);
        LinearLayout.LayoutParams explanationLp = new LinearLayout.LayoutParams(-1, -2);
        explanationLp.topMargin = dp(12);
        panel.addView(explanation, explanationLp);
        LinearLayout actions = new LinearLayout(this);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, dp(48));
        actionsLp.topMargin = dp(18);
        panel.addView(actions, actionsLp);
        Button cancel = sceneChip(getString(R.string.settings_cancel));
        cancel.setBackground(sceneChipBackground(false));
        actions.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1f));
        cancel.setOnClickListener(v -> dialog.dismiss());
        Button reset = previewActionButton("Reset");
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(0, -1, 1f);
        resetLp.leftMargin = dp(10);
        actions.addView(reset, resetLp);
        reset.setOnClickListener(v -> {
            boolean languageChanged = !AppLocaleManager.SYSTEM_DEFAULT.equals(AppLocaleManager.selectedTag(this));
            WeatherSettingsDefaults.restore(this);
            temperatureUnitChanged = true;
            displayUnitChanged = true;
            settingsReset = true;
            dialog.dismiss();
            if (activity instanceof MainActivity) {
                MainActivity main = (MainActivity) activity;
                main.applyTileTransparency();
                main.applyForecastPagePreferences();
                main.updateDailyHistory();
            }
            if (languageChanged) {
                getWindow().getDecorView().post(this::recreate);
            } else if (embeddedContainer == null && !activeSectionPage.isEmpty()) {
                returnAction(ACTION_PREFERENCES_CHANGED);
            } else {
                buildUi();
            }
        });
        showGlassSettingsDialog(dialog, scroller, false, false);
    }

    private void showWidgetConfigurationPicker() {
        int[] ids = WidgetConfiguration.widgetIds(this);
        if (ids.length == 0) return;
        if (ids.length == 1) {
            openWidgetConfiguration(ids[0]);
            return;
        }
        AppWidgetManager widgets = AppWidgetManager.getInstance(this);
        String[] titles = new String[ids.length];
        String[] subtitles = new String[ids.length];
        for (int i = 0; i < ids.length; i++) {
            AppWidgetProviderInfo info = widgets.getAppWidgetInfo(ids[i]);
            titles[i] = info == null ? "Configure widget"
                    : info.loadLabel(getPackageManager());
            CityManagerActivity.LocationSnapshot city = WidgetConfiguration.read(this, ids[i]).city(this);
            subtitles[i] = (city == null ? UiTranslations.text(this, "Use app location") : city.name)
                    + " · #" + (i + 1);
        }
        showGlassChoiceDialog("Configure widget", titles, subtitles,
                -1, false, index -> openWidgetConfiguration(ids[index]));
    }

    private void openWidgetConfiguration(int id) {
        activity.startActivity(new Intent(this, WidgetConfigurationActivity.class)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
    }

    private void showWidgetColourDialog() {
        showGlassChoiceDialog("Widget background",
                new String[]{"Weather", "Blue", "Dark", "Custom colour"},
                new String[]{"Follows the weather", "", "", "Choose any colour"},
                widgetColourIndex(), false, index -> {
                    if (index == 3) {
                        getWindow().getDecorView().post(() -> {
                            if (!activity.isFinishing() && !activity.isDestroyed()) showCustomWidgetColourDialog();
                        });
                        return;
                    }
                    getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit()
                            .putString(WeatherWidgetProvider.PREF_COLOUR,
                                    new String[]{"weather", "blue", "dark"}[index]).apply();
                    WeatherWidgetProvider.requestRefresh(this);
                });
    }

    private void showCustomWidgetColourDialog() {
        Dialog dialog = glassSettingsDialog();
        ScrollView scroller = new ScrollView(this);
        LinearLayout panel = glassDialogPanel(scroller);
        panel.addView(text("Custom colour", 22f, PRIMARY, true));
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        WidgetColourPicker picker = new WidgetColourPicker(this,
                prefs.getInt(WeatherWidgetProvider.PREF_CUSTOM_COLOUR, WidgetBackground.DEFAULT_COLOUR),
                accent, prefs.getBoolean(WeatherWidgetProvider.PREF_GRADIENT, true));
        LinearLayout.LayoutParams pickerLp = new LinearLayout.LayoutParams(-1, -2);
        pickerLp.topMargin = dp(14);
        panel.addView(picker, pickerLp);
        LinearLayout actions = new LinearLayout(this);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, dp(48));
        actionsLp.topMargin = dp(14);
        panel.addView(actions, actionsLp);
        Button cancel = sceneChip(getString(R.string.settings_cancel));
        cancel.setTextSize(14f);
        cancel.setBackground(sceneChipBackground(false));
        actions.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1f));
        cancel.setOnClickListener(v -> dialog.dismiss());
        Button apply = previewActionButton("Apply");
        LinearLayout.LayoutParams applyLp = new LinearLayout.LayoutParams(0, -1, 1f);
        applyLp.leftMargin = dp(10);
        actions.addView(apply, applyLp);
        apply.setOnClickListener(v -> {
            Integer colour = picker.selectedColour();
            if (colour == null) return;
            prefs.edit().putString(WeatherWidgetProvider.PREF_COLOUR, "custom")
                    .putInt(WeatherWidgetProvider.PREF_CUSTOM_COLOUR, colour).apply();
            WeatherWidgetProvider.requestRefresh(this);
            dialog.dismiss();
            buildUi();
        });
        showGlassSettingsDialog(dialog, scroller, false, true);
    }

    private void addPercentSliderRow(String title, String key, int defaultValue, Runnable changed) {
        LinearLayout row = settingsRow();
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(18), dp(13), dp(18), dp(8));
        LinearLayout labels = new LinearLayout(this);
        labels.setGravity(Gravity.CENTER_VERTICAL);
        labels.addView(text(title, 17f, PRIMARY, false), new LinearLayout.LayoutParams(0, -2, 1f));
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        int value = Math.max(0, Math.min(100, prefs.getInt(key, defaultValue)));
        TextView percentage = text(String.format(Locale.getDefault(), "%d%%", value), 14f, SECONDARY, false);
        labels.addView(percentage);
        row.addView(labels);
        SeekBar slider = new WeatherSeekBar(this);
        slider.setMax(100);
        slider.setProgress(value);
        slider.setProgressTintList(ColorStateList.valueOf(accent));
        slider.setThumbTintList(ColorStateList.valueOf(PRIMARY));
        slider.setContentDescription(UiTranslations.text(this, title));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                percentage.setText(String.format(Locale.getDefault(), "%d%%", progress));
                if (!fromUser) return;
                prefs.edit().putInt(key, progress).apply();
                // Debounce widget broadcasts, including keyboard/accessibility changes.
                if (key.startsWith("widget_")) {
                    bar.removeCallbacks(changed);
                    bar.postDelayed(changed, 250L);
                } else changed.run();
            }
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onStopTrackingTouch(SeekBar bar) {
                bar.removeCallbacks(changed);
                changed.run();
            }
        });
        row.addView(slider, new LinearLayout.LayoutParams(-1, dp(48)));
        addSettingsSectionRow(row);
    }

    private void showWeatherSourceDialog() {
        String current = OpenMeteoConfig.provider(this);
        int selected = OpenMeteoConfig.OPEN_WEATHER.equals(current) ? 1
                : OpenMeteoConfig.OPEN_METEO.equals(current) ? 2 : 0;
        showGlassChoiceDialog("Weather source",
                new String[]{"Google Weather", "OpenWeather 4.0", "Open-Meteo"},
                new String[]{"Uses your Google key(s)", "Uses your OpenWeather One Call 4.0 key(s)", "No key needed"},
                selected,
                false,
                index -> OpenMeteoConfig.setProvider(this,
                        index == 1 ? OpenMeteoConfig.OPEN_WEATHER
                                : index == 2 ? OpenMeteoConfig.OPEN_METEO : OpenMeteoConfig.GOOGLE));
    }

    private void showPrecipitationSourceDialog() {
        String current = OpenMeteoConfig.precipitationProvider(this);
        int selected = OpenMeteoConfig.OPEN_WEATHER.equals(current) ? 1
                : OpenMeteoConfig.OPEN_METEO.equals(current) ? 2 : 0;
        showGlassChoiceDialog("Rain source",
                new String[]{"Google Weather", "OpenWeather 4.0", "Open-Meteo"},
                new String[]{"Uses your Google key(s)", "1-min & 15-min precipitation (key required)", "Default for 2h/6h precipitation"},
                selected,
                false,
                index -> OpenMeteoConfig.setPrecipitationProvider(this,
                        index == 1 ? OpenMeteoConfig.OPEN_WEATHER
                                : index == 2 ? OpenMeteoConfig.OPEN_METEO : OpenMeteoConfig.GOOGLE));
    }

    private void showOpenMeteoModelDialog() {
        String selectedModel = OpenMeteoConfig.model(this);
        int selected = 0;
        for (int i = 0; i < OpenMeteoConfig.MODEL_IDS.length; i++) {
            if (OpenMeteoConfig.MODEL_IDS[i].equals(selectedModel)) selected = i;
        }
        showGlassChoiceDialog("Forecast model", OpenMeteoConfig.MODEL_LABELS,
                new String[]{"Recommended"}, selected, true,
                index -> OpenMeteoConfig.setModel(this, OpenMeteoConfig.MODEL_IDS[index]));
    }

    private void showGlassChoiceDialog(String titleText, String[] labels, String[] subtitles,
            int selectedIndex, boolean tall, java.util.function.IntConsumer onSelect) {
        final Dialog dialog = glassSettingsDialog();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(18), dp(18), dp(16));
        panel.setBackground(glassDialogBackground());

        TextView title = text(titleText, 22f, PRIMARY, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        panel.addView(title);

        ScrollView optionsScroll = new ScrollView(this);
        optionsScroll.setVerticalScrollBarEnabled(false);
        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        optionsScroll.addView(options, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollLp = tall
                ? new LinearLayout.LayoutParams(-1, 0, 1f)
                : new LinearLayout.LayoutParams(-1, -2);
        panel.addView(optionsScroll, scrollLp);

        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            boolean selected = i == selectedIndex;
            String helper = subtitles != null && i < subtitles.length ? subtitles[i] : "";
            LinearLayout option = new LinearLayout(this);
            option.setGravity(Gravity.CENTER_VERTICAL);
            option.setPadding(dp(16), dp(8), dp(14), dp(8));
            option.setBackground(sceneChipBackground(selected));
            option.setClickable(true);
            option.setFocusable(true);
            option.setSelected(selected);
            option.setContentDescription(UiTranslations.text(this, labels[i]) + ", "
                    + getString(selected
                    ? R.string.settings_selected
                    : R.string.settings_not_selected));
            if (Build.VERSION.SDK_INT >= 30) {
                option.setStateDescription(getString(selected
                        ? R.string.settings_selected
                        : R.string.settings_not_selected));
            }

            LinearLayout labelColumn = new LinearLayout(this);
            labelColumn.setOrientation(LinearLayout.VERTICAL);
            labelColumn.addView(text(labels[i], 16f, PRIMARY, selected));
            if (!helper.isEmpty()) {
                TextView subtitle = text(helper, 12f, SECONDARY, false);
                LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(-1, -2);
                subtitleLp.topMargin = dp(2);
                labelColumn.addView(subtitle, subtitleLp);
            }
            option.addView(labelColumn, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView check = text(selected ? "✓" : "", 22f, PRIMARY, true);
            check.setGravity(Gravity.CENTER);
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            option.addView(check, new LinearLayout.LayoutParams(dp(28), dp(40)));
            option.setOnClickListener(v -> {
                onSelect.accept(index);
                dialog.dismiss();
                if (!AppLocaleManager.isContextStale(this)) buildUi();
            });
            option.setMinimumHeight(dp(helper.isEmpty() ? 52 : 64));
            LinearLayout.LayoutParams optionLp = new LinearLayout.LayoutParams(-1, -2);
            optionLp.topMargin = dp(i == 0 ? 14 : 7);
            options.addView(option, optionLp);
        }

        Button cancel = sceneChip(getString(R.string.settings_cancel));
        cancel.setTextSize(14f);
        cancel.setBackground(sceneChipBackground(false));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, dp(48));
        cancelLp.topMargin = dp(16);
        panel.addView(cancel, cancelLp);
        cancel.setOnClickListener(v -> dialog.dismiss());
        showGlassSettingsDialog(dialog, panel, tall, false);
    }

    private Dialog glassSettingsDialog() {
        Dialog dialog = ownedDialog();
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        return dialog;
    }

    private LinearLayout glassDialogPanel(ScrollView scroller) {
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(18), dp(18), dp(16));
        panel.setBackground(glassDialogBackground());
        scroller.addView(panel, new ScrollView.LayoutParams(-1, -2));
        return panel;
    }

    private GradientDrawable glassDialogBackground() {
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{opaqueEnough(surfaceTop, 248), opaqueEnough(surfaceBottom, 251)});
        background.setCornerRadius(dp(24));
        background.setStroke(dp(1), Color.argb(80, 255, 255, 255));
        return background;
    }

    private void showGlassSettingsDialog(Dialog dialog, View content,
            boolean tall, boolean keyboard) {
        dialog.setContentView(content);
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.dimAmount = 0.72f;
        window.setAttributes(attributes);
        window.setGravity(Gravity.CENTER);
        window.getDecorView().setPadding(0, 0, 0, 0);
        if (keyboard) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        int width = Math.max(1, Math.min(getResources().getDisplayMetrics().widthPixels - dp(28), dp(440)));
        int height = tall
                ? Math.max(dp(240), Math.min(getResources().getDisplayMetrics().heightPixels - dp(90), dp(690)))
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        window.setLayout(width, height);
    }

    private EditText apiKeyEditText() {
        EditText field = new EditText(this);
        field.setHint(UiTranslations.text(this, "API key"));
        field.setTextColor(PRIMARY);
        field.setHintTextColor(Color.argb(145, 220, 231, 244));
        field.setTextSize(16f);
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
        field.setBackground(apiKeyFieldBackground());
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (Build.VERSION.SDK_INT >= 30) {
            field.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        }
        return field;
    }

    private StateListDrawable apiKeyFieldBackground() {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.argb(46, 255, 255, 255));
        focused.setCornerRadius(dp(14));
        focused.setStroke(dp(1), Color.argb(
                220, Color.red(accent), Color.green(accent), Color.blue(accent)));

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.argb(27, 255, 255, 255));
        normal.setCornerRadius(dp(14));
        normal.setStroke(dp(1), Color.argb(58, 255, 255, 255));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    private static String validatedApiKeyInput(EditText field) {
        if (field == null || field.getText() == null) return "";
        String value = field.getText().toString().trim();
        if (value.length() < 8 || value.length() > 512) return "";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) return "";
        }
        return value;
    }

    private void showApiKeySaveFailure(TextView error) {
        error.setText(UiTranslations.text(this,
                "Could not save the key. Check the value and try again."));
        error.setVisibility(View.VISIBLE);
    }

    private void openExternalUrl(String address) {
        if (!UpdateChecker.isSafeWebUrl(address, false)) {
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

    private String keyPoolSummary(ApiKeyPool.Provider provider, String emptySummary) {
        java.util.List<ApiKeyPool.KeyEntry> entries = ApiKeyPool.list(this, provider);
        if (entries.isEmpty()) return emptySummary;
        ApiKeyPool.KeyEntry active = ApiKeyPool.activeKey(this, provider);
        String activeText = active == null ? entries.get(0).label
                : active.label + " (" + active.maskedTail() + ")";
        if (entries.size() == 1) {
            return "1 key saved · " + activeText;
        }
        return entries.size() + " keys saved · Active: " + activeText;
    }

    private String keyStatusText(ApiKeyPool.Provider provider, ApiKeyPool.KeyEntry entry, boolean isActive) {
        if (provider == ApiKeyPool.Provider.GOOGLE) {
            boolean cooling = GoogleWeatherQuota.isServerCoolingDown(this, entry.value)
                    || GoogleWeatherQuota.isAccessCoolingDown(this, entry.value, "weather_forecast");
            boolean hasCap = ApiRequestBudgetManager.hasCapacityForKey(
                    this, ApiRequestBudgetManager.Category.WEATHER_ESSENTIALS, entry.value);
            ApiRequestBudgetManager.Usage usage = ApiRequestBudgetManager.usageForKey(
                    this, ApiRequestBudgetManager.Category.WEATHER_ESSENTIALS, entry.value);
            String state = cooling ? "Cooling down" : (!hasCap ? "Limit reached" : (isActive ? "Active" : "Standby"));
            return "Weather Essentials: " + state + " · " + entry.maskedTail() + " · "
                    + String.format(Locale.getDefault(), "%,d today", usage.today);
        }
        if (provider == ApiKeyPool.Provider.OPEN_WEATHER) {
            boolean cooling = GoogleWeatherQuota.isServerCoolingDownAnyProvider(this, "owm", entry.value);
            boolean hasCap = OpenWeatherRequestBudgetManager.hasCapacityForKey(this, entry.value);
            OpenWeatherRequestBudgetManager.Usage usage =
                    OpenWeatherRequestBudgetManager.usageForKey(this, entry.value);
            String state = cooling ? "Cooling down" : (!hasCap ? "Limit reached" : (isActive ? "Active" : "Standby"));
            return state + " · " + entry.maskedTail() + " · "
                    + String.format(Locale.getDefault(), "%,d today", usage.today);
        }
        boolean cooling = GoogleWeatherQuota.isServerCoolingDownAnyProvider(this, "om", entry.value);
        boolean hasCap = OpenMeteoRequestBudgetManager.hasCapacityForKey(this, entry.value);
        OpenMeteoRequestBudgetManager.Usage usage =
                OpenMeteoRequestBudgetManager.usageForKey(this, entry.value);
        String state = cooling ? "Cooling down" : (!hasCap ? "Limit reached" : (isActive ? "Active" : "Standby"));
        return state + " · " + entry.maskedTail() + " · "
                + String.format(Locale.getDefault(), "%,d today", usage.today);
    }

    private void markProviderKeyChanged(ApiKeyPool.Provider provider) {
        if (provider == ApiKeyPool.Provider.GOOGLE) apiKeyChanged = true;
        else if (provider == ApiKeyPool.Provider.OPEN_WEATHER) openWeatherKeyChanged = true;
        else openMeteoKeyChanged = true;
    }

    private void showApiKeyPoolDialog(ApiKeyPool.Provider provider) {
        final Dialog dialog = glassSettingsDialog();
        dialog.setCanceledOnTouchOutside(false);

        ScrollView scroller = new ScrollView(this);
        LinearLayout panel = glassDialogPanel(scroller);

        String titleText = provider == ApiKeyPool.Provider.GOOGLE ? "Google API keys"
                : provider == ApiKeyPool.Provider.OPEN_WEATHER ? "OpenWeather 4.0 API keys"
                : "Open-Meteo customer keys";
        TextView title = text(titleText, 22f, PRIMARY, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        panel.addView(title);

        TextView explanation = text(
                "Saved keys stay encrypted on this device and are never shown in full. "
                        + "When the active key hits its usage limit or returns a quota error, Zwerk Weather switches automatically to the next key.",
                12.5f, SECONDARY, false);
        explanation.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams explanationLp = new LinearLayout.LayoutParams(-1, -2);
        explanationLp.topMargin = dp(4);
        panel.addView(explanation, explanationLp);

        if (provider == ApiKeyPool.Provider.GOOGLE) {
            LinearLayout helpLinks = new LinearLayout(this);
            helpLinks.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams helpLinksLp = new LinearLayout.LayoutParams(-1, dp(42));
            helpLinksLp.topMargin = dp(10);
            panel.addView(helpLinks, helpLinksLp);

            Button guide = previewActionButton("Setup guide ↗");
            guide.setOnClickListener(v -> openExternalUrl(API_KEY_GUIDE_URL));
            helpLinks.addView(guide, new LinearLayout.LayoutParams(0, dp(42), 1f));

            Button cloud = previewActionButton("Key settings ↗");
            cloud.setOnClickListener(v -> openExternalUrl(GOOGLE_CLOUD_CREDENTIALS_URL));
            LinearLayout.LayoutParams cloudLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            cloudLp.leftMargin = dp(8);
            helpLinks.addView(cloud, cloudLp);
        } else if (provider == ApiKeyPool.Provider.OPEN_WEATHER) {
            Button keysLink = previewActionButton("OpenWeather API keys ↗");
            keysLink.setOnClickListener(v -> openExternalUrl(OPENWEATHER_API_KEYS_URL));
            LinearLayout.LayoutParams linkLp = new LinearLayout.LayoutParams(-1, dp(42));
            linkLp.topMargin = dp(10);
            panel.addView(keysLink, linkLp);
        }

        LinearLayout listHost = new LinearLayout(this);
        listHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listHostLp = new LinearLayout.LayoutParams(-1, -2);
        listHostLp.topMargin = dp(12);
        panel.addView(listHost, listHostLp);

        TextView addHeading = text("ADD NEW KEY", 11.5f, accent, true);
        LinearLayout.LayoutParams addHeadingLp = new LinearLayout.LayoutParams(-1, -2);
        addHeadingLp.topMargin = dp(14);
        panel.addView(addHeading, addHeadingLp);

        EditText labelField = new EditText(this);
        labelField.setHint(UiTranslations.text(this, "Label (optional, e.g. Backup)"));
        labelField.setTextColor(PRIMARY);
        labelField.setHintTextColor(Color.argb(145, 220, 231, 244));
        labelField.setTextSize(15f);
        labelField.setSingleLine(true);
        labelField.setPadding(dp(14), 0, dp(14), 0);
        labelField.setBackground(apiKeyFieldBackground());
        LinearLayout.LayoutParams labelFieldLp = new LinearLayout.LayoutParams(-1, dp(46));
        labelFieldLp.topMargin = dp(6);
        panel.addView(labelField, labelFieldLp);

        EditText keyField = apiKeyEditText();
        LinearLayout.LayoutParams keyFieldLp = new LinearLayout.LayoutParams(-1, dp(52));
        keyFieldLp.topMargin = dp(8);
        panel.addView(keyField, keyFieldLp);

        TextView error = text("", 12f, Color.rgb(255, 207, 207), false);
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams errorLp = new LinearLayout.LayoutParams(-1, -2);
        errorLp.topMargin = dp(8);
        panel.addView(error, errorLp);

        Runnable[] rebuildList = new Runnable[1];
        rebuildList[0] = () -> {
            listHost.removeAllViews();
            java.util.List<ApiKeyPool.KeyEntry> entries = ApiKeyPool.list(this, provider);
            ApiKeyPool.KeyEntry active = ApiKeyPool.activeKey(this, provider);
            if (entries.isEmpty()) {
                TextView empty = text("No keys saved yet.", 13f, SECONDARY, false);
                empty.setPadding(dp(4), dp(4), dp(4), dp(4));
                listHost.addView(empty);
                return;
            }
            for (int i = 0; i < entries.size(); i++) {
                ApiKeyPool.KeyEntry entry = entries.get(i);
                boolean isActive = active != null && entry.id.equals(active.id);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(10), dp(10));
                row.setBackground(sceneChipBackground(isActive));

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                info.addView(text(entry.label, 15f, PRIMARY, isActive));
                TextView sub = text(keyStatusText(provider, entry, isActive), 12f, SECONDARY, false);
                sub.setPadding(0, dp(2), 0, 0);
                info.addView(sub);
                row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

                if (!isActive) {
                    Button useBtn = previewActionButton("Use");
                    useBtn.setTextSize(12.5f);
                    useBtn.setPadding(dp(10), 0, dp(10), 0);
                    useBtn.setOnClickListener(v -> {
                        ApiKeyPool.setActiveKey(this, provider, entry.id);
                        markProviderKeyChanged(provider);
                        rebuildList[0].run();
                    });
                    LinearLayout.LayoutParams useLp = new LinearLayout.LayoutParams(-2, dp(36));
                    useLp.setMarginStart(dp(6));
                    row.addView(useBtn, useLp);
                }

                Button removeBtn = sceneChip("Remove");
                removeBtn.setTextSize(12f);
                removeBtn.setPadding(dp(10), 0, dp(10), 0);
                removeBtn.setBackground(sceneChipBackground(false));
                removeBtn.setOnClickListener(v -> {
                    try {
                        ApiKeyPool.removeKey(this, provider, entry.id);
                        markProviderKeyChanged(provider);
                        rebuildList[0].run();
                    } catch (Exception ignored) {
                        error.setText(UiTranslations.text(this, "Could not remove the key."));
                        error.setVisibility(View.VISIBLE);
                    }
                });
                LinearLayout.LayoutParams remLp = new LinearLayout.LayoutParams(-2, dp(36));
                remLp.setMarginStart(dp(6));
                row.addView(removeBtn, remLp);

                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) rowLp.topMargin = dp(8);
                listHost.addView(row, rowLp);
            }
        };
        rebuildList[0].run();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, dp(48));
        actionsLp.topMargin = dp(14);
        panel.addView(actions, actionsLp);

        Button done = sceneChip("Done");
        done.setTextSize(14f);
        done.setBackground(sceneChipBackground(false));
        actions.addView(done, new LinearLayout.LayoutParams(0, dp(48), 1f));
        done.setOnClickListener(v -> {
            keyField.getText().clear();
            dialog.dismiss();
            buildUi();
        });

        Button add = previewActionButton("Add key");
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        addLp.leftMargin = dp(10);
        actions.addView(add, addLp);
        add.setOnClickListener(v -> {
            String candidate = validatedApiKeyInput(keyField);
            if (candidate.isEmpty()) {
                showApiKeySaveFailure(error);
                return;
            }
            try {
                String label = labelField.getText() == null ? "" : labelField.getText().toString().trim();
                ApiKeyPool.addKey(this, provider, label, candidate);
                keyField.getText().clear();
                labelField.getText().clear();
                error.setVisibility(View.GONE);
                markProviderKeyChanged(provider);
                rebuildList[0].run();
            } catch (Exception ignored) {
                showApiKeySaveFailure(error);
            }
        });
        keyField.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                add.performClick();
                return true;
            }
            return false;
        });
        dialog.setOnDismissListener(ignored -> keyField.getText().clear());
        showGlassSettingsDialog(dialog, scroller, false, true);
    }

    private boolean hasConfiguredApiKey() {
        return ApiKeyPool.hasKeys(this, ApiKeyPool.Provider.GOOGLE);
    }

    private void showScenePreview() {
        final Dialog dialog = ownedDialog();
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        ScrollView scroller = new ScrollView(this);
        scroller.setFillViewport(false);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setClipToPadding(false);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(18), dp(18), dp(16));
        panel.setBackground(previewDialogBackground());
        scroller.addView(panel, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text("Preview weather scenes", 22f, PRIMARY, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        panel.addView(title);

        boolean animate = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(PREF_ANIMATIONS, true);

        SkySceneView preview = new SkySceneView(this, SkySceneView.Style.PREVIEW,
                SkySceneView.sceneForKey("day", true), true, Color.rgb(29, 63, 103));
        preview.setAnimationRunning(animate);
        preview.setContentDescription(UiTranslations.text(this, "Clear day"));
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, dp(184));
        previewLp.topMargin = dp(14);
        panel.addView(preview, previewLp);

        TextView selectedLabel = text("Clear day", 14f, PRIMARY, true);
        selectedLabel.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams selectedLp = new LinearLayout.LayoutParams(-1, -2);
        selectedLp.topMargin = dp(9);
        panel.addView(selectedLabel, selectedLp);

        String[] sceneKeys = {"day", "partly", "cloud", "night", "rain", "thunder", "fog", "snow"};
        String[] sceneLabels = {"Clear day", "Partly cloudy", "Cloudy", "Night",
                "Rain", "Thunder", "Fog", "Snow"};
        Button[] sceneButtons = new Button[sceneKeys.length];

        LinearLayout sceneGrid = new LinearLayout(this);
        sceneGrid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(-1, -2);
        gridLp.topMargin = dp(10);
        panel.addView(sceneGrid, gridLp);

        for (int rowIndex = 0; rowIndex < (sceneKeys.length + 2) / 3; rowIndex++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (rowIndex > 0) {
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, dp(46));
                rowLp.topMargin = dp(8);
                sceneGrid.addView(row, rowLp);
            } else {
                sceneGrid.addView(row, new LinearLayout.LayoutParams(-1, dp(46)));
            }

            for (int column = 0; column < 3; column++) {
                final int index = rowIndex * 3 + column;
                if (index >= sceneKeys.length) break;
                Button chip = sceneChip(sceneLabels[index]);
                sceneButtons[index] = chip;
                LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
                if (column > 0) chipLp.leftMargin = dp(8);
                row.addView(chip, chipLp);

                chip.setOnClickListener(v -> {
                    String key = sceneKeys[index];
                    preview.setScene(SkySceneView.sceneForKey(key, !"night".equals(key)));
                    preview.setContentDescription(UiTranslations.text(this, sceneLabels[index]));
                    selectedLabel.setText(UiTranslations.text(this, sceneLabels[index]));
                    for (int i = 0; i < sceneButtons.length; i++) {
                        updateSceneChip(sceneButtons[i], sceneLabels[i], i == index);
                    }
                });
            }
        }
        for (int i = 0; i < sceneButtons.length; i++) {
            updateSceneChip(sceneButtons[i], sceneLabels[i], i == 0);
        }

        Button close = previewActionButton("Close");
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(-1, dp(48));
        closeLp.topMargin = dp(14);
        panel.addView(close, closeLp);
        close.setOnClickListener(v -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> preview.setAnimationRunning(false));
        dialog.setContentView(scroller);
        dialog.show();

        Window dialogWindow = dialog.getWindow();
        if (dialogWindow != null) {
            dialogWindow.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = dialogWindow.getAttributes();
            attributes.dimAmount = 0.72f;
            dialogWindow.setAttributes(attributes);
            dialogWindow.setGravity(Gravity.CENTER);
            dialogWindow.getDecorView().setPadding(0, 0, 0, 0);

            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            int dialogWidth = Math.min(screenWidth - dp(28), dp(440));
            dialogWindow.setLayout(
                    Math.max(1, dialogWidth),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private GradientDrawable previewDialogBackground() {
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        opaqueEnough(surfaceTop, 226),
                        opaqueEnough(surfaceBottom, 236)
                });
        background.setCornerRadius(dp(24));
        background.setStroke(dp(1), Color.argb(62, 255, 255, 255));
        return background;
    }

    private Button sceneChip(String label) {
        Button button = new Button(this);
        button.setText(UiTranslations.text(this, label));
        button.setAllCaps(false);
        button.setTextSize(12f);
        button.setTextColor(PRIMARY);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setPadding(dp(5), 0, dp(5), 0);
        button.setMinHeight(dp(46));
        return button;
    }

    private void updateSceneChip(Button button, String label, boolean selected) {
        if (button == null) return;
        button.setSelected(selected);
        button.setBackground(sceneChipBackground(selected));
        button.setAlpha(selected ? 1f : 0.84f);
        button.setContentDescription(label + " scene preview, "
                + (selected ? "selected" : "not selected"));
        if (Build.VERSION.SDK_INT >= 30) {
            button.setStateDescription(selected ? "Selected" : "Not selected");
        }
    }

    private StateListDrawable sceneChipBackground(boolean selected) {
        int normalColor = selected
                ? Color.argb(108, Color.red(accent), Color.green(accent), Color.blue(accent))
                : Color.argb(32, 255, 255, 255);
        int pressedColor = selected
                ? Color.argb(148, Color.red(accent), Color.green(accent), Color.blue(accent))
                : Color.argb(54, 255, 255, 255);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(normalColor);
        normal.setCornerRadius(dp(14));
        if (selected) {
            normal.setStroke(dp(1), Color.argb(
                    205, Color.red(accent), Color.green(accent), Color.blue(accent)));
        }

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(pressedColor);
        pressed.setCornerRadius(dp(14));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{android.R.attr.state_focused}, pressed);
        states.addState(new int[]{}, normal);
        return states;
    }

    private Button previewActionButton(String label) {
        Button button = new Button(this);
        button.setText(UiTranslations.text(this, label));
        button.setAllCaps(false);
        button.setTextSize(13f);
        button.setTextColor(PRIMARY);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setPadding(dp(12), 0, dp(12), 0);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.argb(
                188, Color.red(accent), Color.green(accent), Color.blue(accent)));
        normal.setCornerRadius(dp(14));

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(Color.argb(
                225, Color.red(accent), Color.green(accent), Color.blue(accent)));
        pressed.setCornerRadius(dp(14));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{android.R.attr.state_focused}, pressed);
        states.addState(new int[]{}, normal);
        button.setBackground(states);
        return button;
    }

    private final class SettingsBackButton extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        SettingsBackButton(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() * 0.50f;
            float cy = getHeight() * 0.50f;
            if (isPressed()) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.argb(28, 255, 255, 255));
                canvas.drawCircle(cx, cy, dp(18), paint);
            }
            path.reset();
            path.moveTo(cx + dp(4), cy - dp(8));
            path.lineTo(cx - dp(4), cy);
            path.lineTo(cx + dp(4), cy + dp(8));
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(dp(2.4f));
            paint.setColor(PRIMARY);
            canvas.drawPath(path, paint);
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }
    }

    private void addActionRow(String title, String subtitle, Runnable action) {
        LinearLayout row = settingsRow();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(10), dp(14), dp(10));
        row.setMinimumHeight(dp(56));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(settingsActionBackground());
        String helper = subtitle == null ? "" : subtitle.trim();
        String translatedTitle = UiTranslations.text(this, title);
        String translatedHelper = helper.isEmpty() ? "" : UiTranslations.text(this, helper);
        row.setContentDescription(translatedHelper.isEmpty()
                ? translatedTitle : translatedTitle + ". " + translatedHelper);
        row.setOnClickListener(v -> action.run());

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView primary = text(title, 17f, PRIMARY, false);
        primary.setSingleLine(false);
        labels.addView(primary);
        if (!helper.isEmpty()) {
            TextView secondary = text(helper, 13f, SECONDARY, false);
            secondary.setSingleLine(false);
            secondary.setPadding(0, dp(2), dp(8), 0);
            labels.addView(secondary);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView chevron = text("›", 28f, Color.argb(210, 220, 231, 244), false);
        chevron.setGravity(Gravity.CENTER);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(34), dp(48)));
        addSettingsSectionRow(row);
    }

    private void addSwitchRow(
            String title,
            String subtitle,
            String preferenceKey,
            boolean defaultValue) {
        LinearLayout row = settingsRow();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(10), dp(13), dp(10));
        row.setMinimumHeight(dp(56));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView primary = text(title, 17f, PRIMARY, false);
        primary.setSingleLine(false);
        labels.addView(primary);
        String helper = subtitle == null ? "" : subtitle.trim();
        if (!helper.isEmpty()) {
            TextView secondary = text(helper, 13f, SECONDARY, false);
            secondary.setSingleLine(false);
            secondary.setPadding(0, dp(2), dp(8), 0);
            labels.addView(secondary);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));

        Switch toggle = new Switch(this);
        toggle.setShowText(false);
        toggle.setChecked(getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(preferenceKey, defaultValue));
        toggle.setContentDescription(UiTranslations.text(this, title));
        toggle.setMinimumWidth(dp(48));
        toggle.setMinimumHeight(dp(48));
        applySwitchPalette(toggle);
        if (Build.VERSION.SDK_INT >= 30) {
            toggle.setStateDescription(toggle.isChecked()
                    ? getString(R.string.settings_on) : getString(R.string.settings_off));
        }
        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
            getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                    .edit()
                    .putBoolean(preferenceKey, isChecked)
                    .apply();
            if (Build.VERSION.SDK_INT >= 30) {
                buttonView.setStateDescription(isChecked
                        ? getString(R.string.settings_on) : getString(R.string.settings_off));
            }
            if (PREF_ANIMATIONS.equals(preferenceKey) && backdrop != null) {
                backdrop.setAnimationRunning(isChecked);
            }
            if (WeatherPreferences.PREF_SHOW_YESTERDAY.equals(preferenceKey)
                    && activity instanceof MainActivity) {
                ((MainActivity) activity).updateDailyHistory();
            }
            if ((PREF_PRECIPITATION_PAGE.equals(preferenceKey)
                    || PREF_RADAR_PAGE.equals(preferenceKey))
                    && activity instanceof MainActivity) {
                ((MainActivity) activity).applyForecastPagePreferences();
            }
            if (preferenceKey.startsWith("widget_")) WeatherWidgetProvider.requestRefresh(this);
            if (PREF_RAIN_ALERTS.equals(preferenceKey)) {
                RainAlertManager.reconcile(this);
                if (isChecked) RainAlertManager.checkSoon(this);
            }
            if (PREF_SEVERE_ALERTS.equals(preferenceKey)) {
                SevereAlertManager.reconcile(this);
                if (isChecked) SevereAlertManager.checkSoon(this);
            }
            if ((PREF_RAIN_ALERTS.equals(preferenceKey)
                    || PREF_SEVERE_ALERTS.equals(preferenceKey))
                    && isChecked
                    && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 73);
            }
        });
        row.addView(toggle, new LinearLayout.LayoutParams(dp(62), dp(48)));
        addSettingsSectionRow(row);
    }

    private void applySwitchPalette(Switch toggle) {
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        toggle.setThumbTintList(new ColorStateList(
                states,
                new int[]{
                        PRIMARY,
                        Color.argb(230, 224, 232, 242)
                }));
        toggle.setTrackTintList(new ColorStateList(
                states,
                new int[]{
                        Color.argb(205, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        Color.argb(92, 255, 255, 255)
                }));
    }

    private void addUnitRows(LinearLayout parent) {
        addTemperatureUnitRow(parent);
        WeatherPreferences preferences = new WeatherPreferences(this);
        boolean fahrenheit = TEMP_FAHRENHEIT.equals(preferences.temperatureUnit());
        addChoiceUnitRow(parent,
                getString(R.string.settings_wind_speed), "", PREF_WIND_UNIT,
                new String[]{WIND_KMH, WIND_MPH, WIND_MS, WIND_KNOTS},
                new String[]{"km/h", "mph", "m/s", getString(R.string.settings_knots)},
                preferences.windUnit(fahrenheit));
        addChoiceUnitRow(parent,
                getString(R.string.settings_air_pressure), "", PREF_PRESSURE_UNIT,
                new String[]{PRESSURE_HPA, PRESSURE_INHG, PRESSURE_MMHG},
                new String[]{"hPa", "inHg", "mmHg"}, PRESSURE_HPA);
        addChoiceUnitRow(parent,
                getString(R.string.settings_visibility), "", PREF_VISIBILITY_UNIT,
                new String[]{VISIBILITY_KM, VISIBILITY_MI},
                new String[]{"km", "mi"}, preferences.visibilityUnit(fahrenheit));
        addChoiceUnitRow(parent,
                "Precipitation", "", WeatherPreferences.PREF_PRECIPITATION_UNIT,
                new String[]{WeatherPreferences.PRECIP_MM, WeatherPreferences.PRECIP_IN},
                new String[]{"Millimeters (mm)", "Inches (in)"},
                fahrenheit ? WeatherPreferences.PRECIP_IN : WeatherPreferences.PRECIP_MM);
    }

    private void addTemperatureUnitRow(LinearLayout parent) {
        LinearLayout row = settingsRow();
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(18), dp(11), dp(18), dp(12));
        row.setMinimumHeight(dp(56));

        TextView title = text(getString(R.string.settings_temperature_unit), 17f, PRIMARY, false);
        row.addView(title);

        LinearLayout selector = unitSelector();
        LinearLayout.LayoutParams selectorLp = new LinearLayout.LayoutParams(-1, -2);
        selectorLp.topMargin = dp(8);
        row.addView(selector, selectorLp);

        String current = WeatherPreferences.normalizeTemperatureUnit(getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getString(PREF_TEMPERATURE_UNIT, TEMP_CELSIUS));
        TextView celsius = unitOption(getString(R.string.settings_celsius_option), 13f);
        TextView fahrenheit = unitOption(getString(R.string.settings_fahrenheit_option), 13f);
        TextView[] options = {celsius, fahrenheit};
        String[] values = {TEMP_CELSIUS, TEMP_FAHRENHEIT};
        String[] labels = {getString(R.string.settings_celsius), getString(R.string.settings_fahrenheit)};
        selector.addView(celsius, new LinearLayout.LayoutParams(0, -2, 1f));
        selector.addView(fahrenheit, new LinearLayout.LayoutParams(0, -2, 1f));
        updateChoiceOptions(options, values, labels, current, getString(R.string.settings_temperature_unit).toLowerCase(Locale.getDefault()));

        celsius.setOnClickListener(v -> selectTemperatureUnit(
                TEMP_CELSIUS, options, values, labels));
        fahrenheit.setOnClickListener(v -> selectTemperatureUnit(
                TEMP_FAHRENHEIT, options, values, labels));

        addSettingsSectionRow(row);
    }

    private void addChoiceUnitRow(
            LinearLayout parent,
            String titleText,
            String subtitleText,
            String preferenceKey,
            String[] values,
            String[] labels,
            String defaultValue) {
        LinearLayout row = settingsRow();
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(18), dp(11), dp(18), dp(12));
        row.setMinimumHeight(dp(56));

        TextView title = text(titleText, 17f, PRIMARY, false);
        row.addView(title);

        LinearLayout selector = unitSelector();
        LinearLayout.LayoutParams selectorLp = new LinearLayout.LayoutParams(-1, -2);
        selectorLp.topMargin = dp(8);
        row.addView(selector, selectorLp);

        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        String current = normalizeDisplayUnit(preferenceKey, prefs.getString(preferenceKey, defaultValue));
        TextView[] options = new TextView[values.length];
        for (int i = 0; i < values.length; i++) {
            TextView option = unitOption(labels[i], values.length >= 4 ? 11.5f : 13f);
            options[i] = option;
            selector.addView(option, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        updateChoiceOptions(options, values, labels, current, titleText.toLowerCase(Locale.getDefault()));

        for (int i = 0; i < options.length; i++) {
            final int index = i;
            options[i].setOnClickListener(v -> selectDisplayUnit(
                    preferenceKey,
                    values[index],
                    defaultValue,
                    options,
                    values,
                    labels,
                    titleText.toLowerCase(Locale.getDefault())));
        }
        addSettingsSectionRow(row);
    }

    private LinearLayout unitSelector() {
        LinearLayout selector = new LinearLayout(this);
        selector.setOrientation(LinearLayout.HORIZONTAL);
        selector.setPadding(dp(2), dp(2), dp(2), dp(2));
        selector.setBackground(tileBackground(dp(18)));
        return selector;
    }

    private TextView unitOption(String label, float sizeSp) {
        TextView option = text(label, sizeSp, PRIMARY, true);
        option.setGravity(Gravity.CENTER);
        option.setClickable(true);
        option.setFocusable(true);
        option.setMinHeight(dp(48));
        option.setPadding(dp(3), dp(8), dp(3), dp(8));
        return option;
    }

    private void selectTemperatureUnit(
            String next,
            TextView[] options,
            String[] values,
            String[] labels) {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        String current = WeatherPreferences.normalizeTemperatureUnit(
                prefs.getString(PREF_TEMPERATURE_UNIT, TEMP_CELSIUS));
        if (!next.equals(current)) {
            prefs.edit().putString(PREF_TEMPERATURE_UNIT, next).apply();
            temperatureUnitChanged = true;
        }
        updateChoiceOptions(options, values, labels, next, getString(R.string.settings_temperature_unit).toLowerCase(Locale.getDefault()));
        if (!next.equals(current) && SECTION_UNITS.equals(activeSectionPage)) {
            ScrollView oldScroll = containingScroll();
            int scrollY = oldScroll == null ? 0 : oldScroll.getScrollY();
            buildUi();
            ScrollView newScroll = containingScroll();
            if (newScroll != null) newScroll.post(() -> newScroll.scrollTo(0, scrollY));
        }
    }

    private void selectDisplayUnit(
            String preferenceKey,
            String next,
            String defaultValue,
            TextView[] options,
            String[] values,
            String[] labels,
            String accessibilityName) {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        String current = normalizeDisplayUnit(
                preferenceKey, prefs.getString(preferenceKey, defaultValue));
        String normalizedNext = normalizeDisplayUnit(preferenceKey, next);
        if (!normalizedNext.equals(current)) {
            prefs.edit().putString(preferenceKey, normalizedNext).apply();
            displayUnitChanged = true;
            if (WeatherPreferences.PREF_PRECIPITATION_UNIT.equals(preferenceKey)) {
                WeatherWidgetProvider.requestRefresh(this);
            }
        }
        updateChoiceOptions(options, values, labels, normalizedNext, accessibilityName);
    }

    private void updateChoiceOptions(
            TextView[] options,
            String[] values,
            String[] labels,
            String current,
            String accessibilityName) {
        for (int i = 0; i < options.length; i++) {
            boolean selected = values[i].equals(current);
            TextView option = options[i];
            option.setSelected(selected);
            option.setAlpha(selected ? 1f : 0.80f);
            option.setBackground(unitOptionBackground(selected));
            option.setContentDescription(UiTranslations.text(this, labels[i]) + " "
                    + UiTranslations.text(this, accessibilityName) + ", "
                    + getString(selected ? R.string.settings_selected : R.string.settings_not_selected));
            if (Build.VERSION.SDK_INT >= 30) {
                option.setStateDescription(getString(selected
                        ? R.string.settings_selected
                        : R.string.settings_not_selected));
            }
        }
    }

    private StateListDrawable unitOptionBackground(boolean selected) {
        StateListDrawable states = new StateListDrawable();
        int normal = selected
                ? Color.argb(102, Color.red(accent), Color.green(accent), Color.blue(accent))
                : Color.TRANSPARENT;
        int pressed = selected
                ? Color.argb(138, Color.red(accent), Color.green(accent), Color.blue(accent))
                : Color.argb(44, 255, 255, 255);
        states.addState(new int[]{android.R.attr.state_pressed},
                roundBackground(pressed, dp(16)));
        states.addState(new int[]{android.R.attr.state_focused},
                roundBackground(pressed, dp(16)));
        states.addState(new int[]{},
                roundBackground(normal, dp(16)));
        return states;
    }

    private static String normalizeDisplayUnit(String preferenceKey, String value) {
        if (PREF_WIND_UNIT.equals(preferenceKey)) {
            return WeatherPreferences.normalizeWindUnit(value);
        }
        if (PREF_PRESSURE_UNIT.equals(preferenceKey)) {
            return WeatherPreferences.normalizePressureUnit(value);
        }
        if (PREF_VISIBILITY_UNIT.equals(preferenceKey)) {
            return WeatherPreferences.normalizeVisibilityUnit(value);
        }
        if (WeatherPreferences.PREF_PRECIPITATION_UNIT.equals(preferenceKey)) {
            return WeatherPreferences.normalizePrecipitationUnit(value);
        }
        return value == null ? "" : value.trim();
    }

    private LinearLayout settingsRow() {
        LinearLayout row = new LinearLayout(this);
        row.setBackgroundColor(Color.TRANSPARENT);
        return row;
    }

    private void addSettingsSectionRow(View row) {
        if (activeSection == null) {
            page.addView(row, surfaceParams());
            return;
        }
        if (activeSectionRows > 0) {
            View separator = new View(this);
            separator.setBackgroundColor(Color.argb(34, 255, 255, 255));
            LinearLayout.LayoutParams separatorLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
            separatorLp.leftMargin = dp(18);
            separatorLp.rightMargin = dp(18);
            activeSection.addView(separator, separatorLp);
        }
        activeSection.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        activeSectionRows++;
    }

    private GradientDrawable sectionBackground() {
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{surfaceTop, surfaceBottom});
        background.setCornerRadius(dp(27));
        background.setStroke(Math.max(1, dp(1)), Color.argb(48, 255, 255, 255));
        trackSurface(background, surfaceTop, surfaceBottom, 48);
        return background;
    }

    private RippleDrawable settingsActionBackground() {
        return new RippleDrawable(
                ColorStateList.valueOf(Color.argb(42, 255, 255, 255)),
                new ColorDrawable(Color.TRANSPARENT),
                null);
    }

    private LinearLayout surface() {
        LinearLayout row = new LinearLayout(this);
        row.setBackground(surfaceBackground(false));
        return row;
    }

    private android.graphics.drawable.Drawable surfaceBackground(boolean interactive) {
        GradientDrawable normal = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{surfaceTop, surfaceBottom});
        normal.setCornerRadius(dp(20));
        normal.setStroke(dp(1), Color.argb(42, 255, 255, 255));
        trackSurface(normal, surfaceTop, surfaceBottom, 42);
        if (!interactive) return normal;

        GradientDrawable pressed = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.argb(
                                Math.min(255, Color.alpha(surfaceTop) + 30),
                                Color.red(surfaceTop),
                                Color.green(surfaceTop),
                                Color.blue(surfaceTop)),
                        Color.argb(
                                Math.min(255, Color.alpha(surfaceBottom) + 30),
                                Color.red(surfaceBottom),
                                Color.green(surfaceBottom),
                                Color.blue(surfaceBottom))
                });
        pressed.setCornerRadius(dp(20));
        pressed.setStroke(dp(1), Color.argb(72, 255, 255, 255));
        trackSurface(pressed, increaseOpacity(surfaceTop, 30), increaseOpacity(surfaceBottom, 30), 72);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{android.R.attr.state_focused}, pressed);
        states.addState(new int[]{}, normal);
        return states;
    }

    private GradientDrawable tileBackground(int radius) {
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{tileTop, tileBottom});
        background.setCornerRadius(radius);
        background.setStroke(dp(1), Color.argb(40, 255, 255, 255));
        trackSurface(background, tileTop, tileBottom, 40);
        return background;
    }

    private GradientDrawable roundBackground(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(radius);
        return background;
    }

    private static int increaseOpacity(int colour, int amount) {
        return Color.argb(Math.min(255, Color.alpha(colour) + amount),
                Color.red(colour), Color.green(colour), Color.blue(colour));
    }

    private void trackSurface(GradientDrawable drawable, int top, int bottom, int edge) {
        SurfaceStyle style = new SurfaceStyle(drawable, top, bottom, edge);
        surfaceStyles.add(style);
        style.apply();
    }

    private final class SurfaceStyle {
        final GradientDrawable drawable;
        final int top, bottom, edge;
        SurfaceStyle(GradientDrawable drawable, int top, int bottom, int edge) {
            this.drawable = drawable;
            this.top = top;
            this.bottom = bottom;
            this.edge = edge;
        }
        void apply() {
            int transparency = new WeatherPreferences(SettingsScreen.this).tileTransparency();
            drawable.setColors(new int[]{WeatherPreferences.surfaceColor(top, transparency),
                    WeatherPreferences.surfaceColor(bottom, transparency)});
            int alpha = Math.round(edge * Math.min(1f, (100 - transparency) / 30f));
            drawable.setStroke(Math.max(1, dp(1)), Color.argb(alpha, 255, 255, 255));
        }
    }

    private LinearLayout.LayoutParams surfaceParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(7);
        return lp;
    }

    private TextView text(String value, float sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(UiTranslations.text(this, value));
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        view.setIncludeFontPadding(true);
        return view;
    }

    private Intent createResult(String action) {
        Intent result = new Intent().putExtra(EXTRA_ACTION, action);
        if (settingsReset) result.putExtra("extra_settings_reset", true);
        if (temperatureUnitChanged) result.putExtra(EXTRA_UNIT_CHANGED, true);
        if (displayUnitChanged) result.putExtra(EXTRA_DISPLAY_UNIT_CHANGED, true);
        if (airQualityPreferenceChanged()) result.putExtra(EXTRA_AIR_QUALITY_CHANGED, true);
        if (pollenPreferenceChanged()) result.putExtra(EXTRA_POLLEN_CHANGED, true);
        if (severeAlertsPreferenceChanged()) result.putExtra(EXTRA_SEVERE_ALERTS_CHANGED, true);
        if (weatherDetailsPreferenceChanged()) result.putExtra(EXTRA_WEATHER_DETAILS_CHANGED, true);
        if (forecastPagesPreferenceChanged()) result.putExtra(EXTRA_FORECAST_PAGES_CHANGED, true);
        if (providerPreferenceChanged() || openMeteoKeyChanged || openWeatherKeyChanged) {
            result.putExtra(EXTRA_PROVIDER_CHANGED, true);
        }
        if (precipitationProviderPreferenceChanged()) {
            result.putExtra(EXTRA_PRECIPITATION_PROVIDER_CHANGED, true);
        }
        return result;
    }

    private void deliverAction(Intent intent) {
        if (intent == null) return;
        if (embeddedContainer != null && activity instanceof MainActivity) {
            ((MainActivity) activity).onActivityResult(
                    WeatherActivityFoundation.SETTINGS_REQUEST, RESULT_OK, intent);
        } else {
            setResult(RESULT_OK, intent);
        }
    }

    private void returnAction(String action) {
        setResult(RESULT_OK, createResult(action));
        finishAfterTransition();
    }

    Intent takeChanges() {
        String action = apiKeyChanged ? ACTION_API_KEY_CHANGED
                : openWeatherKeyChanged ? ACTION_OPEN_WEATHER_KEY_CHANGED
                : openMeteoKeyChanged ? ACTION_OPEN_METEO_KEY_CHANGED
                : ACTION_PREFERENCES_CHANGED;
        Intent changes = createResult(action);
        acceptChanges();
        return changes;
    }

    void acceptChanges() {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        initialProvider = OpenMeteoConfig.provider(this);
        initialPrecipitationProvider = OpenMeteoConfig.precipitationProvider(this);
        initialModel = OpenMeteoConfig.model(this);
        initialAirQualityEnabled = prefs.getBoolean(PREF_AIR_QUALITY, true);
        initialPollenEnabled = prefs.getBoolean(PREF_POLLEN, true);
        initialSevereAlertsEnabled = prefs.getBoolean(PREF_SEVERE_ALERTS, false);
        initialPrecipitationPageEnabled = prefs.getBoolean(PREF_PRECIPITATION_PAGE, WeatherPreferences.DEFAULT_PRECIPITATION_PAGE);
        initialRadarPageEnabled = prefs.getBoolean(PREF_RADAR_PAGE, true);
        initialAnimationsEnabled = prefs.getBoolean(PREF_ANIMATIONS, true);
        initialAnimationPerformance = new WeatherPreferences(this).animationPerformance();
        initialSkyRenderQuality = new WeatherPreferences(this).skyRenderQuality();
        initialShowYesterday = prefs.getBoolean(WeatherPreferences.PREF_SHOW_YESTERDAY, false);
        initialRadarTheme = new WeatherPreferences(this).radarMapTheme();
        initialWeatherDetailsSignature = weatherDetailsSignature(prefs);
        temperatureUnitChanged = false;
        displayUnitChanged = false;
        apiKeyChanged = false;
        openMeteoKeyChanged = false;
        openWeatherKeyChanged = false;
        settingsReset = false;
        pendingResult = null;
    }

    void onShown() {
        readSceneStyle();
        buildUi();
        onResume();
    }

    private Intent getIntent() {
        return embeddedContainer == null ? activity.getIntent() : new Intent();
    }

    private Window getWindow() { return activity.getWindow(); }
    private void recreate() { activity.recreate(); }
    private void requestPermissions(String[] permissions, int requestCode) {
        activity.requestPermissions(permissions, requestCode);
    }
    private void startActivityForResult(Intent intent, int requestCode) {
        activity.startActivityForResult(intent, requestCode);
    }
    private Dialog ownedDialog() {
        Dialog dialog = new Dialog(activity);
        ActivityChrome.trackDialog(activity, dialog);
        dialog.setOwnerActivity(activity);
        return dialog;
    }
    private void setResult(int code, Intent result) {
        pendingResult = result;
        if (embeddedContainer == null) activity.setResult(code, result);
    }
    private void finishAfterTransition() {
        if (embeddedContainer == null) activity.finishAfterTransition();
        else actionCallback.accept(pendingResult == null ? takeChanges() : pendingResult);
    }

    private boolean airQualityPreferenceChanged() {
        return getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(PREF_AIR_QUALITY, true) != initialAirQualityEnabled;
    }

    private boolean pollenPreferenceChanged() {
        return getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(PREF_POLLEN, true) != initialPollenEnabled;
    }

    private boolean severeAlertsPreferenceChanged() {
        return getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(PREF_SEVERE_ALERTS, false) != initialSevereAlertsEnabled;
    }

    private boolean alertNotificationsBlocked() {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(PREF_RAIN_ALERTS, false)
                && !prefs.getBoolean(PREF_SEVERE_ALERTS, false)) return false;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return manager == null || !manager.areNotificationsEnabled()
                || (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED);
    }

    private boolean weatherDetailsPreferenceChanged() {
        return !weatherDetailsSignature(getSharedPreferences(UI_PREFS, MODE_PRIVATE))
                .equals(initialWeatherDetailsSignature);
    }

    private boolean forecastPagesPreferenceChanged() {
        SharedPreferences prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        return prefs.getBoolean(PREF_PRECIPITATION_PAGE, WeatherPreferences.DEFAULT_PRECIPITATION_PAGE)
                        != initialPrecipitationPageEnabled
                || prefs.getBoolean(PREF_RADAR_PAGE, true) != initialRadarPageEnabled;
    }

    private boolean providerPreferenceChanged() {
        return !OpenMeteoConfig.provider(this).equals(initialProvider)
                || !OpenMeteoConfig.model(this).equals(initialModel);
    }

    private boolean precipitationProviderPreferenceChanged() {
        return !OpenMeteoConfig.precipitationProvider(this).equals(initialPrecipitationProvider);
    }

    private boolean animationsPreferenceChanged() {
        return getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(PREF_ANIMATIONS, true) != initialAnimationsEnabled
                || !new WeatherPreferences(this).animationPerformance()
                        .equals(initialAnimationPerformance)
                || !new WeatherPreferences(this).skyRenderQuality()
                        .equals(initialSkyRenderQuality);
    }

    private boolean showYesterdayPreferenceChanged() {
        return getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .getBoolean(WeatherPreferences.PREF_SHOW_YESTERDAY, false) != initialShowYesterday;
    }

    private boolean radarThemePreferenceChanged() {
        return !new WeatherPreferences(this).radarMapTheme().equals(initialRadarTheme);
    }

    private static String weatherDetailsSignature(SharedPreferences prefs) {
        StringBuilder result = new StringBuilder();
        result.append(prefs.getInt(WeatherPreferences.PREF_TILE_TRANSPARENCY,
                WeatherPreferences.DEFAULT_TILE_TRANSPARENCY)).append(';');
        for (WeatherDetailSettingsActivity.DetailOption option
                : WeatherDetailSettingsActivity.OPTIONS) {
            result.append(option.key).append('=')
                    .append(prefs.getBoolean(option.key, option.defaultValue)).append(';');
        }
        return result.toString();
    }

    void onResume() {
        String currentProfile = ApiRequestBudgetManager.profile(this);
        String currentProvider = OpenMeteoConfig.provider(this);
        boolean notificationsBlocked = alertNotificationsBlocked();
        boolean widgetBackgroundReminder = WidgetBackgroundAccess.needsReminder(this);
        if (displayedNotificationsBlocked && !notificationsBlocked) {
            RainAlertManager.checkSoon(this);
            SevereAlertManager.checkSoon(this);
        }
        if (page != null && displayedBudgetProfile != null
                && (!displayedBudgetProfile.equals(currentProfile)
                || !currentProvider.equals(displayedProvider)
                || displayedNotificationsBlocked != notificationsBlocked
                || displayedWidgetBackgroundReminder != widgetBackgroundReminder)) {
            ScrollView oldScroll = containingScroll();
            int scrollY = oldScroll == null ? 0 : oldScroll.getScrollY();
            buildUi();
            ScrollView newScroll = containingScroll();
            if (newScroll != null) newScroll.post(() -> newScroll.scrollTo(0, scrollY));
        }
        if (backdrop != null) {
            backdrop.setAnimationFrameIntervalMs(AnimationPace.frameIntervalMs(this));
            backdrop.setSkyRenderScale(new WeatherPreferences(this).skyRenderScale());
            backdrop.setAnimationRunning(getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                    .getBoolean(PREF_ANIMATIONS, true));
        }
    }

    void onPause() {
        if (widgetBackgroundDialog != null) widgetBackgroundDialog.dismiss();
        if (backdrop != null) backdrop.setAnimationRunning(false);
    }

    private ScrollView containingScroll() {
        for (android.view.ViewParent parent = page == null ? null : page.getParent();
                parent != null; parent = parent.getParent()) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
        }
        return null;
    }

    private void exportDiagnosticLogs() {
        DiagnosticLog.event(DiagnosticLog.Area.APP, DiagnosticLog.Event.EXPORT_REQUESTED);
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "Zwerk-Weather-diagnostics-"
                        + java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss", Locale.ROOT)
                                .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now()) + ".txt");
        try {
            if (activity instanceof MainActivity)
                ((MainActivity) activity).suppressNextResumeWeatherLoad = true;
            startActivityForResult(save, REQUEST_DIAGNOSTIC_EXPORT);
        }
        catch (android.content.ActivityNotFoundException unavailable) {
            if (activity instanceof MainActivity)
                ((MainActivity) activity).suppressNextResumeWeatherLoad = false;
            Toast.makeText(this, R.string.settings_logs_failed, Toast.LENGTH_LONG).show();
            DiagnosticLog.error(DiagnosticLog.Area.APP, unavailable);
        }
    }

    private void saveDiagnosticLogs(Uri destination) {
        Context context = getApplicationContext();
        new Thread(() -> {
            boolean saved = false;
            try (java.io.OutputStream stream = context.getContentResolver().openOutputStream(destination, "wt")) {
                if (stream == null) throw new IOException("No output stream");
                stream.write(DiagnosticLog.report(context).getBytes(StandardCharsets.UTF_8));
                saved = true;
            } catch (Exception failure) {
                saved = false;
                DiagnosticLog.event(DiagnosticLog.Area.APP, DiagnosticLog.Event.EXPORT_FAILED);
                DiagnosticLog.error(DiagnosticLog.Area.APP, failure);
            }
            if (saved) DiagnosticLog.event(DiagnosticLog.Area.APP, DiagnosticLog.Event.EXPORT_SAVED);
            int message = saved ? R.string.settings_logs_saved : R.string.settings_logs_failed;
            activity.runOnUiThread(() -> Toast.makeText(context, message, Toast.LENGTH_LONG).show());
        }, "ZwerkDiagnosticExport").start();
    }

    void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_DIAGNOSTIC_EXPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null)
                saveDiagnosticLogs(data.getData());
            return;
        }
        if (requestCode == REQUEST_SECTION_PAGE) {
            if (embeddedContainer != null && activity instanceof MainActivity) {
                ((MainActivity) activity).suppressNextResumeWeatherLoad = true;
            }
            if (resultCode == RESULT_OK && data != null) {
                String action = data.getStringExtra(EXTRA_ACTION);
                boolean apiKeyUpdated = ACTION_API_KEY_CHANGED.equals(action);
                boolean openMeteoUpdated = ACTION_OPEN_METEO_KEY_CHANGED.equals(action);
                boolean openWeatherUpdated = ACTION_OPEN_WEATHER_KEY_CHANGED.equals(action);
                boolean providerUpdated = data.getBooleanExtra(EXTRA_PROVIDER_CHANGED, false);
                boolean precipProviderUpdated = data.getBooleanExtra(
                        EXTRA_PRECIPITATION_PROVIDER_CHANGED, false);
                boolean reset = data.getBooleanExtra("extra_settings_reset", false);
                temperatureUnitChanged |= data.getBooleanExtra(EXTRA_UNIT_CHANGED, false);
                displayUnitChanged |= data.getBooleanExtra(EXTRA_DISPLAY_UNIT_CHANGED, false);
                if (apiKeyUpdated) apiKeyChanged = true;
                if (openMeteoUpdated) openMeteoKeyChanged = true;
                if (openWeatherUpdated) openWeatherKeyChanged = true;
                if (reset) settingsReset = true;
                if (activity instanceof MainActivity) {
                    MainActivity main = (MainActivity) activity;
                    main.applyTileTransparency();
                    main.applyForecastPagePreferences();
                    main.updateDailyHistory();
                    main.refreshTimeFormat();
                    if (main.skyLayout != null) {
                        main.skyLayout.setAnimationRunning(main.animationsAllowed());
                    }
                    main.applyAnimationPerformance();
                }
                if (apiKeyUpdated || openMeteoUpdated || openWeatherUpdated
                        || providerUpdated || precipProviderUpdated || reset) {
                    String resultAction = apiKeyUpdated ? ACTION_API_KEY_CHANGED
                            : openWeatherUpdated ? ACTION_OPEN_WEATHER_KEY_CHANGED
                            : openMeteoUpdated ? ACTION_OPEN_METEO_KEY_CHANGED
                            : ACTION_PREFERENCES_CHANGED;
                    Intent forwarded = createResult(resultAction);
                    if (providerUpdated || openMeteoUpdated) {
                        forwarded.putExtra(EXTRA_PROVIDER_CHANGED, true);
                    }
                    if (precipProviderUpdated) {
                        forwarded.putExtra(EXTRA_PRECIPITATION_PROVIDER_CHANGED, true);
                    }
                    deliverAction(forwarded);
                    if (embeddedContainer != null) {
                        acceptChanges();
                    }
                }
            }
            if (page != null) buildUi();
        }
    }

    void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_INITIAL_AIR, initialAirQualityEnabled);
        outState.putBoolean(STATE_INITIAL_POLLEN, initialPollenEnabled);
        outState.putBoolean(STATE_INITIAL_ALERTS, initialSevereAlertsEnabled);
        outState.putBoolean(STATE_INITIAL_PRECIPITATION_PAGE,
                initialPrecipitationPageEnabled);
        outState.putBoolean(STATE_INITIAL_RADAR_PAGE, initialRadarPageEnabled);
        outState.putBoolean("state_initial_animations", initialAnimationsEnabled);
        outState.putString("state_initial_animation_performance", initialAnimationPerformance);
        outState.putString("state_initial_sky_render_quality", initialSkyRenderQuality);
        outState.putBoolean("state_initial_show_yesterday", initialShowYesterday);
        outState.putString("state_initial_radar_theme", initialRadarTheme);
        outState.putString(STATE_INITIAL_DETAILS, initialWeatherDetailsSignature);
        outState.putBoolean(STATE_TEMPERATURE_CHANGED, temperatureUnitChanged);
        outState.putBoolean(STATE_DISPLAY_CHANGED, displayUnitChanged);
        outState.putString("initial_provider", initialProvider);
        outState.putString("initial_precipitation_provider", initialPrecipitationProvider);
        outState.putString("initial_model", initialModel);
        outState.putBoolean(STATE_API_KEY_CHANGED, apiKeyChanged);
        outState.putBoolean("open_meteo_key_changed", openMeteoKeyChanged);
        outState.putBoolean("open_weather_key_changed", openWeatherKeyChanged);
        outState.putBoolean("state_settings_reset", settingsReset);
    }

    void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == 73) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                RainAlertManager.checkSoon(this);
                SevereAlertManager.checkSoon(this);
            }
            buildUi();
        }
    }

    void onBackPressed() {
        handleBack();
    }

    private void handleBack() {
        if (embeddedContainer != null) {
            returnAction(ACTION_PREFERENCES_CHANGED);
            return;
        }
        boolean airQualityChanged = airQualityPreferenceChanged();
        boolean pollenChanged = pollenPreferenceChanged();
        boolean severeAlertsChanged = severeAlertsPreferenceChanged();
        boolean weatherDetailsChanged = weatherDetailsPreferenceChanged();
        boolean forecastPagesChanged = forecastPagesPreferenceChanged();
        boolean providerChanged = providerPreferenceChanged() || openMeteoKeyChanged;
        boolean precipitationProviderChanged = precipitationProviderPreferenceChanged();
        boolean visualChanged = animationsPreferenceChanged()
                || showYesterdayPreferenceChanged()
                || radarThemePreferenceChanged();
        if (temperatureUnitChanged || displayUnitChanged || airQualityChanged || pollenChanged
                || severeAlertsChanged || weatherDetailsChanged || forecastPagesChanged
                || providerChanged || precipitationProviderChanged || apiKeyChanged
                || openWeatherKeyChanged || visualChanged || settingsReset) {
            String action = apiKeyChanged ? ACTION_API_KEY_CHANGED
                    : openWeatherKeyChanged ? ACTION_OPEN_WEATHER_KEY_CHANGED
                    : openMeteoKeyChanged ? ACTION_OPEN_METEO_KEY_CHANGED
                    : ACTION_PREFERENCES_CHANGED;
            Intent result = createResult(action);
            if (settingsReset) result.putExtra("extra_settings_reset", true);
            setResult(RESULT_OK, result);
        }
        finishAfterTransition();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Platform predictive-back bridge isolated from API 28-32 class verification. */
    @androidx.annotation.RequiresApi(33)
    private static final class Api33BackNavigation {
        static void register(Activity activity, Runnable callback) {
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback::run);
        }
    }
}
