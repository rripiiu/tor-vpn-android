# Tor VPN 1.0.2 Orbit verification

21 December 2026

## Scope and build

The project starts from the delivered 1.0.1 source archive. The Connection screen uses the left Orbit reference. It has a centered wordmark, a dotted Canvas ring with two inner arcs, service-driven status, the real connected timer, one primary action, and an informational Selected apps row.

| Check | Result |
|---|---|
| Release build and lint | Passed. Gradle 8.11.1, JDK 21, Android SDK 36, and Build Tools 35.0.0. |
| APK integrity | Passed Android signature verification, ZIP integrity, and 16 KB ZIP alignment. Package `app.torvpn`, version 1.0.2, code 3, min SDK 24, target SDK 36. Includes ARM64, ARMv7, and x86-64. |
| Signing continuity | Passed. The signer matches the delivered 1.0.1 candidate. Certificate SHA-256 is `8316c7dc8fe4c3ad795f45d1e0eed7d1a31331830d2e2f9a26cee2114ea4fbdd`. This allows a standard in-place update for that signing identity. |
| Source archive | Passed integrity and entry checks. Includes source, resources, artwork, README, and Gradle wrapper. Signing credentials remain outside the archive. |
| Scope | Compared with the baseline. VPN service, tunnel, storage, app selection, bottom navigation, icon resources, and launcher artwork are unchanged. Apps and Settings layouts match the baseline. About and the diagnostic attempt banner show the new version. |
| Palette contrast | Computed ratios passed. Cream on graphite 16.77:1, cream on the count row 15.13:1, secondary text on graphite 8.96:1, dark text on coral 6.70:1, and idle orbit dots on graphite 4.12:1. |
| State wiring | Reviewed all seven phases. Status, timer, bootstrap, errors, cancel, and retry still use the existing service fields and callbacks. One action owns the reserved slot. The count row reads the applied selection count and has no click handler. |

APK SHA-256 `6bc08ad4ac93175977e3c5f27918ac794e2b71f25f76aa93e47a4912813ba5f4`.

The release checksum file covers the signed APK and the source ZIP from the publication commit. Repository documentation, license, and automated tests were added for publication. The production sources and release dependency pins match the APK build.

## Layout and state checks

Three Compose/Robolectric tests passed on an Android 14 framework fixture using the same Connection composable as the release. The fixture drives the UI with supplied session and selection values and reserves the header and navigation space. These results describe the UI and do not establish live VPN behavior.

| Check | Result |
|---|---|
| Phone viewport | Passed in the 393 × 850 dp fixture. All seven state labels and actions rendered. The button retained its center and at least 48 dp of height as the status changed. The fixture exposed the supplied bootstrap percentage, failure detail, and connected timer. |
| Compact viewport and increased font size | Passed in a 320 × 440 dp fixture at 2× font scale. The action remained reachable by scrolling and retained its center and minimum touch height across a failure transition. |
| Count and accessibility | Passed for presentation. The fixture rendered an updated count and verified no click action on the count or its label. The applied-selection flow and navigation use the unchanged 1.0.1 implementation. Physical TalkBack behavior was not exercised. |
| Reduced motion | Passed a pixel comparison of the rendered Connecting state 1.2 seconds apart with the system animator scale set to zero. The decorative orbit remained still. |
| Actions | The UI fixture exercised each enabled primary action and checked that the teardown action was disabled. Live rapid taps, cancellation during bootstrap, retry after a service failure, and routing remain unverified. |

## Device verification

No physical Android device was tested. The Android 16 x86-64 emulator reached ADB under software emulation. Android’s package service was unavailable at the normal install attempt and the emulator framework restarted during verification. The signed APK did not launch on that emulator. The viewport and motion results above are from the separate Compose fixture.
