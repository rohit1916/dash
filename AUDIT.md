# CarPlay vs Dash: what can be replicated on the Nippon screen

The audit compares CarPlay as of iOS 26 (Liquid Glass design, widgets, compact call view) with what an app on an Android head unit can do using an iPhone, with no Apple hardware chip.

## The hard limit

CarPlay works because the **iPhone itself runs the apps and streams their screens** to the car. The iPhone only does this after checking for Apple's authentication chip (MFi) in the car. No app can get around that check. So two things are **impossible without the ₹3–5k Carlinkit dongle**:

- Showing iPhone apps (Apple Maps, WhatsApp's CarPlay screen, Siri's interface) on the car screen
- Siri driving the car screen

Everything else can be rebuilt using **Apple's own official Bluetooth services**, which every iPhone offers to paired accessories (smartwatches, bikes like the Ather 450X, car dashboards):

| Apple service | What it gives Dash |
|---|---|
| **ANCS** (Notification Center Service) | Every iPhone notification, plus Answer/Decline for calls |
| **AMS** (Media Service) | Song, artist and app for whatever is playing on the iPhone, plus play/pause/skip/volume |
| **Battery Service** | The iPhone's battery level |

None of these need an iPhone app or any login. They need **one Bluetooth pairing**.

## Feature by feature

| CarPlay feature | Dash | How |
|---|---|---|
| Liquid Glass look (translucent panels, glass icons) | ✅ Yes | Custom glass renderer: blurred wallpaper + tint + sheen + specular edge |
| Wallpapers | ✅ 3 included | Aurora, Sunset, Graphite |
| Sidebar with clock, status and recent apps | ✅ Yes | Includes iPhone battery % |
| Dashboard (map + media + info) | ✅ Yes | Live dark map around the car, Now Playing, latest notification |
| Widgets page (iOS 26) | ✅ Yes | Clock, weather, iPhone (battery + latest notifications) |
| App grid pages with swipe and dots | ✅ Yes | Hides apps you don't want |
| Replaces the home screen | ✅ Yes | Set as the Home app; unwanted apps hidden. **No root needed** |
| iPhone notifications on screen | ✅ Yes* | ANCS → glass banners + Notification Center |
| Compact incoming-call view, answer/decline | ✅ Yes* | ANCS call actions; audio goes over the screen's normal Bluetooth |
| Calls audio / dialling | ✅ Already works | The screen's own Bluetooth phone app (HFP) |
| iPhone music on screen with controls, no login | ✅ Yes* | AMS for info and controls; audio over Bluetooth A2DP |
| Album artwork for iPhone music | ⚠️ No | Apple's AMS doesn't send artwork, so Dash shows a colour tile |
| Music from apps on the screen itself | ✅ Optional | Works too, but needs logging in on the screen |
| Navigation | ⚠️ Partly | Google Maps runs **on the screen**. It works without signing in; signing in once syncs saved places |
| Home / Work one-tap navigation | ✅ Yes | Stored in Dash |
| Weather | ✅ Yes | Open-Meteo, no account needed |
| Messages: read | ✅ Yes* | Through notifications |
| Messages: reply, Tapbacks | ❌ No | Apple only allows Answer/Decline-style actions over ANCS |
| Siri | ❌ No | Locked to real CarPlay. Some head units trigger Siri from the steering-wheel voice button over Bluetooth |
| Apple Maps / iPhone app screens | ❌ No | Needs the MFi chip |
| Auto-connect when you start the car | ✅ Yes* | Bluetooth audio reconnects as now; iOS reconnects to ANCS accessories it knows |

\* Depends on the screen's Bluetooth chip (see the risk below).

## The one real risk: the head unit's Bluetooth

For notifications, calls and iPhone music, the screen's Bluetooth must let apps act as a **Bluetooth LE accessory** (Android "BLE advertising"). Many budget Chinese head units have a separate Bluetooth module that handles calls and music but **isn't exposed to Android apps**. Dash checks this on its own. **Dash Settings › iPhone** will say either "Not connected — tap … on your iPhone" (good) or "This screen can't link notifications" (hardware limit).

If the hardware can't do it, everything else (glass UI, map, widgets, Bluetooth calls/music through the screen's own apps) still works. A ₹600 USB Bluetooth LE dongle is a possible later fix.

Also: on screens running Android 11 or older, the iPhone may not list Dash in **Settings › Bluetooth**. Then you pair once with the free **LightBlue** app on the iPhone. After that the iPhone reconnects by itself.

## Logins: what you can skip

| Thing | Login needed? |
|---|---|
| Notifications, calls, iPhone music | **None.** Just the one Bluetooth pairing |
| Google Maps navigation | **None** (optional sign-in for saved places) |
| Map, weather | **None** |
| Internet | iPhone Personal Hotspot; the screen remembers it |
| YouTube / Spotify on the screen itself | Only if you want them on the screen. Otherwise just play them on the iPhone |

There's no workaround that shares your iPhone's app sign-ins with Android apps. Apple and Google don't allow it. Routing music and notifications through the iPhone avoids needing those logins at all.

## Rooting: not needed

Rooting a Nippon unit can brick it and void the warranty. It also wouldn't unlock CarPlay (the chip is still needed). Making Dash the Home app and hiding the stock apps gives the same "replace the whole home screen" result safely.
