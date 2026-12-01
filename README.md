# Zwerk Weather

<img src="docs/branding/zwerk-weather-logo.png" width="112" alt="Zwerk Weather logo">

A weather app for Android with animated skies, clear forecasts, rain graphs, and radar. Check the weather at a glance, explore the days ahead, or keep a forecast on your home screen.

**Android 9+ · Free · Open source · No ads · No account or app subscription required**

[Download the latest release](https://github.com/thibaup/zwerk-weather/releases/latest)

## Take a look

Overview, forecast, precipitation, and radar:

<p align="center">
  <img src="docs/screenshots/demo-overview.png" width="24%" alt="Demo City overview with current weather and hourly forecast">
  <img src="docs/screenshots/demo-forecast.png" width="24%" alt="Multi-day forecast with temperature curves and expandable days">
  <img src="docs/screenshots/demo-precipitation.png" width="24%" alt="Six-hour precipitation graph showing rain rates">
  <img src="docs/screenshots/demo-radar.png" width="24%" alt="Dark radar map showing real RainViewer observations over London">
</p>

Clear night skies, thunderstorms, snow, and opened forecast days with per-hour animated weather:

<p align="center">
  <img src="docs/screenshots/demo-clear.png" width="24%" alt="Clear night-sky overview with stars and a dark midnight background">
  <img src="docs/screenshots/demo-thunder.png" width="24%" alt="Nighttime thunderstorm overview with dark skies, stars, rain, and lightning">
  <img src="docs/screenshots/demo-snow.png" width="24%" alt="Snowy overview with falling snow">
  <img src="docs/screenshots/demo-day-snow.png" width="24%" alt="Opened multi-day forecast sheet with a snowy hour selected">
</p>

## Features

- **Overview & details:** Current conditions, an hourly strip, and cards for feels-like temperature, wind, humidity, UV, pressure, visibility, plus optional air quality and pollen (depending on your provider and location).
- **Multi-day forecast:** Switch between a line chart and a day list, tap any day to inspect its hourly sheet, and tap through individual hours. Today starts at the current hour (with earlier hours shown on Google Weather, and an optional *Show Yesterday* toggle in Settings).
- **Short-term rain:** 2-hour and 6-hour precipitation charts showing expected timing, amounts, and rain rates.
- **Radar:** Pan, zoom, and play recent RainViewer observations with adjustable speed and opacity. The map switches between light and dark automatically for day and night, or you can pick one manually.
- **Animated skies & tile effects:** Day and starry night backgrounds that react to clouds, fog, rain, snow, and thunderstorms, along with rain droplets and snow building up on cards and tiles. Settings includes FPS and render-detail options to tune performance and battery use.
- **Widgets:** Compact 2×1, 2×2 summary, full overview, multi-day forecast, and 6-hour rain widgets that adapt when resized. Configure each widget's city, text size, background, and layout in *Settings → Widgets*.
- **Weather sources:** Supports Open-Meteo (no API key needed for noncommercial use), Google Weather, and OpenWeather One Call 4.0, with support for saving multiple API keys per provider to switch automatically when a limit is hit.
- **Customization:** Adjust glass transparency, units, time format, card order, saved cities, and choose from over 20 languages. If something goes wrong, you can export a diagnostic log from Settings.

## Getting started

Download the APK from [Releases](https://github.com/thibaup/zwerk-weather/releases) and install it on an Android 9 or newer device. Choose a weather source, then search for a city or use your device location.

**Open-Meteo** works without an API key for noncommercial use. Choose it during setup or in Settings. It is also the default source for the short-term precipitation views.

**Google Weather** is the default source for general forecasts and uses your own Google Cloud API key. Provider charges may apply. Optional Google air-quality and pollen data need their respective APIs enabled.

**OpenWeather One Call 4.0** is available as an additional weather source using your own OpenWeather API key. You can save multiple API keys per provider so Zwerk Weather switches automatically when a usage limit is reached.

For setup help and build instructions, see the [configuration and development notes](docs/DEVELOPMENT.md).

## Supporting the project

The app and all its features are free. Donations aren't available yet. If people show interest in supporting the project, I may add an optional donation link later.

## Credits

Weather data: [Open-Meteo](https://open-meteo.com/), [Google Weather](https://developers.google.com/maps/documentation/weather), and [OpenWeather](https://openweathermap.org/). Radar observations: [RainViewer](https://www.rainviewer.com/). Map: [OpenStreetMap](https://www.openstreetmap.org/copyright).

Licensed under the [Apache License 2.0](LICENSE).
