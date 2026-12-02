# PAX TV Hospitality (Dish TV Edition)

**PAX TV Hospitality** is an Android TV Hospitality Launcher & Kiosk application built with **Flutter** and **Native Android (Kotlin)**. Designed specifically for hotel rooms using Dish TV (`com.nes.hometv.dish`) and Android TV set-top boxes, it transforms standard TVs into a locked-down, customizable, remotely managed hospitality experience.

- **App Name:** PAX TV Hospitality
- **Application ID:** `com.paxtv.hospitality.dishtv`
- **Version:** `1.0.4+63`
- **Backend Base URL:** `https://app.paxtvlauncher.com`

---

## Key Features

- **Zero-Touch Automated Setup (Localhost ADB):** Once **USB Debugging** is enabled on the TV, the app uses `dadb` over `127.0.0.1:5555` to silently enable its Accessibility Service, set itself as the Default Home Launcher, and grant `WRITE_SECURE_SETTINGS` without manual system popups.
- **Silent Device Renaming:** Automatically updates Android TV `device_name`, `bluetooth_name`, `net.hostname`, Wi-Fi Direct, and mDNS Cast/AirPlay discovery names according to the Room Number (e.g., `Hotel TV (Room 101)`) in the background.
- **Custom TV Remote Button Remapping:** Intercepts hardware remote keys via `TvButtonAccessibilityService` and `MainActivity` to route guests to in-app features instead of Android system menus:
  - **Settings** (`KEYCODE_SETTINGS` / `176` / `312`) → Opens the in-app **6-Digit Admin PIN Settings** screen.
  - **TV Guide / Live Channels** (`KEYCODE_GUIDE` / `172`) → Launches **Dish TV Live TV** directly.
  - **All Apps / App Switcher** (`KEYCODE_ALL_APPS` / `284`, `KEYCODE_APP_SWITCH` / `187`, `5103`) → Opens the in-app **Applications (OTT Apps)** grid.
  - **Home / TV** (`KEYCODE_HOME` / `3`, `KEYCODE_TV` / `170`) → Returns directly to the Hotel TV **Home Page** from any sub-menu, Settings, OTT app, or Dish TV.
- **Dish TV Auto-Pilot (`DishTvAccessibilityHelper`):** Automatically handles initial popups/OK prompts and navigates to the Live TV tab inside Dish TV while keeping channel tuning, volume, D-Pad, and numeric keys (`0–9`) working normally.
- **Dynamic WebView Template Engine:** Downloads versioned HTML/JS/CSS templates as ZIP archives, serves them locally via `LocalTemplateServer` (port `40441`), and caches all hotel media/images locally for instant offline rendering.
- **Hybrid Real-Time Sync:** Syncs hotel data, room details, and template updates via Firebase Cloud Messaging / Firestore and backend polling (`TvSyncManager`).
- **Smart Wi-Fi Login & Demo Mode:** Supports Room No + License Key pairing with automatic Wi-Fi reconnect submission, plus a restricted **Demo Mode** for sales/testing previews.
- **Inactivity Screensaver:** Built-in screensaver overlay after 40 minutes of inactivity (automatically paused during video, Cast, or Live TV playback).

---

## Project Architecture & Directory Structure

```text
├── android/app/src/main/kotlin/com/paxtv/hospitality/
│   ├── MainActivity.kt                  # FlutterEngine channels, hardware key interception, LockTask
│   ├── TvButtonAccessibilityService.kt  # OS-level remote key interception, YouTube/Cast exit, Launcher guard
│   ├── BootReceiver.kt                  # Auto-start on TV boot
│   ├── ExternalLaunchTracker.kt         # Tracks authorized external app/settings launches
│   ├── MyDeviceAdminReceiver.kt         # Device Owner / Kiosk policy receiver
│   └── helpers/
│       ├── SystemSettingsHelper.kt      # Local ADB setup, silent device rename, installed apps, network info
│       ├── DishTvAccessibilityHelper.kt # Localhost ADB (dadb) client & Dish TV launch/Auto-OK automation
│       ├── HdmiInputHelper.kt           # TV HDMI input detection & switching
│       ├── CastDiscoveryHelper.kt       # mDNS / Wi-Fi Direct Cast discovery
│       └── KioskPolicyHelper.kt         # DevicePolicyManager lock-task enforcement
│
└── lib/
    ├── main.dart                        # App entry point, Firebase & SharedPrefs initialization
    ├── core/
    │   ├── constants/                   # AppConstants, ApiConstants
    │   ├── services/
    │   │   ├── device/                  # DeviceInfoService, AccessibilityService wrappers
    │   │   ├── network/                 # ApiClient (Dio), NetworkInfo
    │   │   ├── storage/                 # SharedPrefs, TokenManager
    │   │   ├── sync/                    # TvSyncManager (real-time data & template updates)
    │   │   ├── template/                # TemplateManagerService (ZIP download/cache), LocalTemplateServer
    │   │   └── time/                    # TvTimeService
    │   └── widget/                      # Shared UI components (TvNetworkStatusHeader, LoadingWidget)
    └── features/
        ├── authentication/              # AppStartupDecider, TvLoginScreen, DeviceSetupPromptScreen
        └── dashboard/                   # TvWebviewScreen, WebViewBloc, TvJsBridgeService, FlutterBridgeHandler
```

---

## Code Setup (Developer Guide)

