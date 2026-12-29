# Rail Viewer for Android

An independent Android client for [TestRail](https://www.testrail.com) Cloud. Browse projects, test cases, runs and release plans on
your phone, read steps and results, and add a result or comment without opening the desktop site.

**[Download the latest APK](https://github.com/eclectique/RailViewer/releases/latest)** · [Changelog](CHANGELOG.md)

- Android 8.0 or newer, about 1.5 MB, interface in English
- Talks only to your own TestRail workspace, and to GitHub to look for updates: no ads, no analytics, no server in between
- Built-in demo workspace, so you can look around without an account

| Runs and releases | Run details | Case, steps and results | Case folders | Midnight theme |
| --- | --- | --- | --- | --- |
| ![Runs and release plans](docs/screenshots/runs.png) | ![Run with status chart and tests](docs/screenshots/run.png) | ![Test case with steps and results](docs/screenshots/case.png) | ![Case folders with search, filters and sorting](docs/screenshots/cases.png) | ![Midnight theme](docs/screenshots/midnight.png) |

*Screenshots are rendered from the app's own screens with the demo data.*

## About

TestRail's web interface is made for a desktop screen. Rail Viewer keeps its colours, IDs and status bars but lays them out for a phone,
and saves cases and runs on the device so that reopening them is quick. It is a companion for reading and for reporting results, not a
replacement for the full site: there is no way to delete anything, close a run or edit in bulk.

Rail Viewer is a personal project. It is not made, endorsed or supported by TestRail.

## Features

**Browsing**
- Projects with favourites, test suites, nested case folders, test runs, and release plans with their configurations.
- Runs show a chart of every status, including your workspace's custom statuses and colours. Completed runs are grouped by date.
- Cases show their fields, preconditions, steps and expected results. HTML from TestRail is displayed as formatted text with working links.
- Tests opened from a run show their results and comments on the same page.

**Finding cases**
- Search by title or ID, and filters for priority, type, author, labels, references, dates and custom fields.
- Every folder shows how many of its cases match. Sorting works in both directions, also by custom fields.
- Search, filters, sorting and the folder view are remembered for each project and suite.

**Editing**
- Add a result or comment, with status, version, elapsed time, defects, assignee and your custom result fields.
- Edit a case (title, type, priority, references, estimate, custom fields and steps) or the name, description and references of an open run.
- A change is sent once, when you tap the button. If it cannot be confirmed, the app says so instead of sending it again.

**Updates**
- Once a day the app looks for a newer release here on GitHub and offers to install it. You can also check by hand or turn this off in *Settings*.
- An update is installed only if it matches the published SHA-256 and is signed with the same key as the installed app, and Android asks you first.

**Everything else**
- Only new and changed cases are fetched when a suite is reopened; *Refresh* reloads everything.
- Light, dark and midnight themes, and a side-by-side layout for folders and cases on wide screens.

## Getting started

1. Download `Rail-Viewer-Android-vX.Y.Z.apk` from [Releases](https://github.com/eclectique/RailViewer/releases/latest) and open it. Android asks you to allow installs from the browser or file manager.
2. In TestRail, create an API key under **My Settings → API Keys**. The API has to be enabled by an administrator under **Admin → Site Settings → API**.
3. Enter your workspace address (such as `company.testrail.com`), your email and the key, and tap **Connect workspace**.

Or tap **Explore demo** to try the app with sample data. The demo never contacts TestRail.

From version 0.5.0 on, later versions can be installed from inside the app. The first time, Android asks you to allow installs from Rail Viewer.
To update from 0.4.4 or older, install the new APK over the old one; your saved workspace is kept.

Each release page lists the SHA-256 of its APK. Releases are signed with the certificate
`51adbe5b53933c926ab0b35acdf9da7552e61fa7cebcf9d213a9972bf6371543` (SHA-256).

## Privacy and security

- The API key is encrypted with a key held in Android Keystore (AES-GCM). Saved cases and runs are encrypted with a separate one.
- Both stay on the device, outside Android's backup and device transfer. *Disconnect workspace* deletes them.
- Only HTTPS is used. Requests to TestRail follow no redirects and can call nothing but a fixed list of API methods. Only three of them write: `add_result`, `update_case` and `update_run`.
- The update check is a plain request to GitHub's public API with the app's version. It never includes your email, key or workspace address.
- Connection error reports contain no email, key or server response.

## Limitations

- TestRail Cloud only: addresses ending in `.testrail.com` or `.testrail.io`.
- One workspace at a time, and connecting needs a network connection.
- No attachments or images, no milestones, no notifications.
- Editing an HTML field turns that field into plain text. Fields you do not touch keep their formatting.
- Cases deleted or moved in TestRail stay in a saved list until you tap *Refresh*.
- Shared steps show only their reference number.
- Tested with automated tests on simulated Android 15; behaviour can differ between phone makers.

## How it works

| Part | Source |
| --- | --- |
| API client, address and method checks | [`RailApi.kt`](app/src/main/java/com/railviewer/android/RailApi.kt) |
| Screens' state, navigation, loading and saving | [`ViewerModel.kt`](app/src/main/java/com/railviewer/android/ViewerModel.kt) |
| Encrypted case and run cache, incremental sync | [`DeviceCache.kt`](app/src/main/java/com/railviewer/android/DeviceCache.kt) |
| Encrypted API key | [`CredentialVault.kt`](app/src/main/java/com/railviewer/android/CredentialVault.kt) |
| Folder tree, search, filters and sorting | [`CaseBrowseRules.kt`](app/src/main/java/com/railviewer/android/CaseBrowseRules.kt), [`CaseBrowser.kt`](app/src/main/java/com/railviewer/android/CaseBrowser.kt) |
| Runs, plans and status bars | [`RunBrowser.kt`](app/src/main/java/com/railviewer/android/RunBrowser.kt) |
| Custom fields and edit forms | [`FieldCatalog.kt`](app/src/main/java/com/railviewer/android/FieldCatalog.kt), [`RailControls.kt`](app/src/main/java/com/railviewer/android/RailControls.kt) |
| Update check, download and verification | [`AppUpdate.kt`](app/src/main/java/com/railviewer/android/AppUpdate.kt), [`UpdateModel.kt`](app/src/main/java/com/railviewer/android/UpdateModel.kt) |
| Demo workspace | [`DemoSource.kt`](app/src/main/java/com/railviewer/android/DemoSource.kt) |

The app is written in Kotlin with Jetpack Compose; OkHttp is its only networking library.

## Building

You need JDK 17 or newer and the Android SDK (platform 36). Set `ANDROID_HOME`, or put `sdk.dir` into a `local.properties` file.

```
gradlew :app:assembleDebug        debug APK, signed with your own debug key
gradlew :app:testDebugUnitTest    unit and screen tests on the JVM, no phone needed
gradlew :app:lintDebug            Android lint
```

The first test run downloads the Android image that Robolectric simulates. The tests use demo data and a local HTTPS server, never a real
workspace. Rendered screens are written to `app/build/reports/screenshots`.

On Windows, `scripts/package-release.ps1` tests, builds and signs a release APK (PowerShell 7). The first run creates a signing key in the
ignored `.private` folder; back it up, because updates have to be signed with the same key. An APK signed with your key cannot be
installed over an official one, and it refuses official updates for the same reason. To publish your own updates, change the repository in
`AppUpdate.kt`.
