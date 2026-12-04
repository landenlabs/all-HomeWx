# HomeWx log files

HomeWx writes its own log file so an unattended tablet that loses the app still leaves a record.
Logcat's ring buffer wraps within an hour or two, and Crashlytics never sees the OS kill an app.
Firebase Crashlytics only reports uncaught Java/Kotlin exceptions and handled non-fatals. It misses
OS kills (low-memory killer, Samsung app sleep), native crashes, and ANRs before Android 11.

## Where the files are

| File | Purpose |
|------|---------|
| `/sdcard/Android/data/com.landenlabs.all_homewx/files/logs/com.landenlabs.all_homewx.filelog.txt` | Current log |
| `.../logs/com.landenlabs.all_homewx.filelog.txt.gz` | Previous log, gzipped when the current one passed 10 MB (only one kept) |
| `/data/data/com.landenlabs.all_homewx/files/process_heartbeat.txt` | Private heartbeat used to report how the previous run ended |

No permission is needed. adb can pull the app's external files directory without root.

## Commands (tcsh)

Pull the logs:
```
adb pull /sdcard/Android/data/com.landenlabs.all_homewx/files/logs
```

Follow the file live:
```
adb shell tail -f /sdcard/Android/data/com.landenlabs.all_homewx/files/logs/com.landenlabs.all_homewx.filelog.txt
```

Show only the lifecycle and memory lines:
```
grep -E "START|PREVIOUS RUN|EXIT REASON|FATAL|Memory|onTrimMemory|onLowMemory" com.landenlabs.all_homewx.filelog.txt
```

Release builds send only ERROR to logcat. To restore full logcat output without a rebuild or restart
(picked up within a minute):
```
adb shell setprop log.tag.HomeWx VERBOSE
```
Back to the build default:
```
adb shell setprop log.tag.HomeWx ""
```
Accepted values are `VERBOSE`, `DEBUG`, `INFO`, `WARN`, `ERROR`, `ASSERT`, and `SUPPRESS` (only
the first letter is checked). The property is cleared on reboot.

Filter logcat to HomeWx:
```
adb logcat | grep HomeWx
```

## What gets written

The file always gets:
- **INFO and above from `ProcessMonitor`:** the start, previous-run, memory and lifecycle lines.
- **WARN and above from every other `ALog` call,** whatever the logcat level is.

Line format: `yyyy-MM-dd HH:mm:ss.SSS/<level> <tag> - <message>`

| Line | When | Meaning |
|------|------|---------|
| `START pid=… version=… built=… device=… sdk=… logcatLevel=…` | Every process start | New process. A new pid means the previous one died. |
| `PREVIOUS RUN pid=… started=… lastAlive=… ranFor=…min lastEvent=[…] -> cause` | Every process start | How the previous process ended, from the heartbeat (see below). |
| `EXIT REASON pid=… reason=… importance=… pssKB=… rssKB=… desc=…` | Start, Android 11+ only | The system's own record, for example `LOW_MEMORY`, `CRASH`, `ANR`, `USER_REQUESTED`. Not available on the Galaxy Tab S3 (Android 9). |
| `Memory pss=… java=… …` | At start, then every 20 min | Memory sample (fields below). |
| `FATAL uncaught exception on thread=…` + stack | Crash | Written synchronously before the process dies, then passed on to Crashlytics. |
| `MainActivity.onCreate/onStart/onStop/onDestroy …` | Activity lifecycle | `onDestroy finishing=true` means the activity was closed. `configChange=true` means a rotation or similar. |
| `MonitorService.onCreate/onDestroy`, `… startForeground failed` | Service lifecycle | The foreground service that keeps polling. |
| `onTrimMemory level=…`, `onLowMemory` | The system asks for memory back | Except for `UI_HIDDEN`, each is followed by a `trim`/`lowMemory` memory sample. |
| `logcat level changed X -> Y (log.tag.HomeWx)` | Property changed | The `setprop` above was picked up. |
| `N log lines dropped, queue full` | Logging burst | The 500-line write queue overflowed. |

### Memory sample fields

All values are KB unless marked MB. A GC runs before each sample, so `java` and `heap` show live
objects rather than garbage.

