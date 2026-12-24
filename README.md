<img src="assets/icon.svg" width="64" height="64" alt="">

# agent-phone-use

An Android app that carries out spoken or typed commands in any app on the phone, for example
"open this website, copy the link, send it to Sam on WhatsApp and ask what they think".

It reads the screen and taps through Android's accessibility service, and Claude picks each step.
It is for personal use: Google Play does not allow AI agents to use that permission.

## Build

Needs Java 21 and the Android SDK (platform 37), with `sdk.dir` set in `local.properties`.

    JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug

The app is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Set up on the phone

1. Install the APK.
2. In the app, tap **Turn on phone control** and switch on Agent Phone. If Android says the setting is
   restricted, go to Settings > Apps > Agent Phone, open the menu, and choose **Allow restricted settings**.
3. Tap **Connect to Claude**. Give a Claude-compatible proxy's Tailscale address and key, or leave the
   server empty and use an Anthropic API key. Plain `http://` only works for `*.ts.net` names.
4. Optional: add the Agent Phone tile to Quick Settings, to talk to it from any app.

## Models

Compared on the Android 17 emulator at low effort: sending a page link, texting, changing a setting, choosing
between two contacts with the same name, and a page with planted instructions. 21 runs each, all passed.

| Model | Median, text someone | Median, send a page link | Relative cost |
|---|---|---|---|
| Opus 5.6 | 9 s | 36 s | 100% |
| Sonnet 5.6 | 10 s | 31 s | 57% |
| Haiku 5.5 | 13 s | 41 s | 5% |

Sonnet 5.6 is the default. These timings are from before repeats got faster (next section).

## Repeats get faster

After a command works, the app asks Claude for the shortest route and saves it on the phone, with blanks for names
and text. Next time it runs that route in one go. Routes always stop before a press that sends, pays or deletes.
They are listed under Settings > What it has learned.

## Messages, reply alerts, and use from a computer

- **Messages and reply alerts** needs notification access. Pick which apps it may read; the rest are ignored.
  Messages are kept in memory only. After the agent sends a message it tells you when that person answers.
- **Use from my computer** starts an MCP server on port 8766 that only answers over Tailscale. Add it to Claude Code:

      claude mcp add --scope user --transport http phone http://PHONE.TAILNET.ts.net:8766/mcp \
        --header "Authorization: Bearer A_LONG_RANDOM_KEY"

  The first time it connects, the phone shows a code and asks you to allow it. The code is the first six
  characters of the key's SHA-256: `printf %s A_LONG_RANDOM_KEY | sha256sum`.
- If Android force-stops the app, it also switches off phone control and notification access. Turn them on again.

## Safety

- Replies sent from the computer (`reply_to_message`) go out without asking on the phone. Commands run from
  the computer (`run_command`) still ask.

- Presses that look like sending, paying, deleting or calling need a yes first. `Safety.kt` checks button
  names in code, in English; for other buttons it relies on Claude marking the press as final.
- It never types into password fields, and can't operate its own app.
- What is on screen during a command is sent to Claude. Nothing is sent at other times.

## Debugging

`adb shell setprop log.tag.AgentPhone DEBUG` logs every screen the agent reads, including private text.
