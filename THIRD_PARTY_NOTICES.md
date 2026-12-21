# Third-party notices

The Apache 2.0 license in this repository applies to the original app source. The libraries below retain their own licenses. The signed APK contains the existing notice at `assets/NOTICE.txt`. The [bundled notice source](app/src/main/assets/NOTICE.txt) is included here unchanged.

| Component | Version or scope | License and source |
|---|---|---|
| Tor Android and Tor | Tor Android 0.4.8.21.2, Tor 0.4.8.21 | BSD 3-Clause. [Guardian Project](https://github.com/guardianproject/tor-android), [Tor](https://gitlab.torproject.org/tpo/core/tor). |
| Tor control client | jtorctl 0.4.5.7 | BSD 3-Clause. [License](docs/licenses/jtorctl.txt). |
| HEV Android wrapper | 1.0.1 | Apache 2.0. [Published artifact](https://central.sonatype.com/artifact/com.zaneschepke/hevtunnel/1.0.1). |
| HEV SOCKS5 Tunnel | Native library included in the HEV wrapper | MIT. [Upstream implementation and notices](https://github.com/heiher/hev-socks5-tunnel). |
| AndroidX, Jetpack Compose, Kotlin, and kotlinx.coroutines | Versions pinned or resolved through the BOM in [app/build.gradle](app/build.gradle) | Apache 2.0. [AndroidX](https://github.com/androidx/androidx), [Kotlin](https://github.com/JetBrains/kotlin), [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines). |

The bundled notice preserves the Tor license text, associated GeoIP and OpenSSL acknowledgments, the HEV MIT notice, and Apache 2.0 text. The [concept 03 icon source](artwork/concept-03.svg) and the app's launcher resources are project artwork.

Additional native library license texts and acknowledgments accompany the distribution in [docs/licenses](docs/licenses/). OpenSSL 3.5.5 and libevent 2.1.12 were identified in the shipped Tor library. The HEV binary includes lwIP, libyaml, and HEV Task System components.
