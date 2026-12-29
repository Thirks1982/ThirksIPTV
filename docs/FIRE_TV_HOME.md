# Milestone 0A — Fire TV Home stability and unexpected termination diagnostics

**Incident status.** The owner reports intermittent exits from Home on Cube Gen 3. No matching device log, stack or OS reason is available. The cause remains unknown.

## 0.24.17 comparative checks

Use the same populated library, layout and device settings on both builds. Avoid clearing app data. Enter commands separately. The force-stop launch retains disk caches. For a warm return, leave the activity with Home and check that the PID survives.

### Android measurements

```sh
adb shell am start -S -W -n com.thirks.iptv/.MainActivity
adb shell pidof com.thirks.iptv
adb shell input keyevent KEYCODE_HOME
adb shell am start -W -n com.thirks.iptv/.MainActivity
adb shell pidof com.thirks.iptv
adb shell dumpsys gfxinfo com.thirks.iptv reset
adb shell dumpsys gfxinfo com.thirks.iptv framestats
adb shell dumpsys meminfo com.thirks.iptv
adb shell dumpsys media.codec
adb shell dumpsys media.metrics
adb shell 'stat -c %s "$(pm path com.thirks.iptv | head -n 1 | cut -d: -f2)"'
adb shell dumpsys package com.thirks.iptv | grep -E 'versionCode|versionName|DEBUGGABLE'
```

For the production comparison, collect the old build first and install the signed update in place. The stat command reports the installed base APK in bytes, excluding private data and caches. Compare Java Heap, Native Heap and total PSS in the memory report at the same point on Home and during the same playback workload. Use the in-app AV diagnostics for dropped frames, selected tracks and buffering. Android UI frame statistics alone cannot measure video decoder drops.

Reset frame statistics before the navigation sequence and collect them afterwards. Inspect codec and media metrics locally during playback. These are device-wide and availability varies by Fire OS version. Redact private metadata before sharing.

### Application timings

Start this in a separate terminal before launch.

```sh
adb logcat -v threadtime ThirksPerf:I '*:S'
```

Values are milliseconds. Cold launch uses process start. The Home frame checkpoints emit `home_interactive` and `startup_complete`, with `cached_home_usable` when content is available. Confirm the first remote action works. `startup_screen_duration` measures the presentation alone and `live_index_ms` measures each published build. Do not add them to the end-to-end duration. Check the local Home diagnostics for resumes. Android activity launch timing can end before Home accepts input.

## What the audit found

- The existing default JVM handler delegates to Android after writing the exception. Guarded errors also appear in that history. Only the uncaught path marks a fatal JVM event. StartupRecovery covers an unfinished launch and clears at stop or after settling. HomeDiagnostics tracks timings and sampled heap peaks. Neither records how the process died.
- The runtime bypassed the device budget tiers. The new limits respect low RAM and cap artwork, pages and channels at the previous ceilings. Coil still shares one loader and disk cache. Its BitmapFactory decoder now has one or two slots. Adaptive artwork previously decoded the same small sample again on revisits. A trim-aware cache stores 32 colours, without retaining bitmaps. Hero resolution, hardware rendering and the bounded decorative blur are unchanged.
- Add-on refresh had network permits but spawned work per source and per catalogue. A fixed worker pool now reads and refreshes sources, with sequential rows per worker. A disk read could overwrite a newer page after suspension. Publication now checks the current page. Home effects use source and sports configuration keys, publish results after switching back from workers and isolate ordinary loading failures. Cancellation and fatal errors propagate through the new guards.
- These are source findings. No device evidence yet links them to a particular exit. Possible causes include uncaught Java/Kotlin or coroutine failures, Java or native allocation pressure, low-memory kills, main-thread stalls and native renderer or GPU faults. A graphics warning, a trim callback or a missing log alone proves none of these.

## Reading reports

After an incident, launch the app again and open **Settings → Diagnostics → Crash log → Copy safe crash report**. The newest five previous process sessions appear first, followed by the existing exception history. Keep copies local. Session and sample times are Unix milliseconds. Activity recreation in a surviving process does not rotate history.

