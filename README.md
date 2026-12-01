# Wifi Connect

Android app that connects to an already-saved Wi-Fi network through Shizuku, without needing the password.
It is a workaround for the case where normal apps are refused `getConfiguredNetworks` after an update of the
`com.google.android.wifi` module (seen with MacroDroid's "Connect to network" action and Tasker's "Connect To WiFi").
Other apps trigger it with a broadcast Intent and can get the result back with another broadcast.

> **Note (2026-12-02):** Both apps have started to fix this themselves. The MacroDroid 6.3.1 beta (APK from the
> MacroDroid beta forum thread, not on Google Play yet) adds "Use Shizuku" and "Fake UI touches" to *Connect to
> Network*, and the Tasker developer has provided a test build (not public yet) in
> [issue #83](https://github.com/joaomgcd/TaskerSettings/issues/83). Once these fixes are released, this app will
> probably no longer be needed. It stays available as a workaround until then.

## Install

Download `WifiConnect-v0.1.apk` from the [Releases page](https://github.com/Dimlos-jp/WifiConnect/releases/tag/v0.1)
and open it on the phone to install it (you may need to allow installing from that source).

The release APK is signed with the debug key, so it can only be updated by installing another build signed with the
same key.

Then start [Shizuku](https://github.com/RikkaApps/Shizuku). Requires Android 11 or later.

## Build

You only need this if you want to build the app yourself.

Open the project in Android Studio and build. The Gradle wrapper jar is not included, so if the sync fails, run
`gradle wrapper` once in the project folder. Use a JDK between 17 and 21 for Gradle 8.9.

To install your own build:

```
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A self-built APK is signed with a different key, so uninstall the release APK first.

## Usage

1. Start Shizuku, open the app and tap "Request Shizuku permission", then allow it.
2. Tap "Load saved networks", then tap an SSID to test the connection. The log at the bottom shows which
   `IWifiManager` method signature was used; please include it when reporting a problem.
3. Trigger it from another app with a broadcast Intent:

| Field | Value |
|---|---|
| Action | `local.wificonnect.CONNECT` |
| Package | `local.wificonnect` |
| Class | `local.wificonnect.ConnectReceiver` |
| Extra `ssid` | the SSID to connect to (required) |
| Extra `reply_action` | action of the result broadcast, for example `local.wificonnect.RESULT` (optional) |
| Extra `reply_package` | package that receives the result (optional) |

From adb:

```
adb shell am broadcast -n local.wificonnect/.ConnectReceiver -a local.wificonnect.CONNECT --es ssid "MySSID"
```

**MacroDroid:** use "Send Intent" (broadcast) with the fields above. To read the result, use an "Intent Received"
trigger with the same action as `reply_action`; set `reply_package` to `com.arlosoft.macrodroid`.

**Tasker:** use "Send Intent" with Target set to Broadcast Receiver and the extras `ssid:MySSID`,
`reply_action:local.wificonnect.RESULT`, `reply_package:net.dinglisch.android.taskerm`. To read the result, create
an Event profile (System > Intent Received) with the action `local.wificonnect.RESULT`. The extras become local
variables of the task attached to that profile: `%status`, `%detail`, `%ssid`.

The result broadcast carries `status`, `detail` and `ssid`. `status` is one of `ok`, `requested`, `not_found`,
`failed`, `no_shizuku`, `no_permission`, `error`.

## How it works

Normal apps are refused when they list or connect to saved Wi-Fi networks, but the shell user is not. The app
calls the hidden `IWifiManager` interface through Shizuku's binder wrapper with the shell identity: it lists the
saved networks with `getPrivilegedConfiguredNetworks` (the extras Bundle needs an `AttributionSource` for the
shell uid, otherwise the list comes back empty), looks up the network ID for the SSID, and asks the system to
connect with `connect(null, netId, listener, ...)`. No passphrase is read or sent.

The method signatures change between Android versions, so the methods are found by name and the arguments are
built from the parameter types. The hidden API is reached with
[AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass).

Background: [Tasker Settings issue #83](https://github.com/joaomgcd/TaskerSettings/issues/83) and
[a write-up of the Wi-Fi module change (Gist)](https://gist.github.com/Dimlos-jp/263d200bb54ecc7531d8047dd52e0ef5).

## Status

Early version. Verified on a Pixel 6a (Android 16) and a Pixel 10 Pro (Android 17): listing the saved networks, connecting by SSID, the adb broadcast, and receiving the result in MacroDroid and Tasker.

Not tested: other devices and Android versions, a saved network that is out of range, hidden networks.

## Known issues

- `ok` only means the connection request was accepted by the system, not that the connection is established.
- Shizuku must be running. After a reboot it has to be started again.
- It uses a hidden API through reflection, so it may break with a future Android or Wi-Fi module update.
- The receiver is exported. Other apps can request a connection to a saved SSID, but cannot add networks or read
  passwords.

## Notes

- The SSID must match a saved network exactly (case-sensitive). The same network ID can be listed twice, once per
  security type; the app de-duplicates by network ID.
- `cmd wifi connect-network` can also connect, but it needs the passphrase and adds (or updates) a saved entry with the given parameters.
  This app only selects an entry that is already saved.
