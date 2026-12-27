# Q25 Toolbox

The all-in-one companion utility and tweak suite for the **Zinwa Q25** (MediaTek physical QWERTY smartphone). Built with Material You, it brings physical keyboard productivity, visual navigation, aspect ratio scaling, and system enhancements to **BenOS, ZinwaOS, and LineageOS 23**.

| Grid Recents | Masonry Recents |
| :---: | :---: |
| ![Grid Recents](docs/recents-grid.png) | ![Masonry Recents](docs/recents-masonry.png) |

---

## Quick Navigation

- [Requirements](#requirements)
  - [Work modes](#work-modes)
- [Installation & Updates](#installation--updates)
- [Features Overview](#features-overview)
  - [⌨️ Keyboard & Shortcuts](#️-keyboard--shortcuts)
  - [🎫 QR / Ticket Enlarger](#-qr--ticket-enlarger)
  - [📱 Screen, Aspect Ratio & Recents](#-screen-aspect-ratio--recents)
  - [⚡ System Enhancements](#-system-enhancements)
  - [🛡️ Privacy & Network](#️-privacy--network)
- [How to Map Keys (Key Mapper & Shortcuts)](#how-to-map-keys)
- [Backup & Restore](#backup--restore)
- [Technical Documentation](#technical-documentation)
- [Credits](#credits)

---

## Requirements

| Requirement | Purpose | Notes |
| :--- | :--- | :--- |
| **Root** *or* **Shizuku** | Privileged commands | See [Work modes](#work-modes). Root tested on KernelSU, KernelSU Next, APatch, and Magisk. |
| **Accessibility Service** | Key remapping, overlays, gestures | Enable in **Settings > Accessibility > Q25 Toolbox**. Prompted on first launch. |
| **Zygisk** *(Optional)* | Detach | Handled autonomously by the app when toggling features. |

*Supports Android 9 (API 28) through Android 16 (API 34+).*

### Work modes

No LSPosed module is needed in either mode. What needs root is labelled as such and greyed out in the rootless mode.

Choose one in **Settings > Work mode**:

| | Rootless | Root |
| :--- | :--- | :--- |
| Needs | [Shizuku](https://shizuku.rikka.app/) and the accessibility service | A root manager and the accessibility service |
| Offers | Keyboard, screen, Recents, gestures, schedules, Bluetooth / Location auto-off, airplane scheduler | Everything, including system hotfixes, AdBlock, telemetry block, Zygisk Detach, a fixed wireless ADB port and the PIN keys before the first unlock |
| After a reboot | Start Shizuku again. Modules that need it wait until then and say so | Nothing to do |

Some permissions are granted by the shell only once; the modules that need nothing else (Extra Dim, Location auto-off, QR brightness) then work even while Shizuku is stopped. The rootless mode has been tested on LineageOS 24 only.

---

## Installation & Updates

1. **Direct Download:** Download the latest release `.apk` from [GitHub Releases](https://github.com/nozerorma/q25toolbox/releases).
2. **In-App Updater:** Check and update anytime directly in **Settings > Updates** (installs by itself with root or Shizuku; otherwise Android asks for confirmation).
3. **Obtainium:** Fully compatible with [Obtainium](https://github.com/ImranR98/Obtainium) using the GitHub repo URL.

*All releases share the same signing key, allowing seamless in-place updates without losing settings.*

---

## Features Overview

### ⌨️ Keyboard & Shortcuts
- **Centralized Keyboard Shortcuts:** Map physical keys directly to any system action (Recents, Aspect Ratio, Rotation, Flashlight, Notifications, Extra Dim, QR Enlarger, and more).
- **Physical Keyboard PIN Unlock:** Unlock your lockscreen using your physical QWERTY keys like a numpad (`W E R` = 1 2 3, `S D F` = 4 5 6, `Z X C` = 7 8 9, `Q` = 0).
- **Lockscreen Enter Pad:** Pressing Enter or keypad Enter on the lockscreen automatically opens the PIN pad. Pocket-safe mode blocks accidental emergency dials.
- **Physical Keylayout Remapping:** Remap miswired or unused keys (Currency key, Right Shift, or Recents) to Right Ctrl.
- **Chat & Input Fixes:** Enter sends in messaging apps (Alt/Shift+Enter for newline); candidate strip shortcuts (Ctrl+W/E/R); dialpad digit shortcuts in phone calls.

---

### 🎫 QR / Ticket Enlarger
- **Instant Full-Screen Display:** Quickly enlarge QR codes, boarding passes, and barcodes (e.g., Renfe, train, transit tickets) visible on screen with a single key press or gesture. The enlarged code is an exact, module-by-module copy.
- **Scanner-Ready Brightness:** Automatically cranks screen brightness to maximum and bypasses Extra Dim for quick scanning at turnstiles.
- **Automatic Restoration:** Restores your previous brightness level and Extra Dim settings the moment you dismiss the overlay.

---

### 📱 Screen, Aspect Ratio & Recents
- **Per-App Display Scaling:** Override display resolution per app (720x720, 720x960, 720x1280, etc.) to adapt square screens to standard phone app layouts.
- **Resolution Hotkey:** Cycle between your favorite screen resolutions live with a hardware shortcut.
- **Forced Screen Rotation:** Force any app or system orientation to portrait, landscape, or auto-rotation.
- **Custom Recents Layouts:** Choose between *Slim List*, *Masonry*, and *Grid* multi-column multitasking layouts, all drawn by the app itself.
- **Edge Gestures:** Smooth, customizable swipe strips on the screen edges for Back, Home, Recents, and shortcuts — perfect for ROMs without native gesture navigation.

---

### ⚡ System Enhancements
- **Ticker Notifications:** Elegant scrolling notification text in the status bar instead of intrusive heads-up popups.
- **GMS Sensor Guard (LineageOS):** Stop Google Play services from hammering the accelerometer (50 Hz bursts) and ambient-light sensor in the background via a UID-level activity-recognition block, put back after each reboot. Includes toggles for background Wi-Fi/Bluetooth scanning and guidance for the manual Location Accuracy settings.
- **Advanced System Hotfixes:** 50 MP camera capture (LineageOS and ZinwaOS), Samsung A15 camera tuning, proximity sensor fix, touchscreen calibration, AlwaysStrong KeyMint (AlwaysStrong 1.0.4 to 1.0.6.1), Bluetooth audio on custom ROMs and hiding of Vector's dex2oat mounts.
- **Metamodule required on KernelSU:** the fixes that replace system files are installed as a normal root module and mounted by your metamodule. [BruhMount](https://github.com/nothingnesscore/BruhMount) or NoMount are recommended; OverlayFS and magic mount ones should work too.

---

### 🛡️ Privacy & Network
- **Systemless AdBlock:** Built-in hosts-based ad blocker with custom whitelists and blacklists.
- **Per-App Telemetry Block:** Turn off Firebase, Crashlytics, and Analytics tracking for chosen apps.
- **Zygisk Detach:** Detach specific apps from the Google Play Store to stop unwanted updates.
- **Battery Optimization:** Auto-turn off Bluetooth and Location after an idle period, with no background polling; persist Wireless ADB across boots (root).

---

## How to Map Keys

You can configure keyboard shortcuts in two easy ways:

### 1. Directly in Q25 Toolbox
Open **Keyboard > Keyboard Shortcuts**, pick an action (e.g. *QR Enlarger*), and assign a physical key.

### 2. Via Key Mapper (or third-party tools)
To map complex combinations, long presses, or double taps in [Key Mapper](https://github.com/keymapperorg/KeyMapper):
1. Create a new trigger in Key Mapper for your chosen key.
2. Add an action: **Send intent** -> **Broadcast**.
3. Set the fields:
   - **Action:** `com.kgr.q25toolbox.action.RUN`
   - **Package:** `com.kgr.q25toolbox`
   - **Component:** `com.kgr.q25toolbox/.service.RunActionReceiver`
   - **Extra string key:** `action`
   - **Extra string value:** One of:
     - `QR_ENLARGER` — QR / Barcode Enlarger
     - `RECENTS` — Recents overlay
     - `ASPECT_RATIO` — Cycle aspect ratios
     - `ROTATION` — Toggle rotation
     - `FLASHLIGHT` — Toggle torch
     - `NOTIFICATIONS` — Expand notification shade
     - `EXTRA_DIM` — Toggle extra dim

---

## Backup & Restore

Easily backup your configuration in **Settings > Backup & Restore**. Exports your settings to a portable JSON file that you can restore anytime or migrate to a fresh ROM install.

---

## Technical Documentation

For developers, kernel documentation, and deep low-level details:
- **[Technical Notes & Architecture](docs/TECHNICAL_NOTES.md)** covers:
  - LineageOS 23 kernel driver safety (`bbqX0kbd.ko`)
  - Binder IPC transactions & mount namespace isolation
  - Zygisk spoofer mechanics
  - Custom overlay window managers and event routing

---

## Credits & Thanks

- Based on and inspired by [Key2 Toolbox](https://github.com/kgr17/Key2Toolbox) by kgr17.
- Input helpers inspired by [smh786/q25-input-helper](https://github.com/smh786/q25-input-helper).
- 50 MP sensor driver, camera library edits and remosaic shim from [bellhopsw/q25-50mp](https://github.com/bellhopsw/q25-50mp) (GPL-2.0). Source and build recipe of the LineageOS 24 driver: [driver/](driver/).
- Display scaling presets inspired by [duc1607/q25-res-changer](https://github.com/duc1607/q25-res-changer).
- Ad blocking based on [gloeyisk/systemless-hosts](https://github.com/gloeyisk/systemless-hosts).
- Double-Tap to Wake research from [nozerorma/q25-double-tap-wake](https://github.com/nozerorma/q25-double-tap-wake).

History and version notes are available in [CHANGELOG.md](CHANGELOG.md).
