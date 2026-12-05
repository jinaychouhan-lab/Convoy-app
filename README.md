# CONVOY. for Android + Android Auto

The phone app is the full CONVOY web app. Android Auto gets its own driver-safe screens:

| Car screen | What it does |
|---|---|
| **Map** | Every friend as a coloured pin, with distance, ahead or behind, and speed. The destination sits on top. |
| **Friend** | Distance, speed, distance to the destination, battery. **Navigate** opens your navigation app on the car screen; **Ping** buzzes them. |
| **Talk** | Records a walkie message on the phone mic, then sends it with **Send** (or by itself after 20 s). |
| **Signal** | Pit stop, Fuel, Slow down, Wait for us, Food, Lost you, Checkpost, SOS. |

Incoming voice messages and spoken alerts play through the car speakers and lower the music while they play. Alerts also pop up on the car screen.

## Build the APK (GitHub builds it for free, no computer needed)
1. On github.com, create a new **public** repository, e.g. `convoy-app`.
2. Choose **Add file → Upload files** and upload `convoy-android.zip`. Commit.
3. Choose **Add file → Create new file**, name it `.github/workflows/build.yml`, paste in the contents of `build.yml`, and commit.
4. Open the **Actions** tab. The build takes about 5 minutes.
5. When it finishes, open **Releases** and download **CONVOY.apk** on your phone, then install it.

Every new commit builds a new version that installs over the old one, because the signing key is fixed.

## Show it on Android Auto
Android Auto hides apps that weren't installed from the Play Store. Turn the check off:
1. Phone **Settings → Apps → Android Auto → Additional settings in the app**.
2. Tap **Version** about 10 times and allow developer settings.
3. **⋮ menu → Developer settings → Unknown sources** → on.
4. Reconnect to the car. **CONVOY.** appears in the app launcher.

If it still doesn't appear, newer Android Auto versions may block sideloaded apps of this kind. You can either:
- **Use the Play Store's free internal testing track** ($25 one-time developer fee). Android Auto treats these installs as Play Store installs. This is the reliable route.
- **Use the free UnknownAuto tool**, which installs an APK so Android Auto treats it as a Play Store install.

## Use it
1. Open CONVOY. on the phone, allow location and microphone, and start or join a trip. A notification shows the trip is live.
2. Plug into the car or connect wirelessly, then open **CONVOY.** on the car screen.
3. Keep the trip running on the phone; pressing back is fine. Closing it fully from Recent apps ends the car connection.

It starts in **demo mode**: three simulated friends drive the ECR, so you can test in the car today. To go live with real friends, add your Firebase config to `app/src/main/assets/www/index.html` (see the web app's README).

## Files
- `app/src/main/assets/www/index.html` is the phone app (the same CONVOY web app).
- `car/Screens.kt` contains the Android Auto screens.
- `ConvoyService.kt` keeps GPS running in the background.
- `Audio.kt` handles car audio and walkie recording.
