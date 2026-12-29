# Changelog

## 0.5.0

- The app can update itself. Once a day it asks GitHub whether a newer version is published and offers it on the project list; *Later* hides that version.
- *Settings → Updates* checks on request and turns the daily check off. The connection screen has *Check for updates* too.
- A downloaded update is installed only if its size and SHA-256 match the published release and it is signed with the same key as the installed app. Android still asks you to confirm.
- Settings open at full height, so nothing is hidden below the edge.

Versions up to 0.4.4 have no updater, so 0.5.0 has to be installed by hand once. Your saved workspace is kept.

## 0.4.4

**Editing**
- Spaces and line breaks can be typed in test steps again. Every trailing space was removed while typing, which joined words together.
- A result that could not be sent because the phone is offline keeps its text and can be saved again. Server errors that may have stored the change are no longer offered for a blind retry.
- When a save cannot be confirmed, the text can still be selected and copied.
- Closed runs no longer offer *Add result*, which TestRail does not accept.

**Runs and results**
- Fixed a crash when a run was created while a long list of runs was loading.
- Search, status filter and sorting of a run's tests are kept after *Refresh*, *Load more* and *Back*.
- The run's chart and counts follow a result you just added, and reopening a run no longer brings the old status or case title back.
- Comments without a status are shown as "Comment" instead of "Status 0".
- Completed runs follow the chosen order within each date.

**Loading and connection**
- When the app starts offline, the saved workspace can be reconnected with one tap instead of typing the API key again.
- Leaving the demo no longer deletes the saved API key.
- A list that was left before it had loaded completely is loaded again on *Back* instead of staying incomplete.
- User names work for accounts without administrator rights, and custom user fields show names instead of numbers.
- Names of priorities, types and users that failed to load are requested again instead of staying missing until reconnecting.
- Cached data that was still being written when you disconnected can no longer reappear.

**Smaller things**
- Status bar icons are readable on the dark toolbar in the light theme, and the keyboard no longer covers the end of a list.
- Searching cases for the letter "c" no longer matches everything.
- Large responses are processed in the background, and folder counts are faster in suites with many folders.

## 0.4.3

- Folder counts follow the active search and filters, including matching subfolders.
- Search, filters, sorting, the selected folder and the folder view are remembered for each account, project and suite.
- *Reset folder view* keeps the filters; *Clear filters* keeps the folder view.
