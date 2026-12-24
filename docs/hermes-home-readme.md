> Archived README of **Hermes Home 1.5**, the project Security GenZxID is based on. Its download links lead to that project, not to Security GenZxID: see the [current README](../README.md).

<p align="center">
  <a href="https://knxxy205.github.io/hermes-home-website/en/"><img src="../image/v1.5/cover.png" width="100%" alt="Hermes Home for Android with Kedip, Terminal, Folder and Hermes" /></a>
</p>

<p align="center"><strong>English</strong> · <a href="hermes-home-readme.id.md">Bahasa Indonesia</a></p>

<p align="center">
  <strong>Hi, I’m Kedip!</strong><br />
  Check on your Linux server from Android, move files over SFTP and open an SSH session when something needs fixing.
</p>

<p align="center">
  <a href="https://github.com/knxxy205/Hermes-Home/releases/download/v1.5.0-beta.4/Hermes-Home-v1.5.0-beta.4.apk"><img src="../image/v1.4/download.png" width="188" alt="Download beta APK" /></a><br />
  <sub><a href="https://github.com/knxxy205/Hermes-Home/releases/tag/v1.5.0-beta.4">v1.5.0-beta.4 · Release notes and SHA-256</a>　·　Android 7.0+　·　<a href="../LICENSE">GPL-3.0-only</a></sub>
</p>

<p align="center">
  <a href="https://knxxy205.github.io/hermes-home-website/en/#demo"><strong>Try the demo</strong></a>　·　<a href="#quick-start">Quick start</a>　·　<a href="#updating-an-existing-installation">How to update</a>　·　<a href="user-guide.md">User guide</a>　·　<a href="../CHANGELOG.md">Changelog</a>　·　<a href="https://github.com/knxxy205/Hermes-Home/issues">Report a bug</a>
</p>

<p align="center"><sub>On an earlier GitHub beta? Open <strong>Settings → App updates → Check for updates</strong>.</sub></p>

## What’s new in 1.5

Pick one of **nine mascots** for each server. Spot **17 file and folder types** by their illustrations. Switch providers right in the Hermes model picker. After browsing an older conversation, tap **New chat** to return to your unsent draft while the app stays open.

<p align="center">
  <img src="../image/v1.5/home.png" width="30%" alt="Home showing CPU, RAM, disk usage, uptime and Docker container count" />
  &nbsp;
  <img src="../image/v1.5/terminal.png" width="30%" alt="Terminal with saved commands" />
  &nbsp;
  <img src="../image/v1.5/files.png" width="28.7%" alt="SFTP folder with breadcrumbs, search, files and an upload action" />
</p>

