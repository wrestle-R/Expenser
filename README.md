# Expenser

The web app is available at [expenser-rdp.vercel.app](https://expenser-rdp.vercel.app).

Expenser tracks income and expenses on Android and the web. The Android app is written in Kotlin and Jetpack Compose. The [Android releases](https://github.com/wrestle-R/Expenser/releases) include the APK and update manifest.

After sign-in and Android SMS permission, Expenser queues incoming bank messages and imports confirmed movements when connected. Ambiguous messages appear in SMS review.

Workflows can repeat on selected weekdays at a saved time and time zone. Home shows today’s scheduled entries; “Not today” skips or undoes that day without stopping the schedule. Entries keep their scheduled timestamp, and the server checks due workflows every minute.

## Desktop preview

![Expenser desktop dashboard with fictional sample balances and transactions](docs/screenshots/desktop-demo.jpg)

The preview uses fictional sample data.