On API 30+ a record must match PID, process name and the interval from the last persisted sample to relaunch. Android 9 and missing history use lifecycle evidence and the uncaught marker. A stopped process is consistent with ordinary reclamation. A paused process is ambiguous. A foreground interruption may also reflect a reboot, update or force-stop. A signal does not identify a low-memory kill. ANRs can recover without process death.

One conflated IO writer saves at most once per second, with foreground sampling every five seconds and up to three samples and pressure callbacks. Fast changes can be missed, especially before the first write, on immediate background kills or if storage fails. Heap counts exclude some graphics and system allocations. A fatal exception can prevent its own report from being written. No native stack, raw OS description, network identifiers or media titles are collected by the session journal. No Dropbox sync.

## Capture on Fire TV

Enable ADB debugging, connect an authorized computer and accept the device prompt. Use one connected device. In Bash, enter the Fire TV address at the hidden prompt if a connection is needed.

```bash
read -rs -p 'Fire TV address: ' TV_HOST; echo
adb connect "$TV_HOST:5555" >/dev/null
unset TV_HOST
adb get-state
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.model
adb shell pidof com.thirks.iptv
```

In terminal 1, start capture before reproducing. Keep it running through the exit. Avoid PID filtering because system services report kills and ANRs. Raw ADB logs may contain private information. Keep them in a private local directory outside the repo. Redact credentials, tokens, URLs, IPs and personal data before sharing excerpts.

```bash
umask 077
adb logcat -b main -b system -b crash -b events -v threadtime \
  AndroidRuntime:E libc:F DEBUG:V tombstoned:V crash_dump64:V \
  ActivityManager:I ActivityTaskManager:I am_crash:I am_anr:I am_kill:I am_proc_died:I \
  lmkd:V lowmemorykiller:V OpenGLRenderer:W EGL_emulation:W libEGL:W \
  RenderThread:W SurfaceFlinger:W BufferQueueProducer:W '*:S' > fire-home.log
```

In terminal 2, take snapshots during Home use. Repeat with distinct filenames when scrolling artwork or when the UI freezes.

```bash
umask 077
adb shell date
adb shell pidof com.thirks.iptv
adb shell dumpsys meminfo com.thirks.iptv > fire-memory.txt
adb shell dumpsys gfxinfo com.thirks.iptv framestats > fire-frames.txt
```

Immediately after the incident, before relaunching, capture any retained evidence. Then stop terminal 1 with Ctrl+C. Some Fire OS builds restrict DropBox, native tombstones, exit history or particular log buffers. Android's system DropBox service is separate from app cloud sync.

```bash
umask 077
adb shell date
adb shell pidof com.thirks.iptv
adb logcat -b crash -d -v threadtime > fire-crash.txt
adb logcat -b events -d -v threadtime am_anr:I am_crash:I am_kill:I am_proc_died:I '*:S' > fire-events.txt
adb shell dumpsys activity lastanr > fire-anr.txt
adb shell dumpsys dropbox --print data_app_anr > fire-anr-details.txt
adb shell dumpsys dropbox --print data_app_native_crash > fire-native.txt
adb shell dumpsys meminfo > fire-system-memory.txt
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 30 ]; then
  adb shell dumpsys activity exit-info com.thirks.iptv > fire-exits.txt
fi
```

Match the timestamp, app process and PID. Look for FATAL EXCEPTION and its cause, a fatal signal and native backtrace, explicit low-memory kill reasons, or ANR and main-thread traces. Process death alone gives no reason. A surviving PID suggests checking Activity recreation, navigation, rendering or a recovered stall.

## Pending device checks

1. On the next planned performance APK, compare repeated cold launches and Home scrolling with the same catalogue, artwork, settings and network. Record Home timings, memory, frame data and the time of any exit. Repeat with concurrent guide, add-on, video, sports and sync refreshes.
2. Exercise rapid focus changes, hidden or failing rows, source changes, resume and background reclamation. For a controlled background test only, press Home, wait five seconds, run `adb shell am kill com.thirks.iptv` and verify the PID disappeared before relaunch. This is a synthetic kill. It cannot establish an LMK.
3. Check report retention over six process restarts, export privacy, startup recovery and no false crash on Activity recreation. Compare Android 9 fallback with API 30+ OS records. Verify VPN enforcement, single-stream handoff, live and VOD playback, Dropbox sync, remote focus and mobile layout.
