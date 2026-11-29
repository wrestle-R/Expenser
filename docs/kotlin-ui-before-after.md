# Expenser native Android before and after

The original Android apps used Expo. The main app had the full ledger and the Lite app focused on transactions. The native branch adds a Kotlin and Jetpack Compose app under `kotlin/` with the Lite package name, `com.rdp.expenser.lite`.

## Before and after

| Area | Before the native port | Native Android |
| --- | --- | --- |
| Start and account | Expo starts at sign-in. | A native start screen offers account sign-in, account creation and a local ledger. |
| Home and Activity | The main Expo app has a dashboard and history. Lite opens directly to history. | Home shows balances and review items. Activity supports searching, filtering and editing local records. |
| Transactions and workflows | Expo renders forms and runs the JavaScript sync queue. | Native forms save to encrypted SQLite. WorkManager replays queued edits and local records stay usable while it waits. |
| Analysis | The Expo main app summarizes income, expenses, payment methods and category spending. | Native analysis reads the local ledger and can filter totals by period. |
| Preferences | Expo exposes accounts, categories, reconciliation, theme and tab settings. | Profile links to native settings for balances, categories, SMS import, navigation and updates. |
| SMS | Android queues a candidate and starts an Expo background task to process it. | A native receiver or SMS notification listener captures the message. WorkManager retries server parsing and posts an expense notification with an action to set its category. |
| Widgets | The Expo main app can pin a recent-transactions widget. | A native transactions widget reads the local ledger and opens Activity. A second widget opens Add transaction. |
| Updates | The Expo main app handles APK download and installation through an update prompt. | App updates has a persistent status screen for checking, download progress, retry, verification and Android installation. Release notes appear after the installed version changes. |

## Build and emulator evidence

The first successful native build was [Actions run 46285428948](https://github.com/wrestle-R/Expenser/actions/runs/46285428948). It produced a regular debug APK and a pair of loopback fixture APKs. The fixture uses synthetic records and the shared deterministic bank parser.

- Android 14 received a test bank SMS while the launcher was in front. The first parse returned HTTP 503. WorkManager retried the same message and saved one expense. **Add a category** opened the corresponding transaction.
- The fixture updater reported a failed download, retried, showed byte-based progress and verified the download. Android updated the fixture from version code 100 to 101. Release notes appeared on first launch, and the imported expense and its category remained in Activity.
- The launcher pinned the recent transactions widget and tapping it opened Activity.
- The existing Expo test suite passed all 67 tests.
- With Wi-Fi and mobile data disabled, the fixture saved a new expense and displayed it after the app restarted. Restoring connectivity replayed its queued create.

## Interface changes from Gemini round 1

| Screen | Baseline finding | Change |
| --- | --- | --- |
| Start, Sign in and Create account | Sign-in and sign-up relied on Android Back and used shorter secondary buttons. | Added visible Back controls, consistent button heights and a password-length hint. |
| Home and Activity | Add transaction was high on the screen. Activity devoted multiple lines to filters. | Added a lower-corner action, compact filter chips and row dates. The Home review action opens Activity with **Needs category** selected. |
| Add and edit forms | Common choices opened menus and Save scrolled out of view. | Added chips for type, category and payment method, a rupee amount field and a Save bar above the keyboard. |
| Workflows | The schedule switch and amount requirement were hard to read. | Aligned the switch with its label and changed the amount label when a schedule requires a value. |
| Analysis | The empty view rendered negative zero. The payment breakdown and category chart were missing. | Normalized zero and added category proportions and payment-method totals. |
| Profile, Categories, Balances and Navigation | Small links buried settings. Category colors and toggle targets were easy to miss. | Added full-width settings rows, category color markers, balance context and whole-row navigation toggles. |
| SMS settings and category review | Permissions showed actions without indicating their current status. The category form hid transaction context. | Added permission labels, shortcuts to review and categorization, and a transaction header with amount, account and time. |
| App updates and release notes | Update status was hidden from Profile. The next Android permission step appeared only after tapping Install. | Moved update status into Profile, added check progress and a permission-specific action, and added pause and resume for downloads. |

## Second emulator sweep

[Actions run 46286954557](https://github.com/wrestle-R/Expenser/actions/runs/46286954557) passed Android assembly and lint. The Android 14 sweep included populated and empty screens, light mode, dark mode with larger text, and the Android on-screen decimal keyboard.

- Home's **Categorize 1 imported transaction** opened Activity with **Needs category** selected. The review screen showed the source transaction amount and account alongside quick category choices.
- Android’s on-screen decimal keypad opened with the amount field focused. The form's Save button remained visible and responded above the keypad.
- The updater resumed a paused transfer at byte 2,629,632. The app switched the primary action from **Open Android settings** to **Install update** after granting install permission. Version code 101 installed and displayed the release notes.
- Two deliveries of the same test bank SMS produced one imported transaction and one Expenser notification. A separate bank alert that required review reached the manual review list with its original message available.

## Interface changes from Gemini round 2

The second review compared 47 emulator screenshots with the baseline. It found clipped settings labels at larger text sizes, transaction amounts under the floating Add button, and an oversized Save footer.

| Before the second pass | After the second pass |
| --- | --- |
| Rounded settings rows trimmed characters on two-line permission labels. | The rows use a rectangular touch target so the label and status remain visible. |
| Add could sit over the end of a transaction row. Tapping Home's account lines did nothing. | Home and Activity reserve space for Add. Each account line opens Balances. |
| The amount form had a tall footer in edit mode. Balances opened a text keyboard. | The edit toolbar holds Delete, the Save footer has a divider, and the balance field opens a numeric keyboard. |
| A paused download looked like an error. Profile had no installed version when idle. | Pause has its own state and retains downloaded bytes. Profile shows the installed version or current update status. |
| Scheduled times appeared as a raw UTC timestamp. The Analysis review link looked like plain text. | Workflows formats time in the schedule's time zone. The Analysis link has a chevron and opens the uncategorized list. |

Scheduled runs still offer **Skip today** and use the server to record the scheduled entry. The manual **Log** action remains on the workflow template. This avoids offering a second way to record the same scheduled occurrence.

## Final Actions APK

[Actions run 46288795974](https://github.com/wrestle-R/Expenser/actions/runs/46288795974) passed APK assembly and Android lint for commit `3a79918`. The [debug APK artifact](https://github.com/wrestle-R/Expenser/actions/runs/46288795974/artifacts/15321037511) is Expenser 2.0.0, package `com.rdp.expenser.lite`, version code 100.

The final standard APK migrated a synthetic Expo Lite SQLite snapshot while the emulator was offline. The migrated expense appeared on Home and in Activity. Opening its Edit screen, opening the toolbar Delete confirmation, and cancelling kept the original entry visible.

The final fixture build rejected an APK whose checksum differed from its manifest. After the manifest was corrected, the download entered **Download paused**, resumed over HTTP Range at the saved offset, and installed through Android. Reopening Expenser showed release notes for version code 101. **Retry parsing** on a saved SMS sent the same message back to the fixture parser and returned it to manual review.

## Release coverage

The emulator installs were debug-signed fixture builds. The hosted native update manifest was absent during verification. The hosted Google sign-in flow, cloud SMS parser fallback and an in-place migration from a production-signed Expo Lite installation remain unverified.