| Open | What you can do |
| :--- | :--- |
| <img src="../image/v1.5/server.svg" width="32" alt="" /> [**Home**](user-guide.md#home) | Check CPU, RAM, storage and uptime over SSH. See which Docker containers stopped, inspect their images, or open a saved web service. No monitoring agent required. |
| <img src="../image/v1.5/shell.svg" width="32" alt="" /> [**Terminal**](user-guide.md#terminal) | Keep up to five SSH and on-device sessions open. Search scrollback, copy a selection, review multiline pastes and reuse saved commands. |
| <img src="../image/v1.5/folder.svg" width="32" alt="" /> [**Files**](user-guide.md#files-over-sftp) | Search remote folders, download files, queue SFTP uploads and retry unfinished transfers. Use Ask AI to prepare a draft before sharing. |
| <img src="../image/v1.5/hermes.svg" width="32" alt="" /> [**Hermes**](user-guide.md#hermes-chat) | Attach a photo or Markdown file, quote an older message and copy code. Switch between **Server & Web** and **General** without losing your draft. |
| <img src="../image/v1.5/gift.svg" width="32" alt="" /> [**Settings**](user-guide.md#appearance-profiles-and-app-lock) | Switch profiles, back up connections, choose English or Indonesian, follow the system theme and turn on update notifications. |

<details>
<summary><strong>More screens · New connection, chat and settings</strong></summary>

<p align="center">
  <img src="../image/v1.4/connect.png" width="30%" alt="New connection dialog with separate SSH and local shell options" />
  &nbsp;
  <img src="../image/v1.5/chat.png" width="28.7%" alt="Hermes Chat welcome screen with suggested questions" />
  &nbsp;
  <img src="../image/v1.5/settings.png" width="30%" alt="Server profiles, appearance, language, privacy and updates in Settings" />
</p>

</details>

<sub>These screens use sample data. The connection dialog is from 1.4. Tap a screen to enlarge it.</sub>

## Quick start

Install the signed APK from [GitHub Releases](https://github.com/knxxy205/Hermes-Home/releases/tag/v1.5.0-beta.4) and unlock the app. Pick the part you want to use first:

- **Try it offline.** Choose **Device terminal** (*Terminal HP*) in **Terminal**. If a session is already open, tap **+** first. Run `pwd` to see your local working directory. This is Android’s `/system/bin/sh`, without root or a bundled package manager. It runs with the app’s permissions, so only enter commands you trust.
- **Connect a server.** Go to **Settings → Server profiles → SSH connection**. Save your host, port, username and password. Connect from Terminal and verify the host-key fingerprint against a trusted source. Home uses the active SSH session. Files requires SFTP.
- **Ask Hermes.** Open **Settings → Server profiles → Provider & model**. Choose your endpoint and model. Chat works independently of SSH. In **⋮**, choose **Server & Web** for infrastructure and web development or **General** for other topics. The mode steers the model; it is not a hard filter.

Your phone needs a route to the server, such as LAN or a separately configured VPN like Tailscale. Hermes Home does not provide a server, VPN or AI subscription.

### From a file to a question

Open a text file in **Files → Ask Hermes**. Check the draft and destination, remove anything private, then tap **Send**. For example, attach a redacted `compose.yaml` and ask *“Which services need this volume, and what would happen if it went offline?”* Suggested server commands require confirmation. Phone commands open in an editor first.

| Chat input | What gets sent |
| :--- | :--- |
| Photo | One photo up to 25 MB, re-encoded as JPEG up to 1,600 px on its longest side. Requires an image-capable model. |
| Text or Markdown | Up to 512 KB of UTF-8 text, including the filename. Text stays in encrypted chat history. |
| Reply | A quote of up to 4,000 characters, even from outside the ten most recent messages. |

**Providers:** ChatGPT (sign in with your account), Gemini, Claude, OpenRouter, 9router and custom OpenAI-compatible endpoints. [Model selection and chat commands →](user-guide.md#providers-and-models)

## New in v1.5.0-beta.4

- **ChatGPT account sign-in.** Log in through the browser instead of pasting an API key. The app catches the redirect on the phone, or you can paste the callback URL. Codex models such as gpt-6-luna and gpt-6-sol work for chat.
- **Model test.** Send one short message to a model, compare response times across providers, test every listed model after a single confirmation, then tap **Use this model** on one that passed. Every test uses provider quota.
- **Docker control.** Open a container from Home to read its details and logs, then start, stop or restart it after confirming the exact command.
- **Several custom servers and 9Router.** Keep named OpenAI-compatible servers side by side, and use 9Router as its own provider.
- Real provider logos in pickers, more consistent icons, and a smaller APK.

<p align="center">
  <img src="../image/v1.5/preview-chatgpt-sign-in.png" width="30%" alt="Provider and model settings with the ChatGPT · Codex account card and a Sign in with ChatGPT button" />
  &nbsp;
  <img src="../image/v1.5/preview-docker.png" width="30%" alt="Docker panel on Home with search, status filters and sample containers" />
</p>

<sub>Captured from the Android UI with sample data. Screens are shown in Indonesian.</sub>

## New in v1.5.0-beta.3

- **Question Tool in Hermes Agent** uses the same interactive question cards as Provider mode, with selectable options and a custom answer.
- Enable one-tap Terminal SSH disconnect in Settings to close remote sessions and stop reconnect attempts from the notification when the phone is unlocked.
- Background Agent replies clear the waiting notification, and Settings → Updates shows the installed version's notes even when no new APK is available.

## New in v1.5.0-beta.2

The signed APK above can update the previous GitHub beta while keeping its app data. The separate **Preview** app still installs alongside it.

- **Background chat.** Switch apps while the connection is active and get a notification when the reply is ready. SSH agents need **Keep connected** in Terminal settings.
- **AI controls in chat.** Switch providers and models, adjust reasoning effort, queue follow-up messages, and check tokens and reported costs in **Settings → AI usage**.
- **Hermes Agent and OpenClaw.** Connect to an agent running on your own server. In Hermes Agent, choose a working folder for the conversation.
- **Server checks and command analysis.** Review system or Docker checks before allowing them in Supervised mode. Ask the provider to analyze a command’s output from chat.
- **Terminal and SFTP.** Open saved tmux sessions, track file transfers, and choose whether to replace the file, keep both, or cancel when an upload name already exists.
- **In-app release highlights.** The update popup appears once per version. Open **Settings → App updates** for the full list of changes when the release includes notes.

<details>
<summary><strong>New screenshots · Updates, AI usage and tmux</strong></summary>

<p align="center">
  <img src="../image/v1.5/preview-update-popup.png" width="23%" alt="Update popup showing one highlight and two actions: Later and View update" />
  &nbsp;
  <img src="../image/v1.5/preview-update-details.png" width="23%" alt="App updates with the full release highlights for an example beta" />
  &nbsp;
  <img src="../image/v1.5/preview-ai-usage.png" width="23%" alt="AI usage in dark mode with sample token totals for Hermes Agent and OpenClaw" />
  &nbsp;
  <img src="../image/v1.5/preview-tmux.png" width="23%" alt="Terminal connection picker with plain SSH, a new tmux session and a saved session" />
</p>

<sub>Captured from the Android UI with sample data. Screens are shown in Indonesian.</sub>

</details>

Tap **Connect Hermes Agent** in an empty chat or open **Hermes → connection name → Manage SSH agents**. Set up SSH or select **Change** to switch profiles. Return to Hermes, check the API port and tap **Check connection**. Verify the host fingerprint on first connection. Use the Hermes API port separately from the dashboard port. Enter the Hermes `API_SERVER_KEY` if prompted, then tap **Connect Hermes Agent**. Choose the Hermes Agent card for the API server (default port 8642) or the OpenClaw card for its gateway with Chat Completions enabled (18789). The app never starts these services. Agents can run tools with their server permissions. Expand **API port** and use **Forget access** to remove the local credential.

Hermes Agent replies appear as the server streams text. The app can reuse the same SSH connection for 60 seconds after a reply while Hermes is open. The typing indicator and answer share a bubble. Tap the activity summary for details. Completed replies have Copy, Share and Reply actions, with the time shown if enabled in Settings.

Type `/` to see suggestions. Hermes skills are requested in text. Compatible structured questions appear as cards that send text replies. Choose several photos or UTF-8 documents at once, up to four attachments total. Tap × on a thumbnail to remove just that photo. Text is limited to 512 KB each and 1 MB combined. Images have a 25 MB source limit each and an 8 MB combined encoded limit.

Tap the current model in the Hermes Agent composer or enter `/model` to pick a server provider and model. This sets the next request without changing the gateway default or submitting your draft. Older gateways may only list aliases. To attach PDFs, ZIP archives, audio, video and other files to server agents, choose **+ → Any file** (50 MB combined). Confirm to save originals including metadata in a `Hermes-Chat-…` folder under the SFTP home. The agent gets paths and may need additional tools and access to the same filesystem. Delete server copies in Files when done.

**Hermes Agent progress.** For text messages the app checks API capabilities over SSH. With Runs support it submits one task and saves the returned ID in encrypted chat history. Expand activity to inspect up to 32 recent steps reported while connected. Recovery checks the existing task. Use **Fetch result** to check again while the server retains it. Photos and older servers use Chat Completions without run recovery.

**Reasoning and approvals.** Tap the current model to change reasoning effort. Direct providers and Hermes Agent remember separate preferences. Default follows the server. Some models may reject or ignore Extra High or Max. Review lets you inspect requests from Hermes. Auto-deny rejects supported approval requests on new Hermes runs. Actions already allowed by the server can still run.

**Provider checks (Preview).** Verify the SSH key in Terminal, then ask a tool-capable model to check server health or count Docker containers. **Supervised** is the default: review each target and the numbers that will be shared, then allow once or deny. **Auto Read** is temporary for the current chat and destination only. **Chat Only** disables checks and run buttons. No arbitrary commands are accepted from the model.

**Command analysis (Preview).** Review a suggested command in **Run on server**. Opt into **Analyze with AI right away** to get a reply from the displayed Provider without typing a follow-up. Leave it off for local output. Avoid sharing secrets. If the answer is lost, **Analyze output** uses the saved result without repeating SSH. A new analysis can incur usage charges.

**Task controls.** Stop waiting detaches the phone. To ask the server to stop, choose **Stop task** or `/stop` and confirm. For supported pending requests, review the command before choosing **Allow once** or **Deny**. `/approve` opens review. `/deny` rejects the active request. Neither activity text nor a model reply grants approval. Check the server if details are unavailable.

**Chat context and destination.** `/compress` (also `/compres`) prepares local excerpts of the outgoing Hermes Agent text context. Review the character counts and excerpts before applying. The original transcript remains available. This does not change Telegram sessions or server settings. Use `/skills` to browse skills, `/resume` for local history, `/new` for a fresh chat and `/usage` for AI usage. Tap the connection name above the chat to choose **Hermes Agent** or **Provider**. Each agent and the direct Provider mode restore their own last chat and history without transferring drafts, attachments or working folders. All direct providers share one history. Use `/model` to change models.

**Provider attachments.** Use **+ → Files** to select Markdown, CSV, JSON, code or other UTF-8 text. OpenAI, Claude, OpenRouter and compatible custom endpoints can also receive original PDFs up to 2 MB each with a PDF-capable model. Photos and PDFs share an 8 MB encoded limit. PDF bytes and metadata go only with that request, not through SFTP.

**tmux sessions.** Enable **Use tmux** in Terminal settings and choose a host. Choose **Plain SSH**, **New tmux session** or a saved session, even if one tab is already connected. Drag down or select **tmux history** to read a snapshot of the active pane with up to 1,000 earlier lines. **Back to terminal** returns to live output. If tmux is unavailable, follow the manual server installation guidance or use **Plain SSH**. Closing a tab detaches it. Turning off tmux affects new connections.

Use the trash icon under **⋯ → Manage tmux** and confirm **End session** to close all windows in that server session. Unsaved work may be lost. If the outcome is uncertain the record stays available. **Remove local record** only removes the shortcut on this device.

**Choose a model.** Tap the model name in chat. Use the icons on the left to browse providers, search, then tap a model to select it. Stars save favorites on your device without switching models. With Hermes Agent, choose **Server default** to follow the server again.

**Chat queue.** While a reply is in progress, type and tap the arrow to queue up to five messages. Edit or remove each message before it starts. They run in order, pausing on errors, stops and clarification cards. Unsent items stay in app memory only. The square button stops waiting on this device. For compatible Hermes runs you can also choose **Stop on server**. OpenClaw may continue working after you stop waiting.

**File transfers.** Review the files and destination before uploading. If an agent upload fails, retry in the same dialog to continue from the unfinished file. Tap a remote file to review the download without loading its contents. After saving, **Open folder** offers compatible file managers for the selected phone folder and **Open with** lets you choose an app. Automatic opening is optional for a single eligible file while Files stays active and the device is unlocked. The download progress notification includes a cancel action. Downloads cannot resume after Android ends the app process.

**Working folder per chat.** In Hermes Agent, tap **Choose working folder** above the composer or **Files → ⋮ → Set working folder**. Browse over SSH or enter an absolute path and tap the arrow. Check the path and tap **Use this folder**. Tap the path again to change or remove it. Future messages include the path as guidance for the agent’s tools. Selecting a folder does not upload the project, change the terminal’s initial directory or restrict agent permissions. The agent needs access to that path in its own environment.

**Background replies.** For SSH agents, select **Settings → Terminal → SSH and notifications → Keep connected**. After sending a message, switch apps and tap the notification to return to Hermes. Unlock if prompted. Automatic disconnect stops waiting for SSH agent replies when the app goes into the background. Direct providers work independently of SSH. Network loss, timeouts and process termination can interrupt replies. The app does not automatically resend a message. One private notification covers the queue. It updates when the last reply is ready or needs attention, including while another tab is open. Reading that conversation clears the result.

In **Files → ⋮ → Ask AI**, review what will be added to your Hermes draft. Folder previews include up to 50 direct names. Eligible text files up to 512 KB can include an 8,000-character excerpt. Binary, oversized and potentially sensitive files are limited to paths and metadata. Check the destination and private information before sending.

**Settings → AI usage** tracks successful replies across profiles on this phone. Choose Cost or Tokens and a 24-hour, 7-, 30- or 90-day window. Tap a bar, open the table or filter by service. Only reported USD costs count toward the total. Subscription balances and activity on other devices are not synced. **Settings → Terminal → SSH and notifications** controls background SSH. Select **Keep connected**, allow notifications and check battery restrictions if the connection drops. Enable **Keep SSH after swipe** to retain remote terminal sessions when removing the app from Recents. This option is off by default. Terminal pauses retries while Android reports no network and resumes when a route returns. Reconnecting plain SSH starts a new shell without replaying commands. Disconnect from Terminal or its notification when finished. Android, battery restrictions and server policies can still end sessions. Reorder shortcuts with the sliders icon next to the palette in the terminal keyboard panel and open upload notifications for per-file results and retry options.

## Updating an existing installation

**Coming from 1.3.x?** Install the latest signed APK once over your existing GitHub beta. Keep the old app installed and keep its data. **Preview** is a separate app and does not share profiles or chats with the release.

1. Open **Settings → App updates → Check for updates**.
2. For notifications, enable **Automatic checks** and allow notifications. Android schedules a version check roughly every 12 hours while online. It does not download APKs in the background.
3. Save any terminal work. Tap **Download update**, allow installation from this app if prompted, then tap **Install** and confirm with Android.

Hermes Home verifies the file size, SHA-256, package, version, Android compatibility and signing identity. If the signature differs, **do not uninstall to bypass the warning**. [Update compatibility →](update-compatibility.md)

## Security and privacy

SSH credentials, API keys and saved chats use local AES-GCM encryption backed by Android Keystore. Profile exports contain credentials. Protect both the backup file and its password.

Messages and attachments go to your configured AI endpoint. A router may forward them to another provider. Check the destination before sending. Do not post credentials, private addresses or unredacted logs in public issues.

[Privacy policy](../PRIVACY.md) · [Report a vulnerability privately](../SECURITY.md) · [Third-party notices](../THIRD_PARTY_NOTICES.md)

## Build and test

Native Android app written in **Kotlin** with **Jetpack Compose** and a native PTY for the phone shell. Use JDK 17, a Java 21 test toolchain, Gradle 9.3.1, Android SDK 36.1, NDK 28.2.13676358 and CMake 3.22.1.

```sh
gradle :app:assembleDebug
gradle :app:testDebugUnitTest :app:lintRelease :app:assembleDebugAndroidTest
python3 -m unittest discover -s scripts -p 'test_*.py'
```

The debug build installs as **Hermes Home Preview**. [Build outputs](user-guide.md#build-and-test) · [Signing and release checks](release-build.md)

## Beta limitations

- SSH login uses a username and password. Public-key login is not available in the connection form.
- File downloads need the app process to remain alive. Folder downloads and nonempty-folder deletion are not supported.
- Android power restrictions and network changes can interrupt sessions. A physical-device upgrade retaining existing profiles and chats still needs verification.

[Release workflow](https://github.com/knxxy205/Hermes-Home/actions/workflows/release-beta.yml) · [Full testing notes](user-guide.md#beta-limitations)

---

Hermes Home is licensed under [GPL-3.0-only](../LICENSE). The terminal emulator and renderer derive from [Termux](https://github.com/termux/termux-app) v0.118.0. Upstream notices and exceptions remain in effect. [License details](license-review.md) · [Back to top](#top)

<p align="center"><img src="../image/v1.5/guard.svg" width="116" alt="" /><br /><sub>All quiet on the server? Time for a break.　·　<a href="https://knxxy205.github.io/hermes-home-website/en/">Website</a></sub></p>
