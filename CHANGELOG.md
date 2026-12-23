# Changelog

## 1.5.0-beta.4

- Sign in with a ChatGPT account through the browser. A loopback callback finishes the login automatically, and the callback URL can be pasted if Android paused the app. Chat with Codex models, including Responses Lite models such as gpt-6-luna, without an API key.
- Merge the OpenAI API-key entry into ChatGPT in provider pickers. Profiles that already use it keep working.
- Keep several named custom servers and use 9Router as a separate provider with its address filled in from the SSH host.
- Add a model test that sends one short message per tap, compares response times across providers, tests every listed model after one confirmation, and switches to a model that passed.
- Control Docker containers from Home: details, on-device logs, and start, stop or restart after confirming the exact command.
- Use the real ChatGPT, Claude, Gemini and OpenRouter logos in pickers and settings, and align icons across the app.
- Drop unused library translations to reduce the APK size. An experimental `lean` build type is available for local testing only.

## 1.5.0-beta.3

- Show Provider-style Question Tool cards in Hermes Agent, including photo chats.
- Post the result of background Agent replies and retry status checks without resubmitting accepted runs.
- Add an opt-in one-tap Terminal SSH disconnect action and cancel pending reconnects.
- Show the installed version's release notes in Update settings without requiring a newer APK.

## 1.5.0-beta.2

- Keep chat running while switching apps when the connection stays active, with an optional notification when a reply is ready. Retry safe connection failures before sending, without automatically repeating a request that may already have reached its provider.
- Connect a self-hosted Hermes Agent or OpenClaw. Queue follow-up messages, choose a working folder in Hermes Agent, and keep agent conversations separate from direct-provider chats.
- Switch providers and models, adjust reasoning, and review tokens and reported costs in AI usage. Review system and Docker checks in Supervised mode, or opt in to sending selected command output for analysis.
- Reopen saved tmux sessions, review SFTP transfers, and choose whether to replace, keep both, or cancel when an upload name already exists.
- Show a short update popup once per version when automatic checks are enabled. Read the full list of changes in App updates when the release includes it.

## 1.5.0-beta.1

- Introduce the blinking server icon, illustrated navigation and animated greetings when returning to a tab or switching sessions. Choose one of nine mascots for each server profile.
- Refresh the dashboard, Docker list, service shortcuts, terminal controls and settings. Recognize recent commands from more shell prompts.
- Distinguish 17 file and folder categories with new illustrations.
- Switch configured providers from Hermes Chat. Give long replies more time and explain rate limits and quota errors.
- Keep empty conversations out of history. Return to the same unsent draft and attachment after browsing another conversation while the app stays open.

## 1.4.0 (beta)

- Add manual in-app update checks, optional 12-hour checks and Android notifications. Verify downloads and ask Android to confirm installation.
- Switch between Server & Web and General in chat or settings. Keep action confirmations independent of topic choice.

- Let users preview and send one phone photo or UTF-8 text document, including Markdown, from Chat. Keep image data out of saved history.
- Quote earlier messages, jump back to the original, and reveal new answers progressively with smaller copy controls.
- Open new connections over the current terminal. Round menus and forms, space out file rows, and keep the document reader header visible while scrolling.

- Pin the Docker list title and close control inside the system safe area while scrolling.
- Add editable chat starters, title search, whole-answer copy, failed-reply retry and confirmation before deleting or clearing conversations. Keep deleted sessions from reappearing.
- Simplify SFTP browsing, retain the current folder when changing AI models, and stage text previews in the chat composer for review before sending.

- Show Docker container names, images and state independently of the compact CPU, memory, disk and uptime readings.
- Keep terminal preferences inside Terminal. Put SSH and provider configuration under Server profiles and return to the calling screen on Back. Keep SFTP in Files and the host menu.
- Retain shortcut references per open session and recognize common commands from existing terminal output when opening Recent.
- Add Home with Linux metrics over the active SSH connection, encrypted web service shortcuts and saved command review.
- Float Copy, Paste and Select all beside selected text. Cancel with Back, Escape or a tap outside the handles. Keep drag offsets stable and scroll at the viewport edges.
- Replace the terminal simulation with an interactive Android shell (Terminal HP). Keep local sessions separate from SSH and stage chat suggestions in the device command editor. Move sessions and actions below the output and add an expandable keypad with navigation keys and F1–F12.
- Expand working sessions to the full screen. Add inline tab switching and closing, a shortcut strip, saved commands, shell history navigation and six independent terminal color presets.
- Defer other tabs and the terminal renderer until first use, share the initial profile read and load encrypted profiles off the UI thread. Keep the locked screen free of server details.
- Group Settings by server profiles, SSH, provider and model, appearance, Terminal, chat and privacy. Keep Save in reach and confirm profile deletion and preference resets.
- Use the launcher blue across the five-tab navigation, Terminal and Settings, with separate tones for light and dark backgrounds.

