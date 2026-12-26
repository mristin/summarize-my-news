# Design: summarize-my-news

A personal Android app that shows titles and short abstracts from The Guardian,
Tages-Anzeiger, Danas, Vlast.kz, Eurasianet, Le Monde diplomatique (Chile),
El Desconcierto, El Siglo, El Ciudadano and Hacker News. It fetches news when opened, at most once a day.

Status: implemented, but not yet tried on the phone. Measurements are from
2026-12-22.

## Goals

- Skim titles and abstracts on the phone; tap through only when interested.
- New content once a day, not more often, and only what was not there on an earlier day.
- No sports.
- Condense the comments of a chosen Hacker News post into up to 15 bullet points,
  computed on the phone without a large language model.

Not goals: full articles (except the columns below), notifications, Play Store release.

## Why an app

The Guardian feed has no CORS header, so a web page cannot read it without a
server. An app has no such limit. It needs no server, laptop, account, API key
or passphrase, and the saved news can be read offline.

Alternatives considered: a web app with a Cloudflare Worker (needs hosting), and
a C# program run by cron that publishes an encrypted GitHub page (depends on the
laptop being on every day).

## Sources

| Source | Endpoint | Content |
|---|---|---|
| Guardian | `www.theguardian.com/international/rss` | 118 items, title and HTML description |
| Tages-Anzeiger | `partner-feeds.publishing.tamedia.ch/rss/tagesanzeiger/front` | 59 items, title and 1-2 sentence abstract |
| Danas | `www.danas.rs/feed/` | 50 items, title and abstract |
| Danas columnists | `www.danas.rs/kolumnista/<name>/feed/` | abstracts of their columns; the full text is on each page |
| Vlast.kz | `vlast.kz/feed/?category=…` | the latest 10 articles in English and 30 news items in Russian |
| Eurasianet | `eurasianet.org/rss` | the latest 10 articles, very short abstracts |
| Le Monde diplomatique (Chile) | `www.lemondediplomatique.cl/rss/` | 10 complete articles, in Spanish; the app keeps the beginning of 5 |
| El Desconcierto | `eldesconcierto.cl/sitemap-news.xml` | titles of recent articles, in Spanish; the abstracts of the latest 25 come from their pages |
| El Siglo | `elsiglo.cl/feed/` | 10 items, in Spanish |
| El Ciudadano | `www.elciudadano.com/feed/` | 10 items per page; two pages without the translations |
| Hacker News | `hacker-news.firebaseio.com/v0/` | 500 ranked ids, one request per post |
| Hacker News comments | `hn.algolia.com/api/v1/items/` | the whole discussion in one request, sorted by date |

Hacker News has no abstracts: only 20 of the top 100 posts had any text.

## Refresh rule

When the app is opened or returns to the foreground, for each source:

- Already fetched today (local date): show the saved items, make no request. An
  app update that keeps more text fetches them once more.
- Otherwise: show the saved items at once, fetch in the background, then update.
- On failure: keep the saved items with their date and an error note, and offer
  "Try again" for that source. One broken source never blocks the others.

There is no general refresh button and no background job. "Today" is the
calendar date, because a strict 24-hour interval would drift later every day.

## Only new articles

Many articles stay in the feeds for days. Each tab therefore shows first only what
the app has not fetched on an earlier day. Buttons at the end of the list lead to
what was new on the previous and the next day, one day at a time, for 20 calendar
days including today. Days on which the app was not opened are missing.

- Articles are recognized by their address, Hacker News posts by their id, and
  Tages-Anzeiger articles by the number at the end of the address.
- The app remembers an article until it has not been fetched for 20 days. Slow
  sites offer the same articles for longer than the history lasts.
- The columns in Danas are an exception: the latest ones are always shown.

## No sports

An article is left out only if its publisher files it under sports; the app does
not guess from titles.

| Source | How sports are recognized |
|---|---|
| Guardian, Danas, El Ciudadano, El Siglo | category in the feed, or folder in the address |
| El Desconcierto | folder in the address |
| Tages-Anzeiger | section named on the page of each article: about 60 requests of 50 KB a day |
| Vlast.kz, Eurasianet, Le Monde diplomatique, Hacker News | not possible, there are no such categories |

A few Tages-Anzeiger pages name no section; those articles are kept, and so are
articles whose page cannot be fetched.

## Technology

- Kotlin and Jetpack Compose, one module, one screen.
- Target phone: Samsung Galaxy A15. Minimum Android version: 10 (API 29).
- OkHttp for requests, with at most 8 Hacker News requests at a time.
- jsoup to parse RSS and to turn HTML into plain text.
- kotlinx.serialization; one JSON file for news and one for comment summaries in
  the app's private storage, written to a temporary name and then renamed.
