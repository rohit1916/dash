# Dash 2: a Liquid Glass, CarPlay-style home screen for your car

Dash replaces your car screen's home screen with a CarPlay-inspired, Liquid Glass interface. It also links to your iPhone over Bluetooth for notifications, call answer/decline, music controls and battery, with **no iPhone app and no logins**.

See **AUDIT.md** for exactly what matches CarPlay and what can't.

## What's inside

- **Glass sidebar**: clock, iPhone battery, recent apps, notification bell, and the Dashboard ⇄ Apps button
- **Dashboard**: live dark map around the car with "Where to?", Home and Work; Now Playing; your latest notification
- **Widgets page**: big clock, weather, iPhone card with your latest notifications
- **App pages**: swipe through your real app icons, drawn full-bleed with a glass sheen. Long-press to pin to the sidebar or hide an app
- **Icon packs**: install any Nova/ADW icon pack from the Play Store (search "iOS icon pack") and pick it in **Dash Settings › App icons**
- **Premium icon set**: all of Dash's own buttons use Phosphor Icons (MIT licence)
- **Banners**: iPhone notifications slide in; incoming calls show Answer/Decline
- **Screens**: Now Playing (with iPhone volume), Notification Center, Dash Settings (wallpapers, iPhone link, hidden apps, places, updates)

---

## Install (easy way, no pen drive)

**One-time GitHub setup (about 2 minutes):**
1. Create a free account at github.com.
2. Create a new **public** repository named `dash`. Public lets the car screen download the app without signing in.
3. Upload everything from this folder (or ask Claude to push it for you).
4. GitHub builds the app automatically (about 5 min, under the **Actions** tab).

**On the car screen:**
1. Open the screen's web browser and go to
   `github.com/<your-username>/dash/releases/latest/download/Dash.apk`
2. Open the downloaded file and tap **Install**. Allow "unknown apps" for the browser if asked.
3. Press **Home** → choose **Dash** → **Always**.
4. Follow Dash's welcome screen and allow Location and Bluetooth.

**Updates after that:** every time new code goes to GitHub, Dash shows "Update ready". Go to **Dash Settings › Updates › Check**, tap once, and it installs over itself.

*(Fallback: download `Dash.apk` on a phone or laptop from the same link, copy it to a pen drive, and install it from the screen's File Manager.)*

## Connect your iPhone (one time)

1. Make sure the iPhone is already connected to the screen for calls and music, as today.
2. On the iPhone: **Settings › Bluetooth**. Under **Other Devices**, tap the name Dash shows in **Dash Settings › iPhone**, then **Pair**.
3. When the iPhone asks to share notifications, tap **Allow**.

If it isn't listed: install the free **LightBlue** app on the iPhone, tap the same name once, then pair. You only do this once; the iPhone reconnects by itself after that.

If Dash Settings says **"This screen can't link notifications"**, the screen's Bluetooth chip can't be used by apps. Everything else still works.

## Internet

Turn on the iPhone's **Personal Hotspot** and join it from the screen's Wi-Fi once. The screen reconnects automatically after that.

## Optional: music from apps on the screen

If you also use YouTube Music or Spotify installed **on the screen**: **Dash Settings › Music on this screen › Allow**. If the screen hides that page, run this once from a laptop with ADB:

```
adb shell cmd notification allow_listener com.hellorohit.dash/com.hellorohit.dash.MediaListenerService
```

## Project layout

```
app/src/main/java/com/hellorohit/dash/
  MainActivity.kt      the whole home screen: sidebar, pages, banners, screens
  Glass.kt             Liquid Glass renderer, glass icons, swipe pager, wallpapers
  PhoneLinkService.kt  iPhone link (ANCS notifications, AMS music, battery)
  PhoneHub.kt          shared iPhone state + app names/colours
  LocalMedia.kt        music playing on the screen itself
  Net.kt               live map tiles, weather, location
  Updater.kt           one-tap self updates from GitHub releases
  Ui.kt, Prefs.kt, AppRepo.kt
app/src/main/res/drawable-nodpi/   wallpapers (+ pre-blurred copies for the glass)
app/dash-signing.jks               fixed signing key so updates install over each other
.github/workflows/build.yml        builds Dash.apk and publishes the download link
```

Map tiles © OpenStreetMap contributors © CARTO. Weather by Open-Meteo.
