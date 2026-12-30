# SplitCast

Mirror your iPhone, iPad or Mac to a Fire TV **in a window beside your show**, instead of AirPlay taking over the whole screen.

The TV shows up under Screen Mirroring like an Apple TV does. The mirrored screen floats over whatever app is playing, as a side panel, half the screen, or a corner.

**Know before you start**

- Your show stays full size and the window covers part of it. Fire TV can't shrink another app.
- It needs a Fire TV that runs Fire OS (Android). Vega OS devices can't run it.
- It has been tested with a simulated iPhone and an emulated Android 14 TV, not yet with a real iPhone and Fire TV.
- Anyone on your Wi-Fi can mirror to the TV while the app is running. There is no PIN.

## Install

You need a computer on the same Wi-Fi, once.

1. **On the TV:** Settings > My Fire TV > About. Click the device name (or build) 7 times to turn on developer options. Go back, open **Developer options** and turn on **ADB debugging**. Note the TV's IP address under About > Network.
2. **On the computer:** install Google's [platform-tools](https://developer.android.com/tools/releases/platform-tools) (on a Mac with Homebrew: `brew install android-platform-tools`). Download [`SplitCast.apk`](release/SplitCast.apk).
3. **Run these**, with your TV's address. Accept the prompt that appears on the TV.

   ```sh
   adb connect 192.168.1.50
   adb install -r SplitCast.apk
   adb shell appops set com.splitcast.tv SYSTEM_ALERT_WINDOW allow
   adb shell pm grant com.splitcast.tv android.permission.DUMP
   ```

   The last line is only needed for "phone only" sound. It lets SplitCast read Android's system reports, which it uses to find what's making sound and mute it.

4. **Optional: move the window with the remote while watching.** First see whether any accessibility service is already on:

   ```sh
   adb shell settings get secure enabled_accessibility_services
   ```

   If that prints `null` or nothing:

   ```sh
   adb shell settings put secure enabled_accessibility_services com.splitcast.tv/com.splitcast.tv.RemoteKeyService
   adb shell settings put secure accessibility_enabled 1
   ```

   If it prints something, put that text and a `:` in front of `com.splitcast.tv/...`, or you will switch the other service off.

5. Open **SplitCast** on the TV once. It should show ticks for "Ready" and "Allowed to show over other apps". Turn ADB debugging back off when you're done.

## Use

1. Start your show on the TV.
2. On the iPhone: Control Center > **Screen Mirroring** > **SplitCast …**
3. To stop, choose Stop Mirroring on the phone.

With step 4 done, hold **Menu (☰)** for a second while mirroring:

| Button | Does |
| --- | --- |
| OK | next layout |
| Arrows | move |
| Rewind / Fast forward | smaller / bigger |
| Play/Pause | sound: TV only, TV and phone, or phone only |
| Back | done |

Without it, pick the position and sound in the SplitCast app before you start. **Show a test window** lets you try the layout without a phone.

### Sound

- **TV only** (the default): your show as normal, phone silent.
- **TV and phone**: both together.
- **Phone only**: your show keeps playing silently and you hear the phone. The show's sound comes back when you stop mirroring or lock the phone.

## If something's wrong

| Problem | Try |
| --- | --- |
| The TV isn't in the Screen Mirroring list | Same Wi-Fi (not a guest network)? Open SplitCast and check it says Ready. |
| Connects, but no window | The `appops` command in step 3. |
| Holding Menu stopped working, e.g. after an update | Run `adb shell settings put secure enabled_accessibility_services null`, then step 4 again. (If other services were listed there, include them when you set it again.) |
| Window is choppy | Picture quality: 720p. Then Video decoder: hardware. |
| Show stops or goes black when mirroring starts | Video decoder: software (the default). |
| No sound from the phone | It's off by default so it doesn't talk over your show. Change Sound while mirroring. |
| "Phone only" still plays the show | Run the `pm grant` command in step 3. If it still does, the show is probably sending Dolby sound straight to the speakers, which Android can't mute per app: set the TV's Dolby/digital sound output to PCM or stereo and restart the show. |
| A video app on the phone shows black | Netflix and similar block mirroring of protected video. |

Playing only audio to the TV from the AirPlay speaker list isn't supported, just screen mirroring.

## Build

Android SDK with NDK 27.2 and CMake 3.22.1, JDK 17 or later:

```sh
./gradlew testDebugUnitTest assembleRelease
tools/host-test.sh    # runs the receiver on this computer against a simulated iPhone
```

How it fits together:

- `app/src/main/cpp/third_party/` holds [UxPlay](https://github.com/FDH2/UxPlay) 1.73.2's protocol library (unmodified), libplist, and OpenSSL 3.5.5 prebuilt by `tools/build-openssl.sh`.
- `dns_sd_shim.c` and `splitcast_jni.cpp` connect that library to Android.
- `MirrorService` runs the receiver, `OverlayWindow` is the window, `WindowEditor` handles the remote, and `ShowMuter` silences other apps for "phone only".

The APK is signed with the building computer's debug key. An update built elsewhere needs the old app uninstalled first, and the permission steps repeated.

## License

GPL-3.0, because UxPlay is. Not affiliated with Apple or Amazon.