- ONNX Runtime for Android for the embedding model.
- Only permission: internet access.

## Danas

The news shows titles and abstracts, without reader comments. Above it are the
latest columns by Aleksej Kišjuhas (4), Marko Vidojković (5) and Marko Šelić
Marčelo (4) with their full text, which is freely readable on the site. Only the
newest of each author is shown at first. The text is taken from the web page, so
a new page layout can break this; the column can then only be read in the browser.

Reddit (r/serbia) was considered as well, but Reddit has closed its RSS feeds
and requires approval for its API.

## Chile

The tab names each of its four sites. Tapping an article shows its beginning: up
to three paragraphs and 2048 characters, at most about three minutes of reading.
If one site fails, the others are still shown, and it is tried again the next
day.

Eurasianet has only one-line abstracts, and its article pages refuse automated
requests, so no more text is available there.

## Untrusted content

Feeds and comments are shown as plain text only, and only `http(s)` links are
opened. For the Guardian, only the first paragraph of the description is kept,
because the rest is article text.

## Hacker News

- **List:** the top 60 posts, matching the first two front pages, with points,
  comment count and links to both article and discussion. Ask/Show HN posts also
  show their text, up to 2048 characters.
- **Top comment:** the first comment in Hacker News order, up to 2048
  characters, under each post. This costs one more request per post.
- **Comment summary:** on request, for one post at a time.

### How comment summaries work

The bullets are real sentences from comments, not newly written text.

1. Take up to 300 comments: top-level comments in Hacker News order, then the
   replies level by level. Comment scores are not public, so this order is the
   closest thing to "top-rated".
2. Keep up to three complete sentences per comment, 50-280 characters long,
   without quotes, code and links.
3. Embed them with `all-MiniLM-L6-v2` (ONNX, quantized, 23 MB, part of the app),
   one at a time, because the quantized model gives slightly different results
   for batches. Then repeatedly pick the sentence closest to the comments not yet
   represented. Questions and sentences starting with words such as "This" or
   "They" count less, because they are hard to understand alone.
4. Show one bullet per ten comments with usable sentences, at least 5 and at
   most 15 if there is enough text, with the number of similar comments. Tapping
   one opens the comment.

Summaries are made only when asked for and kept until the end of the day. A
discussion with 252 comments took about 2 s on a laptop, plus 3 s to download.
The result gives an impression of the discussion; some sentences still lack
context. A proper written summary would need a large language model.

Alternative: a summarization model such as `distilbart-cnn-6-6`. It is a 284 MB
download, is made for article prose rather than lists of unrelated titles, and
can state things no post said. Its output was not tested.

## Screen

Seven tabs in a row that scrolls sideways: HN,
Guardian, Tagi (Tages-Anzeiger), Danas, Kazakhstan, Eurasia and Chile. Each
entry shows title and abstract and ends with an "Open in browser" button.
Tapping the entry itself only shows more text, if the app has it. For
Hacker News, up to 100 characters each of the text and the top comment are shown
for skimming; tapping the entry shows them in full, with points and buttons.
There the browser opens the discussion, which links to the article. A long press
selects text, to copy it or to translate it with another app. The time of the last
update is shown at the top. Each newspaper stays in its own language. Light and
dark follow the system setting.

## Build and installation

- Java 17 and the Android command-line tools, installed in the home folder. The
  laptop's existing Java 18 early-access build stays untouched.
- No Android Studio and no emulator, because the laptop has only about 8 GB of
  free disk space. Tools and build files are estimated at 3-4 GB. Testing
  happens on the phone.
- Install over USB with `adb`. On the phone this needs USB debugging, and
  possibly Samsung's Auto Blocker turned off during installation.
- The app is signed with the laptop's debug key, `~/.android/debug.keystore`.
  Without that file, an update requires uninstalling the app first.

## Tests

- Small made-up feeds: parsing, HTML removal, unsafe links.
- Refresh rule with a fake clock: done today, new day, failed source, damaged
  file.
- Fetching from a local test server: ranking, removed posts, errors.
- Tokenizer and embeddings compared with reference values from transformers.js,
  because a mismatch would silently give bad summaries.
- Sentence choice with fixed vectors.
- Optional checks against the real sites; see the README.
- By hand on the A15: first start, offline start, look of the screen, and time
  for a comment summary.

## Assumption

"Latest two pages" of Hacker News means the front page, not `/newest`.