| Field | Meaning |
|-------|---------|
| `pss` | Total app memory (PSS), the number the low-memory killer weighs |
| `java`, `native`, `graphics`, `code`, `stack` | Breakdown of `pss` |
| `heap=used/max` | Java heap used and the app's heap limit |
| `natAlloc` | Native heap allocated |
| `threads` | Thread count, native threads included |
| `fds` | Open file descriptors. Steady growth means something is never closed. |
| `sysAvail`, `sysTotal`, `sysThreshold` (MB) | Device free memory, total memory, and the level where the system considers itself low |
| `sysLow` | The device is below its low-memory threshold right now |
| `netRcv` | Bytes received by the app since boot |

How to read a trend:
- **`java`/`heap` or `threads`/`fds` climbing across samples** means a leak in the app.
- **Flat app numbers with `sysAvail` near `sysThreshold` before a gap** means the device ran short and the OS chose HomeWx.
- **Flat numbers everywhere, then a gap,** points to Samsung app sleep or Device care. Check
  Settings > Device care > Battery > Sleeping apps.

### Previous-run causes

The heartbeat file is rewritten every minute and on each lifecycle event, so `lastAlive` is
accurate to about a minute.

| Cause text | Meaning |
|------------|---------|
| `ended by uncaught exception` | A crash. The `FATAL` stack is just above it in the file, and it is also in Crashlytics. |
| `device rebooted since (boot at …)` | The last heartbeat came before the current boot. |
| `no exit callback - killed by the OS (low memory / app sleep), force-stop, or update` | The process disappeared with no record: SIGKILL from the low-memory killer or Samsung, a force-stop, or an app update. |

`lastEvent` shows what the app was doing. For example, `MainActivity.onStop` means it had been sent to the
background before it died.

## Logging in code (ALog)

ALog is Dennis's logger. The Kotlin port is vendored from
`~/opt/projects/projects-android/_all/all-Log`, the source of truth, into
`app/src/main/java/com/landenlabs/all_log/alog/` under the same package. Make fixes in all-Log
first, then copy the files over:
```
cp ~/opt/projects/projects-android/_all/all-Log/app/src/main/java/com/landenlabs/all_log/alog/*.kt app/src/main/java/com/landenlabs/all_log/alog/
```

Usage:
```kotlin
ALog.d.msg(this, "hello", " world")          // tag from this: ClassName@hash#Tmain
ALog.i.msg(TAG, "count=", count, " url=", url) // tag string
ALog.w.msg(ALog.TAG_PREFIX, "just the app tag")
ALog.e.msg(TAG, "refresh failed for ", url, e) // trailing Throwable -> stack trace appended
ALog.fi.msg(TAG, "file only")                  // f-levels (fv..fa) write to the file only
```

Rules:
- **Don't pre-concatenate.** Write `msg(this, "a=", a)`, not `msg(this, "a=$a")` or
  `msg(this, "a=" + a)`. ALog joins the arguments only when the level is enabled. Arguments
  are still evaluated at the call, so wrap expensive ones in `if (ALog.d.isLoggable)`.
- **Put the tag first.** Use `this`, a `TAG` string, or `ALog.TAG_PREFIX`. A lone string, as in
  `msg("text")` or `msg("text", e)`, gets an auto tag from the stack, which is slow.
- **Logcat tags are limited to 23 characters.** A longer tag is shown as `HomeWx` with the full
  tag moved into the message, so `grep HomeWx` catches everything.

Levels are set in `ProcessMonitor.start()`:

| Setting | HomeWx value | Effect |
|---------|--------------|--------|
| `ALog.TAG_PREFIX` | `"HomeWx"` | Prefix on every tag, also the `log.tag.` property name |
| `ALog.minLevel` | Debug build VERBOSE, release ERROR, `log.tag.HomeWx` overrides | Logcat output for `v`..`a` |
| `ALog.fileMinLevel` | INFO | File output for `fv`..`fa` |
| `ALog.fileCopyLevel` | WARN | `v`..`a` calls at this level and above are also copied to the file |

## Caveats

- **Long network outages fill the file faster.** Refresh failures log at ERROR with full stack
  traces, so one can rotate the 10 MB file within hours. Only one `.gz` archive is kept, so about
  the last 20 MB survives.
- **Timers pause in deep sleep.** The heartbeat and memory timers run on uptime, so a gap in the
  20-minute samples while the device is idle and unplugged is expected and doesn't mean a crash.
- **The heartbeat file lives in private app storage.** Clearing the app's data deletes it, and the
  next start then reports `PREVIOUS RUN none recorded`.
