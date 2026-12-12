# Expenser

The web app is available at [expenser-rdp.vercel.app](https://expenser-rdp.vercel.app).

Expenser tracks income and expenses on Android and the web. The Android app is written in Kotlin and Jetpack Compose. The [Android releases](https://github.com/wrestle-R/Expenser/releases) include the APK and update manifest.

With bank SMS import enabled, Expenser queues incoming bank messages and saves confirmed transactions when connected. With inbox access it checks for missed SMS when you open the app and periodically in the background while connected, looking back up to seven days. Profile offers manual scans of 7, 30 or 90 days. Ambiguous messages appear in message review.

Workflows can repeat on selected weekdays at a saved time and time zone. Home shows today’s scheduled entries; “Not today” skips or undoes that day without stopping the schedule. Entries keep their scheduled timestamp, and the server checks due workflows every minute.

## Desktop preview

![Expenser desktop dashboard with fictional sample balances and transactions](docs/screenshots/desktop-demo.jpg)

The preview uses fictional sample data.
