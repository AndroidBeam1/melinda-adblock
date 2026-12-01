# Melinda Ad Block

System-wide DNS ad blocker for Android. Local VPN only — no server, no account, no ads, no data leaves the phone except normal DNS forwarding.

## How it works

- Android `VpnService` intercepts DNS queries (UDP port 53) through a virtual
  interface at `10.0.0.2`.
- Each queried domain is checked against an embedded blocklist
  (`app/src/main/assets/blocklist.txt`, 80,616 ad/tracker domains, deduplicated,
  taken from the StevenBlack unified hosts list, MIT licensed — see
  https://github.com/StevenBlack/hosts).
- Blocked domains get an NXDOMAIN answer, so the ad never loads.
- Everything else is forwarded to upstream DNS `1.1.1.1`, falling back to
  `8.8.8.8`, and the real answer is returned to the app.
- No blocklist is downloaded at runtime. It works offline with the embedded list.
- Whitelist: any domain you add (or its parent domain) is always allowed.
- Pause for 10 minutes: blocking is off for 10 minutes, then turns back on by itself.

## What it does NOT do

It blocks most banner / pop-up ads in apps and browsers, but **YouTube video ads
are not reliably blocked**. YouTube serves video ads from the same domains as
the videos, so blocking those domains would block the videos too.

## Build

GitHub Actions builds the debug APK on every push to `main` and attaches it to
a release. See `.github/workflows/build-apk.yml`.

- Package: `com.melinda.adblock`
- Version: 1.0 (versionCode 1)
- minSdk 26, targetSdk 34, Android 13+ supported
- No email address is stored in this code.
