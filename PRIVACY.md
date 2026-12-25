# Security GenZxID privacy policy

Development preview. Updated 17 December 2026.

Security GenZxID is an Android client for servers you configure. It is maintained by [genzxidproject](https://github.com/genzxidproject/Security-GenZxID) and based on Hermes Home by knxxy205. You do not need a Security GenZxID account, and the project does not operate a hosted SSH or AI service.

## Information used by the app

| Information | Purpose and destination |
| --- | --- |
| SSH host, port, username, password, and SSH private key with its passphrase | Connect directly to your chosen SSH/SFTP server. |
| AI provider, endpoint, model, and API key | Send model-catalog, connection-check, and chat requests to the custom server or provider you configure. Provider choices include Gemini, OpenAI, Claude, and OpenRouter. |
| Chat messages, selected file contents, and command results you send to Hermes | Provide conversation context to that endpoint. Recent messages may accompany requests, including any server details in them. |
| Remote filenames, paths, permissions, sizes, and modification times | Browse, search, transfer, and manage your server files. |
| Files selected for SFTP transfer | Upload those files to the selected server folder. Downloads are written to the destination provider you choose. |
| Photo or text file selected in Chat | Preview the attachment locally and include it in the request to your AI endpoint when you send the message. |
| Saved connection profiles, chat sessions, terminal snippets, and transfer metadata | Restore settings, conversations, and queued work on your device. |
| App theme, language, terminal/chat preferences, and reasoning effort | Apply and remember your choices locally. Chat answer instructions and supported effort settings accompany model requests. |
| Network availability and Wi-Fi/VPN status | Schedule transfers and check whether the configured server can be reached. |

The app does not include advertising, analytics, a crash-reporting backend, or the Firebase/Gemini SDKs in this release. It does not upload usage statistics to the maintainer. Your Android system, network/DNS provider, GitHub, and any server or storage provider you choose have their own practices.

## Local storage and device authentication

Connection credentials including SSH private keys and their passphrases, provider settings, chat session contents, saved terminal snippets, and the transfer-history journal are encrypted with AES-GCM using an Android Keystore key. Hardware protection depends on the device. Some metadata, such as profile labels, ports, session identifiers, trusted SSH public keys, app preferences, scheduler metadata, and health-check counters, is stored in the app's private storage without separate application encryption.

Android handles biometric or device-credential authentication. Security GenZxID receives the authentication result; it does not receive your fingerprint, face template, or device PIN. App lock controls access to the interface. Scheduled background work can continue while the interface is locked.

Choosing Ask AI on an SFTP item prepares a reviewable draft containing its path and metadata. This can include up to 50 direct folder entries or an excerpt of up to 8,000 characters from an eligible text file of up to 512 KB. Common sensitive names and content patterns are filtered, but the filter cannot detect every secret. Review the preview before adding it to chat. Selecting a photo or text file in Chat also prepares a draft. You can review and remove it before sending. When you send, the selected AI endpoint receives the attachment along with your question or the default request to describe it. Check the destination and visible content first. The provider or its upstream services may retain the request.

Text attachments include the file name and preview text in the message. Phone documents such as Markdown or plain text must be valid UTF-8 up to 512 KB. Their content becomes part of encrypted chat history and can accompany later requests. A reply stores a reference to the selected message and sends up to 4,000 characters of its text as context, even outside the usual ten-message history window.

The Provider and each saved SSH agent have separate local history views. Switching between them does not forward an existing conversation, pending attachment or working folder. Direct providers share the Provider history. Choosing a different direct provider for an existing conversation can send previous messages to that provider with the next request.

With a compatible direct provider, selecting a PDF prepares the original bytes (up to 2 MB each), including any embedded metadata, in memory. Sending or queuing the message authorizes sharing those bytes with the selected endpoint. The request uses a generic PDF filename. Only the message and a PDF indicator are stored in encrypted history. PDF bytes are not automatically included again. The app requests native PDF handling on OpenRouter rather than opting into separate OCR processing. Provider processing, retention and costs depend on the chosen service and model.

The photo picker accepts multiple photos within four attachment slots. The draft holds small thumbnails in memory. Photo attachments use a temporary private cache file during conversion (input up to 25 MB). The app deletes the temporary copy after processing. It sends a JPEG resized to at most 1600 pixels on the longer side, re-encoded without original EXIF location metadata. Visible details remain in the image. The app saves the message and a photo indicator in encrypted history. It does not save image bytes in that history or automatically resend them as context. After a failed request the encoded image can remain in memory for up to ten minutes for manual retry of the same message, model and endpoint. Starting another request clears that retry.

Tapping a remote file opens a download confirmation without reading its contents. Selected upload files may be copied to private staging storage so background work can retain access. These copies are not individually encrypted by the app and consume device storage until associated history/work no longer needs them. App credentials and preferences are excluded from the app's configured Android backup/transfer rules.

Chat mode is stored locally. It changes the topic instructions sent to the provider. Switching modes does not clear the conversation: previous text, including any server details you shared, may remain in the request context. Direct Provider system instructions do not automatically insert the configured SSH username or host.

**Direct Provider checks (Preview).** Supervised asks for each check. Allow once authorizes reading and sending the displayed categories to your configured AI endpoint. A check already authorized can finish and submit those results to the same destination after you leave the chat, including in the background with Stay connected. New requests received off-screen wait for approval. Temporary Auto Read authorizes these checks without additional taps while viewing the same chat and destination. Chat Only disables checks. A Linux check sends numeric CPU usage, RAM and root disk usage/capacity and uptime when available. A Docker check reads names, images and states locally but sends only total and running counts. Neither check sends raw SSH output, SSH credentials or container names. Each follow-up resubmits the conversation context and tool results to the same endpoint and may incur usage charges. The provider can retain this data. Tool exchanges are not archived as raw messages; answers may repeat the numbers and become part of encrypted history and future chat context.

**Manual command results (Preview).** Run on server executes only the command you confirm. Its result is saved in local encrypted chat history and excluded from automatic Provider history. Selecting Analyze with AI right away also shares a command and result excerpt (first 12,000 characters, with best-effort filtering) and conversation context with the displayed provider. This is off by default for every command. Secret detection is incomplete: process arguments, usernames, file paths and tokens can be sensitive. Avoid sending such output. You can explicitly share results later by quoting them or confirming Analyze output. Quoting is not a redaction tool. If the connection drops after a fixed check, local numeric readings may remain in encrypted chat history. An analysis may incur charges and repeat shared data in the answer. It does not grant the model access to your interactive shell.

Downloads go to the folder you select through Android. The private progress notification contains no path or file content. Opening the destination folder can give the file manager you choose temporary read access to that directory entry, not a grant to the full directory tree. Opening a download gives the receiving app temporary read access to that document. Optional automatic opening applies to one eligible file while Files is active and the phone is unlocked. The receiving app can retain a copy.

Model favorites are stored in app-private preferences as SHA-256 hashes of the model identifiers and their connection scope (profile, provider and endpoint, or agent ID). These preferences contain no API keys or plain-text model names. Only models in the available list can be marked or selected. Removing a star removes that favorite from the set.

Up to five queued follow-ups, including text, photos and PDFs, can wait in memory. Each tap authorizes the next message to be sent after the preceding reply, even while the phone is locked if background work is enabled. The app checks the destination and conversation before submission. Failed, stopped or interrupted replies pause the queue. Unsent messages are not restored after process death.

## Optional server agents and usage

When you select Check connection, the app queries the selected local API port over SSH without sending agent credentials. If the API cannot be identified, it may check whether the two supported executable names are on the SSH account’s PATH. Discovery does not read agent configuration files, obtain tokens, install software or start services. Connecting sends the service credential you enter to the selected loopback port inside an SSH channel. Verify the profile, host key and port before connecting. Agent settings are encrypted per profile and excluded from profile exports. Forget access removes the selected local credential. Revoking it on the server is a separate step.

For server agents, Any file uploads originals including metadata by SFTP after confirmation (50 MB combined). The app creates private folders in the SFTP home directory and includes the resulting paths in chat. Retrying in the same dialog checks previously uploaded paths and sizes and uploads the unfinished files into a new folder. Server copies remain until manually removed, including if chat fails. An interrupted transfer may leave partial copies. The agent may be able to read files and forward their contents to an AI provider. Use Photo instead to re-encode without location metadata. The Hermes model picker requests model lists from the selected gateway; it does not need provider credentials on the phone.

Sending a chat to an agent may run tools with the agent’s permissions and store conversations on the server. Hermes Agent and OpenClaw may stream partial answers for display. Only completed answers enter normal chat history. The app may reuse an authenticated SSH connection for the same Hermes Agent and profile for up to 60 seconds of inactivity. It releases the idle connection when leaving the chat tab or backgrounding the app. Hermes skill selections are text requests. Question cards submit text only when you tap Send. Stopping a wait or deleting local history does not stop remote work or erase remote sessions.

For compatible text requests the app checks Hermes capabilities, submits a run and stores its ID with the encrypted conversation. While connected, the phone may receive progress, command previews and approval requests from the server. Activity history stores local category and outcome codes. Review actions carefully, as automatic redaction is incomplete. Approve once and deny send the selected decision and request identifiers to the matching run. If you select Auto-deny, the app sends a denial for supported approval requests on new Hermes runs. This local preference does not change server permissions. Stop task requests remote cancellation. Stop waiting only ends local observation. Reconnection can check the same run without resubmitting your prompt. Server retention and interruptions can prevent recovery. A private completion notification contains no chat content.

Manual chat compression builds text excerpts on the phone and preserves the original transcript. Applying a summary adds it to encrypted history. The excerpts can accompany later messages to that agent, including when older than the usual history window. Switching to a direct provider restores its own conversation history.

Optional tmux sessions use an explicit command to check availability and start or attach to a named server session. Opening history requests the active pane and up to 1,000 earlier lines on the verified connection. The app keeps this text in memory while the history view is open. Random session names and hashes of the SSH destination and verified host key are stored in private preferences. Server-side shells, output and processes can persist after disconnection or removal of a local bookmark. After explicit confirmation the trash icon ends the selected session on the verified host and account. This closes all its windows and may discard unsaved work. Turning off tmux or removing a local record does not send that command.

The Hermes Agent working folder picker lists one directory at a time over SFTP. The selected absolute path is encrypted locally with the chat or its unsent draft and is tied to the selected SSH profile and agent. Selecting a directory does not copy its contents or submit a prompt. Subsequent messages include the path until changed or removed. It guides the agent’s tools without enforcing a filesystem boundary. The agent may send paths or file contents to its provider. Removing the selection does not erase prior messages or server records.

A user-initiated reply can continue while the app is in the background or locked. SSH agents follow the Keep connected setting. Direct providers do not require SSH. During the transfer the app can run a foreground service with a bounded, renewed CPU wake lock and a generic status notification. The result replaces the waiting status unless you are already reading the conversation. No prompt, answer, file path, server address or credential is put in the notification or its navigation intent. Returning to chat uses the normal app lock. The app saves results to the original local chat. Android, timeouts and connection loss may interrupt the transfer. The app does not restart a generation automatically.

For each successful reply, a private local database records the time, service, a hash of the local chat ID for session counts, and any reported token counts, cache and reasoning counts, and USD costs. Model IDs are grouped by hash and their display names encrypted with Android Keystore. Usage covers all profiles on this phone. It excludes prompts, message contents, server addresses, remote session IDs and credentials. The database is excluded from backups. Settings → AI usage can clear all records. New activity prunes records older than 90 days. These numbers are not a billing statement or a live account balance.

## Server metric history

While the app is running, the CPU, RAM and disk percentages of every server connected over SSH are read about every 30 seconds and stored in a database on this device. **Record every connected server** under the Dashboard chart turns this off; then only the server shown is recorded, while the Dashboard is open. The server is identified by a hash of its user, host and port. Readings older than 7 days are removed while recording or using the Dashboard, and the database is capped at 160,000 readings. It is excluded from Android backup and device transfer and is not sent anywhere. **Delete history** under the Dashboard chart removes it for one server or for all servers.

## Server list

Favorites and the Production or Staging group of each saved profile are stored on this device. The list does not contact servers: status comes from SSH sessions that are already open.

## Server alerts

Alerts are off by default. When on, the app watches its own open SSH sessions and reads CPU, RAM and disk usage from connected servers about every 30 seconds. The Dashboard lists problems that have not recovered. Up to 100 alerts (profile name, type, time and percentage) are stored on this device with a hash of the server address. Quiet hours and muted servers (as a hash) are stored here too. The app sends them nowhere. The optional server agent in `agent/` runs on your own server and sends messages to Telegram with a token kept only there.

## Service monitoring

Nothing is monitored until you add it. URL checks send a plain request from this device to the addresses you enter; those sites see your IP address. Backup checks read the one status file you name over your own SSH session. Addresses, paths and the last results stay in private app storage, outside Android backup. Addresses with credentials or query strings are refused.

## Security Guard

Check now, and about every five minutes for a server you chose to guard while Server alerts are on, sends one read-only command over your open SSH session. It reads the sshd journal entries of the last 24 hours (login names and source addresses), Fail2Ban state and firewall state. These results stay in memory and are not written to the phone. Alert history stores the profile name, type, time and number of failed attempts. The guarded servers (as hashes) and the administrator addresses you enter are stored in app-private preferences, excluded from Android backup. The optional VPS service sends warnings, including source addresses, to Telegram.

## Nginx and Docker monitoring

Check now, and about every five minutes for a server where you watch something while Server alerts are on, sends one read-only command over your open SSH session: the Nginx service state, the time and status code (no address or URL) of the last 5000 access log lines, and container names, states and status text from `docker ps`. Results stay in memory. The watched container names and server hashes are stored in app-private preferences. The optional VPS service sends warnings with container names and error counts to Telegram.

## Security audit and systemd services

The audit runs only when you tap the button. It sends one read-only command over your open SSH session and reads SSH login settings, firewall state, listening TCP ports, pending apt updates and accounts with root rights. The result stays in memory and is gone when the app process ends. The services page lists systemd units and, when you open one, its last 100 log lines, which are not saved. The names of services you star are stored on this device with a hash of the server address and, with Server alerts on, checked about every 30 seconds. None of this is sent anywhere.

## App updates

A manual check contacts the public GitHub Releases API. If you enable automatic checks, Android schedules the same request approximately every 12 hours when online. GitHub and its download infrastructure can see the device's public IP and ordinary HTTP metadata. These requests do not include your server configuration, AI credentials or chat history. Release metadata and notification preferences are stored locally. You can turn off periodic checks in Settings → App updates.

Only an explicit download retrieves the APK into private cache storage. Android can clear this cache. The app checks the package, version, SHA-256 digest and signing identity and gives the Android installer temporary read access to the APK. The install permission is used to request a user-confirmed update, not for silent installation.

## Connections and background work

While Home is visible, the app periodically requests Linux CPU, memory, root disk and uptime statistics through the active SSH session. An independent read-only Docker query retrieves container names, images and states using the same account. Metric readings are stored as described under Server metric history; Docker readings are not stored. Neither is sent to a chat provider. Service shortcuts are encrypted locally, keyed by a digest of the SSH destination, and not included in profile exports. Opening one passes the selected web address to a browser, not the SSH credentials. Use HTTPS where possible; HTTP does not encrypt browser traffic.

SSH and SFTP traffic use SSH encryption and server host-key checks. Hermes uses the HTTP(S) endpoint you configure. Public endpoints require HTTPS. Local/private HTTP remains available for self-hosted services and sends data without TLS on that network; use a trusted private network or HTTPS. The app checks HTTP destinations again after redirects.

Release builds trust Android's system certificate authorities. User-installed certificates are accepted only by development/debug builds. Use a server certificate trusted by Android for HTTPS in a release build.

Background uploads contact the selected server. With Server alerts on, an hourly task also attempts a TCP connection to the active profile's SSH port, even while the app is closed; you can turn it off there. Android may delay these tasks. Notification previews can show server addresses, filenames, and transfer status, depending on your device's notification settings.

The terminal history panel sends up and down key events to the current shell. The panel keeps recent host and saved-command identifiers in memory. When opened, it checks up to 180 rows of existing terminal output for prompt lines matching common commands or saved snippets. It does not read history files on the server. It does not create a log of terminal input or clipboard text. The server may maintain its own shell history.

Terminal HP runs an interactive `/system/bin/sh` with the app’s Android UID and permissions. Its working directory (`files/home`) persists between sessions. Files you create there are not automatically encrypted by the app vault. The directory does not isolate the shell from the app’s other files. Commands can modify app data or use the network. Only insert commands you trust. The app does not automatically send local terminal output to a server or chat provider. Server commands require SSH. Opening a chat suggestion in a device session creates an editable draft.

Active terminal sessions use a foreground service with a persistent notification. The terminal service requests a bounded, renewed partial wake lock for SSH. It releases that lock when all SSH sessions are waiting for a network. Switching tabs leaves sessions active. You can choose to disconnect terminal SSH when the app goes into the background. Device shells are independent. Removing the app task disconnects remote terminal sessions by default. With Keep SSH after swipe enabled, sessions and reconnect attempts can continue until you disconnect. A local Android network callback pauses retries when offline. No external connectivity check is sent. Plain SSH recovery opens a new shell. Reconnecting never resends user commands. Android and network conditions can still interrupt service. Transfer notifications provide a generic public version for restricted lock screens. Your Android privacy settings control what the lock screen shows.

Your SSH server, selected AI provider, custom endpoint, or any upstream AI service behind a router may log or retain the data it receives. Direct provider requests go to the provider you select; custom routers can forward them according to their configuration. A model connection check sends a short chat request and may consume provider quota. You are responsible for reviewing those services. Security GenZxID cannot delete their records.

## Exports, sharing, and downloads

When you tap Share reply, Android’s share menu receives the text of that answer only. The text itself may contain sensitive details. Review it before sharing. The app does not attach chat history, a server profile, or original files to this action.

Profile exports contain connection details and credentials inside a password-protected backup. You choose whether to save or share it through Android. Keep its password and copies secure. Legacy unencrypted backup formats can still be imported; do not share those files publicly.

Files saved to a selected local, removable, or cloud storage provider leave the app's private storage. That provider controls access and retention. Exported backups and downloaded files remain in their chosen locations when you uninstall the app.

## Retention and removal

Saved app data remains on the device until you remove it through the app where supported, clear app storage in Android Settings, or uninstall Security GenZxID. Clearing app storage removes the app's local settings and saved sessions; keep a secure export if you need to restore them. It does not remove files on your server, exported copies, downloaded files, or data already sent to another service.

Do not include credentials, server addresses, personal file contents, or unredacted logs when reporting a problem. The app does not automatically send diagnostic reports.

## Contact and changes

For a general privacy question, use the [repository issue tracker](https://github.com/genzxidproject/Security-GenZxID/issues) without personal information. For a vulnerability or private-data concern, follow [SECURITY.md](SECURITY.md). Access to the repository depends on its visibility and your GitHub permissions.

Changes to data handling will be described in this policy and the changelog. Revisit this policy when updating the app.
