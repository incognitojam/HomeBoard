# HomeBoard

A launcher for Android TV and Google TV that puts your apps, cameras, alerts and Home Assistant on one calm screen. No banners to scroll past, no account to create.

Website: https://www.evofactory.com/homeboard/

## HomeBoard One modification for TV popups

Open **Settings → Home Assistant → Device → Popups over apps** and allow HomeBoard One to display over other apps. This keeps a local push connection open while you watch. Revoke the same permission to stop it. Anyone watching can see the message.

Use the notify action shown on the Device tab in place of the example below.

```yaml
action: notify.mobile_app_example_tv
data:
  title: Timer
  message: Two minutes remaining
  data:
    notification_icon: mdi:timer-outline
    tag: example_timer
```

Popups appear silently for six seconds over other apps, Channels, fullscreen live playback and Ambient Mode. Returning to the dashboard dismisses them. Messages received there stay silent and never pop up later. Reuse the tag to update a message or send `message: clear_notification` with the same tag to clear it. Passive messages and Home Assistant's general persistent notifications don't pop up. Delivery requires a live connection.

## Channels

Select **Channels** in the HomeBoard tiles and press OK. This becomes your home screen, even after a restart. To switch back, press OK on **HomeBoard** on the first page. Arrange or hide apps in HomeBoard and Channels follows the same order.

Use the arrows to move, crossing a side edge to turn the page. Press OK for a preview and OK again to start. In a preview, Left selects **Menu**. Moving past either button browses other previews. Back returns to the grid. Press Down past the last row to reach the round buttons. The left button opens the TV’s **Settings** directly, replacing its tile in Channels. The envelope on the right opens the **Message Board**.

The board shows the notices and summary from your Home Assistant dashboard, plus anyone recently seen on the way and their estimated arrival. The envelope glows for new messages or changed wording. Changing numbers alone, such as a countdown, won’t light it up. Opening the board clears the glow. Use Up and Down to scroll. Press Back or Home to return, or press Right and OK to select **Channels**.

For the **HOME Menu**, enable **HomeBoard One Helper** in the TV’s Accessibility settings. If HomeBoard is already your default home app, leave both Home button options in HomeBoard settings off. Tap Home over an app or live stream. Press OK to **Return to Channels**, or choose **Keep watching**, press Back or tap Home again to dismiss the menu. The Helper asks playback to pause while the menu is open. Some apps keep playing. With the Helper off, Home goes straight to your default home screen.

After five minutes the menu, Message Board and forecast dim. Press an arrow, OK or Back once to wake them. While they have focus, Channels defers the screensaver until the TV’s standby timeout or 30 idle minutes, whichever comes first.

**Forecast Channel** uses HomeBoard’s Home Assistant weather, or London if none is set up. Press Right for **Home city**, choose a city and press OK. Up from the first row lets you switch back to **Home Assistant**. Use Up and Down to browse forecasts, Left for hourly readings and OK for the globe. On the globe, move with the arrows, press OK for city details and Right to save that city. Back closes details and opens globe controls.

