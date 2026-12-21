# Tor VPN for Android

Tor VPN is an independent app for Android phones that routes traffic from selected apps through the Tor network. It has an English interface and a fixed dark theme. The project has no affiliation with the Tor Project.

**[Download Tor VPN 1.0.2 Orbit](https://github.com/rripiiu/tor-vpn-android/releases/tag/v1.0.2)**
[Verification report](docs/VERIFICATION.md) · [Changelog](CHANGELOG.md) · [Security reporting](SECURITY.md)

## Connection screen

<img src="docs/screenshots/orbit-disconnected.png" alt="Tor VPN Orbit Connection screen showing Disconnected, the Connect button, and the selected app count" width="280">
<img src="docs/screenshots/orbit-connecting.png" alt="Tor VPN Orbit Connection screen showing a bootstrap stage and Cancel button" width="280">

Orbit Connection states rendered from the released Compose code in an Android UI test fixture. The selection count and bootstrap progress are sample values used by the fixture.

## Features

- **Per-app routing** with a saved allowlist. Android applies VPN routing at UID level, so apps sharing a UID can share routing behavior.
- **Connection controls** for connect, cancel, disconnect, retry, and automatic reconnection with bounded backoff. Orbit shows the current phase, reported bootstrap progress, and a session timer when connected.
- **Local diagnostics** under **Settings → Local diagnostics**. Copy the latest attempt to inspect stage timings and sanitized outcomes. The app retains the trace in process memory.

## Android compatibility

The APK requires **Android 7.0 (API 24) or later** and includes `arm64-v8a`, `armeabi-v7a`, and `x86_64` native libraries. The minimum SDK and ABIs were checked against the APK and Gradle configuration. The build targets API 36. Live routing on a physical Android device remains unverified.

## Install and use

1. Download the signed APK from the [pre-release](https://github.com/rripiiu/tor-vpn-android/releases/tag/v1.0.2). The release also contains SHA-256 checksums.
2. Open the APK on Android and grant permission to install from that source if prompted. With ADB, use `adb install -r TorVPN-1.0.2-Orbit-candidate.apk`.
3. Open **Apps**, choose at least one app, and tap **Apply**. Eligible apps expose a launcher activity and have Android's Internet permission.
4. On **Connection**, tap **Connect** and grant Android VPN consent. Open a selected app when asked to verify traffic. Use **Cancel** during startup or **Disconnect** after connection.
5. Allow notifications if you want access to status and the Stop action from Android's notification shade.

Version 1.0.2 uses the same signing certificate as the distributed 1.0.1 candidate. An in-place update of that build retains app data and selections. If your installed copy uses a different signing identity, Android requires uninstalling it before installing this APK. Uninstalling clears the app's saved settings.

## Build

Install JDK 17 or 21, Android SDK Platform 36, and Android Build Tools 35.0.0. Set `ANDROID_HOME` to the SDK location or configure the SDK in Android Studio. The included Gradle 8.11.1 wrapper resolves pinned dependencies through Google Maven and Maven Central.

**macOS and Linux**

```sh
./gradlew :app:assembleRelease :app:lintDebug :app:testDebugUnitTest
```

**Windows**

```powershell
.\gradlew.bat :app:assembleRelease :app:lintDebug :app:testDebugUnitTest
```

The unsigned APK is under `app/build/outputs/apk/release/`. Sign your own builds with Android Build Tools and a keystore kept outside the project. An in-place update requires the installed build's signing identity.

## Routing and privacy

`VpnService` installs IPv4 and IPv6 capture routes for the selected apps. The native HEV worker forwards TCP to the embedded Tor SOCKS listener. Apps outside the allowlist ordinarily keep their system route. Android can resume direct routing after the VPN stops or is revoked. This build does not advertise Android always-on VPN support.

The configured DNS mapping supplies synthetic IPv4 answers for supported requests and passes mapped hostnames to Tor for TCP connections. AAAA-only queries, Android Private DNS, IPv6 reachability and leakage, and UDP bypass behavior still need device verification. General UDP, including QUIC, and ICMP are unsupported. Some apps may use TCP fallback.

The Connected state checks for a Tor circuit, a responsive SOCKS listener, and bidirectional local tunnel activity. Local activity does not establish that a request reached a Tor exit. See the [verification report](docs/VERIFICATION.md) for the test results and open acceptance checks. Website sign-ins and other application-level identifiers can still identify you.

The app has no account or remote application backend. Its copyable diagnostics contain stage information and timings. Tor and Android maintain their own runtime state.

## Architecture and roadmap

Kotlin and Jetpack Compose render the state owned by `TorVpnService`. Android VPN APIs configure per-app capture. Tor Android and HEV handle transport. DataStore persists app selections and retry preferences.

Windows is a future roadmap item. The platform-neutral state and retry logic may be reusable. A desktop release requires its own traffic capture, DNS handling, packaging, and verification.

## License and security

Original app source is licensed under the [Apache License 2.0](LICENSE). The [third-party notices](THIRD_PARTY_NOTICES.md) acknowledge Tor, Guardian Project, HEV, and the Android libraries. Bundled dependencies retain their own licenses.

Use the repository's [private vulnerability reporting form](https://github.com/rripiiu/tor-vpn-android/security/advisories/new) for security issues. See [SECURITY.md](SECURITY.md) for what to include.