### 1. Prerequisites
Ensure the following tools are installed on your development machine:
- **Flutter SDK:** `^3.12.2` (Dart `^3.12.2`)
- **Java JDK:** Version `17`
- **Android SDK:** `compileSdk = 36`, `targetSdk = 36` (Android Platform Tools / `adb` in PATH)
- **Git**

### 2. Clone the Repository & Install Dependencies
```bash
git clone https://github.com/digilaravelproject/hotel-tv-for-dishtv.git
cd "Hotel_TV_App - Dish_Tv"
flutter pub get
```

### 3. Firebase & Signing Configuration
- **Firebase:** Ensure `android/app/google-services.json` is present and configured for package `com.paxtv.hospitality.dishtv`.
- **Release Signing (Optional for local debug):** Create `android/app/key.properties` if building a production signed APK:
  ```properties
  storePassword=your_store_password
  keyPassword=your_key_password
  keyAlias=your_key_alias
  storeFile=path/to/keystore.jks
  ```
  *(If `key.properties` is absent, release builds automatically fall back to the debug signing config.)*

### 4. API & App Configuration
Base URLs and storage keys are configured in:
- `lib/core/constants/app_constants.dart` (`baseUrl`, `screensaverInactivityDuration`, feature flags)
- `lib/core/constants/api_constents.dart` (TV login, pairing, template version, and demo endpoints)

### 5. Build & Run
```bash
# Check environment & code health
flutter doctor
flutter analyze

# Run in debug mode on a connected Android TV
flutter run

# Build Release APK
flutter build apk --release
```
The compiled APK will be generated at:
`build/app/outputs/flutter-apk/app-release.apk`

---

## TV Setup & How to Use

### Step 1: Install the App on Android TV
Connect to the TV via ADB (USB or Network ADB) and install the release APK:
```bash
adb connect <TV_IP_ADDRESS>:5555
adb install -r build/app/outputs/flutter-apk/app-release.apk
```

### Step 2: Login / Pair the TV
When the app launches for the first time, you will see the **PAX TV Login Screen**:
1. **Paid / Production Mode:**
   - Enter the **Room Number** and **License Key** from the PAX TV Admin Panel, then press **Confirm**.
   - *(Smart Wi-Fi Check)*: If the TV is disconnected from Wi-Fi, the app opens Wi-Fi Settings and automatically completes login as soon as Wi-Fi connects.
2. **Demo Mode:**
   - Select **Try Demo Mode** to preview the hospitality launcher without kiosk lockdown or USB Debugging requirements.

### Step 3: Enable USB Debugging (One-Time Setup for Paid Mode)
After login in Paid Mode, `AppStartupDecider` checks if **USB Debugging** is enabled:
1. If disabled, the **Device Setup Prompt** screen appears.
2. Open **Developer Options** from the prompt and toggle **USB Debugging** **ON** (accept the *"Allow USB debugging"* dialog on the TV screen with **"Always allow from this computer"**).
3. Return to the app — it automatically connects to `127.0.0.1:5555` via `dadb` and performs all remaining setup silently:
   - Enables `TvButtonAccessibilityService`
   - Sets PAX TV as the **Default Home Launcher**
   - Renames the TV device according to the Room Number
   - Downloads and caches the hotel's TV WebView template, then launches the Home Screen

### Step 4: Daily Guest & Admin Usage

#### TV Remote Button Behavior
| Remote Button | KeyCode(s) | Action in PAX TV |
| :--- | :--- | :--- |
| **Home / TV** | `3` (`KEYCODE_HOME`), `170` (`KEYCODE_TV`) | Closes any OTT app / YouTube / Cast / Dish TV / sub-menu and returns directly to the **Hotel TV Home Screen**. |
| **Back** | `4` (`KEYCODE_BACK`) | Navigates back inside WebView sub-menus; exits YouTube/Cast back to Hotel TV. |
| **Settings** | `176` (`KEYCODE_SETTINGS`), `312` | Blocked from opening Android System Settings; opens the in-app **Admin Settings PIN Screen**. |
| **TV Guide / Live** | `172` (`KEYCODE_GUIDE`) | Blocked from opening System Guide; directly launches **Dish TV Live TV**. |
| **All Apps / Switcher** | `284`, `187`, `5103` | Blocked from opening Android App Drawer / Recents; opens the in-app **Applications (OTT Apps)** screen (works even while inside Dish TV). |
| **Voice / Assistant / Search / Input / Color Keys** | `84`, `178`, `219`, `231`, `183–186`, etc. | Blocked at OS level in kiosk mode so guests cannot bypass the hospitality interface. |

#### Accessing Admin Settings
- Press the **Settings** button on the TV remote (or select **Settings** from the Home menu).
- Enter the **6-Digit Administrator PIN** (`YYMMDD` date-based or configured admin PIN) to access input selection (HDMI / IPTV), network diagnostics, or app refresh.

---

## Troubleshooting

- **Remote shortcuts (Settings / Apps / Guide) not triggering:**
  Verify the Accessibility Service is active via ADB:
  ```bash
  adb shell settings get secure enabled_accessibility_services
  ```
  It should include `com.paxtv.hospitality.dishtv/com.paxtv.hospitality.TvButtonAccessibilityService`.
- **Silent ADB setup or Device Rename not working:**
  Ensure **USB Debugging** is enabled in Developer Options and the TV has accepted the local ADB RSA key prompt.
- **Template fails to load or shows outdated data:**
  Ensure the TV has internet access on first boot so `TemplateManagerService` can download the ZIP and cache `data.json` + media assets. You can trigger a manual refresh from the in-app Admin Settings dashboard.
