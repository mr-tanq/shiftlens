# ShiftLens

ShiftLens is a personal, offline Android overlay app. When a future date shows up in any app (Chrome, Google Search, Instagram, Facebook, TicketSwap, Reddit, sports apps…), a small badge with your work shift appears right next to it.

```
Into the Grave Festival
25 June 2027  [FREE 2]

Champions League Final
5 June 2027   [☀ 1st]
```

| Home | Setup & consent | Badges (light / dark) |
|---|---|---|
| ![](docs/home.png) | ![](docs/setup.png) | ![](docs/badges.png) |

## Install (Samsung Galaxy / Android 9+)

1. Copy **`dist/ShiftLens-1.1.0.apk`** to the phone (or download the `ShiftLens-apk` artifact from the latest GitHub Actions run) and open it. Allow "Install unknown apps" for the app you opened it from.
2. Open ShiftLens and read the **Permission & privacy** screen.
3. Tap **I agree — open Accessibility settings** → *Installed apps* → **ShiftLens shift badges** → On.
   - On Android 13+ a sideloaded app's switch may be greyed out ("Restricted setting"). Go to *Settings → Apps → ShiftLens → ⋮ → Allow restricted settings*, then enable it again. The in-app **Open App info** button takes you there.
4. Optional: add the **ShiftLens** Quick Settings tile (edit tiles → drag it in). Tapping it pauses or resumes the badges, and its subtitle shows today's shift.

Updates install over the old version: every build, local or CI, is signed with the same key (`keystore/shiftlens.jks`, committed on purpose for this personal app).

## Schedule

The default 10-day cycle is 07–15, 07–15, 15–23, 15–23, 23–07, 23–07, free ×4, with **16 Dec 2026 = day 1**.

Each badge tells you which day of the run it is:

| Day | Badge |
|---|---|
| Morning (light blue) | ☀ 1st, ☀ 2nd |
| Afternoon (orange) | sunset icon 1st, 2nd |
| Night (purple) | ☾ 1st, ☾ 2nd |
| Free (green) | ☾ FREE 1 (moon: the night shift ends that morning), FREE 2, FREE 3, FREE 4 |

No times are shown: the icon and colour tell the shift.

Ordinals follow exceptions too: an extra morning before your two mornings makes them 1st, 2nd, 3rd.

- **Schedule**: change the reference date and its cycle day, or simply tap "Today is cycle day N". Edit the cycle (any length up to 42 days).
- **Exceptions**: leave, swaps or extra days off for one date or a date range. Tap any day in the calendar to add one. Past exceptions are removed automatically.

All calculations use `LocalDate` calendar-day arithmetic, never milliseconds, so daylight saving, leap years and time zones cannot shift the cycle.

Colours match the phone calendar: light blue = morning, orange = afternoon, purple = night, green = free, teal = leave. Icons are drawn as vectors, so they look the same in every app. A date range shows one compact segment per day (☀1, ☀2, ☾1, F1…; up to 7, then "+N").

## What is recognised

- Numeric: `25/06/2027`, `25-06-2027`, `25.06.2027`, `2027-06-25`, `25/06/27`, `06/25/2027` (unambiguous US order). Ambiguous `05/06` is read day-first, which you can switch in *Badges → Day first in numbers*.
- Text in **English, Dutch, Greek, Spanish, German, French**: `25 June 2027`, `June 25, 2027`, `25 juni 2027`, `25 Ιουνίου 2027`, `25 de junio de 2027`, `25. Juni 2027`, `1er août 2027`, with weekdays and abbreviations (`Fri 25 Jun`, `Παρ 25 Ιουν`, `vr 25/06`).
- Ranges: `25–27 June 2027`, `June 25–27, 2027`, `30 June – 2 July 2027`, `25/06/2027 - 27/06/2027` (at most 14 days).
- No year: a weekday ("Fri 25 Jun") picks the matching year. Without a weekday, the next occurrence is used, except dates from the last 60 days, which most likely talk about the recent past. Numeric day/month without a year (`25/06`) is accepted only with a weekday. You can turn year-less dates off.
- Ignored: past dates, dates more than 2 years ahead, impossible dates (31 June, 29 Feb in non-leap years), prices (`€25.06`), phone numbers, versions (`2.25.6`, `2027.06.25.1`), times, IDs, ISBNs and percentages.

## How it works