City forecasts and the globe request the same public city centres for everyone. Your choice stays on the TV. [Open-Meteo](https://open-meteo.com/) readings are cached for an hour, rounded and mapped to weather symbols under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The free service is for [non-commercial use](https://open-meteo.com/en/terms). See [map credits](app/src/main/assets/globe_sources.txt) and [station logos](app/src/main/assets/channel_logos.txt).

Channels is silent by default. For a private build, put your own recordings in `app/localChannels/raw/` before building. Git ignores this folder. Keep the resulting APK private. Building with `-PpublicRelease` excludes the folder.

| Screen | Looping music | Short effects |
| --- | --- | --- |
| Menu | `menu_music.ogg` | `menu_focus.wav`, `menu_page.wav`, `menu_open.wav`, `menu_back.wav` (Back and direct returns), `menu_start.wav`, `menu_decide.wav` |
| HOME Menu | — | `home_menu_open.wav`, `menu_focus.wav`, `home_menu_close.wav`, `home_goto_menu.wav`, then `menu_start.wav` on arrival |
| Forecast | `forecast_music.ogg`, `forecast_night.ogg` | `forecast_banner.wav`, `forecast_open.wav`, `forecast_page.wav`, `forecast_back.wav`, `forecast_focus.wav`, `forecast_button.wav` |
| Globe | `forecast_globe_day.ogg`, `forecast_globe_night.ogg` | Shares forecast effects |

For an opening sound, use `ident_` followed by `nhk`, `rt`, `sky`, `gb`, `euronews`, `iplayer`, `netflix`, `youtube`, `itvx`, `four`, `spotify`, `jellyfin`, `plex`, `disney` or `prime` and a `.wav` extension. For a full video preview with its own audio, use `banner_iplayer.mp4` or `banner_itvx.mp4` (H.264 and AAC).

## HomeBoard One live channels

In the combined dashboard view, set `"homeboard": {"layout": "combined", "live_channel": ["nhk_world", "rt"]}` to show both live tiles. For one channel, use a single name such as `"live_channel": "nhk_world"`. HomeBoard One ignores unknown names and duplicates. It also knows `sky_news`, `gb_news` and `euronews`.

A tile that already opens a channel another way, such as a script that starts it in YouTube, can play the channel's own stream instead: add `homeboard_live: sky_news` to the tile card. Its action still runs if the stream doesn't start within 15 seconds or stops for good.

Links such as `homeboard://live/nhk_world` open a channel in the same fullscreen player. To start a channel with Home Assistant's Android TV Remote integration:

```yaml
action: remote.turn_on
target:
  entity_id: remote.example_tv
data:
  activity: homeboard://live/nhk_world
```

## HomeBoard One energy view

In the combined dashboard view, add `"energy_entity": "sensor.example_electricity_week"` and `"gas_entity": "sensor.example_gas_week"`, or either, to `homeboard`. Pressing OK on the energy card then opens a day's half-hourly costs, with Left and Right to change the day, and Up and Down to change between electricity and gas. While neither sensor has days, the card doesn't open.

Each sensor lists up to seven full days in its `homeboard_days` attribute, with money in pounds:

```json
[{"date": "2030-01-02", "kwh": 9.6, "cost": 2.9, "standing_charge": 0.5, "half_hours": [0.05, 0.04],
  "unit_rate": 0.25, "base_load_w": 200, "base_load_cost": 1.2}]
```

`cost` includes the standing charge and `half_hours` doesn't. `half_hours` starts at midnight and needs the whole day: 48 values, or 46 or 50 when the clocks change. The last three are optional: the price of a kWh, and the base load, the average power in the day's quietest half hours, in watts with what it costs over a whole day. The chart marks the base load when it has all three.

## HomeBoard One map of who's on the way

In the combined dashboard view, add `"way_entity": "sensor.example_on_the_way"` and a `way_map` to `homeboard`. While the sensor lists anyone, a map of where they are takes the place of the energy and summary cards.

The sensor's `travellers` attribute has an entry for each person, and is empty when nobody is coming:

```json
[{"name": "Alex", "with": ["Car"], "stage": "route", "route": "M99", "text": "Alex is heading this way",
  "eta": 1893456000, "eta_to": "home", "seen": 1893455190, "latitude": 50.0, "longitude": -1.0,
  "route_ahead": [[50.0, -1.0], [50.01, -1.02]]}]
```

`stage` is `route` or `near`, `route` is a road number or `train`, and `eta_to` is `home` or the name of a station. `eta` and `seen` are Unix seconds. `eta`, `eta_to` and `route` can be null. The card shows `text` as it is, and leaves out anyone not seen for 15 minutes.

The map is a flat drawing with its shapes as SVG paths, so the TV doesn't download any map tiles:

```json
{"version": 1, "width": 1000, "height": 600, "lon0": -1.5, "lat0": 50.3, "x_per_degree_lon": 1800, "y_per_degree_lat": 3100,
 "land": "M100 0L1000 0L1000 600L100 600Z", "water": "", "rail": "M1000 500L130 205",
 "roads": {"motorway": "M1000 400L300 345", "trunk": "", "primary": "", "secondary": ""},
 "home": [150, 262], "station": [130, 205], "labels": [{"text": "M99", "x": 650, "y": 372, "kind": "road"}, {"text": "J3", "x": 575, "y": 378, "kind": "junction"}],
 "attribution": "© OpenStreetMap contributors"}
```

`lon0` and `lat0` are its top left corner. `station` is optional. A label's `kind` is `place`, `junction`, or `road` for a road's number, shown as a sign. Labels with the same text show once, at the first one with room, so list a road's number at a few points along it.

## HomeBoard One art screensaver

Landscape paintings and Japanese prints from the [Cleveland Museum of Art's open access collection](https://www.clevelandart.org/open-access), with a clock. With the combined dashboard view, it also shows the weather, the view's notices, the heating button while its sensor sets `homeboard_icon_color`, and the summary tile. Any button ends it.

The first time it runs, it downloads its pictures one by one from the museum and keeps them on the TV. Google TV's settings can't choose another app's screensaver, so choose it with adb:

```sh
adb shell settings put secure screensaver_components io.github.incognitojam.homeboard/com.evofactory.homeboard.ArtScreensaver
```

To go back to Google's, use `com.google.android.apps.tv.dreamx/.service.Backdrop` instead.

## HomeBoard One settings menu

The menu lists Cameras and Frigate once they're set up, which importing a settings file or a transfer from another TV does.

## Features

- **Cameras:** RTSP cameras in H.264 or H.265, with an optional substream for the grid. It plays as many live as your TV can decode, and shows the rest as their last picture.
- **Home Assistant:** pick sensors, scenes and scripts and put them in your order, with the weather and its forecast. The Assistant tab shows them all, in a card per room, or one of your Home Assistant dashboards, and up to three scenes or scripts of your choice are also buttons in the top bar.
- **Frigate alerts:** the last seven days of alerts, with clips that play full screen.
- **Continue Watching:** what you started in the last two weeks comes first. Apps decide what they share with the TV, so this varies from one app, and one TV, to the next.
- **App row:** move tiles, hide them, see app info or uninstall.
- **Home button helper:** optionally makes the Home button bring you to HomeBoard.
- **TV to TV:** send your settings to another TV on your network, or type its address to reach one on another network.
- **Diagnostics:** a built-in ping tool, network status, and debug logs with logins and tokens stripped out.

Cameras, Home Assistant and Frigate are all optional. Without them, HomeBoard is the most minimalistic launcher ever: your apps, and you need to scroll down to see Continue Watching.

## Privacy

There's no account, no analytics and no HomeBoard server. The app connects to the addresses you enter, to other TVs on your network when you transfer settings, to wherever your other apps keep the pictures of the shows in Continue Watching, to the Cleveland Museum of Art if you use the art screensaver, and to Open-Meteo for [Channels](#channels) city forecasts and the globe. Your Home Assistant password isn't stored: the TV keeps a login you can revoke from your Home Assistant profile.

## Requirements

An Android TV or Google TV on Android 9 or later. Tested on Sony BRAVIA TVs on Android 9 and Google TV 14. Please share your own experience.

## Install the APK

Download the `.apk` file from the [latest release](../../releases/latest), then install it in one of these two ways.

### With a computer

This needs [adb](https://developer.android.com/tools/releases/platform-tools) on your computer, with the TV and computer on the same network.

1. On the TV, open **Settings → Device Preferences → About** and press OK on **Build** seven times to turn on developer options. The menu names vary by TV.
2. In **Settings → Device Preferences → Developer options**, turn on **USB debugging**. On Google TV 14, you may need **Wireless debugging** instead, which shows the address and port to use.
3. Connect, using your TV's IP address. Accept the prompt on the TV if one appears:

   ```bash
   adb connect TV_IP_ADDRESS:5555
   ```

4. Install the APK:

   ```bash
   adb install -r HomeBoard.apk
   ```

Use the name of the file you downloaded in place of `HomeBoard.apk`.

### Without a computer

1. Copy the APK to the TV with a file manager app, or download it with a browser app.
2. When Android asks, allow that app to install unknown apps.
3. Open the APK and choose **Install**.

### Afterwards

HomeBoard appears in your TV's apps. To make the Home button open it, go to the cog → HomeBoard settings. Where Android allows it, choose **Make HomeBoard the default home app**. Most Android TV and Google TV sets don't allow it, because their own home screen always comes first; the option then says why. Otherwise, choose how HomeBoard should take over, and turn on **HomeBoard Helper** in your TV's Accessibility settings. The helper is optional, and if HomeBoard fails to start a few times in a row, it switches itself off.

To update, install a newer APK the same way. Your settings stay in place.

## Build from source

Open this folder in Android Studio, or build a debug APK from the command line, with `JAVA_HOME` set to the JDK that comes with Android Studio:

```bash
./gradlew assembleDebug
```

The APK is in `app/build/outputs/apk/debug/`. A build you sign yourself can't update one from the releases page, or the other way round: Android only accepts updates signed with the same key, so you'd need to uninstall first and set up HomeBoard again.

The release build looks for its signing key outside this repo, and comes out unsigned if it isn't there.

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

Copyright 2026 Evo Factory S.à r.l.
