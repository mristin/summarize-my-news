# summarize-my-news

A personal Android app with titles and short abstracts from The Guardian,
Tages-Anzeiger, Danas, Vlast.kz (Kazakhstan), Eurasianet, Le Monde
diplomatique (Chile), El Desconcierto, El Siglo, El Ciudadano and Hacker
News, and the full columns of Aleksej
Kišjuhas, Marko Vidojković and Marko Šelić Marčelo. It fetches news once a day, when first opened,
leaves out sports where the source marks them, and shows only what is new; buttons at the end of each list lead to the last 20 days.
For Hacker News it can also summarize the comments of a post on the phone. See [DESIGN.md](DESIGN.md).

## Screenshots

| Hacker News | An opened post | The Guardian | Dark mode |
|---|---|---|---|
| <img src="docs/screenshots/hacker-news.png" width="200" alt="Hacker News posts with short previews"> | <img src="docs/screenshots/hacker-news-open.png" width="200" alt="A Hacker News post with its full text and top comment"> | <img src="docs/screenshots/guardian.png" width="200" alt="Titles and abstracts from The Guardian"> | <img src="docs/screenshots/dark.png" width="200" alt="The Hacker News tab in dark mode"> |

## Build

You need Java 17, Gradle 9.9 and the Android SDK (platform 37.2, build tools
37.0.0). Put the SDK's location in `local.properties`:

```
sdk.dir=/home/you/apps/android-sdk
```

Then:

```
export JAVA_HOME=~/apps/jdk-17.0.21.1+2
~/apps/gradle-9.9.4/bin/gradle :app:testDebugUnitTest :app:assembleRelease
```

## Install

Turn on USB debugging on the phone, connect it, and run:

```
~/apps/android-sdk/platform-tools/adb install -r app/build/outputs/apk/release/app-release.apk
```

To see how long the summaries take on the phone:

```
~/apps/android-sdk/platform-tools/adb logcat -s MyNews
```

## Optional checks against the real sites

Set these variables for the test command and add `-i` to see the output:

- `LIVE=1` fetches all sources.
- `POST=<id>` summarizes the comments of that Hacker News post.
- `SCREENSHOT_DATA=<directory>` fetches news for screenshots; a second run with
  `SCREENSHOTS=<directory>` then draws the screens as PNG files.

## Third-party model

`app/src/main/assets` contains a quantized ONNX version of
[all-MiniLM-L6-v2](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2)
and its vocabulary, taken from
[Xenova/all-MiniLM-L6-v2](https://huggingface.co/Xenova/all-MiniLM-L6-v2).