- `AccessibilityService` (event-driven: window-state, content-changed, scrolled and windows-changed events). There is no polling, no screen capture and no OCR.
- Scans are debounced and run on one background thread. Pages whose content keeps changing (tickers, video) get rescanned less often, backing off up to every 5 s while nothing new turns up. Parsed text is cached.
- Each badge sits on the date's exact characters, using Android's per-character bounds (`EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY`, supported by TextView, Chrome and WebView). A node's own bounds are used only when the node holds little more than the date. Otherwise **no badge is drawn**: a badge never goes to a guessed spot.
- Dates split over sibling labels (event cards with `FRI` / `25` / `JUN`) are joined.
- Drawing: a single `TYPE_ACCESSIBILITY_OVERLAY` view with `FLAG_NOT_TOUCHABLE`, so taps, links and scrolling pass straight through and no extra permission is needed. Badges are redrawn in place, without adding or removing windows, so they don't flicker. During scrolling they move with the content: they are shifted by the scroll delta at once, then corrected from refreshed node positions every ~34 ms. They disappear when the date leaves its container or goes under the keyboard or system bars, and they are cleared at once on an app switch, when the notification shade or a full-screen window covers the app, on screen-off and on rotation.
- When paused, the service asks the system for zero events.

## Privacy

No internet permission (it is explicitly removed from the manifest). No backend, analytics, API keys or accounts. Screen text is only scanned in memory, and nothing about it is stored. Only your settings are saved, and they are excluded from backups. These are never read: password fields, editable fields, payment/login forms (card number, CVV, IBAN, password hints…), keyboards, System UI, Settings, and banking, wallet, payment, crypto and password-manager apps. You can also exclude any app yourself.

## Build

```
./gradlew testDebugUnitTest assembleRelease   # → app/build/outputs/apk/release/app-release.apk
```

Requires JDK 17+ and the Android SDK (compileSdk 36). Kotlin 2.2, AGP 8.13, Jetpack Compose, minSdk 28. GitHub Actions (`.github/workflows/build.yml`) runs the tests and uploads both APKs on every push.

## Tests

54 unit tests, all passing:

| Suite | Count | Covers |
|---|---|---|
| `ShiftScheduleTest` | 11 | spec table (15/12 → FREE 4, 16/12 → ☀ 1st … 22/12 → ☾ FREE 1), 1st/2nd ordinals incl. with exceptions, cycle repetition ±500k days, leap years, DST (Amsterdam, Athens, New York, hour by hour across the transitions), reference correction, custom cycles, overrides, END 07:00 with overrides, serialisation, expiry |
| `DateDetectorTest` | 14 | numeric formats, 6 languages, weekday validation, year-less dates, ranges incl. cross-month/year, leap days, two-year limit, 19 false-positive cases, multiple dates per text, long texts |
| `OverlayModelTest` | 15 | placement and fallbacks, ranges, duplicate removal, no overlaps, off-screen/clipped dates, keyboard occlusion, scroll following, app switch clearing, stale-scan rejection, no redraw on identical scans, settings relayout |
| `NodeScannerTest` (Robolectric) | 12 | the real scanner on real `AccessibilityNodeInfo` trees: anchoring, no badge in long text without char positions, password/payment screens, typed text ignored, invisible nodes, split labels, content descriptions, refresh after scroll, sensitive-app blocking |

`ScreenshotTest` (2) renders the screens above. It runs only with `-Dshiftlens.screenshots=<dir>`.

## Real limitations

- **Not tested on a physical phone or an emulator.** The build environment had neither, and no hardware virtualisation to run an emulator. Everything above was verified with JVM/Robolectric tests and rendered screenshots. Check it on the S26 first.
- Badge positions depend on what each app exposes. Chrome and native TextViews provide character positions, so badges sit right after the date. Apps that draw text themselves (some Facebook/Instagram views, games, Flutter apps without semantics) get badges only on short date-only labels, or no badges at all.
- Dates inside images or posters are not detected. On-device OCR would need periodic screenshots, which conflicts with the battery and privacy goals, so it was left out.
- On very fast flings in browsers the badge can trail the text by a frame or two until the position refresh lands.
- Ambiguous text can still slip through occasionally (e.g. "Top 10 May releases" reads as 10 May). Detection deliberately favours precision.
- The Samsung "Allow restricted settings" step is required once for sideloaded accessibility apps on Android 13+.
