# Manas Launcher

## Build the APK
Android Studio: open this folder, then Build > Build APK(s).
Or GitHub: push this folder (including .github) to a repository, open Actions,
and download the ManasLauncher-apk artifact.

## Install on the box
Copy the APK to a USB drive and open it with a file manager (allow unknown sources),
or run: adb connect <box-ip> && adb install app-debug.apk

Then press Home and pick "Manas Launcher" > Always.
If the box never asks, look in Settings > Apps > Default apps > Home app.
Some Android TV / Google TV firmware blocks replacing the home screen;
the launcher still opens as a normal app there.

## Controls
OK: open app. Hold OK: favourite, hide, app info. Personalize: name, theme, unhide.

## Widgets
Weather card: press OK to set your city. Weather and AQI come from Open-Meteo (US AQI scale,
modelled values, so they can differ from India's CPCB station readings).
Network card: live download speed. For daily Wi-Fi usage, press OK and allow usage access.
If your box has no such screen, run:
adb shell appops set com.manas.launcher GET_USAGE_STATS allow

## Shows
Pick genres under Personalize > My show genres. Opening, saving or rejecting a show
adjusts later picks. Everything is stored on the box. Show data: TVmaze.com (CC BY-SA).
