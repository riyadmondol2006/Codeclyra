# Contributing

- **Something does not work?** [Open an issue](https://github.com/riyadmondol2006/Codeclyra/issues/new/choose). For a
  failed job, tap it in the queue and open *Technical details*, which usually says why.
- **Translations** are in `app/src/main/res/values-<language>/strings.xml`. Most were not written by native speakers, so
  corrections are very welcome. For a new language, copy `values/strings.xml` and translate it.
- **Code:** open an issue first for anything large. `./gradlew :app:testDebugUnitTest :app:lintDebug` must pass. With a
  phone connected, `./gradlew :app:connectedDebugAndroidTest` converts every format for real; it takes a while.
- A new conversion option belongs in `media/JobSpec.kt`, is turned into an FFmpeg command in `engine/Planner.kt`, and
  gets a test in `PlannerTest`.
- Changes in `native/` make the workflow build FFmpeg again, which takes about a quarter of an hour.

By contributing you agree that your work is published under GPL-3.0.
