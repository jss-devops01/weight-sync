# Weight sync

An Android app that reads one person's weight and body fat from a Homey Pro over the home network and writes them to
Health Connect. Samsung Health can then import them. On the phone the app is called **Weight bridge**.

```
Scale -> ESPHome -> Homey -> (Wi-Fi, HTTPS) -> this app -> Health Connect -> Samsung Health
```

> **Not proven yet:** whether Samsung Health imports the weight. Test this first, see [First test](#first-test).

## Requirements

- Android 14 or later, with Samsung Health connected to Health Connect.
- A Homey Pro on the same network, with a fixed IP address. If the phone is on another VLAN, allow it to reach Homey on
  TCP port 443.
- A scale in Homey with one capability per person, named `measure_weight.weight_<person>`.
- One Homey API key per phone, from the Homey Web App under **Settings > API Keys**, allowed only to read devices.

## Build

Needs JDK 17 or later and the Android SDK (platform 37). Android Studio provides both.

1. Copy `local.properties.example` to `local.properties` and edit it. `weightsync.people` limits who can be chosen, and
   holds the weight ranges shown on the setup screen. `weightsync.homeyAddress` fills in Homey's address.
2. Build and install:

   ```
   gradlew.bat :app:installDebug
   ```

| Task | Command |
| --- | --- |
| Unit tests | `gradlew :app:testDebugUnitTest` |
| Lint | `gradlew :app:lintDebug` |
| Signed release APK | `gradlew :app:assembleRelease` |

The tests also render the screens to `app/build/screens`.

### Release signing

Create a keystore once, and back it up. Android only installs an update that is signed with the same key.

```
keytool -genkeypair -v -keystore release.jks -alias weightsync -keyalg RSA -keysize 4096 -validity 10000
```

Then create `keystore.properties` next to `local.properties`. Git ignores both files and the keystore.

```
storeFile=release.jks
storePassword=...
keyAlias=weightsync
keyPassword=...
```

Without this file, the release APK is unsigned and cannot be installed. A phone with the debug version needs it
uninstalled before the release version can be installed.

## First test

1. Set up the app, and on step 3 choose **Send it to Health Connect**.
2. Check that the weight is in Health Connect, then in Samsung Health. Samsung Health may only import when it is opened.
3. If it never appears in Samsung Health, stop here: the rest of the app has no purpose without this step.
4. Press **Undo last** and check whether Samsung Health removes its copy as well.
5. Step on the scale, then press **Sync now** twice. The weight must arrive once.

## How it works

| Part | Role |
| --- | --- |
| `homey/HomeyClient` | Reads the device from Homey's local API |
| `sync/SyncDecider` | Decides whether a reading is a new weigh-in |
| `sync/SyncEngine` | One sync, used by the worker and by **Sync now** |
| `sync/SyncWorker` | Runs a sync every 15 minutes at best, on unmetered Wi-Fi |
| `sync/ContactCheckWorker` | Warns after 7 days without contact, even without Wi-Fi |
| `sync/BodyFat` | Works out body fat, and when it belongs to the new weight |
| `health/HealthWriter` | Writes and deletes Health Connect records |
| `settings/SettingsStore` | Settings and sync state. The API key is encrypted with the Android Keystore |

- **HTTPS without DNS:** the app connects to `<ip-with-dashes>.homey.homeylocal.com`, for which Homey has a valid
  certificate. It works out the address from the name itself, so a router that blocks such names is not a problem.
  There is no fallback to plain HTTP, because that would send the key unencrypted.
- **Only a changed weight counts as new:** the scale's controller restarts every night and publishes old weights with a
  new time. Two weigh-ins in a row with exactly the same weight therefore count as one.
- **Only the latest weight is visible:** weigh-ins between two syncs are lost, except the last one.
- **No duplicates:** each record has an ID made of the device, the person and the time, so a retry never adds a second one.
  If Homey corrects a weight but keeps its time, a higher record version makes Health Connect replace the record.
- **Body fat is optional and follows the weight:** Homey has only the fat mass (`measure_weight.fat_mass_<person>`), so
  the app divides it by the weight. The scale's controller updates the fat mass up to a minute after the weight, so the
  app waits 2 minutes and usually sends body fat at the next sync. It is only as good as the formula in the scale's
  ESPHome configuration. To send weight only, refuse the body fat permission.
- **Logs** contain outcomes, never the key or a weight. To read them: `adb logcat -s WeightSync`.

## Licence of the font

The app contains Instrument Sans, under the [SIL Open Font License](licenses/InstrumentSans-OFL.txt).
