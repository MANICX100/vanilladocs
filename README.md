# Vanilla Docs

[![Release](https://img.shields.io/github/v/release/MANICX100/vanilladocs?include_prereleases)](https://github.com/MANICX100/vanilladocs/releases)
[![Downloads](https://img.shields.io/github/downloads/MANICX100/vanilladocs/total)](https://github.com/MANICX100/vanilladocs/releases)
![Android 6+](https://img.shields.io/badge/Android-6%2B-116456)
![Java 17](https://img.shields.io/badge/Java-17-116456)
![Play Services free](https://img.shields.io/badge/Play_Services-none-116456)

[![MIT licence](https://img.shields.io/badge/licence-MIT-116456)](LICENSE)

Vanilla Docs is an independent Android client for Google Docs by **Dan Kendall**, released under the [MIT licence](LICENSE). Built with Android platform views, Android Keystore and HTTPS. No Google Play Services, microG, bundled Google SDK, analytics or advertising. Google hosts the documents and handles account sign-in.

**Early preview.** [Download the signed APK](https://github.com/MANICX100/vanilladocs/releases/download/v0.1.9/Vanilla-Docs-0.1.9.apk) and open it on Android 6 or newer. Allow installation from your download app if asked. Try the editor on the welcome screen to explore without signing in. Cloud operations require a browser, internet access, a Google account and [your own OAuth configuration](#sign-in). No shared OAuth client is bundled. An in-place upgrade preserves your existing sign-in.

<img src="docs/welcome.png" alt="Vanilla Docs welcome screen" width="240"> <img src="docs/editor.png" alt="Editor with top, bottom and Find buttons beside the title" width="240"> <img src="docs/find.png" alt="Find with a highlighted result and navigation arrows" width="240">

## Save highlighted text

1. Highlight text in another app and choose **Share → Vanilla Docs** or **Save to Vanilla Docs** in the selection menu.
2. Once connected, Vanilla Docs creates a Google document automatically and opens it. The first nonblank line supplies the title, capped at 120 Unicode code points. The body includes the entire selection, including that line. Line endings are normalized and unsupported control and private-use characters are removed.
3. Wait for **Saved**. If a write fails, keep the editor open. Once Google returns a document ID, a retry in the same editor uses that ID. Check Drive before retrying if the original create request timed out.

If signed out, the latest shared selection is encrypted locally until sign-in. A new selection replaces the pending one. Choose **Discard selection** to clear it. Any app can send a text intent that launches this foreground action, so connect only on a phone where you trust the installed apps.

## Sign-in

In [Google Cloud](https://console.cloud.google.com/), create a project, enable the [Docs API](https://console.cloud.google.com/apis/library/docs.googleapis.com) and [Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com), and configure Google Auth Platform branding, audience and data access. For personal testing, add your account as a test user. The app requests the restricted scope `https://www.googleapis.com/auth/drive` to search, open, rename and trash existing documents as well as create new ones. **This grants access to all of Drive.** The app limits its library to Google Docs. Public distribution of a shared OAuth client may require [Google verification](https://developers.google.com/workspace/drive/api/guides/api-specific-auth).

Choose one of these two setups.

### Android client when available

Google [restricts custom URI schemes](https://developers.google.com/identity/protocols/oauth2/native-app). Use this path only if your console offers the [advanced opt-in](https://developers.googleblog.com/en/improving-user-safety-in-oauth-flows-through-new-oauth-custom-uri-scheme-restrictions/) and accepts the redirect. Otherwise use the web client below.

1. Create an Android OAuth client for package `io.github.manicx100.vanilladocs`. For the signed v0.1.9 APK the certificate SHA-1 is `29:84:EF:5E:27:9E:48:ED:32:B3:D2:5D:0D:3C:42:17:CE:9A:15:42`. If you sign your own build, use its certificate. Google may limit registration of the same package and certificate pair across projects.
2. Enable the custom URI scheme in advanced settings. The return URI is `io.github.manicx100.vanilladocs:/oauth2redirect`.
3. Tap **Set up sign-in**, paste the Android client ID ending in `.apps.googleusercontent.com`, and continue in your browser. Choose Vanilla Docs to handle the return link.

### Web client with your own HTTPS relay

1. Create a Cloudflare Worker using [relay/worker.js](relay/worker.js) as the module. Deploy it on a dedicated HTTPS origin you control. Disable request logging and tracing, including logs of URLs with query strings.
2. Create a **Web application** OAuth client. Register the exact authorized redirect URI `https://YOUR-HOST/callback`.
3. Set Worker secrets `CLIENT_ID` and `CLIENT_SECRET` from that client and redeploy. Check that `https://YOUR-HOST/client` returns only the public client ID.
4. Enter `https://YOUR-HOST` in **Set up sign-in**, with no trailing slash. Complete consent in your browser and tap **Return to Vanilla Docs**.

Only use a relay you control. It sees authorization codes and tokens, including refresh tokens. The client secret stays on the server. Documents go directly between the phone and Google. Both flows use a random state and PKCE. The app encrypts the refresh token with Android Keystore. **Account → Disconnect** removes the local sign-in. [Revoke Google access](https://myaccount.google.com/permissions) separately.

## Recent documents

Use **＋** to create a document. The library fits as many columns as the window allows and moves dates below titles on narrow screens or with large text.

After the first successful sync, Vanilla Docs shows up to 50 recent documents from an encrypted list on your phone. It refreshes the list in the background when you launch the app. Returning from the editor reuses recent results for up to a minute. Use **Refresh** to check for changes at any time.

You can browse the saved list without a connection. First opens, saving and Drive searches require internet access. The list can be stale until a refresh succeeds. It contains document IDs, names, modification dates and trash permissions. Document bodies and search results are excluded from the saved list.

Up to four recently opened documents can reopen from memory for one minute after download. Large documents may not fit. A cached copy can miss changes made elsewhere. Tap **Refresh** before opening to fetch a fresh copy. Editing or trashing evicts the document. **Account → Disconnect** clears both caches. You can go back while a download is pending.

## Display settings

Open **Settings** on the welcome screen or **Account → Settings** in the library. Choose a **Theme** from the dropdown and tap **Apply**.

- **Light Mode** keeps the original light colours.
- **Dark Mode** uses a true black reading surface, white text and mint controls.
- **System Default** follows Android’s theme. This is the default unless you previously enabled the OLED theme. If Android switches themes while a document is open, the change takes effect when you close the document.

Use **Layout** to see images in their original page positions. The text editor skips embedded objects.

## Reading and editing

- Browse recent documents, search by title, load more results, create and rename documents. Use the section chooser for tabs, nested tabs, table cells, headers, footers and footnotes.
- Tap the up or down arrow beside the title to jump to the top or bottom of the document. The arrows go to the start of the first text section and the end of the last, including across tabs. They also work in view-only documents.
- Tap the magnifying glass beside the document title or press **Ctrl+F**. Find searches all text sections on the device, including unsaved edits, ignoring case. The arrows move between matches and wrap at either end. Tap **×** to return to the document. Find also works in view-only documents.
- Tap the trash icon next to a document and confirm **Move to trash**. The button appears when Drive allows you to trash the file. To restore a document, open [Drive trash](https://drive.google.com/drive/trash). Vanilla Docs never permanently deletes files.
- Select text for bold, italic, underline or strikethrough. Tap **Save** before leaving. The editor sends targeted edits and checks the revision for content changes. If another edit conflicts, share your changed section to keep a copy and reopen the document. Renaming is a separate Drive request.
- **Layout** renders Google's PDF export one page at a time, including images and tables. [Google limits exports to 10 MB](https://developers.google.com/workspace/drive/api/reference/rest/v3/files/export). The temporary PDF uses private app cache and is removed when the viewer closes.
- **Share** sends the current section as text. It does not change document permissions.

The editor handles text and basic formatting. It does not offer image insertion, structural table editing, comments, suggestions, full layout editing or live collaboration. Text runs around unsupported objects may appear in separate sections. Unsaved edits are held in memory and can be lost if Android kills the process. There is no offline sync. The welcome-screen editor is a disposable preview.

## Build and test

Use JDK 17 or 21, Android SDK platform 36 and build tools 35 or newer. Set `ANDROID_HOME` to your SDK directory.

```sh
./gradlew assembleDebug testReleaseUnitTest lintRelease
bun test relay
```

The debug package has a `.debug` suffix. For a signed release set `VANILLA_STORE` to the absolute keystore path and `VANILLA_PASSWORD` to the store and key password. Use key alias `vanilla`. Run `./gradlew assembleRelease`. Keep the signing key and password outside the repository.

On a fresh debug installation, run the simulated account test with the following commands.

```sh
./gradlew assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w io.github.manicx100.vanilladocs.debug.test/io.github.manicx100.vanilladocs.SmokeTest
```

The test follows the system theme by default. Add `-e dark true` or `-e dark false` after `instrument -w` to force dark or light mode. The test exercises the theme dropdown, Android Keystore, selection capture, creation, library navigation, text edits, formatting, top and bottom navigation, cross-tab Find, saving, responsive column counts, repeated opens, cancellation, cached startup during a delayed request, offline fallback, sign-out cleanup, PDF rendering, missing titles, trash confirmation and cancellation with simulated Google responses. For a live acceptance check, use a test account, share two lines, verify the title and both body lines in Google's web editor, then edit and reopen on Android. Modify the document in the browser while the phone holds an older copy and verify that saving the stale content is rejected.

## Performance

The release has no runtime dependencies. It uses Android's native text and PDF rendering, separate workers for list refreshes and foreground operations, paged lists and batched edits. Consecutive typing is coalesced.

| Signed build | First frame | Recent list | PSS | APK |
| --- | ---: | ---: | ---: | ---: |
| v0.1.2 | 70 ms | ~1.7 s | 56,187 KiB | 37,827 bytes |
| v0.1.3 with saved list | 72 ms | 82 ms | 54,621 KiB | 40,693 bytes |
| v0.1.3 with saved list and ART speed compilation | 73 ms | 78 ms | 54,676 KiB | 40,693 bytes |

Medians of five signed-in cold launches per configuration on one Android phone. First frame uses `adb shell am start -W -S`. The old list time is estimated from dismissal of the blocking loading dialog and includes network latency. The new time uses Android’s fully drawn report when populated rows are ready to draw. It measures local display while Drive refreshes separately. PSS was sampled with `dumpsys meminfo` about two seconds after launch. Device, network and compilation state affect these results.

### Opening documents

Measured on the API 34 x86_64 emulator at 1080 × 2340 and 440 dpi. Both debug builds used ART speed compilation and the same two-tab fixture with a 250 ms delay per simulated download. Run the instrumentation above after `adb shell cmd package compile -f -m speed io.github.manicx100.vanilladocs.debug` and read `adb logcat -d -s VDbench:I`.

| Build | First open | Reopen | Reopens/s | PSS | ART allocated | Signed APK |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| v0.1.3 | 473 ms | 349 ms | 2.9 | 44,004 KiB | 7.87 MB | 40,693 bytes |
| v0.1.4 | 330 ms | 37 ms | 26.4 | 41,555 KiB | 6.93 MB | 44,242 bytes |

Times include the test harness waiting for the UI to idle. Medians cover three first opens and 18 reopens per build. Throughput excludes time spent returning to the library. PSS and cumulative ART allocations were sampled after seven opens per run. Final descriptor counts settled at 121 in all three runs. These measurements exclude live Google latency, peak memory, large documents and physical hinge behavior.

### Theme and document opening checks

On one API 37 phone, the same debug benchmark in Light Mode gave the following results. Each build ran three times with six cached reopens per run. Times include a simulated 250 ms download for the first open. PSS and cumulative ART allocations include the test harness.

| Build | Median first open | Median reopen | Reopens/s | Median PSS | Median ART allocated | Signed APK |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| v0.1.4 | 285 ms | 16.5 ms | 60.6 | 86,411 KiB | 41.13 MB | 44,242 bytes |
| v0.1.5 | 284 ms | 17 ms | 60.6 | 85,674 KiB | 41.41 MB | 47,531 bytes |
| v0.1.6 | 283 ms | 16 ms | 60.8 | 85,929 KiB | 41.33 MB | 45,428 bytes |

The v0.1.5 and v0.1.6 runs used the same phone in one session. The v0.1.4 row is historical. Throughput uses total reopen time. Timing and PSS ranges overlapped. Both builds finished with 207–208 descriptors. The signed APK shrank by 2,103 bytes. The device tests also covered cancelled opens, a failed refresh, PDF rendering, Dark Mode and System Default. They used simulated Google responses and did not measure peak RAM or long-term heap retention.
