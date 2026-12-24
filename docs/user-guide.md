# Hermes Home · User guide

[← Overview](../README.md) · [Bahasa Indonesia](../README.id.md) · [Download](https://github.com/genzxidproject/Security-GenZxID/releases)

[Setup](#setup) · [Updates](#updating-an-existing-installation) · [Home](#home) · [Terminal](#terminal) · [Files](#files-over-sftp) · [Chat](#hermes-chat) · [Settings](#appearance-profiles-and-app-lock) · [Build](#build-and-test) · [Privacy](#security-and-privacy)

## Requirements

- Android **7.0 (API 24)** or later.
- An SSH server for remote sessions, with SFTP enabled for file management. The device terminal works offline.
- Network access from the phone to that server, using LAN or a private network such as Tailscale. Install and configure any VPN separately.
- Optional: an AI provider account/key or your own compatible endpoint for chat. Chat does not require SSH to be configured.

Use HTTPS for public AI endpoints. Plain HTTP is restricted to local/private destinations, including redirects and their resolved network addresses.

## Setup

1. Download a signed APK from [GitHub Releases](https://github.com/genzxidproject/Security-GenZxID/releases) and install it. Android may ask you to permit installation from your browser or file manager.
2. Unlock Hermes Home using the app's unlock button and Android authentication.
3. Open **Settings > Server profiles**. Add or select a profile. Under **SSH connection**, enter the host, port, username, and a password or SSH key.
4. Save the profile and connect from Terminal or Files. Compare the SSH host-key fingerprint with a trusted source before accepting it; investigate an unexpected change.
5. For chat, open **Settings > Server profiles > Provider & model**, choose a provider, save its base URL/API key/model, and select a text-chat model. Use the AI connection check to verify a reply.
6. Open **Settings** to choose language, theme, terminal controls, or chat preferences.

## Updating an existing installation

On 1.4.0 and later open **Settings → App updates → Check for updates**. To get notified of new versions, enable **Automatic checks** and allow notifications. Android schedules these checks roughly every 12 hours when online. Only version metadata is fetched automatically. Tap **Download update**, allow installs from this app if Android requests it, then tap **Install** and confirm in the system installer. The app checks the SHA-256 digest, package, version, minimum Android version and signing identity before handing off the APK. Save terminal work first: updating may stop running sessions.

Versions before 1.4.0 need one manual install of the latest signed APK from Releases to get the updater. Preview and regular releases are separate channels; a normal release is not a Preview update.

Install the next correctly signed release APK **over the existing GitHub app**. Keep the old app installed and do not clear its data. Android can retain its profiles, local preferences, and conversation history when an update uses the same application ID and signing identity.

| Build | Package | Intended use |
| --- | --- | --- |
| Signed GitHub release | `com.aistudio.homeserver.thns` | Updates the existing GitHub beta when signed with its original key. The 1.5.0 source uses version code 8, following 1.4.0 (7). |
| Local debug/compact preview | `com.aistudio.homeserver.thns.preview` | Installs alongside the release for testing. It does not update or share private data with the main app. |

Two launcher icons mean both packages are installed. Updating the main app does not automatically merge data created in the preview. Export/import connection profiles if needed, and verify the main app before removing a preview. If Android reports a signature conflict, do not uninstall the existing app to bypass it; obtain the candidate signed with the original release identity.

Before a wider rollout, test an update from 1.3.2 without uninstalling and confirm saved profiles, chat history, unlock, SSH, SFTP, and uploads. See [update compatibility](update-compatibility.md) and [release build instructions](release-build.md).

## Home

- Connect a Linux host or select an existing SSH session in Terminal. The middle tab samples CPU activity over one second, memory usage (`MemTotal − MemAvailable`), the root filesystem and uptime. A dash means unavailable, not zero.
- Monitoring uses a separate read-only exec channel over the active connection while Home is visible. It waits ten seconds between samples. No server agent is required. Restricted SSH accounts or missing Linux utilities may prevent collection. Choose an SSH tab to see server metrics while a device shell is open.
- Tap the arrow on the CPU card to return to the active terminal. RAM, disk and uptime open their respective details. The Docker card shows the active count; tap it to see every container by name, image and state, including stopped containers; search by name or image, or filter Up/Down, once there are more than four. In the Preview, tap a container to see its status, start time, exit code, restarts, restart policy and ports, read its last 200 log lines, and start, stop or restart it. Each action shows the exact `docker` command and runs only after you confirm. Logs stay on the phone and are not saved. Home checks Docker every 30 seconds while visible using the existing SSH account. If Docker access is unavailable, the Linux metrics continue separately.
- The usage chart keeps up to 7 days for every server connected over SSH while the app is running. Switch servers to see another server's chart. Nothing is recorded while a server is disconnected or Android has ended the app.
- With Server alerts on, the card under the server name lists problems of all servers that have not recovered: connections, CPU, RAM, disk, starred services, URLs, certificates and backups. The cross hides one until it recovers and happens again. Disk alerts cover only the root filesystem (`/`). Many Linux filesystems reserve about 5% for root, so a limit of 90% or lower warns more reliably than 95%.
- **Pause notifications** in Settings → Server alerts sets quiet hours and mutes a server for 1, 8 or 24 hours or until you unmute it. Checks and history continue. Quiet hours hold back everything; problems that have not recovered are summed up in one notification afterwards (about hourly while the app is closed). Problems of a muted server appear only in the app. The Telegram agent on a VPS is not affected.
- Add a named HTTP(S) port for the displayed server to launch it in a browser. Shortcuts are local to that SSH host, port and username. Review saved commands in Terminal before inserting them.

## Terminal

- Open up to **five terminal sessions**. Choose a saved server or **Terminal HP** (**Device terminal**), rename a session, switch sessions, disconnect, or close one independently.
- The application owns both local and SSH sessions. A foreground service keeps an active connection visible in Android while the app remains running. Removing the app task ends that service; network changes, server behavior, force-stop, and Android power restrictions can interrupt connections.
- Confirm the SSH host-key fingerprint on first connection. The app compares subsequent connections with the trusted key and asks you to review changes.
- Working sessions hide the main navigation. Tap the output to type, swipe the shortcut strip for modifiers and arrows, and tap the active tab to manage sessions. The back arrow restores navigation without closing SSH. Use **+** for another connection or **×** to confirm closing the current session.
- Tap the grid to switch between editing keys, saved commands, history and appearance. The keyboard icon returns to typing. History sends previous and next to the current shell. Recent commands includes shortcuts inserted from Home or Terminal and common commands recognized in the session’s recent output. Tap an entry to review it. The list stays with its session when switching tabs.
- The Terminal settings icon opens preferences in place. Use Files or the active host’s menu for SFTP. Back from SSH or provider settings opened in Server profiles returns to that profile list. Shortcuts from other tabs return to the tab that opened them.
- In the local Preview, enable **Use tmux**, select a host and choose plain SSH, a new tmux session or a saved one. Drag down on a tmux terminal to read a snapshot with up to 1,000 prior lines (512 KiB response limit). Tap **Back to terminal** to see live output.
- Choose a terminal font, size and one of six terminal palettes. The preview changes the actual session and keeps the app theme separate.
- Review multiline pastes before sending them. Enable paste preview for single-line text too.
- Long-press a word and drag either handle. Copy, Paste and Select all appear next to the selection. Tap outside or press Back/Escape to cancel without changing the clipboard.
- Search the current screen and scrollback, move between matches, and refresh the search after more output arrives.
- Browse history with pixel scrolling and return to the latest output. Each session retains its own viewport.
- Pick JetBrains Mono or Fira Code, adjust text size from **10 to 24 sp**, or pinch to resize. Extra keys and keeping the screen awake are optional.
- Save, search, edit, and remove reusable commands. Review commands before inserting or sending them.
- Choose **Terminal HP** to open an interactive `/system/bin/sh` on this device without SSH. Try `pwd`, `ls -la` or `uname -a`. Each tab has its own shell and starts in the same persistent `files/home` directory. Type `exit` to end the shell or close the tab. Removing the app task ends active sessions.
- The shell runs with the app’s Android UID and permissions, without root. It can read or change other app-owned files. Only run commands you trust. Available tools vary by Android build. Termux packages and `pkg` are not bundled.

SSH login uses a password, an SSH key, or both (the key is tried first). Under **SSH connection** choose a key file, paste a key, or create a new Ed25519 key; OpenSSH, PEM, PKCS#8 and PuTTY formats work, with or without a passphrase. Add the public key to `~/.ssh/authorized_keys` on the server yourself. The private key is never shown again, but it is part of the password-protected profile export. The same page lists the host keys you trusted for that address and lets you forget them, for example after reinstalling a server.

## Files over SFTP

### Browse and organize

- Open remote folders using full-width rows, breadcrumbs, or a manually entered path.
- The sort icon next to search switches between name, modification time, and size, and controls hidden files. Use **+** to create a folder or file or refresh the listing. Changing the AI model does not reset your current directory.
- Create files and folders, rename items, and delete files or empty folders.
- Select several items for supported batch operations. Delete confirmation includes the target paths, and the result distinguishes successful and failed operations.
- Inspect names, paths, extensions, size, permissions, and modification times through file information.

In the local Preview, tapping a file opens download confirmation without reading its contents. Once saved, use **Open folder** to choose a compatible file manager for the local directory or **Open with** to choose an app for the file. Android can fall back to its document picker. Folders on the remote SSH server stay in Files, not in the phone’s file manager. Android 7 may start in the default directory.

### Edit text and permissions

- **Edit text** opens a UTF-8 file of up to 128 KB. The text stays in memory: it survives rotation and app lock, but not Android ending the app. Line endings are kept.
- Saving writes a private temporary file beside the original, gives it the same owner and access bits, and swaps it in. If the file changed on the server since you opened it, nothing is overwritten. A change in the instant before the swap cannot be excluded.
- Saving needs write access to the folder. It is refused when the account cannot keep the file's owner or group. ACLs, extended attributes and hard links are not carried over. Links cannot be edited; open the original.
- **Change permissions** sets read, write and run for owner, group and others on one item, never recursively. Setuid, setgid and sticky bits stay as they are.
- Creating a file or renaming never replaces an existing item.

### Find files

Search recursively inside the current folder. Results show their remote paths and appear progressively. Cancel an active search to return to the last successful directory listing; Refresh fetches the current server state.

Search does not follow directory symlinks. It stops at 5,000 results, 10,000 scanned folders, 64 levels, or a 20-second scanning budget. A blocked network call can extend that budget to its connection timeout. Partial results and unreadable directories are labeled.

### Upload and download

- Choose one or more local files and upload them with background work. Each batch records its destination and connection profile so changing folders does not silently redirect the upload.
- If an upload name already exists, **Keep both** suggests an unused numbered copy by default. Choose **Replace** on a regular file and confirm **Replace and upload** to replace that exact name. A retry requires a new review. Folders and symbolic links cannot be replaced.
- Uploads are staged in the destination folder and checked for size before publication. Some servers or filesystems may not support the required rename or hard link. A lost connection can leave a hidden partial file. Changes with identical file metadata may go undetected; avoid concurrent edits. Keep a backup of important files.
- Follow upload progress and results in notifications or transfer history. History records each file's destination, byte count, state, and error.
- Cancel a batch or retry unfinished files while retaining successful entries. If source access is unavailable, the app offers reselection.
- Open a batch from its notification after normal app unlock, or navigate to its destination with the original profile.
- Download files to a folder selected with Android's folder picker. Existing local filenames are preserved by numbering new copies.

Folder downloads are not supported. Downloads require the app process to stay alive and do not automatically resume after it is killed. Upload retry restarts unfinished files; it is not a guarantee of byte-level transfer resume.

## Hermes chat

In the local Preview, the waiting notification changes to the result after the last queued reply, unless you are reading that chat. Android notification settings control alerts.

### Chat mode

Use **⋮ → Server & Web** (default) for infrastructure, networking and building or deploying websites. Choose **General** for other topics. The same choice is available in Chat settings and applies to the next request across chats. It changes model instructions, not the provider or the current conversation. It is not a hard content filter. Start a new chat to avoid sending earlier conversation context. Command confirmation applies in both modes.

### Attachments and replies

Tap the connection name at the top of the conversation to switch between **Provider** and **Hermes Agent**. Saved connections can be selected without repeating setup. Each agent connection and the direct Provider mode restore separate histories, including the last selected chat. Direct providers share a history. Tap the model name in the composer or use `/model` to change models. The connection menu also contains **Manage SSH agents**.

The model picker keeps reasoning and approvals together. **Review** leaves the decision to you when Hermes requests approval. **Auto-deny** rejects new structured approval requests with a request ID and generation on compatible Hermes runs. It does not change server permissions or block tools already allowed by the server. Photos, older gateways and recovered runs may require server-side review.

### Direct Provider checks (Preview)

Verify the server key in Terminal first. In Provider chat, try “Check CPU and RAM now” with a model that supports tools. The phone uses a separate, short-lived SSH connection. No server agent is required. A check cannot enroll a key, edit files, restart services or run a model-supplied command.

- **Supervised** (default): review the SSH account, server, recipient and data. Tap **Show command** for the exact fixed command. **Allow once** applies to this check only. **Deny**, Stop or a two-minute timeout ends the request without submitting that check's result.
- **Auto Read**: choose it on the active model only if you trust this endpoint with the listed metrics. Only new checks while viewing this chat can run automatically. Changing the conversation, profile, provider or model clears this temporary choice. Proposals received off-screen still need a tap.
- **Chat Only** (previously Copy only): no tools or run buttons. Choose it if a provider rejects tools, then send again manually.

Leaving the chat tab does not revoke a check you already approved. To let it finish when switching apps, select **SSH and notifications → When switching apps → Stay connected**. **Disconnect automatically** stops an active SSH check when the app goes into the background. A new check proposed off-screen still waits for your decision. Changing the target profile or provider stops the result from being submitted to a different destination.

One Linux health check and one Docker count are allowed per turn, including parallel requests. Each round with results is a new, potentially billable request. Photo and PDF turns omit these tools. The model may answer without requesting a check. Suggested shell snippets have a separate manual review; Auto Read never authorizes them.

For a suggested command, tap **Run on server**. Check the command and destination first. Leave **Analyze with AI right away** off for local output, or select it and confirm **Run & analyze** to send the command and output to the displayed Provider once. You do not need to type another message. Do not enable this for secrets. The analysis turn has no SSH tools. **Open in terminal** is separate and does not capture output for AI.

Each generation uses a fresh connection after an idle gap. When a connection fails before any message body is written, chat waits for a network and retries DNS, socket, and connect timeout failures up to nine times. Stop cancels the wait. After sending, a lost response never triggers an automatic repeat of a generation. If an approved check finished before the connection dropped, the app can show the local readings. **Analyze output** sends saved results to the displayed Provider after confirmation without repeating SSH. This can cost another generation. Hermes Agent can fetch the status of an existing task by ID.

Tap **+** in the composer to choose **Photo**, **Files** (or **Text file**) or **Chat commands**. In the local Preview, select multiple photos or multiple documents at once. Up to four attachments fit in a draft. Tap a thumbnail to review it or × to remove it. Removing the attachment keeps your draft. Tap **Send** to share it with the selected AI endpoint.

- **Photo** accepts up to 25 MB per image and 8 MB combined after encoding. Hermes sends a JPEG with a longest side of up to 1600 pixels. Use an endpoint and model that accept images. To ask the model to inspect the pixels again later, attach the image again.
- **PDF** in Provider mode sends the original file, including embedded metadata, only on that turn. Use a PDF-capable model on OpenAI, Claude, OpenRouter (native processing) or a compatible custom endpoint. Up to 2 MB per PDF; photos and PDFs share the 8 MB encoded limit. To retry, attach the PDF again. This is not an SFTP upload.
- **Text file** reads up to 512 KB of nonempty UTF-8 text, including `.md` and `.txt`. The file name and text become part of the message and encrypted chat history. The model's context limit may be smaller. Check for private data before sending.
- **Reply** beside a message adds a quote. Tap the quote to jump back or remove it to keep just your draft. The request can include up to 4,000 characters from the selected message even when it is outside the ten most recent messages.
- New answers appear progressively after the provider responds. Copy and command controls appear when the answer is complete. Saved answers open immediately.

### Providers and models

Choose a provider in **Settings > Server profiles > Provider & model**:

| Provider | Connection |
| --- | --- |
| 9Router | Your 9Router instance's API base URL; an API key is optional if the server permits it. Saved independently of custom servers. |
| Custom server | Your OpenAI-compatible API base URL; an API key is optional if the server permits it. Add more named servers as needed. |
| Google Gemini | Google's OpenAI-compatible endpoint with your API key. |
| ChatGPT · Codex (Preview) | Sign in to your ChatGPT account in the browser; the app catches the callback or you paste it. Uses the account's Codex access. |
| Claude (Anthropic) | Anthropic's native Messages API with your API key. |
| OpenRouter | OpenRouter's chat-completions API with your API key. |

Pickers show each provider's own logo. The older **OpenAI** API-key entry is hidden from pickers; a profile that already uses it keeps working and still shows it. The app remembers saved URL, key, and model settings for each provider. In the local Preview, choose **+ Add custom server** to keep multiple named OpenAI-compatible servers, each with its own URL, optional key and model. Select them by name in Settings or the chat model picker. Added servers can be renamed or removed; the original custom slot stays available. Tap **Save** to persist connection changes.

Provider accounts, credits, model permissions, and service availability are your responsibility. Connection checks send a short model request and can consume provider quota.

In Settings → Provider & model, **Test & compare models** lists the provider's models with a **Test** button on each row. One tap sends one short message, with no retry, and shows pass or fail, response time and a sample reply. Results from different providers stay in memory for the session so you can compare them and copy a summary; they are cleared when the app closes. **Test all (N)** asks once, then tests every listed model (or every search match) one at a time; **Stop** cancels the remaining ones. Tap **Use this model** on a row that passed to select it for the connection, then tap **Save** to keep the change. Every test uses provider quota.

Tap the chat title or the controls icon in the empty composer, use `/model`, or open connection settings to pick a model. Search the server's catalog, see the current model first, and select a returned model ID. The picker uses a fixed window so scrolling a long list does not drag the whole panel. If catalog discovery is unavailable, you can enter the model ID manually in connection settings.

### ChatGPT account sign-in (Preview)

1. Open **Settings > Server profiles > Provider & model**, then select **ChatGPT · Codex**.
2. Tap **Sign in with ChatGPT**, then **Open sign-in**. The browser opens OpenAI's sign-in page.
3. Sign in and approve access. The browser returns to `http://localhost:1455/auth/callback`; Hermes Home listens there on the phone only and connects automatically.
4. If Android paused the app and the browser shows an error page, copy the full address from the browser bar, return to Hermes Home, paste it into **Or paste the callback URL** and tap **Connect**. Only the callback from the current attempt is accepted.
5. The app stores the local session and reads the available model catalog. Choose a model, then tap **Save**.
6. Send a text message, or use **Test chat reply** to send one short request. It uses the account's Codex allowance. Access depends on the account and OpenAI's service availability.

This connection supports text chat and UTF-8 text files. Photos, original PDFs and automatic Provider server checks are not supported in this Preview.

Account tokens are encrypted on the device in a separate session store. They are excluded from connection-profile exports; importing profiles requires a new sign-in. **Sign out** removes the profile's local session immediately, including before saving the connection form. Deleting the profile also removes its session. Token refresh cannot restore a session after sign-out. This is local sign-out; manage remote account authorizations in OpenAI's account settings.

The app talks directly to OpenAI's fixed authentication and Codex endpoints. It does not ask for your account password inside Hermes Home or send the session to a custom gateway. Chat uses Codex Responses and never automatically repeats a generation after a network or HTTP failure. If the session is rejected, sign out and sign in again. Start a new chat if an older conversation contains unsupported image/PDF turns.

The protocol is covered by synthetic login, refresh, cancellation and SSE tests. A real account's browser approval and response still require verification on a device; these tests do not establish production sign-in availability.

### Conversations and commands

- Tap a suggested question to edit it first. Use the history icon to filter saved conversations by title, the compose icon to start a new chat, and the overflow menu to open chat settings or clear the conversation. Clearing (including `/clear`) and deleting a session both require confirmation.
- Read replies with headings, lists, tables, inline code, and fenced code blocks. Code blocks preserve indentation, scroll horizontally, and have a code-copy action.
- In the local Preview, choose **Files → ⋮ → Ask AI** to prepare a draft with metadata and, for eligible text files, a short excerpt. Check the destination, edit the question or remove the attachment before sending. After sending, these contents are part of the conversation.
- Review a suggested shell command before running it on the configured server or opening it in the interactive terminal. The app shows the target and requires confirmation. With a device tab selected, the command opens in an editable draft. Review each line before inserting it. Multiline pastes may execute immediately. Server commands require SSH and never fall back to the phone.
- Set chat text size from **12 to 22 sp**, show message timestamps, choose whether Enter sends, select an answer style, or add up to 2,000 characters of response instructions.

| Command | Behavior |
| --- | --- |
| `/model` | Open the model picker. `/models` is an alias. |
| `/model name` | Open the picker with a search filter. |
| `/effort` | Show the saved effort and available commands. |
| `/effort low`, `/effort medium`, `/effort high` | Save the requested reasoning effort for subsequent chat messages. |
| `/effort default` | Remove the override and follow the model's default. |
| `/history` | Open saved conversations. `/sesi` is an alias. |
| `/status` | Show the selected profile, model, saved effort, and configuration status. This is not a live server-health check. |
| `/profile` | List saved connection profiles for switching. `/profiles` is an alias. |
| `/clear` | Clear the active chat. `/reset` is an alias. |
| `/help` | Show command help. `/start` is an alias. |

Reasoning effort defaults to **unset**. The app sends a provider-specific field only for recognized model families: `reasoning_effort` for OpenAI and Gemini, `reasoning.effort` for OpenRouter, and `output_config.effort` for Claude. OpenAI-compatible custom endpoints receive `reasoning_effort` for recognized GPT and o-series IDs, including prefixed model names. The Reasoning row stays available while browsing providers. Its value is a preference for compatible models, not a guarantee. Gemini IDs with and without `models/` are recognized. OpenRouter can also advertise support and available levels in the current model catalog. The app omits the field when support is unknown or the selected level is not available. Hermes Agent has a separate preference and receives `model_options.reasoning_effort` on Runs and Chat Completions. `/effort xhigh` and `/effort max` are available in Hermes Agent. A gateway or model can ignore or reject unsupported values. Effort is separate from the concise/step-by-step/detailed answer-style setting.

The app sends the current message with up to ten eligible preceding messages. A saved conversation can contain more history than the context included in each request. Reply quality and any tools offered by a server-side agent depend on that backend.

## Appearance, profiles, and app lock

- Choose **Light**, **Dark**, or **System** theme. The terminal defaults to the dark Hermes palette and has its own appearance controls.
- Choose **Indonesian**, **English**, or the system language. Existing chat messages, filenames, code, and server output are not translated.
- Switch between saved connection profiles, such as home LAN and Tailscale. Each profile stores the server configuration.
- Export and import password-protected connection-profile backups. These exports contain connection credentials; protect the file and its password. They do not transfer chat history between separate app packages.
- Unlock explicitly using biometrics or the device credential when supported. An installed app lock does not replace Android device security or server authentication.
- Open **Settings > Privacy & app** to read the offline privacy, security, and licensing documents or reset application preferences. Resetting preferences keeps server profiles and chat history.
- Choose a theme, language, provider, or response style from a bottom sheet. A check marks the current option. Appearance, Terminal, and chat preferences apply immediately. Profile, SSH, and provider forms have a single Save action in the header. Switching profiles also saves the previous profile's draft.

The floating navigation keeps Terminal, Files, Home, Hermes, and Settings accessible. The app requests the highest supported display refresh rate at the current resolution, including 120 Hz where available. Android, battery settings, and the hardware determine the actual refresh rate; this is not a measured 120 FPS claim.

## Build and test

Use **Java 17**, **Gradle 9.3.1**, **Android SDK 36.1**, **NDK 28.2.13676358** and **CMake 3.22.1**. JVM tests use a **Java 21 toolchain**; install one or allow the configured Gradle toolchain resolver to obtain it. Runtime code targets Java 11.

```sh
# Development build, installed as Hermes Home Preview
gradle :app:assembleDebug

# JVM regressions and compilation/packaging of device tests
gradle :app:testDebugUnitTest :app:assembleDebugAndroidTest

# Release lint and release build
gradle :app:lintRelease :app:assembleRelease
```

| Output | Location |
| --- | --- |
| Debug preview APK | `app/build/outputs/apk/debug/app-debug.apk` |
| Compact preview APK | `app/build/outputs/apk/compact/app-compact.apk` |
| Unsigned release, without signing configuration | `app/build/outputs/apk/release/app-release-unsigned.apk` |
| Signed release, with signing configuration | `app/build/outputs/apk/release/app-release.apk` |

The compact preview is non-debuggable but still uses the preview package and development signing identity. Code/resource shrinking are disabled for both compact and release after startup regressions in shrunk builds. Unsigned APKs are verification artifacts and cannot serve as installable updates.

GitHub's verification workflow runs tests/lint and produces a development APK. The separate signed-beta workflow verifies the release package and original certificate, uploads a review artifact, and runs Android startup/authentication checks before optional publication. Publishing defaults to off. Follow [release signing instructions](release-build.md); do not commit a keystore or its passwords.

## Beta limitations

For the current test results and release scope, see [the project overview](../README.md#beta-limitations). See also [model picker tests](model-picker-fix.md) and [performance changes](performance.md).

- An in-place upgrade from 1.3.2 with real profiles and chat history still needs physical device testing. Preview builds cannot verify that upgrade path.
- Physical 120 Hz timing, keyboard animation, and frame rates have not been measured here.
- Transfers and terminal connections remain subject to network, server, Android lifecycle, and battery restrictions.
- File downloads do not resume after process death; folder downloads and nonempty-folder deletion are not supported.
- The model catalog can include models unsuitable for text chat. Select a text-capable model that your provider account permits.
- Custom OpenAI-compatible servers vary in supported endpoints, fields, and response formats. Effort overrides are omitted for custom servers.
- Terminal search operates on rendered rows, with up to 1,000 matches.

For testing details, see the [Files beta guide](files-beta-testing.md), [terminal/chat interactions](terminal-chat-ux.md), and [release verification history](release-readiness.md).

## Security and privacy

SSH passwords, provider API keys, saved chat sessions, and transfer-history contents are stored locally using the app's encrypted vault/journal. AES-GCM keys are held by Android Keystore. App appearance preferences use a separate local preferences store.

SSH host-key verification protects the selected connection only when you verify fingerprints and investigate changes. Android cloud backup/device transfer exclude the app's preferences. Password-protected profile exports include credentials and need their own secure handling.

Chat messages, selected file contents, and connection requests go to the endpoints you configure. A custom router can forward chat to another provider according to its configuration. The app does not supply those services or control their retention policies. Suggested commands execute only after an app confirmation.

Read the [privacy policy](../PRIVACY.md), [security reporting policy](../SECURITY.md), and the services' own terms before sending private data. Do not put keys, passwords, private server details, or unredacted logs into a public issue.

## Third-party notices and license

Hermes Home's original code is **GPL-3.0-only**. Terminal emulator/renderer sources derive from [Termux](https://github.com/termux/termux-app) v0.118.0; applicable upstream licenses and exceptions remain attached. Font and library notices are included in the app.

See [LICENSE](../LICENSE), [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md), the [license decision](license-review.md), and full texts under `app/src/main/assets/licenses`. Recipients of covered APKs must have access to the corresponding source and build instructions. The app comes without warranty.

© 2026 knxxy205 and Hermes Home contributors.