## 1.3.2 (beta)

- Refresh Terminal, Files, Hermes, Settings, and manual unlock, with light/dark/system themes and Indonesian/English/system language choices.
- Add floating four-tab navigation with direct drag tracking, reduced redraw work, and page backgrounds behind its outside margins. Request the highest supported refresh rate at the current display resolution; actual FPS is not measured.
- Keep SSH sessions under an application-owned foreground service, retain session viewports across tab changes, and add bounded transport reconnect behavior. Keep host-key and authentication failures explicit.
- Add terminal pixel scrolling, visible-row rendering, keyboard resize handling, selection/copy, output search, command editing/snippets, and configurable fonts/extra keys.
- Use full-width Files rows, breadcrumbs/direct paths, saved sort/hidden-file preferences, upload source retention, encrypted file-level transfer history, notification navigation, cancellation, and retry of unfinished files.
- Support saved provider-specific settings for custom OpenAI-compatible servers, Gemini, OpenAI, Claude Messages, and OpenRouter.
- Replace the bouncing draggable model sheet with a fixed searchable picker, keep the current model first, and add a model button in the chat header.
- Add saved `/effort low|medium|high` and `/effort default`, provider-specific request fields for recognized model families, and omission for custom endpoints/unknown models.
- Add saved chat history, Markdown/code rendering with code-copy and confirmed command actions, answer-style preferences, timestamps, and configurable send behavior.
- Prepare the main release package as version 1.3.2, code 6, preserving the existing signing workflow and disabled shrinking. Debug/compact previews remain separate applications.
- Update README feature documentation, setup/update instructions, testing scope, and screenshots from `image/`.
- Validate the latest runtime source with 73 passing JVM tests and Android-test APK assembly. Unsigned 1.3.2 release assembly passes; a signed retained-data device update remains to be tested.

## 1.3.1 beta preparation (historical)

- Prepare 1.3.1 with version code 5 and minification/resource shrinking disabled after a launch crash was reported for 1.3.0-beta.1 on both update and fresh install. Emulator logs reproduced the old crash: WorkManager initialization could not construct `androidx.work.impl.WorkDatabase_Impl` because the optimized APK lacked its no-argument constructor.
- Confirm the signed 1.3.1 APK passes fresh installation, launch, device-PIN authentication, and navigation through Terminal, Files, Hermes, and Settings on an Android 14 emulator. Its crash log was empty; physical-phone testing remains outstanding.
- Add signed-APK emulator checks for startup, device-credential unlock, and tab navigation before distributing review artifacts.
- License Hermes Home's original code under GPL-3.0-only with maintainer approval; retain third-party notices and include the app license offline in Settings.
- Prepare version 1.3.0 with a non-debuggable release variant, code/resource shrinking, and a manual signed-beta workflow that defaults to artifact review.
- Remove unused Firebase/Gemini, Google Services, Room/Moshi/Retrofit template dependencies and secret-to-BuildConfig generation.
- Validate Hermes private HTTP URLs at every redirect and verify their resolved network addresses.
- Limit release HTTPS trust to system certificate authorities; additional user-installed roots remain a debug-only override.
- Add offline privacy, security, and third-party notices in Settings.

- Show recursive search results progressively, with a stop button and notices for incomplete searches.
- Restore the previous folder listing when search is cleared, and prevent an older search from replacing a newer result or showing a stale connection error.
- Save single and multiple downloads to a folder chosen through Android's folder picker.
- Keep existing destination files and give same-named downloads numbered filenames. Attempt to remove incomplete files when a transfer fails.
- Show file extension badges beside long filenames and add file/folder information to the three-dot menu.
- Show selected-item checkboxes, exact paths in delete confirmations, and separate success/failure counts for batch deletion. Nonempty folders are retained.
- Treat wildcard characters in selected SFTP paths literally for browsing, download, and deletion.

Downloads do not resume automatically after the app process is killed. Folder downloads are not supported. See [beta limitations](README.md#beta-limitations) and [device checks](docs/files-beta-testing.md).
