# Pray

Daily salat times for the Light Phone III, calculated on the phone.

<p align="center">
  <img src="screenshots/library/pray-times.png" width="240" alt="Today's prayer times in Istanbul, with Asr next">
  <img src="screenshots/library/pray-alert.png" width="240" alt="The full-screen alert at Asr">
  <img src="screenshots/library/pray-settings.png" width="240" alt="Settings">
</p>

- Fajr, Sunrise, Dhuhr, Asr, Maghrib and Isha, with the next prayer highlighted and a countdown.
- Methods: Muslim World League, ISNA, Egypt, Umm al-Qura, Karachi, Tehran, Diyanet, Kosovo (picked automatically there) and more. Standard or Hanafi Asr. High-latitude rules for the far north and south.
- Arrows to step through other days; TODAY brings you back.
- Location from the phone, the Light dashboard, or a city search ([Open-Meteo geocoding](https://open-meteo.com), only when you search). After that it works offline.
- Full-screen alert at each prayer time, also while the tool is closed or the phone is locked (Settings → Alert at prayer time). It uses the SDK's scheduled alerts, so it needs a LightOS version that supports them and permission to send notifications. An alert stays until you close it, or until you open the tool half an hour or more later.

Calculation follows the formulas described by [PrayTimes.org](http://praytimes.org). Tests check it against AlAdhan and PrayTimes.js to within a minute.

Times are a calculation, not a ruling: check them against your local mosque, and adjust the method if they differ. In Kosovo they can differ from the Islamic Community's printed Takvim by a few minutes (at most 8, for Asr in winter); follow the Takvim where they do.

## Privacy

No account, no tracking, no analytics, no ads. Prayer times are worked out on the phone. Your location is used only for that and stays on the phone. The tool goes online only when you search for a city: the text you type is sent to Open-Meteo's geocoding service.

## License

MIT, see `LICENSE`.

## Build

This repo holds only the `tool/` module. Copy it into a checkout of [light-sdk](https://github.com/lightphone/light-sdk), replacing its `tool/`, then:

```sh
./gradlew :tool:testDebugUnitTest :tool:assembleRelease
```

---

More tools for the Light Phone III: [lp3.sevgjan.dev](https://lp3.sevgjan.dev)
