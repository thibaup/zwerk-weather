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

- **Weather at a glance.** Current conditions, an hourly forecast, and useful details such as feels-like temperature, wind, humidity, UV, and visibility.
- **Explore the forecast.** Switch between line and list views, expand a day, and open individual hours for more detail. Today opens at the current hour. With Google Weather, earlier hours appear in Today. Enable Show Yesterday in Settings to see available hours from the previous day.
- **Plan around the rain.** See when rain is expected, plus precipitation amounts and rates over the next 2 or 6 hours.
- **Follow the radar.** Pan, zoom, and play recent radar observations. The map automatically switches between light during the day and dark at night, with manual Light and Dark options too.
- **Animated skies.** Day and night scenes change with the weather, including rain, snow, fog, and thunderstorms.
- **Home-screen widgets.** Pick a compact 2×1, a 2×2 weather summary, a full overview, or a six-hour precipitation chart. Widgets adapt when resized. Set each widget’s city, text size, and visible details under Settings → Widgets.
- **Make it yours.** Customize glass effects, transparency, units, time format, and card order. Save cities and choose from more than 20 languages.
- **Extra weather details.** Optional air quality and pollen information, depending on your provider and location.
- **Help troubleshoot issues.** Export a diagnostic report from Settings when something goes wrong.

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
