# Changelog

All notable changes to Q25 Toolbox are documented here. This app started as
a fork of [Key2 Toolbox](https://github.com/kgr17/Key2Toolbox) for the BlackBerry Key2 - entries
below [1.0-beta1] are inherited history from before the fork.

## [5.0.1] - 2026-12-27

The wizard was tested on one Q25 with LineageOS 24, in root mode.

### Changed

- **Touch calibration wizard**: 16 unevenly spaced targets tapped three times each in random order, instead of nine single taps. It uses the middle of each touch rather than where the finger lifts, and asks again after a slide, a long press or a clear miss. The new calibration is compared with the Q25 preset, the previous one and none, each on targets it was not fitted to, and is kept only if it wins by at least 1 px; otherwise the best of the others is offered. On two measured sessions of one Q25 smaller gains did not carry over from one session to the other. Part of the panel's error repeats every 104 px or so down the screen, and Android's calibration cannot correct that.

### Fixed

- Leaving the touch calibration wizard half-way (Home, a call, screen off) left the panel uncalibrated. The previous calibration is now restored.

## [5.0.0] - 2026-12-27

The rootless mode was tested on one Q25 with LineageOS 24 (Android 17). The root mode of this version has not been tested as a whole, and nothing on BenOS or ZinwaOS.

### Added

- **Rootless mode** (Settings > Work mode): the app works through [Shizuku](https://shizuku.rikka.app/) and its accessibility service, without root. Modules that change system files or other apps' data (Advanced settings, AdBlock, Telemetry, Zygisk Detach) are greyed out there and say that they need root. Shizuku has to be started again after each reboot; the app then puts back what the reboot undid, and a module that needs it says so while it is not running.
- Leaving root mode puts the app's boot scripts aside and coming back restores them. The system fixes stay as they are unless you ask to undo them.
- **Updates without root or Shizuku** go through Android's own installer, which asks for confirmation.
- The home screen shows the work mode and, without root, the state of Shizuku.
- **Battery use per app** (Advanced settings, root): Android's battery screen hides the list of apps because LineageOS ships a placeholder power profile for the Q25. This adds one with estimates from other phones with the same processor. The figures are therefore approximate.

### Changed

- What ordinary Android permissions allow no longer uses root or Shizuku. A few of those permissions can only be granted by the shell, which the app does once.
- **Key remap** uses Android's own key remapping (Android 14 and later): no mounted layout, effective at once. The mounted layout remains as a fallback.
- **Native bottom gesture**: where the system shows no navigation bar, as on the Q25 with LineageOS, it is switched off with three-button navigation. Where there is a bar the switch is disabled and says why.
- **Recents** gets tasks and thumbnails from Android's task service in both modes.
- **Extra Dim and BesLoudness schedules** and **auto-disable Bluetooth / Location** are done by the app with Android alarms instead of root scripts that woke up every minute. Settings are taken over from the old scripts. Bluetooth starts counting when it is switched on or the last device disconnects. Location reads Android's own record of GPS use at the end of the timeout; less than a minute of GPS in all does not count as use.
- **GMS Sensor Guard** is put back by the app after each reboot instead of by a boot script.
- Per-app keyboard switching goes through the accessibility service.

### Fixed

- **Proximity sensor fix** (driver [v1.1.2](https://github.com/nozerorma/q25-proximity-fix/releases/tag/v1.1.2)): moving the phone could leave the sensor stuck at NEAR. Picking it up makes the signal dip for 0.2 s, and the driver took that dip as its new reference. The reference now falls only to a level held for 1 s, and a phone lying face up is never NEAR. If the fix was already on, the new driver takes effect after a reboot. The Balanced preset (default) now triggers at 1250 instead of 500 and Conservative at 1500 instead of 700; saved settings are kept, so choose Balanced again to get the new value.
- Closing Settings from Recents no longer force-stops it, which cancelled Android's hourly battery record.
- **Airplane scheduler**: if switching the radios failed, the app believed it had worked and did not try again.
- Exporting the debug log works in the rootless mode too.
- The Bluetooth and Location shortcuts announced the change even when it had failed.

### Removed

- **The LSPosed module.** Its last hook switched off the native bottom gesture; the app has no Xposed code any more. If you enabled Q25 Toolbox in LSPosed or Vector, that entry can go.
- **"Respawn keyboard now"** (Proximity Sensor Workarounds): it did not work reliably.

## [4.8.1] - 2026-12-22

**Before updating:** on KernelSU these fixes now need a metamodule (tested with BruhMount; NoMount, OverlayFS and magic mount ones should work too). Without one, the 50 MP camera, A15 tuning, Bluetooth audio and proximity fixes are not applied. This also affects ZinwaOS, where this version has not been tested yet.

### Changed

- **System file fixes are now one ordinary root module** (`q25_toolbox_fixes`): Bluetooth audio, 50 MP camera, A15 camera tuning and the proximity HAL. The app no longer mounts anything for them; the metamodule installed in the root manager (or Magisk itself) mounts the module its own way: OverlayFS, magic mount or VFS. Switching one of them takes effect after a reboot. The module records the ROM build its files were made from and skips itself on any other, and the app rebuilds it from the new ROM's own files after an update.
- **AdBlock** leaves mounting to the metamodule too; its own bind mount remains only where no metamodule is installed.
- **Hide Vector dex2oat mounts** uses only KernelSU's per-app unmount. It lists every mount Vector leaves and reports which running app processes still see one, instead of assuming it worked. New option for isolated native services, which Android 17 starts from `zygote_next` in init's own mount namespace, out of KernelSU's reach: the mounts are removed system-wide and dex2oat gets Vector's option from `dalvik.vm.dex2oat-flags` (readable by apps).
- The proximity HAL fix and all its tuning live in Advanced settings.

### Fixed

- **QR / Aztec enlarger** shows an exact copy of the code on screen, module by module. It used to encode the decoded text again, which gave a different symbol and corrupted binary payloads such as transport tickets.
- **Native bottom gesture**: the app reported the LSPosed hook as running from a leftover file even when the module was switched off. The proof now has to come from the running launcher process, and with Vector the module can be enabled from the Gestures screen.
- **Samsung A15 camera tuning** could never be applied from the released APK: the packager renamed its patch files.
- **50 MP camera** works again on the LineageOS 24 builds of December 2026, whose kernel moved from clang 12 to clang 22 and rejected the bundled driver. The app now carries one driver per kernel line and picks it by comparing it with the driver installed in the phone (symbol checksums and stack-guard scheme), not by ROM name. Verified on a Q25: 8160x6144 capture. Driver source in `driver/`, based on [bellhopsw/q25-50mp](https://github.com/bellhopsw/q25-50mp). On any other kernel the fix is refused instead of giving an upscaled photo.
- **Bluetooth audio** checks the bytes it replaces first.

### Removed

- The bundled Hybrid Mount installer, its VFS rules and bind-mount migration, and the John Launcher (JL10) mount hide, which depended on it.
- **Call Proximity Sleep**.

## [4.8.0] - 2026-12-17

### Added

- **Touchscreen corner calibration (Fixes)**: corrects the Q25 Synaptics S2716B (`s2716b_ts`) digitizer offset in the edges and upper corners using Android's native `TouchAffineTransformation`, with a measured Q25 preset and a fullscreen 9-point calibration wizard. Persists across reboots and OTA updates with no background daemon.
- **One Euro jitter filter tuning (Fixes, under Touchscreen corner calibration)**: optional presets (`Stock`, `Smooth`, `Responsive`) and 4 real-time sliders (`min_cutoff`, `beta`, `d_cutoff`, `deadzone`) for the LineageOS `mtk_touchscreen_hodafonehw` kernel filter, automatically restored on boot.
- **Samsung A15 camera ISP tuning**: `Pure` and `Vivid` profiles, replacing the older ISO 400 camera noise patch.
- **Proximity sensor calibration**: calibration section added under Call Proximity Sleep and Call Screen Recovery.

### Fixed

- Lockscreen letter keys typed every digit twice on Lineage builds where `sys.user.0.ce_available` is empty. The root daemon then kept injecting taps after the first unlock, while the accessibility service also clicked the key. The daemon now also treats a readable app prefs file (only possible once credential-encrypted storage is unlocked) as "unlocked" and stands down, as before.

### Removed / Changed

- Removed **Circle to Search** (screen, controller, LSPosed hook, Google app Xposed scope, and gesture/shortcut action).
- Disabled **Double Tap to Wake (DT2W)** on LineageOS (LineageOS 24 suspends `s2716b_ts` and frees its IRQ on screen-off without `enable_irq_wake`, so software DT2W cannot wake the device from deep sleep). Hidden from the menu and cleaned up automatically on launch.

## [4.7.1] - 2026-12-11

### Fixed

- AlwaysStrong / KeyMint patch now works on AlwaysStrong 1.0.6 and 1.0.6.1 (4.7.0 only stopped overwriting them). Their engine is TEESimulator-RS v6.0.1-307 plus the vendored patch AlwaysStrong publishes; the app now ships a dex rebuilt from that source with this patch's two additions: software import of PKCS#8 RSA/EC keys when TrustKernel answers `importKey` with -38 (self-signed certificate, kept across reboots), and the RSA-OAEP MGF1 digest rules for keys that live in the HAL (-79 for `Digest.NONE`, -78 for an unauthorized digest, and a HAL `INCOMPATIBLE_DIGEST` (-13) remapped to them). AlwaysStrong's own engine already carries the MGF fix for software keys. Checked on a Q25 with AlwaysStrong 1.0.6.1: PKCS#8 EC and RSA imports failed with -38 before and work now, signatures made with the imported keys verify, and the MGF case returns -78.
- The patch is chosen per engine build (1.0.4 / 1.0.5, 1.0.6, 1.0.6.1): enabling, the boot script and revert each use the dex that belongs to the installed build, so updating AlwaysStrong while the patch is on re-applies the matching one at the next boot, and turning the patch off restores the right stock dex instead of an older backup. Any other build is still left alone.

## [4.7.0] - 2026-12-11

### Added

- Camera noise at ISO 400 (Advanced settings, experimental). The stock camera tuning removes noise hard at ISO 800 but barely touches ISO 400, so ISO 400 photos look grainy. The patch copies the ISO 800 luma noise-reduction block into the ISO 400 slot of the S5KJN1 tuning table (107 bytes in `s5kjn1_mipi_raw_tuning.so`), applied on the phone to a copy of the library and redirected through Hybrid Mount. All edits are checked against the original bytes first; any other build of the library is left alone. In one dim test scene ISO 400 noise power fell about 70% with similar detail; ISO 800 and above did not change. Tested on one phone and a few scenes.
- Hotfix cards can carry an "Experimental" tag.
- Zygisk Detach warns when the enabled ReZygisk is older than build 555. The v1.0.0 release (build 515) restores the module's hooked slot in libbinder about 20 ms after an app starts, so detached apps still showed updates; build 555 keeps it.

### Fixed

- AlwaysStrong / KeyMint patch no longer overwrites newer AlwaysStrong builds. The boot script used to copy the bundled `tee_classes.dex` over whatever was installed; it now only does so on the builds the patch was made for (AlwaysStrong 1.0.4 and 1.0.5), and enabling the patch refuses any other file. AlwaysStrong 1.0.6 and 1.0.6.1 (which bundle a newer TEESimulator-RS) are recognised and reported as such. The patch itself still only exists for 1.0.4 and 1.0.5.
- Lockscreen password and confirm-credential fields (for example Authenticator's prompt): Enter, Space and the letter keys go to the field instead of the PIN-pad mapping or the lockscreen navigation block. The PIN mapping also does its cheap checks first, so it no longer walks the window list for every key in every app.
- Strings: missing Catalan texts added, em dashes removed from all languages, and "What's new" rewritten for 4.6.x and 4.7.0.

## [4.6.4] - 2026-12-01

### Fixed

- Key remap on ZinwaOS: changing the Ctrl source key (Shift, currency, BlackBerry) did not take effect. Its toybox `nsenter` reads `-t PID -m` as PID 0, so the new layout was never bound into system_server. The script now picks a working form, and the app rewrites an outdated boot script on launch (it does not run it).

## [4.6.3] - 2026-11-30

### Changed

- Every feature now starts switched off: PIN on keyboard, Enter opens the PIN pad (also on LineageOS), call screen recovery and the rotation override. Settings you already saved are kept; ones you never touched turn off. "Keep Toolbox running" stays on.

## [4.6.2] - 2026-11-30

### Fixed

- Lockscreen letter keys no longer type digits when the lock is a password or pattern (the root daemon now checks the credential type). "What's new" mentions it.

## [4.6.1] - 2026-11-30

### Fixed

- "What's new" dialog text updated for 4.6.

## [4.6.0] - 2026-11-30

### Added

- 50 MP camera on ZinwaOS, with an optional ISO 6400 limit.
- Recents: "Keep Toolbox running" (on by default). Close all and dismissing Toolbox's own card no longer force-stop it, which switched its accessibility service off.

### Changed

- Recents no longer uses LSPosed: Stock, Slim List, Masonry and standalone Grid are drawn by the app. Old choices become the standalone Grid.
- Ports from Key2 Toolbox: Extra Dim sleeps until its next edge, snapshot cache locking, QR Enlarger bitmap release, labelled ticker listener.

### Fixed

- 50 MP hotfix: libraries patched on the phone are verified (toybox `xxd` padding skipped one edit on ZinwaOS).

## [4.5.0] - 2026-10-31

Airplane Scheduler and Battery Meter (ported from Key2 Toolbox), a hotfix that hides the JL10 (John Launcher) mounts, per-task Recents buttons and a Recents swipe fix. versionCode 48 → 49.

### Added

- **Airplane Scheduler (Network).** Several schedules with days of the week, overnight windows, one-shot mode, skip-next and optional Wi-Fi off. Root instead of Shizuku (`cmd connectivity airplane-mode`), exact alarms, re-armed on boot, app update and clock change. State-based: a window end reverts only what the schedule changed. Idea from probecat/airplane-scheduler-app (GPL-3.0); no code copied. Ported from Key2 Toolbox.
- **Battery Meter (System).** Live power, current, voltage, temperature, energy and time to full, with an optional ongoing notification and a mA/µA workaround. Idea from montafra/beam (MIT). Ported from Key2 Toolbox.
- **Recents (Masonry, Slim List): per-task action buttons.** Wide Masonry tiles show app info, split screen and screenshot inline next to the close button; 1x1 tiles and Slim List rows reach the same actions through the icon menu.
- **Hide John Launcher (JL10) mounts (Advanced settings, hotfix).** The JL10 QuickStep module makes JL10 a privileged app by bind-mounting copies of `/product/overlay`, `/system/etc/permissions` and `/system/priv-app`, which any app can read from `mountinfo`. Same approach as the Vector dex2oat hide: unmount, then one Hybrid Mount VFS rule per file JL10 added, checked from init's mount namespace and rolled back if the files are not visible. The unmount has to come before the rules: a rule added while a bind mount still covers its path never takes effect. Reapplied on every boot by the hotfix boot script. No KernelSU `kernel_umount` fallback.
- Settings backup covers both new modules.

### Fixed

- **Recents (Masonry): swiping a tile away also removed its neighbour.** `removeView` sends ACTION_CANCEL to a view that is the current touch target before taking it out of its child array. The cancel re-entered the swipe listener, which dismissed again; the outer removal then dropped the next sibling by a stale index, so the neighbour left the grid though its task stayed open. Dismissal is now idempotent and the gesture state is cleared before any removal.

## [4.4.3] - 2026-10-21

Two small cleanup fixes (ADB over TCP, lockscreen PIN daemon). versionCode 47 → 48.

### Fixed

- **Wireless ADB: turning it off now closes ADB over TCP completely.** `disable()` left `persist.adb.tcp.port` set, so `adbd` reopened the port after the next reboot even with the boot script gone. It now clears the `persist.*` value, pins `service.adb.tcp.port` to -1, turns the Wireless debugging toggle off and restarts `adbd` (only if a port was set; USB ADB reconnects on its own). The port shown in the app also falls back to `persist.adb.tcp.port`, since `adbd` reads both.
- **Lockscreen PIN daemon follows the app toggles itself.** With both toggles off and the app unable to reach root (a libsu shell cached before the grant), the daemon kept typing the PIN. It now re-reads `pin_input_enabled` and `lockscreen_enter_opens_pin` from the app's prefs (on a key press, at most every 2 s) and, with both off, removes its script (no restart at boot) and ends. If the prefs are unreadable (credential-encrypted storage before first unlock) it keeps the values it was installed with.

## [4.4.2] - 2026-10-19

Circle to Search reworked onto LSPosed hooks; Recents grid fixed on LineageOS 24. versionCode 46 → 47.

### Changed

- **Circle to Search (System).** Reworked from the Zygisk module + permissions overlay (which broke on Android 17: the module's native library links `libc++_shared.so`, absent from every system path on this ROM, so it never loaded into zygote) onto an LSPosed hook built into the app (`CircleToSearchHookInit`), scoped to `com.google.android.googlequicksearchbox` only:
  - Reports `com.google.android.feature.PIXEL_2023_EXPERIENCE` from `ApplicationPackageManager.hasSystemFeature` (both overloads) and spoofs the Pixel 8 Pro (husky) `android.os.Build` fields, gated live on a `Settings.Global` key written by the app toggle; the Google app is force-stopped on toggle so the hook re-evaluates.
  - No LSPosed app shipped and no global spoofing: the feature-declaration overlay is gone, so the feature is only reported inside the Google app.
  - The toggle shows LSPosed status (self-probe) and the hook handshake health (a state file the hook writes into the Google app's data dir, versionCode-stamped), like the Recents module.
  - The `device_config` launcher gesture flags and the `service call contextual_search 3 i32 1` test trigger are unchanged.
- **Hook targets (all LSPosed hooks).** Dual-target helper (`HookTargets`): the legacy target is tried first on older ROMs (previous behaviour preserved), the LineageOS 24 target first on SDK 37+, with serial fallback. ROM detection reads `ro.lineage.*` with a reflection fallback and an SDK last-resort.

### Fixed

- **Recents Grid (LSPosed) on LineageOS 24 (launcher versionCode 37).** The two-row grid is back:
  - The launcher removed `DisplayController$Info` and the no-arg hotseat recalc, and the grid path consults `DeviceProperties.isLargeScreen()` — a trivial getter that ART inlines at hot call sites, bypassing method hooks. The hook now forces the FIELD at `DeviceProperties` construction and from `RecentsView.setInsets` (before the first measure). New signatures for the hotseat-recalc guard (`recalculateHotseatWidthAndBorderSpace(int)`) and masonry (`updateTaskSize(Rect, Rect)`); legacy targets kept and tried first on older launchers.
  - Grid (auto) self-heals: a choice that fell back to the standalone overlay while the handshake was broken switches back to the hook once it is healthy.
- **Gesture hook proof file.** `mkdirs()` before writing (was failing with ENOENT on some launcher processes).
- **AlwaysStrong version check.** Accepts v1.0.5.

### Added

- **QR Enlarger.** zxing-cpp native decoder as a fallback when ZXing misses small/dense 2D codes (e.g. Renfe Aztec).

## [4.4.1] - 2026-10-18

GMS Sensor Guard. versionCode 45 → 46.

### Added

- **GMS Sensor Guard (System, LineageOS only).** Stops the background sensor hammering by Google Play services (its location library keeps the accelerometer registered at 50 Hz plus the ambient-light sensor in short continuous bursts, draining battery under the "Google Play services" attribution). Found by IvanTheTolerable (Discord):
  - Revokes GMS's `ACTIVITY_RECOGNITION` appop at the UID level - measured on-device, location requests (network/GPS fixes) keep being served normally while the sensor bursts stop. The package-level `cmd appops set` form is accepted but silently never applied on this ROM; only the UID form works, so the UID is resolved at runtime (it differs per device/flash).
  - Play services is force-stopped on toggle to release already-running sensor listeners; the appop does NOT survive reboots on this ROM (observed on-device: after a reboot the UID mode is gone and the bursts resume), so a one-shot boot script (`/data/adb/service.d/gms_guard_boot.sh`) re-asserts it at every boot - it also covers "Reset app preferences" and GMS reinstalls.
  - State is read back from the OS on every render, never from a local pref, so the switch reflects adb-side changes too.
  - Secondary toggles for the `wifi_scan_always_enabled` / `ble_scan_always_enabled` background scans, plus an explanation of the trade-offs of the manual settings (Google Location Accuracy, Wi-Fi/BLE scanning, A-GPS).
  - Hidden on BenOS/ZinwaOS (LineageOS-specific behavior; untested elsewhere), self-healed by DaemonMaintenance.

## [4.4] - 2026-10-16

Circle to Search, QR Enlarger, and Centralized Keyboard Shortcuts. versionCode 44 → 45.

### Added

- **Circle to Search (System).** Built-in autonomous Circle to Search activation on the Q25 without needing external LSPosed modules or companion APKs:
  - Deploys a lightweight native Zygisk module and system permission declaration to `/data/adb/modules/q25_cts` to spoof Pixel 8 Pro system features for the Google App.
  - Automatically orchestrates launcher `device_config` flags for contextual search.
  - Native ContextualSearchManager IPC invocation (`service call contextual_search 3 i32 1`) ensuring screenshot tokenization and immediate availability without *"Circle to search is not available"* errors.
- **QR / Barcode Enlarger (Screen).** Instant full-screen high-contrast inspection of boarding passes, tickets (e.g. Renfe, transit passes), and QR/barcodes on screen:
  - Triggerable via physical key shortcut, Edge Gestures, or Key Mapper broadcast intent (`action: QR_ENLARGER`).
  - Automatically cranks screen brightness to maximum and bypasses Extra Dim for effortless turnstile scanning.
  - Safely restores prior brightness and Extra Dim state immediately upon dismissal.
- **Centralized Keyboard Shortcuts (Keyboard).** A unified configuration hub under *Keyboard > Keyboard Shortcuts* for mapping hardware keys directly to system actions (Recents, Aspect Ratio, Rotation, Flashlight, Notifications, Extra Dim, Circle to Search, QR Enlarger) with ready-to-use Key Mapper broadcast helper cards.

### Fixed

- **Composer Enter Key Handling.** Preserves natural multiline formatting and newline insertion when pressing Enter in chat and message composer inputs.
- **Lockscreen Key Pinning.** Hardened root key event interception scripts on the lockscreen.

## [4.3.1] - 2026-10-15

Camera 50 MP compatibility restriction. versionCode 43 → 44.

### Changed

- **50 MP Rear Camera restricted to LineageOS.** Disallowed applying the 50 MP camera hotfix on ZinwaOS stock
  and any non-Lineage ROM. The MediaTek camera HAL layout and symbol offsets in ZinwaOS differ from LineageOS
  and require a distinct patching sequence. On ZinwaOS, the toggle is marked as incompatible with a clear notice
  that support is in development.

## [4.3] - 2026-10-14

Advanced Settings (System Hotfixes & Patches). versionCode 42 → 43.

### Added

- **Advanced Settings & System Hotfixes (System).** A centralized patcher and diagnostics dashboard for ROM and hardware
  quirks on the Q25, eliminating the need for scattered, standalone Magisk/KernelSU modules:
  - **50 MP Rear Camera (S5KJN1):** Enables full 50.1 MP (6144×8160) JPEG capture on the rear camera by patching MediaTek
    camera HAL libraries (`libmtkcam_metastore.so`, `libmtkcam_3rdparty.mtk.so`, `libmtkcam_featurepolicy.so`, `cameraserver`),
    deploying `libremosaic_wrapper.so` and hot-swapping the `imgsensor_isp6s.ko` kernel driver. Includes clean daemon lifecycle
    handling (`camerahalserver` & `cameraserver`), node wait loops, and permission synchronization with `ueventd` (`0660 system:camera`)
    that persists seamlessly across cold reboots.
  - **AlwaysStrong / KeyMint TEE Crypto Fix:** Patches TEESimulator (`tee_classes.dex`) to fix KeyMint hardware-backed
    attestation failures (PKCS#8 RSA key import and RSA-OAEP with MGF1/SHA-224 digest). Features runtime crypto capability
    probing, process liveness monitoring, and seamless revert to stock.
  - **Bluetooth Audio HAL Fix:** Replaces legacy MTK audio HAL with 84-byte `source_metadata_v7` compatible library
    (`audio.bluetooth.default.so`) via Hybrid Mount VFS to fix Bluetooth audio crashes on AOSP/LineageOS.
  - **Vector dex2oat Bind Mount Stealth:** Eliminates Vector root detection traces from `/proc/*/mountinfo` across all
    namespaces (including Android 17 `zygote_next`) using Hybrid Mount VFS redirection and KernelSU `kernel_umount`.
  - **Unified Boot Service:** Reconciles persistent hotfix injection cleanly into `/data/adb/service.d/q25_hotfixes_boot.sh`
    on toggle change and during daemon maintenance. Translated into all eight languages.

## [4.2] - 2026-10-13

Forced rotation. versionCode 41 → 42.

### Added

- **Forced Rotation (Screen).** Locks the screen to portrait, landscape, reverse portrait or reverse landscape, or to
  auto-rotate, for all apps or per app. The accessibility service applies the state of the foreground app (its own entry,
  else the general one) by writing `user_rotation` and `accelerometer_rotation` through root, on the worker thread. An
  optional switch (on by default) also sets `wm set-ignore-orientation-request true`, so apps that declare their own
  orientation obey the lock; the command is skipped where it does not exist. The user's own values are saved before the
  first change and restored when the state returns to "System", on teardown and after a service restart. Translated into
  all eight languages. Checked on a Q25 running Android 17 (Lineage 24).

### Fixed

- **The native bottom swipe-up could not be switched off on the Android 17 launcher (Launcher3 versionCode 37).** That
  build moved `onInputEvent` from `TouchInteractionService` to the new `TouchInteractionHandler`, so the hook attached
  to a class without the method: nothing was installed, nothing failed, the log still said `attached=true`, and the
  hook never wrote its proof file, which the settings screen reads as "not seen yet". It now hooks the handler first
  and the service as before, so older launchers behave as they did. The log counts the hooks really installed. Not yet
  confirmed on the device.

## [4.1.5] - 2026-10-13

Found while moving to Android 17 (Lineage 24) and from a user log. versionCode 40 → 41.

### Fixed

- **Key remapping did not switch off, and could leave the keyboard unregistered.** The cleanup in `system_server`'s
  namespace called `nsenter ... umount -l`, which toybox parses as its own options ("Unknown option 'l'"), so since 4.1.4
  turning the remap off never unmounted anything and the key stayed remapped until a reboot. Every `nsenter` now uses
  `--`. Each apply also stacked one more bind, which one unmount cannot peel; all of them are removed before binding.
  Two applies in quick succession raced: the second killed the first between the uevent `remove` and `add`, leaving the
  keyboard gone (4.4 s in a user log). Applies are serialized and the reload ignores TERM/HUP. After each apply the debug
  log now records what `system_server` actually sees (`verify (system_server view)`).
- **Call Proximity Sleep did not wake a screen the system had blanked.** On the Q25 the framework turns the screen off
  for proximity but is slow to bring it back (the dialer releases its proximity lock 1.6 to 1.8 s after "far") or fails
  to. The module only woke what it had put to sleep itself. It now wakes on "far" after a "near" seen in the call,
  whoever blanked the screen, using the real display state (`isInteractive` stays true while the system blanks for
  proximity, and a plain wake on an awake device does nothing). Two steps: wake, then sleep and wake if still dark. A
  screen that is already dark is not put to sleep a second time. After hang-up the sensor stays on for 30 s when a
  "near" is pending: wake at once if already far, otherwise wait for the first "far" (the dialer keeps the screen dark
  on purpose while the phone is at the ear).

### Changed

- **PIN on keyboard (lockscreen) has a root path.** A daemon in `/data/adb/service.d` (`pin_keys.sh`) types the letter
  keys (W E R / S D F / Z X C = 1 to 9) into the PIN pad and, optionally, opens the pad on Enter. It also works before
  the first unlock after a boot, when the accessibility service cannot run (it is not direct-boot aware). When root is
  available the accessibility path stands down for the digits; without root nothing changes. The daemon only observes
  the keyboard, so Enter and Delete on the pad stay with the system, and it never logs which digit was pressed.
- **The accessibility service asks for key events only when something can use them.** With the key filter on, every
  key press in every app waits for a binder round trip into this process (up to about 500 ms when it is slow), which
  under load in a heavy app shows up as sticking or repeating keys. The filter is now on only for features that act
  everywhere (resolution hotkey, Recents overlay key, IME suggestion shortcuts), for lockscreen features while the
  device is locked, and for the per-app fixes while their app is in front. The PIN path also no longer makes a binder
  call for every key typed in every app.

## [4.1.4] - 2026-10-05

### Fixed

- **Root detection stealth for key remapping**: The hardware key remapping bind mount (`Q25_keyboard.kl`) is now isolated exclusively inside `system_server`'s mount namespace (`nsenter -t $SS_PID -m`) with slave propagation rather than the global master namespace (`su -M`). This prevents root and integrity checkers (such as Native Detector and Duck Detector) from detecting a suspicious mount on `/vendor/usr/keylayout/Q25_keyboard.kl` in untrusted app processes, while EventHub continues to receive the remapped hardware layout seamlessly.

## [4.1.3] - 2026-10-05

Two features that were finished on their own branches and had not been released. Merged on top of 4.1.2; the result
builds and passes its unit tests (71 in total). The merge itself was not re-tested on the device beyond installing it and
checking that the service starts. versionCode 38 → 39.

### Added

- **Resolution hotkey** (Per-app display scaling; off by default). A global key combination steps the whole screen
  through an ordered list of resolutions and back to the default (with one resolution, a toggle). Combination: left or
  right Ctrl, Alt, Shift or Meta plus a letter or digit, default Right Shift + R. Short press, or held for 0.5 s; in
  the held mode a quick tap is typed again on release. It wins over the per-app targets, survives the screen turning
  off, vibrates (the Edge Gestures pulse) and shows a toast. Included in backups.
- **Material You colours for the edge-gesture arrow** (Android 12+). Each of the three arrow colours can come from the
  Material You palette by family and tone, stored as a reference such as `accent1:500` and resolved when a gesture
  starts, so it follows the wallpaper. A fixed swatch or a hex value clears the reference. Included in backups.

### Notes

- A display-size change is what broke the BlackBerry keyboard's strip before 4.1.2; with the BlackBerry keyboard strip
  switch on it is safe, so keep it on if you use the resolution hotkey on LineageOS.

## [4.1.2] - 2026-10-05

The BlackBerry keyboard stays on its suggestions strip (LineageOS). versionCode 37 → 38.

### Added

- **Keyboard, BlackBerry keyboard strip** (LineageOS only, off by default). Turns on Android's per-app compat change
  `OVERRIDE_ENABLE_INSETS_DECOUPLED_CONFIGURATION` for `com.blackberry.keyboard` (`am compat enable`; turning it off
  runs `am compat reset`). Both restart the keyboard once. The app checks the real state first and acts only when it
  differs from the switch, and re-applies the switch whenever the accessibility service starts. No Xposed.

### Fixed

- **The full on-screen keyboard replacing the suggestions strip.** Cause: the keyboard targets SDK 27, so Android gives
  its process a configuration with the status bar taken off the height (597 x 569 dp), which on the square screen
  reads as landscape, and the keyboard shows its full keyboard when it is landscape (its code exempts only a device
  whose `Build.DEVICE` is `venice`; here it is `Q25`). With the switch on, the process gets the display's own
  configuration (597 x 597 dp, portrait). Measured on the device: without it, a display-size round trip broke the
  strip every time (three of three); with it, the keyboard's process and window stayed at portrait through two round
  trips. Other triggers were not tested one by one; survival across a reboot was not verified.
- Wrong guesses dropped during the investigation, for the record: a redundant `wm size reset` at service start is
  harmless (a no-op reset does not break the strip), and changing `show_ime_with_hard_keyboard` does not repair it.

### Changed

- README: the keyboard issue is now explained (cause, fix, what is untested).

## [4.1.1] - 2026-10-04

The Recents key can be left to Key Mapper, and the Recents overlays exit like Key2's. versionCode 36 → 37.

### Added

- **Leave the Recents key to another app** (LineageOS only; Keyboard, Key Remapper). The key stays remapped to
  `PROG_RED`, so Android ignores it, but this app stops acting on it: Key Mapper sees keycode 183, scancode 580 and
  can do short, double and long presses, with its own vibration. Key Mapper's built-in "Recents" action opens the
  system Overview, not our overlays, so the screen explains how to call ours.
- **`RunActionReceiver`**: another app can run one of our actions with a broadcast (action
  `com.kgr.q25toolbox.action.RUN`, package `com.kgr.q25toolbox`, optional string extra `action`: `RECENTS` by default,
  or `PREVIOUS_APP`, `HOME`, `NOTIFICATIONS`, `QUICK_SETTINGS`, `LOCK_SCREEN`, `SCREENSHOT`, `POWER_MENU`,
  `SPLIT_SCREEN`, `FLASHLIGHT`, `BACK`). Exported: any app can send it. Ignored on the keyguard. Needs the
  accessibility service. Included in backups (the switch).

### Changed

- **Recents overlays, exit (ported from Key2 Toolbox; the entrance is unchanged).**
  - Slim List and Masonry: after picking an app the overlay stays up until that app is in front (900 ms at most),
    then the tile expands, instead of racing the app's own launch transition.
  - Grid: Back and a tap on the background expand the newest tile (they only faded); Home stays a plain fade.
  - The blur is switched off in one step when the exit starts, and the window is removed softly (alpha 0, then 48 ms
    later). The soft removal fixed a stale frame seen on Android 15; it is not known to be needed on Android 16.
- README: the Recents key, the receiver, and a hedged note on the keyboard issue.

### Known issue (update)

- The full on-screen keyboard still sometimes appears instead of the suggestions strip on LineageOS with the BlackBerry
  keyboard. New observations, not yet proven to be the cause: in the failing state the keyboard's window reports a
  landscape configuration (569 dp high against 597 dp wide on the square screen, the status bar taking 34 px), and in
  the good state a portrait one (597 dp), with the same window frame. The keyboard's code treats landscape as "show the
  full keyboard" on every device except one whose `Build.DEVICE` is `venice`; here it is `Q25`. Disabling and enabling the
  keyboard recalculates the configuration.

## [4.1] - 2026-10-04

Edge gestures. versionCode 35 → 36.

### Added

- **Edge Gestures** (Screen tab). Thin strips on the left, right and bottom edges, drawn as accessibility overlay
  windows. The three zones are configured independently (Off or Custom, thickness, length, swipe distance, vibration);
  a button copies one side onto the other. Needed on the Q25's LineageOS, which has no system gesture navigation
  (`hasNavigationBar(0)` is false, and `force_show_navbar=1` had no effect even after a reboot).
- **An action for every gesture, plain swipe and hold.** Side edges tell straight, diagonal-up and diagonal-down
  swipes apart by the finger's angle; the bottom edge swipes up. Actions: Back, Home, Recents, Notifications, Quick
  settings, Lock screen, Screenshot, Power menu, Split screen, Flashlight, Previous app, None. Defaults: side swipe
  Back, side hold Previous app, diagonal down Notifications, diagonal up Quick settings, bottom swipe Home, bottom
  hold Recents.
- **Arrow overlay** (optional, per zone). A badge slides out of the edge following the finger, turns with the
  direction of travel, changes colour past the threshold and flies off or retracts on release. Configurable: colours,
  size, travel, opacity, thickness, animation speed, round badge or bare arrow, tilt, with a live preview.
- **Vibration settings** (tick at the threshold, pulse on the action, test button). The system haptic is inaudible on
  the Q25 motor (no predefined effects, no amplitude control), so the strips call the vibrator directly.
- **Apps without strips:** the strips are off while a listed app is in front.
- **Switch off the native bottom gesture**, independent of the strip. An LSPosed hook (`GestureHookInit`) skips the
  launcher's `TouchInteractionService.onInputEvent`; the screen shows whether the hook is running, read from a
  proof-of-life file the hook leaves in the launcher's data directory. Needs the module enabled for the launcher.
- Backup covers Edge Gestures (backups from before the two sides were separate still restore).

### Changed

- **Recents overlays:** label and icon lookups are cached per package and banner colours are computed before the
  window is shown (ported from Key2 Toolbox 5.5.3). A tile without a stored snapshot now fades instead of expanding
  into a black rectangle.
- README rewritten: requirements, install, module table, LineageOS facts, edge gestures, build and release checklist.

### Not changed, on purpose

- The live `screencap` of the app in front stays (0.24 s on the Q25, against about 2 s on the Key2).

### Known issue

- On LineageOS with the BlackBerry keyboard, the full on-screen keyboard sometimes appears instead of the
  suggestions-only strip, seen together with reinstalling the app. Cause not established. Disabling and enabling the
  keyboard in the input method settings restores the strip.

## [4.0.2] - 2026-10-04

Hotfix for 4.0.1, whose headline feature did not work on a real device. versionCode 34 → 35.

### Fixed

- **"Grid" never switched to the LSPosed hook.** The app reads the hook's handshake file from the launcher's data
  directory with its own root shell, and Android's per-app data isolation hides other apps' data from that shell
  (a plain `adb root` shell sees it, which is why it looked fine by hand). The file is now read through PID 1's
  mount namespace, as Telemetry already does. Until this fix, Grid (auto) always reported the hook as "not seen" and
  used the standalone overlay.
- **LSPosed Grid: tiles were almost touching vertically.** On Android 16 the launcher moved the Overview dimens
  (`rowSpacing`, `gridSideMargin`, the grid icon size) from `DeviceProfile` into a nested `overviewProfile` object, so
  the hook's backfill of the zero values from the phone resource bucket silently did nothing (`NoSuchFieldError`). It
  now fills them in on both layouts. The row gap is 24 dp and no longer comes out larger than intended: the hook used
  to guess the screen density before an `Application` existed.
- The "What's new" dialog no longer carries the "Which version do I want?" table: since 4.0 one build fits every
  supported ROM, so there is nothing left to choose.
- The hook logs what it does to the Xposed log (profile layout and the resulting values), and the Grid decision is
  logged as `reconcileGrid`, to make this kind of problem diagnosable.

## [4.0.1] - 2026-10-04

versionCode 33 → 34.

### Changed

- **"Grid" chooses its implementation by itself.** If the LSPosed module is working in the launcher that is
  installed, Grid is the launcher's own two-row Overview forced by the hook; otherwise it is the standalone Grid
  overlay. This removes the biggest v3 problem, needing a different build per ROM or launcher version. "Working" is
  proven, not assumed: the hook leaves a handshake file in the launcher (it records whether all four hooks Grid needs
  installed, plus the launcher's `versionCode`), and only a matching "ok" turns the hook on. A launcher update, a
  failed hook, or no module at all falls back to the standalone Grid. Installs updating from v3 keep their working
  hook until the new one has run once. The Recents screen shows the hook's status, which implementation Grid is
  using, and a "Check again" button. "Grid, standalone" never uses LSPosed.
- The LSPosed status card is now shown on every ROM, not only BenOS/ZinwaOS.

### Removed

- **Recents Provider Repair** (the on-device realign and re-sign of a launcher APK that a BenOS OTA shipped
  misaligned), with `ApkAligner` and `OnDeviceApkSigner`. The standalone overlays do not need the launcher's Recents
  provider. A bind mount left by an earlier repair is not touched.

### Fixed

- Supported-ROM statements: the app, README and release notes said LineageOS 22/23, but only 23 was ever tested.
  They now say LineageOS 23 (the 24 beta should work, untested).

## [4.0] - 2026-10-04

Major release: the app now runs on **LineageOS 23** (the 24 beta should work too, untested) as well as BenOS and ZinwaOS. The ROM is detected from
the build, everything that does not apply to it is hidden, and BenOS/ZinwaOS keep their existing code paths.
versionCode 32 → 33.

### Added

- **ROM detection.** A badge next to the title in Info shows BenOS, ZinwaOS or LineageOS (with its major version).
  A chooser appears only if the build cannot be recognised; Settings has a manual override. ZinwaOS detection is a
  heuristic (not verified on stock ZinwaOS).
- **Standalone Recents overlays, no Xposed.** Slim List (vertical), Masonry (a gap-free snapshot quilt) and **Grid**
  (the launcher's tablet layout: a large tile for the newest app at the right, older tasks in two rows to its left,
  scrolling horizontally). They are drawn by the accessibility service from `dumpsys activity recents` and the
  system snapshot cache, so they do not depend on the launcher. Tap resumes an app, swiping a tile up (Grid) or
  sideways (list) closes it, Close all clears everything. Settings: background colour (dark or Material You),
  opacity, blur, animation length, and tile corner radius (Grid and Masonry).
- **Recents key remap.** While an overlay mode is selected the physical Recents key is remapped to an inert key
  code, because the system opens its own Overview on that key even when an accessibility service consumes it.
- **Zygisk Detach** (Network): stops the Play Store force-updating chosen apps. Ported from Key2 Toolbox with its
  bundled module; recognises ReZygisk and Zygisk Next as well as Magisk's Zygisk.
- **Double-Tap to Wake on LineageOS.** The kernel has no gesture-wake, but the touch controller keeps reporting
  touches with the screen off, so a root listener runs only while the screen is off (started and stopped by the
  accessibility service) and wakes the device on a double tap.
- **Call Proximity Sleep (LineageOS).** Turns the screen off at the ear during a call and back on when moved away,
  event-driven instead of polling `dumpsys`.
- **Lockscreen: Enter / D-pad centre opens the PIN pad.** On the lockscreen these keys activate whatever has focus
  (unlock, network tile, newest notification); they now always open the PIN. On by default only on LineageOS, where
  it was verified. An optional switch also blocks navigation keys on the lockscreen.
- **Backup & Restore** covers KeyRemap, Recents, Zygisk Detach, Call Proximity Sleep, the per-app Telemetry list
  and the new lockscreen switches.

### Changed

- **Telemetry Block is per app.** The watchdog only touches apps enrolled in the list (Detect Apps, then tick
  them), as in Key2 Toolbox. Existing installs are migrated once: if the block was already on and no list exists,
  every app it was covering is enrolled, so protection does not lapse on update.
- **AdBlock** falls back to bind-mounting the compiled hosts file when the root manager does not overlay module
  files (KernelSU Next without a metamodule). A no-op where the manager already does.
- **KeyRemap on LineageOS no longer unbinds the keyboard driver.** On that kernel an unbind can panic the phone
  (the driver leaves a display notifier registered). The layout is reloaded with a uevent remove/add instead, and
  the bind-mounted copy gets the `vendor_keylayout_file` SELinux label. BenOS keeps the unbind/bind path.
- **In-call shortcuts** also work in LineageOS' own dialer (`com.android.dialer`).
- Hidden on LineageOS because they do not apply: BesLoudness, the keyboard respawn button and the stuck-proximity
  recovery, the Recents provider repair, the OEM factory-test launcher, and the LSPosed Grid and hooked Masonry.

### Fixed

- KeyRemap's boot script refuses to mount an empty layout, which would have left the keyboard dead on every boot.
- Recents overlay: tapping the app that is already in front no longer re-launches it, and an animation length of 0
  creates no animators at all.

## [3.1] - 2026-08-29

Ported from Key2 Toolbox: a hosts-based ad blocker, backup/restore, and a
broader telemetry block. versionCode 31 → 32.

### Added

- **AdBlock** (Network tab): systemless hosts-based ad & tracker blocking.
  Installs a KernelSU/Magisk/APatch module that overlays `/system/etc/hosts`
  with a compiled blacklist (~273k entries bundled). Add/remove individual
  domains or `*.glob` patterns, keep a whitelist, subscribe to remote hosts
  lists and refresh them, pause/resume live. Needs one reboot after install to
  activate the overlay; edits after that are live.
- **Backup & Restore** (Settings tab): export the selected modules' settings to
  a JSON file, or restore from one. Restore merges into current settings and
  never wipes what isn't in the file. Covers the keyboard/accessibility
  modules, Ticker, and the root script/schedule state (BtIdle, LocationIdle,
  Extra Dim, BesLoudness, Dt2w, Telemetry).

### Changed

- **Global Telemetry Block — broader and faster.** No longer just Crashlytics:
  also neutralises Firebase / Google Analytics (`measurement_enabled`,
  `measurement_enabled_from_api`, `firebase_analytics_collection_enabled`),
  Performance Monitoring, and the Firebase master data-collection flag. Re-scan
  interval 30 → 10 minutes, with a burst of passes after boot and immediately
  after any app install/removal. The screen gets a "Show per-app status" list
  of which surface is blocked or still leaking in each app.

### Fixed

- Translated the remaining English-only strings (Recents UI Layout, the
  quick-access rows, the What's New dialog) into all seven languages.

## [3.0] - 2026-08-28

First build whose Recents feature is an **LSPosed module**. This opens the
door to further hook-based mods (phone app, etc.). versionCode 30 → 31.

### Changed - Recents grid now needs an Xposed framework

- **The bundled patched-launcher mechanism is gone.** Through 2.1.1 the grid
  patch shipped a 28 MB pre-patched copy of `SearchLauncherQuickStep.apk`
  and bind-mounted it over the system file. That build was locked to one
  exact BenOS version: a device on a different OTA got the wrong launcher
  binary mounted over its own, and a mismatch could take Recents/Overview
  down entirely (the corruption traced in the 2.1 notes). Chasing every OTA
  was structural, not a bug to fix.
- **Replaced by an LSPosed module** (`RecentsHookInit`, scoped to
  `com.android.launcher3`). It patches whatever launcher is actually running,
  in memory, by method name, so nothing is shipped or mounted and it survives
  OTAs on the same Android major with no per-OTA maintenance. Its worst case
  is "grid silently falls back to stock", not "no Overview at all". Verified
  against the decompiled BenOS `SearchLauncherQuickStep.apk`: forces
  `DisplayController.Info.isTablet` → true (the sole lever the grid geometry
  reads), no-ops `DeviceProfile.recalculateHotseatWidthAndBorderSpace()`
  (which divides by zero when a phone is forced tablet, and whose hotseat is
  never shown here anyway), backfills the `overview_grid_*` /
  `task_thumbnail_icon_drawable_size_grid` dimens that are `0dp` in the phone
  resource bucket, clears `isTaskbarPresent`, and pins `RecentsView.showAsGrid()`.
- **Requires** LSPosed or Vector on KernelSU / APatch / Magisk. Without a
  framework, Recents is stock and every other module is unaffected. The
  Recents screen shows whether the module is active and how to enable it.

### Added

- **Masonry Overview mode.** Grid layout plus staggered per-tile heights: each
  task box is shortened by a fixed factor keyed on its task id, and the
  launcher's own `updateGridProperties` re-centres it, so tiles end up
  staggered without touching the scroll or swipe-to-dismiss maths. Square
  tile corners (`TaskCornerRadius.get` → 0), closer to the BlackBerry
  productivity-tab look. Three-way selector on the Recents screen:
  Stock / Grid / Masonry.
- **Overview background transparency** slider is retained, now applied by the
  hook to `OverviewState.getWorkspaceScrimColor` and
  `fallback.RecentsState.getScrimColor`.

### Kept

- **Repair Recents Provider** stays, as pure APK-level recovery for the BenOS
  OTA that ships a misaligned `resources.arsc` and leaves the device with no
  Overview provider. It now re-aligns and re-signs the device's *own*
  installed launcher (no bundled asset), so it has no version-lock problem.

### Migration

- On the first launch after updating from 2.x, the pre-v3 bind-mount grid
  patch is torn down automatically: the KernelSU module `q25_recents`, the
  patched apk under `/data/adb/q25toolbox/`, the `service.d` boot script, and
  the live mount. Idempotent, runs from `DaemonMaintenance`.

### Compatibility

| App version | Use it if | Recents grid |
| --- | --- | --- |
| **v3.0+** | any stock-based Q25 ROM, with LSPosed / Vector available | LSPosed hook, OTA-resilient |
| **2.1.1** | BenOS beta3, no Xposed framework | bundled patched-apk bind-mount |
| **2.0.5** | BenOS pre-beta3a / older stock | older patched-apk |

## [2.1.1] - 2026-08-17

### Fixed
- **Blocklisted apps stopped showing heads-up popups** (regression in 2.1). 2.1 fixed
  the "some apps sometimes pop up anyway" leak by latching
  `heads_up_notifications_enabled` off for as long as the module was enabled - which
  also silenced the popup for apps and categories on the blocklist, when leaving those
  alone is the entire point of blocklisting them. Reverted to the pre-2.1 behaviour:
  heads-up stays **enabled** as the steady state and is turned off only around a ticker,
  so a notification the ticker declines is not touched at all.

  The leak 2.1 was trying to fix is therefore back, and is a platform limitation rather
  than a bug that was left in: SystemUI decides heads-up-or-not when a notification is
  posted, at roughly the same moment the notification listener hears about it, so a
  global setting flipped from that callback is racing a decision that may already have
  been made. What can be done about it, and now is:
  - the suppression write is issued the moment the ticker commits to showing a
    notification, ahead of the icon load and palette colour extraction that dominate that
    callback, instead of after them;
  - it is issued off the main thread (2.1's fix, kept - blocking that looper is what
    doubled physical keystrokes);
  - and it lingers 2s past the end of the ticker, so a burst of notifications races once
    rather than once per notification. Trade-off: a blocklisted notification arriving
    within that 2s window won't pop up either.

  The mechanism that would fix this properly is a `NotificationAssistantService`, whose
  `onNotificationEnqueued` hook runs *before* SystemUI sees the notification and can
  demote a single one below the heads-up threshold. **It isn't available to this app**:
  the class is `@SystemApi(PRIVILEGED_APPS)`, and `cmd notification allow_assistant`
  silently refuses a non-privileged component - verified on-device, including with the
  assistant slot emptied first (`disallow_assistant`), where granting ours left it
  `null`. It would require q25toolbox to be installed as a privileged/system app.

### Changed
- The ticker's filter chain (self/group-summary/ongoing/app/category) moved into a shared
  `TickerFilter`, so the decision to show a ticker and the decision to suppress a popup
  can't drift apart - a mismatch there swallows a notification silently.
- No heads-up suppression at all when no ticker could be shown anyway (screen off, or the
  accessibility service not running), instead of suppressing and displaying nothing.

## [2.1] - 2026-08-17

### Added
- **Recents Provider Repair** (Recents UI Layout screen): a button that
  restores Recents/Overview if a system update ever ships a broken
  `com.android.launcher3` again (see Fixed, below). Pulls whatever build is
  actually installed on the device, realigns and re-signs it on-device, and
  bind-mounts the result - rather than shipping one fixed apk tied to a single
  BenOS version, so it isn't invalidated by the next OTA. Reports whether a
  reboot is needed to finish (PackageManager's alignment check only runs at
  its own boot-time scan; a live file swap alone doesn't retrigger it).
- **On-device APK realignment + signing** (`ApkAligner`, `OnDeviceApkSigner`):
  the mechanism behind the repair button and the Grid Recents toggle.
  `ApkAligner` is a from-scratch, pure-Kotlin reimplementation of `zipalign`'s
  alignment step (no native binary bundled - would need a separate arm64
  build) - pads each STORED entry's local-header extra field so its data
  starts on a 4-byte boundary, and rewrites the Central Directory/EOCD offsets
  to match. Verified against a real broken apk pulled from a beta3a device
  (`zipalign -c` on the output: pass) and covered by unit tests, including a
  regression test for an already-signed input's APK Signing Block sitting
  between the last entry and the Central Directory - the first version
  assumed local headers ran contiguously up to the Central Directory offset,
  which breaks on any already-signed apk. `OnDeviceApkSigner` re-signs with
  v2/v3 (mandatory for anything targeting API 30+) using Google's `apksig`
  library and a throwaway key that's generated into, and never leaves,
  AndroidKeyStore - safe specifically because TARGET_APK is installed via
  priv-app folder placement, not `pm install`, so permission grants there are
  folder-based, not signature-based.
- **OTA disclaimer** on the Grid Recents toggle: warns to turn it off before
  installing a system update, per the corruption mechanism described below.

### Fixed
- **No Recents/Overview after a BenOS OTA** (traced on beta3a, 2026-08-16):
  the update shipped `SearchLauncherQuickStep.apk` with `resources.arsc`
  stored uncompressed but not 4-byte aligned, which PackageManager silently
  refuses at its own boot-time scan - `com.android.launcher3` never gets
  registered, so there's no swipe-up/hold Recents provider at all, independent
  of whether Grid Recents is toggled on. Circumstantial evidence points at
  this app's own bind mount being active *during* the OTA install as the
  actual trigger (Custota reads/diffs the live partition content; a bind
  mount substituting a different file at that exact moment could make the
  update compute or write the wrong bytes for that entry) - hence the new OTA
  disclaimer rather than just the fix.
- **Grid Recents toggle had no real effect**: the bundled
  `SearchLauncherQuickStep_patched.apk` asset was, it turns out, a plain
  unpatched copy of the stock apk (byte-for-byte identical, confirmed with
  `cmp`) - the actual two-row grid patch had never been built, despite the
  toggle applying it "successfully." It's real now: `isTablet` is forced true
  at all 25 read sites across the six Recents-scoped classes named in this
  file's own doc comment (`RecentsView`, `TaskView`, `BaseActivityInterface`,
  `TaskOverlayFactory`, `OverviewActionsView`, `RecentsView$20` -
  deliberately not `DeviceProfile` itself, to leave the workspace/hotseat
  alone), and `ENABLE_GRID_ONLY_OVERVIEW` is flipped from `DISABLED` to
  `ENABLED` at its `FeatureFlags` construction site. `isTablet` is actually
  read in 48 classes app-wide (including `Workspace`, `InvariantDeviceProfile`,
  `AllAppsState`); the remaining ~20 quickstep-package classes and a few
  `uioverrides.states` ones are deliberately not yet patched pending
  case-by-case review, so as not to risk forcing tablet layout onto the actual
  home screen or app drawer.
- **Grid Recents toggle failing on a clean install**: `AssetInstaller`'s
  `install` call into `/data/adb/q25toolbox/` failed ("No such file or
  directory") when that directory didn't exist yet, so the bind mount below
  it silently bound nothing. Reported by a user who traced it exactly to this
  (v2.0.5, clean install, no prior q25toolbox root data) and supplied the fix.
  `mkdir -p ... && chmod 755` now runs first, shared by both the toggle and
  the repair button.
- **Ticker Notifications - heads-up popups sneaking through**: heads-up
  suppression was flipped per notification (off when a ticker appeared, back on
  when it faded or when a notification was filtered out), which is a race
  SystemUI decides in parallel with our listener callback - so the flag actually
  spent most of its time back at `1`, and any notification arriving while no
  ticker was on screen popped up as usual (Substack being the reported case).
  `heads_up_notifications_enabled` is now **latched** off for as long as the
  module is enabled, re-asserted whenever the notification listener connects
  (so a reboot can't quietly restore popups) and lifted again when the module
  is turned off or the accessibility service goes away - the ticker renders
  through that service, so without it there would be nothing left to show
  notifications in. Side effect: blocked apps/categories and below-minimum
  priority notifications no longer produce a heads-up either - they post
  silently to the shade. Incoming calls and alarms are unaffected, those use
  full-screen intents, which this setting doesn't gate.
- **Bluetooth Auto-Disable not firing**: two independent causes.
  1. Idle was counted in 60s loop passes, but `sleep` runs on
     `CLOCK_MONOTONIC`, which doesn't advance while the device is suspended -
     so the counter measured *awake* time only and overnight, when this matters
     most, barely moved. Idle is now a wall-clock (`date +%s`) deadline.
  2. Connection detection counted any `dumpsys bluetooth_manager` line that
     carried a MAC address and the word "Connected" without the literal
     "NotConnected" - which also matched ordinary *disconnection* log lines, so
     the timer got stuck permanently right after you finished using a device.
     It also treated merely *registered* GATT clients (any app doing a BLE
     scan) as a live connection. Detection now keys on the adapter's own
     `AdapterProperties ConnectionState` (which covers LE-only devices such as
     a watch), the A2DP/Headset active device, `mIsPlaying`, and AVRCP's
     volume-table `Connected` marker.
  The disable itself is now verified rather than fire-and-forget: it confirms
  the radio actually went off, retries via `svc bluetooth disable`, and logs to
  a small rotating `/data/adb/.bt_idle.log` so a missed shutdown is
  diagnosable after the fact.
- **Doubled / wrongly capitalized letters after switching apps**: Auto-Focus
  inserts the triggering character with `ACTION_SET_TEXT`, but never told the
  IME where the caret ended up - so the keyboard went on believing the cursor
  sat at offset 0 of an empty field, inserting the next letter at the front and
  auto-capitalizing it (caps-mode at offset 0 reports "start of sentence").
  Every insertion now follows up with `ACTION_SET_SELECTION` to the end of the
  text. On top of that, keys pressed while an insertion was still in flight
  (it can wait up to a second for focus to land) went to the IME in parallel
  and were then overwritten by our `ACTION_SET_TEXT` snapshot; those keys are
  now claimed and written as part of the same insertion, in press order.

### Changed
- **Ticker Notifications**: swiping down on the ticker opens the notification
  shade, instead of the banner silently eating the status bar's own pull-down
  gesture for as long as it's on screen. The banner window is now always
  touchable (previously only when tap-to-open was on) and dismisses itself
  once the shade opens.
- **Accessibility service overhead**, the "spamming accessibility services"
  problem, in three parts:
  - The ticker no longer runs `settings put global ...` (a blocking root shell
    call) on the **main looper** twice per notification. That's the same looper
    `onKeyEvent` is delivered on, and the accessibility key filter only has a
    500ms budget before the system gives up and hands the key to the app
    anyway - i.e. it could turn a single keypress into a duplicated one.
  - The foreground app is now re-derived only on window/windows-changed
    events. It used to run for *every* accessibility event, including the
    `typeViewFocused` ones that fire continuously while typing, at a cost of a
    `windows()` query plus a root-node fetch per window each time.
  - Calculator Keys and Chat Enter-to-Send are pre-filtered against the
    already-known foreground package, instead of each doing a
    `getRootInActiveWindow()` binder round-trip for every digit (any app) or
    Enter (any app) typed. Auto-Focus likewise caches a negative
    "this window has no editable field" result briefly, so typing a word into a
    screen with nothing to focus doesn't re-walk the whole node tree per
    letter, and its injection got its own thread so it can't queue behind
    `wm size` from a per-app scaling switch.

## [2.0.5] - 2026-07-28

### Fixed
- **In-Call Shortcuts, actual root cause**: 2.0.4's diagnostic logging
  confirmed the shortcuts were failing on non-English-locale devices, not
  from a matching-depth issue. `findCheckableByLabel` matched checkable
  subtree text/content-description against hardcoded English substrings
  (`"speaker"`, `"mute"`, `"dial"`), but Google Dialer localizes those labels
  - a Spanish-locale device shows `"Altavoz"`/`"Silenciar"`/`"Teclado"`
  instead, none of which contain the English substrings, so every lookup
  silently returned null. Matching now uses the exact label sets Google
  Dialer itself ships for `incall_label_speaker`/`incall_label_mute`/
  `incall_label_dialpad` across every locale in its own resource table
  (pulled directly from the installed Dialer APK, not guessed), matched
  exactly (case-insensitive, trimmed) instead of by substring. Confirmed
  fixed on a Spanish-locale device. The temporary diagnostic logging added
  in 2.0.4 has been removed.

## [2.0.4] - 2026-07-28

### Changed
- **In-Call Shortcuts**: still reported as non-functional after the 2.0.3
  subtree-search fix, on a device this hasn't been reproducible on directly.
  Rather than guess a third time, this adds temporary diagnostic logging
  (`Q25InCallDebug` tag) to `onKeyEvent` - on every relevant key while the
  Dialer is foreground, logs the checkables found, each one's full subtree
  text/content-description, and which (if any) matched. If you're hitting
  this, please try the shortcuts during a call, then Settings → Debug →
  Export Debug Logs and share the result - the previous two attempts were
  each confirmed against the dialer's real string resources and still didn't
  resolve it, so the actual cause needs a log from the affected device.
  2.0.3 was pulled from Releases since it didn't fix the issue either.

## [2.0.3] - 2026-07-28

### Fixed
- **In-Call Shortcuts regression**: the 2.0.2 label-matching fix rendered
  every shortcut non-functional. The Speaker/Mute/Keypad buttons carry their
  text/content-description on a *child* view (an icon + label as children of
  the checkable container), not on the checkable node itself, so matching
  only the node directly found nothing and clicked nothing. Confirmed against
  Google Dialer's actual string resources (`"Speaker"`, `"Mute"`/`"Unmute"`,
  `"Dialpad"`) rather than guessing again - the label match now searches each
  checkable's full subtree.

## [2.0.2] - 2026-07-28

### Added
- **Export Debug Logs** (Settings → Debug): captures the full current `logcat -d`
  buffer plus a header (app version, device model, Android version, build
  fingerprint) to `Documents/q25toolbox/debug_<timestamp>.log`, shown right
  below the button. Release builds aren't minified, so every module's
  existing `Log.d`/`Log.e` tags already survive as-is - this just makes them
  one tap away instead of requiring a separate rooted logcat-reader app.

### Fixed
- **In-Call Shortcuts**: the Speaker/Mute/Keypad toggles in the in-call action
  bar were identified by a fixed position (index 0/1/2) rather than their
  actual accessibility label. A differently laid-out dialer build/OEM
  customization could shift that ordering, causing the wrong button to be
  clicked - reported as Airplane Mode turning on by itself during calls. Now
  matched by label (`"speaker"`/`"mute"`/`"dial"`), falling back to no click
  at all on a miss rather than guessing.
- **Recents UI Layout not surviving reboot**: the grid patch is a bind mount
  (kernel state only), so it silently reverted to the unpatched launcher on
  every reboot even though the toggle was left on. Now installs a boot
  script (like every other persisted module) that re-applies the mount at
  startup, self-healed by `DaemonMaintenance` alongside the others.

### Removed
- Dead code cleanup: an entirely unused foreground-tracking chain in
  `Q25AccessibilityService` (superseded by inline tracking in
  `onAccessibilityEvent`), `AppScalingController.resFor()`,
  `AssetInstaller.installContent()`, and a fully dead `performDialerAction()`
  helper that used the same by-position anti-pattern fixed above - all zero
  callers. Also removed 17 unreferenced strings (`auto_focus_enabled_label`,
  a rename leftover, plus 16 `info_*` strings from a since-removed InfoScreen
  card) from the base file and all 7 locales.

## [2.0.1] - 2026-07-27

### Added
- **Recents background transparency**: a slider on the Recents UI Layout screen
  controlling how much of the wallpaper shows through behind the grid cards
  (0-100%). Backed by a `q25_recents_scrim_alpha` `Settings.Global` key that the
  patched `RecentsState.getScrimColor()`/`OverviewState.getWorkspaceScrimColor()`
  read live - changing it only needs a Launcher3 restart, no new patch build.

### Fixed
- **Recents grid margins**: the grid rect's top/bottom/left/right insets are
  now genuinely symmetric. The previous fix computed a symmetric *rect* by
  reusing `insets.top` for the bottom margin too, but the real status bar
  height folded into that top inset isn't matched by anything on the bottom,
  so the *visible* gap stayed asymmetric even though the numbers matched;
  each side now mirrors its own real inset (`insets.bottom`, `insets.right`)
  instead. A small proportional top-only offset (`heightPx/10`) centers the
  block within that now-symmetric rect.
- **Recents "live tile" artifact**: opening Recents directly from Home (never
  reproduced from within another app) showed a small, live-updating patch of
  the home screen floating over the grid. Root cause: Android's gesture nav
  renders the most-recently-used task - Home, in this case - as a live
  `SurfaceView` mirror rather than a captured screenshot, for a seamless
  swipe animation; two earlier attempts (workspace scale/translation, and
  suppressing `FallbackRecentsView`'s synthetic Home task entry) didn't
  address this and were reverted/superseded. Fixed by forcing
  `RecentsView.onGestureAnimationEnd()` to call `switchToScreenshot()` +
  `finishRecentsAnimation()` immediately, converting the live tile to a
  normal static screenshot instead of leaving it live.
- **Recents transition speed**: cut from 250ms to 100ms (and the gesture-nav
  variant from 380ms to 140ms) in both `RecentsState` and `OverviewState`.
- **Status bar background color**: didn't reliably follow dark/light mode,
  same underlying cause as the earlier icon-tint fix (`Theme.DeviceDefault.
  DayNight` doesn't reliably resolve day/night state on this ROM) - only the
  icon tint had an explicit override before. Now the status bar background
  is also set explicitly from the current Compose `MaterialTheme.colorScheme.
  background` on every recompose.

## [2.0] - 2026-07-27

### Added
- **Recents UI Layout** (`RecentsTweaksController`): a surgical binary patch to
  `SearchLauncherQuickStep.apk` (the AOSP/QuickStep launcher that provides
  gesture-nav Recents on this device regardless of default home app) that forces
  the real two-row Grid Recents overview at native 208 DPI, without changing
  screen density or `DeviceProfile`'s tablet status for the workspace/hotseat.
  Forces `isTablet` and the `ENABLE_GRID_ONLY_OVERVIEW` feature flag true at
  every read site scoped to Recents/Overview code (`RecentsView`,
  `BaseActivityInterface`, `TaskView`, and ~15 supporting classes - deliberately
  never in `DeviceProfile` itself), and backfills the grid-mode dimens (row
  spacing, side margins, grid icon size) that are `0` on the phone resource
  bucket, since simply forcing the boolean flags alone produced a broken
  "snake" layout with zero visual spacing. Bundled as an app asset and applied
  via a bind-mount over the read-only `/system_ext` launcher, toggleable and
  fully reversible; includes "Restart Launcher3" / "Restart SystemUI" actions
  (a hard `kill -9` on the real PID - `am force-stop` is a no-op for persistent
  processes like SystemUI, verified on-device).
- **"Screen" tab**: a new top-level section (Extra Dim, Per-App Display
  Scaling, Recents UI Layout) alongside Keyboard/System/Network/Settings.

### Changed
- **Proximity Sensor Test** merged into **Proximity Sensor Workarounds**
  (`CallScreenRecoveryScreen`): the live sensor/Lux monitor and OEM factory
  test launcher now live alongside the auto-recover/respawn-keyboard controls,
  instead of being a separate module. The factory test screen was confirmed
  (via decompiled OEM smali) to be a raw diagnostic readout only - there is no
  exposed calibration control, so the module no longer implies otherwise.
- **In-Call Shortcuts** moved from the System tab to the Keyboard tab.

### Fixed
- The Recents grid patch toggle didn't restore original behavior reliably:
  every app process (including this one) gets its own private mount namespace
  on this ROM, so a bind mount/unmount performed in this app's own root shell
  was invisible to `com.android.launcher3`'s namespace, and this app's own
  `mount` status readback only ever saw its own phantom copy. Every mount
  operation and status check now runs inside PID 1's (the real, global) mount
  namespace via `nsenter`, matching the pattern `TelemetryController` already
  used for `/data/data` visibility.

## [1.3.1] - 2026-07-27

### Fixed
- **Ticker Overlay Layout**: Adjusted Z-order so the app icon container stays visible on top while notification text scrolls underneath it behind an opaque background matching the ticker's color.
- **Ticker Colors & Icon Packs**: Fixed gray ticker banners by reading the app's raw APK icon resources directly to extract brand colors, bypassing system/launcher icon pack overlays. `notification.color` is also preferred when set by notifying apps.
- **Category Filtering**: Added smart fallback category resolution (inspecting `MessagingStyle`, `CallStyle`, `MediaSession`, `Progress` extras and package identifiers) to ensure category filters work even for apps that omit `notification.category`.
- **Heads-Up for Blocked Notifications**: Fixed an issue where blocked categories/apps auto-dismissed heads-up popups after 600ms; blocked notifications now naturally display as standard SystemUI heads-up popups for their full normal duration.
- **Ongoing Notifications**: Expanded ongoing notification detection and allowed user-enabled ongoing notifications to bypass the minimum importance floor filter.

## [1.3] - 2026-07-26

### Fixed
- Settings tab wasn't scrollable, so content below the fold (contributors,
  about section) was unreachable on-screen. Added the missing
  `verticalScroll` modifier.
- Translated the remaining hardcoded English strings across all 7 locales:
  the Bluetooth/Location Auto-Disable, Global Telemetry Block, BesLoudness,
  Extra Dimming, Calculator Keys, Chat Enter-to-Send, and Per-App Keyboard
  Block screens, plus the shared "Search apps"/"Show system apps" app-list
  picker chrome they (and Auto-Focus) depend on.

## [1.2] - 2026-07-26

### Added
- **Ticker Notifications** (`TickerController` + `TickerOverlayController`): a
  "Super Status Bar"-style scrolling banner across the top of the screen for
  new notifications instead of a heads-up popup, which is turned off
  system-wide (`heads_up_notifications_enabled`) while this is on.
  Notification listener access is granted via root (`cmd notification
  allow_listener`), no manual "Notification access" screen needed. The
  banner itself is a `TYPE_ACCESSIBILITY_OVERLAY` window (needs the
  accessibility service enabled, not the "draw over other apps" permission)
  so it actually renders above the real status bar - confirmed by
  decompiling Super Status Bar (`com.tombayley.statusbar`) with `apktool`,
  since the more obvious `TYPE_APPLICATION_OVERLAY` renders beneath it on
  this device regardless of window flags.
  Configurable: tap-to-open, minimum priority, per-app/category blocklists,
  whether ongoing notifications get a ticker, lines of text shown, scroll
  speed/start delay, and background color (fixed preset, muted app-icon
  color via `androidx.palette`, or Android 12+ Monet).

### Fixed
- Status bar icons stayed white (invisible) in light mode - `Theme.
  DeviceDefault.DayNight` doesn't reliably flip `isAppearanceLightStatusBars`
  on this ROM, so `MainActivity` now sets it explicitly from the current
  Compose theme.

## [1.1] - 2026-07-25

First release out of beta.

### Added
- **BesLoudness** (`BesLoudnessController`): a new System-tab module toggling
  the vendor speaker loudness-enhancement DSP, with the same manual
  toggle + optional night schedule pattern as Extra Dim. Uses
  `AudioManager.setParameters("SetBesLoudnessStatus=0/1")` - the actual
  live control confirmed by watching `logcat` against the stock Settings
  "Sound Enhancement" screen - not the vendor persist prop that looked like
  the obvious target but does nothing audible. The schedule daemon is a
  plain shell script that can't call `AudioManager` itself, so it hands off
  to the app via `am broadcast` to a new `BesLoudnessReceiver`.
- **Auto-disable Location** (`LocationIdleController`): mirrors Bluetooth
  Auto-Disable for Location, same configurable idle timeout.
- **Proximity Sensor Workarounds** screen: auto-recovers the screen a few
  seconds after a call genuinely ends (checked against `dumpsys telecom`,
  not just window visibility) if it's still dark, plus a manual "Respawn
  keyboard now" action for when a stuck proximity sensor also takes the
  physical keyboard's i2c driver down with it. The two are deliberately not
  paired automatically - doing so was found to crash the kernel.
- App logo (reusing the launcher glyph, tinted to the Material You theme)
  atop the Settings tab.

### Fixed
- **Daemon self-heal only checked "is it alive," not "is it current"**: a
  watchdog left running an older build's script looks identical to a healthy
  one from the outside (it holds its PID lock and loops forever either way),
  so it could silently stop enforcing anything after an app update and never
  get flagged. Extra Dim, BesLoudness, Global Telemetry Block, Bluetooth
  Auto-Disable, and Location Auto-Disable now compare the installed script's
  actual content against what today's app would install
  (`AssetInstaller.matchesAsset`), and a new `DaemonMaintenance.sweep()`
  runs this check for every enabled module once per app launch - not just
  when a user happens to open that module's own screen - and removes
  daemons left behind by features that are now hidden (DT2W).
- `bt_idle.sh` / `dt2w.sh` watchdogs: same PID+cmdline lock hardening Extra
  Dim/Telemetry got in 1.0-beta14, closing the same false-positive-on-reused-
  PID failure mode there too.
- Keyboard sometimes stopped responding after a proximity-sensor-stuck call;
  root-caused to a kernel crash from pairing the keyboard's i2c respawn with
  a forced screen wake in the same automatic pass - see Proximity Sensor
  Workarounds above.

## [1.0-beta14] - 2026-07-17

### Added
- **Settings tab**: a new bottom-nav section with an Updates card (real
  download + install-as-root, not just a "new version" link, with proper
  version ordering so e.g. `beta9` isn't misjudged newer than `beta14`), a
  Quick Access section (Accessibility Service / Input Method shortcuts, moved
  out of Info), a Contributors row pulled live from GitHub, and an About
  section. Ported from Key2Toolbox.
- Settings tab translated across all 7 supported languages.

### Fixed
- **In-call Mute/Speaker occasionally not responding**: auto-focus ran before
  the in-call shortcuts handler and could swallow the M/currency-key press
  first whenever the call screen had any unfocused editable node in its tree.
  In-call shortcuts now gets first refusal on the in-call action bar; other
  dialer screens (pre-call dial pad, contact search) still fall through to
  auto-focus as before.
- **Dialpad digit presses sometimes not registering**: digit routing injected
  keys via `input keyevent`, which is unreliable immediately after the
  dialpad's open/visibility transition. Now inserts directly through the
  accessibility API (`ACTION_SET_TEXT`), the same reliable path auto-focus's
  own text insertion already used.
- **Extra Dim's night schedule silently stopping for good**: the watchdog's
  PID-lock check could false-positive on an unrelated process that reused the
  same PID after a reboot, causing the daemon to see "already running" and
  exit immediately - permanently, since nothing else was watching. Lock check
  now also confirms `/proc/$PID/cmdline` still names the same script, the
  daemon detaches via `setsid` so it survives its launching root shell being
  recycled, and the Extra Dim screen self-heals (relaunches) if it finds the
  daemon dead on open.
- **Global Telemetry Block** had the identical watchdog-death bug as Extra
  Dim above - same fix applied (PID+cmdline lock, `setsid`, self-heal).
- **Info tab flashing empty and re-fetching every time you switched away and
  back**: its device/battery data lived inside the tab's `when` branch, which
  gets disposed and recreated on every switch. State (and scroll position)
  now survives at the `HomeScreen` level instead.

## [1.0-beta11] - 2026-07-06

### Added
- **Battery Usage screen**: a new screen under Battery Health shows a real
  per-app battery estimate (percentage and mAh, since last charge), read
  directly from the system's own power model via root. Works even though the
  native Settings "Battery usage" screen never populates on this device (it
  additionally requires a full-charge signal the charging driver never
  reports).
- **Recents (BlackBerry key) remap option**: the dedicated recent-apps/
  task-switcher key can now be reassigned to Ctrl alongside Currency and
  Right Shift.
- **IME Suggestion Shortcuts**: Ctrl+W/E/R picks suggestion 1/2/3 from the
  physical keyboard's candidate strip (BlackBerry Keyboard, Harpocrat, and
  similar). Only acts when a suggestion is actually showing.
- **Round clock time picker for Extra Dim's schedule**: replaced the
  scrollable hour-chip rows with a proper 24-hour dial, and the schedule now
  supports any time of day (e.g. 00:35), not just whole hours.

### Fixed
- **Auto-focus getting stuck after losing focus mid-session** (e.g. tapping a
  back arrow, touching the screen elsewhere in the same app): replaced a
  "have we tried already" flag with a live check of whether a text field is
  actually focused, so it naturally retries whenever focus is genuinely lost.
- **Auto-focus not working in Gmail/Maps, or landing on the wrong element**:
  the check for "is something already focused" was matching non-editable
  widgets those apps focus by default (a list item, the map surface). Now
  only counts an actual text field as "already focused."
- **Auto-focus silently failing in some apps (needed two keypresses)**: the
  previous approach re-simulated the triggering keypress after focusing,
  which turned out unreliable - confirmed via logging that the character
  never actually landed in some fields, and the simulated event didn't even
  re-enter our own key handling like a real press does. Now sets the field's
  text directly through the Accessibility API instead, sidestepping IME/
  input-connection timing entirely.
- **Dialer's physical letter keys typing the letter instead of the phone
  digit** (a regression from the fix above): the generic text-insertion path
  now maps letters to their phone-keypad digit (F → 6) when the target is
  the dialer, matching the existing in-call shortcut mapping.
- **Long delay switching apps that use the per-app keyboard block** (e.g. the
  dialer), which could take up to ~3 seconds and made the first keypress
  after switching apps get lost: IME switching now runs on its own dedicated
  thread instead of sharing one with the slower auto-focus/dialpad polling
  logic, cutting the real end-to-end delay to a few hundred milliseconds.
- **In-call dialpad needing two presses for the first digit**: the digit
  handler assumed the dialpad was already open; now it verifies the dialpad
  actually finished opening (polling, not a fixed guess) before injecting.
- **Key-remap corruption when switching source keys while enabled**: the
  boot script unmounted the old keylayout override *before* unbinding the
  driver, so the old bind-mount hadn't actually released yet when the script
  went to copy the "original" file - reading through a stale or deleted
  mount instead. Reordered to unbind first, matching the sequence already
  used by the disable path.
- **Slight lag on the lockscreen PIN pad**: ported the leaner approach from
  the original `q25pininput` project - looking up the pressed digit's button
  directly by resource id from the root, instead of first scoping into an
  intermediate PIN-pad container via a manual tree walk.
- **Misleading charge-cycle count** on the Battery Health card: the MTK gauge
  driver reports a static, non-incrementing value (always 1) with no
  alternate source on this hardware, so it's no longer shown (the
  capacity-based health percentage, which is accurate, stays).
- Leaked Dutch words in the Catalan and Spanish translations of the Key
  Remap screen's description.
- Missing translations for the Recents key-remap option and the IME
  Suggestion Shortcuts screen, across all 7 supported languages.

### Changed
- **Normalized every screen's header** to a single row (back arrow + title),
  matching the newer per-app-picker screens' style.
- **Per-app picker screens** (Auto-focus, Per-App Keyboard Block, Per-App
  Display Scaling): only the search field stays pinned while scrolling now;
  the header, switch, and description scroll away with the list so more of
  it is visible at once.

## [1.0-beta10] - 2026-07-05

### Fixed
- **DT2W degrading SystemUI after a few hours**: the watchdog forked `date`
  and `cat` on every single touch anywhere on the device (not just wake
  gestures), continuously, for as long as it ran. Rewritten to do all timing
  and state inside one persistent `awk` process fed by `getevent`'s own
  timestamps, so no subprocess is spawned except the rare actual wake action.
- **Typing lag and occasional double-typed characters in auto-focus apps**:
  a leftover `autoFocusDone` flag was set but never checked, so every
  keystroke in an auto-focus-enabled app (Gmail, Maps, banking apps, browser)
  redid a full window-tree search even after the field was already focused.
  Now the focus attempt only ever runs once per app-foreground session, which
  also removes the race where a fast second keypress could queue its own
  overlapping focus-and-reinject before the first one had landed.

## [1.0-beta9] - 2026-07-05

### Added
- **Recents key remap option**: the dedicated recent-apps/task-switcher key
  (BlackBerry key) can now be reassigned to Ctrl alongside the Currency and
  Right Shift options.
- **Update check**: the Info screen now checks GitHub for a newer release on
  load and shows a tappable link to the release page when one is available.

### Fixed
- **Auto-focus in Maps/Gmail**: search boxes that activate via click rather
  than accessibility focus (Google Maps' omnibox, Gmail's search bar) are now
  correctly detected and typed into, instead of silently failing.
- **Auto-focus in browsers**: when a WebView page has no input fields, typing
  no longer falls through to focus the browser's own address bar.
- **Key-remap script for 3+ digit scancodes**: the boot-script's keylayout
  edit now tolerates the layout file's variable column spacing, which
  previously made 3-digit scancodes (like the Recents key) silently fail to
  remap.
- **Lockscreen PIN input lag**: the PIN-button lookup no longer keeps walking
  the whole keypad tree after finding an exact resource-id match.

## [1.0-beta8] - 2026-07-05

### Added
- **Info-screen access status**: the Access card now reports the current root,
  accessibility-service, and IME state at a glance, and the related rows open
  the relevant Android settings screens directly.
- **Key remapping improvements**: spare hardware keys can be reassigned to
  Ctrl/other modifiers and applied live with persistent boot-script support.
- **Auto-focus input**: the app can now focus the first editable field in
  selected apps, including the Google Phone dialer when it opens.
- **In-call shortcuts for Google Phone**: press M to mute, $ to toggle the
  speaker, the dialer opens automatically for calls, and numeric keys can be
  routed directly to the dialer keypad.
- **Improved beta versioning**: the app version name and code now match the
  beta8 release so update trackers such as Obtainium can detect the new build
  correctly.

### Changed
- Simplified the Access card wording while keeping the accessibility and IME
  shortcuts clear.
- Added localized strings for the new Info-screen copy in the existing supported
  languages.

## [1.0-beta7] - 2026-07-05

### Added
- **Complete key-remap redesign**: remapping is now applied through the
  keyboard layout itself, with live reload via driver unbind/rebind and a
  persistent boot script for future reboots.
- **Expanded localization**: translated the main UI strings into Catalan,
  German, Spanish, French, Italian, Dutch, and Portuguese.

### Changed
- Cleaned up the accessibility-service key handling to reduce soft-intercept
  overhead while keeping the remap behavior intact.

## [1.0-beta6] - 2026-07-05

### Added
- **Hardware-key remap to Right Ctrl**: a spare key (Currency or Right Shift)
  can now be remapped to Right Ctrl directly from the app.
- **New Key Remap screen**: an in-app screen exposes the remapping option with
  simple on/off controls.

### Changed
- Integrated the remap feature with the newer string-resource translation flow
  so the UI is easier to localize and maintain.

## [1.0-beta5] - 2026-07-04

### Fixed
- **More stable per-app scaling**: improved the foreground/window tracking logic
  so scaling behaves more reliably across apps.
- **Lockscreen reset and taskbar suppression**: fixed the reset path when the
  screen locks and prevented the Android taskbar from appearing after scaling.

### Changed
- Added additional guards around scaling commands, including a busy-state guard
  and timeouts to prevent shell stalls while applying resolution changes.

## [1.0-beta4] - 2026-07-04

### Added
- **ZRAM** control (re-added from Key2 Toolbox, MTK-adapted): compressed-swap
  size (Off / 2 / 3 / 4 / 6 / 8 GB for the Q25's 12 GB RAM), compression
  algorithm (kernel-supported only: lzo/lzo-rle/lz4/zstd) and swappiness.
  Saves for next boot; "Apply now" reinitialises zram0 live behind a
  confirmation. No Qualcomm post-boot wait (the Q25 is MediaTek). The live
  swapoff/reset/mkswap/swapon sequence was verified on-device.
- **Key2 App Spoof** (`ProdFixController`): installs wumbomumbo's BBProdFix Lite
  as a KernelSU/Magisk module into `/data/adb/modules/bb-prodfix/` (bundled in
  `assets/bbprodfix/`) - `system.prop` spoofing `ro.product.*` to KEY2/
  blackberry/bbf100, plus the `com.blackberry.only` shared library BB-only apps
  require. Enabling prompts a reboot; disabling flags the module for removal.
  Delivered as a module because both pieces only work applied at boot from a
  systemless overlay. Jar copy verified binary-intact through the app's
  installer.

## [1.0-beta3] - 2026-07-04

### Added
- **Key Remapper** - generalises the old "Right Shift → Ctrl" module. Each of
  the five modifier keys (Left Alt, Left/Right Shift, Right SYM, Currency) can
  be remapped to Default / Ctrl / Shift / Alt / Meta / Tab, and the currency
  key's typed symbol can be personalised (` ` ` / $ / € / £ / ¥ / ₹ / ₩ / ¢).
  Applied by rewriting `Generic.kl` (scancode → keycode) and `Generic.kcm` (the
  GRAVE `base:` char) and reloading the i2c keyboard driver. Scancodes sourced
  from the pastiera Q25 map and verified on-device.
- **Custom resolution** in Per-App Display Scaling: targets are now full
  width×height (not just squares), with presets from q25-res-changer (720×772 …
  720×1440) and a Custom… dialog to enter any W×H. Storage moved to `pkg=WxH`.

### Notes
- **MTK Analog Audio Fix** (invalidsudo) was evaluated: the Q25 is the exact
  target hardware (MT6789/Helio G99 + MT6366) and `tinymix` runs, but
  `Headset Volume` already reads a calibrated `31 31` (not the uncalibrated
  `0 0` the fix targets). That fix is for non-stock ROMs/GSIs that drop the
  factory calibration; the Q25's stock BenOS already sets it, so the fix was
  not implemented.

## [1.0-beta2] - 2026-07-04

On-device debugging of the ported modules against the actual Q25 (BenOS/MTK
Android 14) hardware. Several modules were fixed once the real mechanism was
found; two were dropped as infeasible on this hardware.

### Fixed
- **Right Shift → Ctrl** now targets `Generic.kl`, not `Q25_keyboard.kl`. The
  keyboard resolves its key *layout* to `Generic.kl` (confirmed via `dumpsys
  input`), so the old edits had no effect. Also rebinds the i2c keyboard driver
  to reload the layout live.
- **Double-Tap to Wake** is now a software watchdog. The Q25 has no
  hardware/driver gesture-wake and ignores `double_tap_to_wake`, so a daemon
  watches the touchscreen via `getevent` and injects `KEYCODE_WAKEUP` on a
  double-tap. Adapted from nozerorma/q25-double-tap-wake and reworked for
  stability (cheap `lcd-backlight` screen-state read, idempotent
  `KEYCODE_WAKEUP` instead of `KEY_POWER`) to avoid that project's crash.
- **Global Telemetry Block** is now a watchdog daemon (re-scan every 30 min via
  `nsenter` into the init mount namespace) instead of a one-shot boot pass,
  since apps re-enable Crashlytics at runtime.

### Changed
- **Per-App Display Scaling** reworked: `am compat DOWNSCALE_*`, GameManager
  downscale and `wm density` are all no-ops on this ROM (verified). Only
  `wm size` works, so scaling is now per-app by foreground-switching the global
  resolution via the accessibility service (square-resolution presets), with a
  reset to native on exit.
- **App-list screens** (Per-App Keyboard Block, Per-App Display Scaling) got a
  compact collapsing top bar (title inline with Back), a 3-dot overflow menu
  with a **Show system apps** toggle (off by default), and list-only scrolling
  so the search/controls stay pinned on the small square screen.
- **Renamed** `Key2AccessibilityService`/`Key2PassthroughIme` → `Q25…`, prefs
  file `key2tweaks` → `q25tweaks`, and stripped the dead BlackBerry-Key2 Nav
  Lock code (it targeted a `0dbutton`/Synaptics sysfs node absent on the Q25).

### Removed
- **Adaptive Keyboard Backlight** - the Q25's `bbqX0kbd` (i2c_puppet) keyboard
  exposes no host-controllable backlight (no `/sys/class/backlight` node, no
  `/dev/i2c`); it's set only by the firmware combo Sym + Right-Shift + 1..9.
- **Increase Volume Steps** - raising `ro.config.*_vol_steps` broke volume
  control above the default step count on this device.

## [1.0-beta1] - 2026-07-03

Initial Q25 Toolbox release - ports Key2 Toolbox to the Zinwa Q25. Package
renamed `com.kgr.key2toolbox` → `com.kgr.q25toolbox`, version reset to
1.0-beta1 since this is now a separate app for different hardware.

### Added
- **Chat Enter-to-Send** and **Calculator Keys** (Keyboard tab): physical-key
  fixes ported from [nozerorma/q25-input-helper](https://github.com/nozerorma/q25-input-helper).
  Chat Enter-to-Send makes a plain Enter post the message (Alt/Shift+Enter for
  a newline) in Messages, WhatsApp, Telegram, Signal, Element/Matrix,
  Mattermost, ChatGPT and Perplexity; Calculator Keys route number/operator
  keys to the AOSP/Google Calculator. Both run off the existing accessibility
  service (no root), gated by `key2tweaks` prefs and off by default. The
  handler classes live under `inputfix/` as Java, copied near-verbatim from the
  source app.
- **Adaptive Brightness (One-Shot)** (`OneShotBrightnessController`): a root
  watchdog daemon (`service.d/one_shot_brightness.sh`) that measures ambient
  light once each time the screen wakes, then holds that brightness steady in
  manual mode until the next screen-off - reproducing LineageOS's one-shot
  auto-brightness on this ROM, which lacks the LineageSettings framework flag.
  It reads the committed brightness from `dumpsys display` and clamps to a
  minimum so a dark reading can't blank the screen. Disabling restores normal
  continuous adaptive brightness.
- **Extra Dim schedule** (`ExtraDimController`): a "Auto Night Dim" section
  that turns Extra Dim on/off at a chosen start and end hour every day, via a
  `service.d/extra_dim_schedule.sh` watchdog (only writes on a transition, so
  a manual toggle in between isn't immediately overwritten).
- **Increase Volume Steps** (`VolumeStepsController`): raises
  `ro.config.media_vol_steps` / `ro.config.vc_call_vol_steps` above their
  stock defaults for finer-grained volume control. Applies live via KernelSU
  `resetprop` and persists via `service.d/volume_steps.sh`.
- **Extra Dimming** (`ExtraDimController`): toggle + 0-100% intensity slider
  for Android's built-in "Reduce Bright Colors" accessibility feature, to dim
  below the system's normal brightness floor.
- **Per-App Display Scaling** (`AppScalingController`): per-app resolution
  downscale via the compat-framework `DOWNSCALE_*` change IDs, to force a
  phone-sized layout on apps that misbehave at the Q25's 720×720/sw554dp
  screen.

### Changed (hardware adaptations for the Q25)
- **Right Shift → Ctrl remap**: Key2's `/vendor` remount + in-place `sed` on
  `stmpe.kl` doesn't apply here (different partition, different keylayout
  file). Now bind-mounts a modified copy of `Q25_keyboard.kl` (key 54) over
  the read-only original, and unbind/rebinds the i2c keyboard driver for the
  change to take effect live.
- **Keyboard backlight**: now targets the Q25's single `bbq20kbd-backlight`
  class device instead of the Key2's three separate LED nodes.
- **Double-Tap to Wake**: now uses the standard `double_tap_to_wake` secure
  setting instead of a raw touch-driver sysfs write - the Q25's driver
  honors it directly.

### Removed (Key2-specific, not applicable to the Q25)
- **Keyboard Nav Lock** - capacitive nav buttons (`0dbutton` sysfs node) that
  this locked don't exist on the Q25.
- **5GHz Hotspot Workaround** - was specific to the Key2's WiFi regdomain
  channel tables.
- **CPU Performance Tuning** - tuned Key2-specific Schedutil/CAF sysfs paths;
  not re-verified against the Q25's cpufreq layout.
- **ZRAM** - not carried over for this initial release.

## [4.2-beta1] - 2026-06-28 (Key2 Toolbox)

### Added
- **Network tab** — new bottom-bar section grouping all network-adjacent tweaks.
- **CPU Performance Tuning** (`PerformanceController`): tunes the Schedutil
  `up_rate_limit_us` on the LITTLE cluster (policy0) and the CAF input-boost
  frequency/duration via `/sys/devices/system/cpu/cpu_boost/`. Settings apply
  live and persist via `service.d/cpu_performance.sh`; the script waits for
  `init.svc.qcom-post-boot` to finish so it wins the race against the Qualcomm
  post-boot tuner.
- **Global Telemetry Block** (`TelemetryController`): scans every installed app
  for `com.google.firebase.crashlytics.xml` and sets
  `firebase_crashlytics_collection_enabled` to `false`. Runs once at boot
  (after a 15-second delay so app data directories exist) and can also be
  applied live from the screen, which reports how many apps are affected vs
  already blocked.
- **Wearable Power Saver** (`WatchController`, formerly Galaxy Watch module):
  lists all wearables registered in GMS's `connectionconfig.db` (watches,
  trackers, any GMS-paired device) and lets you toggle each into **Dormant**
  mode. Dormant devices have `connectionEnabled = 0` written to the GMS
  SQLite database, stopping GMS from firing Bluetooth reconnect alarms for
  out-of-range devices. GMS is force-stopped to pick up the change immediately.
  A `service.d/wearable_dormant.sh` boot script re-applies dormant state for
  any selected MACs, since GMS can reset the field on a cold boot.
- **Bluetooth Auto-Disable** (`BtIdleController`): installs a watchdog daemon
  (`service.d/bt_idle.sh`) that turns Bluetooth off after a configurable
  timeout (5 / 10 / 15 / 30 / 60 min, default 15) with no device connected.
  Uses five detection strategies against `dumpsys bluetooth_manager`: device
  table status, active A2DP/Headset device, `mIsPlaying` flag, profile
  connection state, and GATT client/server map entries. Connecting any device
  resets the timer. A PID lock prevents stacked instances.

### Changed
- **ZRAM UI defaults** updated to `lz4` compression, 3 GB size, and
  swappiness 40 — values confirmed optimal for this device.
- **Boot script race conditions fixed** for `force_us_wifi.sh` and
  `adb_wireless.sh`: both now wait for `init.svc.qcom-post-boot` to reach
  `stopped` before applying settings, preventing the Qualcomm post-boot script
  from overwriting them.
- **Wearable module generalised**: previously hardcoded for Galaxy Watch; now
  reads all paired GMS wearable devices dynamically from `connectionconfig.db`.

## [4.1-beta4] - 2026-06-22 (Key2 Toolbox)

### Added
- **Bottom navigation** with three sections: **Info / Keyboard / System**.
- **Info** landing screen: device (model, Android, LineageOS, security patch,
  kernel, build), battery (level, status, health, temperature, voltage,
  technology, capacity-health % and charge cycles from sysfs), and live root +
  accessibility-service status.
- **Per-App Keyboard Block**: in selected apps, physical key presses reach the
  app directly instead of the BlackBerry IME, by switching to a bundled
  do-nothing passthrough IME (`Key2PassthroughIme`) while the app is foreground
  and restoring the previous IME on exit.
- **5GHz Hotspot Workaround**: forces the WiFi region to US (live + persisted
  boot script) so 5GHz SoftAP works, since EU regdomains expose no 5GHz AP
  channels on this build.
- **Material You (Monet)** theming that follows the system light/dark setting.

### Changed
- Per-app keyboard block now switches IME instead of toggling
  `show_ime_with_hard_keyboard` (which didn't actually stop the BlackBerry IME
  from intercepting keys).
- Fixed scrolling glitches by letting the `Scaffold` own the system-bar insets
  instead of each screen re-applying them.

### Removed
- **Audio FX** (system-wide EQ / BassBoost / LoudnessEnhancer) and its
  `MODIFY_AUDIO_SETTINGS` permission. The in-app, userspace `AudioEffect`
  approach was always a compromise (the EQ ate headroom and the makeup-gain
  compressor pumped). **NLSound** does the job better by operating at the audio
  HAL level, so the in-app audio mods are dropped in its favour.

### Notes
- WiFi hotspot on this build only starts with **WPA2** (WPA3/SAE fails with
  `UNSUPPORTED_CONFIGURATION`); the empty EU 5GHz AP regdomain and the SAE
  failure are ROM/driver-level and tracked upstream.
