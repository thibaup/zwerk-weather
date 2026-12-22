$ErrorActionPreference = 'Stop'
$projectDir = Split-Path -Parent $PSScriptRoot
$sourceDir = Join-Path $projectDir 'app/src/main/java/com/zwerk/weather'
$testDir = Join-Path ([System.IO.Path]::GetTempPath()) ('zwerk-forecast-tests-' + [guid]::NewGuid().ToString('N'))
try {
    New-Item -ItemType Directory -Path $testDir | Out-Null
    $jsonJar = Join-Path $testDir 'json.jar'
    $jsonUrl = 'https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar'
    Invoke-WebRequest -UseBasicParsing -Uri $jsonUrl -OutFile $jsonJar
    $expected = (Invoke-WebRequest -UseBasicParsing -Uri ($jsonUrl + '.sha1')).Content.Trim()
    if ((Get-FileHash -LiteralPath $jsonJar -Algorithm SHA1).Hash.ToLowerInvariant() -ne $expected) {
        throw 'JSON test dependency checksum mismatch.'
    }

    # Minimal Android I/O adapters, not mocks of the production cache/forecast logic.
    $stubs = @{
        'Address.java' = 'package android.location; public class Address { private String locality, subLocality, feature, admin, sub, country, code; private double lat,lon; public Address(java.util.Locale locale) {} public String getLocality(){return locality;} public void setLocality(String v){locality=v;} public String getSubLocality(){return subLocality;} public void setSubLocality(String v){subLocality=v;} public String getFeatureName(){return feature;} public void setFeatureName(String v){feature=v;} public String getAdminArea(){return admin;} public void setAdminArea(String v){admin=v;} public String getSubAdminArea(){return sub;} public void setSubAdminArea(String v){sub=v;} public String getCountryName(){return country;} public void setCountryName(String v){country=v;} public String getCountryCode(){return code;} public void setCountryCode(String v){code=v;} public double getLatitude(){return lat;} public void setLatitude(double v){lat=v;} public double getLongitude(){return lon;} public void setLongitude(double v){lon=v;} }'
        'Context.java' = 'package android.content; public class Context { public static final int MODE_PRIVATE=0; private final java.io.File filesDir, cacheDir; public Context(java.io.File dir) { this(dir, dir); } public Context(java.io.File filesDir, java.io.File cacheDir) { this.filesDir=filesDir; this.cacheDir=cacheDir; } public Context getApplicationContext() { return this; } public java.io.File getFilesDir() { return filesDir; } public java.io.File getCacheDir() { return cacheDir; } public String getString(int id) { return ""; } public SharedPreferences getSharedPreferences(String name,int mode) { return new SharedPreferences() { public String getString(String key,String fallback) { return fallback; } public long getLong(String key,long fallback) { return fallback; } public boolean getBoolean(String key,boolean fallback) { return fallback; } }; } }'
        'SharedPreferences.java' = 'package android.content; public interface SharedPreferences { String getString(String key,String fallback); long getLong(String key,long fallback); boolean getBoolean(String key,boolean fallback); default int getInt(String key,int fallback) { return fallback; } default Editor edit() { throw new UnsupportedOperationException(); } interface Editor { Editor putString(String key,String value); Editor putInt(String key,int value); default Editor putBoolean(String key,boolean value) { throw new UnsupportedOperationException(); } Editor putLong(String key,long value); Editor remove(String key); boolean commit(); void apply(); } }'
        'BuildConfig.java' = 'package com.zwerk.weather; public final class BuildConfig { public static final String VERSION_NAME="2.0.0"; }'
        'Os.java' = 'package android.system; public class Os { public static void rename(String a,String b) throws Exception { java.nio.file.Files.move(java.nio.file.Path.of(a),java.nio.file.Path.of(b),java.nio.file.StandardCopyOption.REPLACE_EXISTING); } }'
        'OpenMeteoConfig.java' = 'package com.zwerk.weather; final class OpenMeteoConfig { static final String GOOGLE="google", OPEN_METEO="open_meteo", OPEN_WEATHER="open_weather"; static boolean hasCustomerKey(android.content.Context c) { return false; } }'
        'WeatherActivityFoundation.java' = 'package com.zwerk.weather; final class WeatherActivityFoundation { static final String API_KEY_FILE="weather_api_key"; }'
        'ApiKeyStore.java' = 'package com.zwerk.weather; final class ApiKeyStore { private static final java.util.Map<String, String> MEM = new java.util.HashMap<>(); static String read(android.content.Context c, String f) { String key = c.getFilesDir().getAbsolutePath() + "/" + f; return MEM.getOrDefault(key, ""); } static void write(android.content.Context c, String f, String v) { String key = c.getFilesDir().getAbsolutePath() + "/" + f; MEM.put(key, v); } static void delete(android.content.Context c, String f) { String key = c.getFilesDir().getAbsolutePath() + "/" + f; MEM.remove(key); } }'
        'UiTranslations.java' = 'package com.zwerk.weather; final class UiTranslations { static String text(android.content.Context c, String text) { return text; } }'
        'AtomicFile.java' = 'package android.util; import java.io.*; public class AtomicFile { private final File f; public AtomicFile(File file) { f=file; } public byte[] readFully() throws IOException { return java.nio.file.Files.readAllBytes(f.toPath()); } public FileOutputStream startWrite() throws IOException { return new FileOutputStream(f); } public void finishWrite(FileOutputStream s) throws IOException { s.close(); } public void failWrite(FileOutputStream s) { try { s.close(); } catch(IOException ignored) {} } }'
        'WeatherApiActivity.java' = 'package com.zwerk.weather; final class WeatherApiActivity { static final int MAX_OPTIONAL_JSON_RESPONSE_BYTES = 1048576; static String readUtf8Strict(java.io.InputStream input,int limit) { throw new UnsupportedOperationException(); } static String sanitizeServiceMessage(String v) { return v == null ? "" : v; } static String readUtf8Bounded(java.io.InputStream in,int max) throws java.io.IOException { return in == null ? "" : new String(in.readNBytes(max), java.nio.charset.StandardCharsets.UTF_8); } static String optionalFailureReason(String body,int code) { return body; } static final class ErrorInfo { String status; ErrorInfo(String s) { status=s; } } static ErrorInfo parseSafeServiceError(String body) { return new ErrorInfo(body); } }'
        'WeatherWidgetProvider.java' = 'package com.zwerk.weather; final class WeatherWidgetProvider { static final String KEY_HOURLY_JSON="hourly_json", KEY_DAILY_JSON="daily_json", KEY_ZONE="zone", KEY_UPDATED_EPOCH_MS="updated_epoch_ms", KEY_OPEN_METEO="open_meteo"; }'
        'DateFormat.java' = 'package android.text.format; public final class DateFormat { public static boolean is24HourFormat(android.content.Context context) { return true; } }'
        'WeatherPreferences.java' = 'package com.zwerk.weather; final class WeatherPreferences { static final String PREFS_NAME="weather_ui_settings"; }'
        'R.java' = 'package com.zwerk.weather; final class R { static final class string { static final int settings_hour_format_12=1, settings_hour_format_24=2, language_system_default=3; } }'
        'DiagnosticLog.java' = 'package com.zwerk.weather; final class DiagnosticLog { enum Area { WEATHER, OPEN_METEO, OPEN_WEATHER, PRECIPITATION, OPTIONAL } enum Event { CACHE_FALLBACK, REQUEST_LIMIT } static void event(Area area,Event event) {} static void http(Area area,int status,long millis) {} static void error(Area area,Throwable failure) {} }'
        'RainAlertManager.java' = 'package com.zwerk.weather; final class RainAlertManager { static void applyAndroidApiKeyRestrictionHeaders(android.content.Context c, java.net.HttpURLConnection h) {} }'
        'SystemClock.java' = 'package android.os; public final class SystemClock { public static long elapsedRealtime() { return System.nanoTime() / 1000000L; } }'
        'OpenMeteoRequestBudgetManager.java' = 'package com.zwerk.weather; final class OpenMeteoRequestBudgetManager { enum Category { FORECAST, PRECIPITATION, AIR_QUALITY, POLLEN } static final class Decision { boolean allowed; String message; } static boolean hasCapacityForKey(android.content.Context c, String k) { return true; } static Decision tryAcquire(android.content.Context context,Category category) { throw new UnsupportedOperationException("Offline adapter tests cannot make HTTP requests"); } static Decision tryAcquireForKey(android.content.Context context,Category category,String k) { throw new UnsupportedOperationException("Offline adapter tests cannot make HTTP requests"); } }'
    }
    foreach ($entry in $stubs.GetEnumerator()) {
        [System.IO.File]::WriteAllText((Join-Path $testDir $entry.Key), $entry.Value)
    }
    $sources = @('CacheKeys.java','ForecastClock.java','ForecastDiskCache.java','HourlyCoverageQueue.java','SavedForecast.java','WeatherWidgetTimeline.java','WeatherTimeFormat.java','PrecipitationWidgetData.java','CombinedForecastData.java','PrecipitationForecast.java','ApiKeyPool.java','GoogleWeatherQuota.java','BackgroundWeatherRequest.java','ApiRequestBudgetManager.java','OpenWeatherRequestBudgetManager.java','RadarPlaybackClock.java','PrecipitationWindow.java','PrecipitationModelPolicy.java','CitySearchClient.java','LocationNaming.java','OfflinePlaceNames.java','RadarMapTransform.java','WeatherModels.java','BlurKernel.java','SkyMotionMath.java','SkyCloudTexture.java','GooglePollenParser.java','TileWeatherPhysics.java','EnvironmentMetrics.java','OpenMeteoForecastClient.java','OpenWeatherClient.java',
        'ForecastScope.java','SevereAlertCache.java','OpenWeatherPrecipitation.java','WeatherAlerts.java','OpenMeteoEnvironmentClient.java','LayerBlurPlan.java') |
        ForEach-Object { Join-Path $sourceDir $_ }
    $sources += Get-ChildItem -LiteralPath $testDir -Filter '*.java' | Select-Object -ExpandProperty FullName
    $sources += Join-Path $PSScriptRoot 'ForecastOfflineWidgetTest.java'
    $sources += Join-Path $sourceDir 'WidgetRefreshPolicy.java'
    $sources += Join-Path $PSScriptRoot 'PrecipitationWidgetDataTest.java'
    $sources += Join-Path $PSScriptRoot 'CombinedForecastWidgetDataTest.java'
    $sources += Join-Path $PSScriptRoot 'WidgetRefreshPolicyTest.java'
    $sources += Join-Path $PSScriptRoot 'PrecipitationForecastTest.java'
    $sources += Join-Path $PSScriptRoot 'PrecipitationCoverageTest.java'
    $sources += Join-Path $PSScriptRoot 'GoogleWeatherQuotaTest.java'
    $sources += Join-Path $PSScriptRoot 'CityRadarTest.java'
    $sources += Join-Path $PSScriptRoot 'SceneAnimationTest.java'
    $sources += Join-Path $PSScriptRoot 'ForecastCachingTest.java'
    $sources += Join-Path $PSScriptRoot 'BlurKernelTest.java'
    $sources += Join-Path $PSScriptRoot 'OpenWeatherAndMultiKeyTest.java'
    $regressions = @('GoogleWeatherSkuTest', 'OpenWeatherPrecipitationTest', 'WeatherAlertsTest', 'OpenMeteoKeyRotationTest', 'ForecastScopeRegressionTest', 'LayerBlurPlanTest')
    foreach ($test in $regressions) { $sources += Join-Path $PSScriptRoot "$test.java" }
    & javac --release 17 -encoding UTF-8 -cp $jsonJar -d $testDir $sources
    if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.ForecastOfflineWidgetTest
    if ($LASTEXITCODE -ne 0) { throw 'Forecast tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.PrecipitationWidgetDataTest
    if ($LASTEXITCODE -ne 0) { throw 'Six-hour widget tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.WidgetRefreshPolicyTest
    if ($LASTEXITCODE -ne 0) { throw 'Widget refresh policy tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.PrecipitationForecastTest
    if ($LASTEXITCODE -ne 0) { throw 'Precipitation tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.PrecipitationCoverageTest
    if ($LASTEXITCODE -ne 0) { throw 'Precipitation coverage tests failed.' }

    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.CityRadarTest
    if ($LASTEXITCODE -ne 0) { throw 'City/radar tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.SceneAnimationTest
    if ($LASTEXITCODE -ne 0) { throw 'Scene animation tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.ForecastCachingTest
    if ($LASTEXITCODE -ne 0) { throw 'Expanded forecast cache tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.BlurKernelTest
    if ($LASTEXITCODE -ne 0) { throw 'Backdrop blur tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.CombinedForecastWidgetDataTest
    if ($LASTEXITCODE -ne 0) { throw 'Combined forecast widget tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.GoogleWeatherQuotaTest
    if ($LASTEXITCODE -ne 0) { throw 'Google Weather quota tests failed.' }
    & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) com.zwerk.weather.OpenWeatherAndMultiKeyTest
    if ($LASTEXITCODE -ne 0) { throw 'OpenWeather 4.0 and multi-key tests failed.' }
    foreach ($test in $regressions) {
        & java -cp ($testDir + [System.IO.Path]::PathSeparator + $jsonJar) "com.zwerk.weather.$test" $testDir
        if ($LASTEXITCODE -ne 0) { throw "$test failed." }
    }
} finally {
    $resolvedTemp = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
    $resolvedTest = [System.IO.Path]::GetFullPath($testDir)
    if (-not $resolvedTest.StartsWith((Join-Path $resolvedTemp 'zwerk-forecast-tests-'), [System.StringComparison]::OrdinalIgnoreCase)) {
        throw 'Unexpected test directory path.'
    }
    if (Test-Path -LiteralPath $resolvedTest) {
        Remove-Item -LiteralPath $resolvedTest -Recurse -Force -ErrorAction SilentlyContinue
    }
}
