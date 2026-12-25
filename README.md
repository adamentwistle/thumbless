<img src="assets/icon.svg" width="64" height="64" alt="">

# Thumbless

An Android app that carries out spoken or typed commands in any app on the phone, for example
"open this website, copy the link, send it to Sam on WhatsApp and ask what they think".

It reads the screen and taps through Android's accessibility service, and Claude picks each step.
It is for personal use: Google Play does not allow AI agents to use that permission.

## Build

Needs Java 21 and the Android SDK (platform 37), with `sdk.dir` set in `local.properties`.

    JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug

The app is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Set up on the phone

1. Install the APK and open it. The setup screen has four steps, one for each finger of the hand.
2. **Phone control**: switch on Thumbless. If Android says the setting is restricted, go to Settings > Apps > Thumbless,
   open the menu, and choose **Allow restricted settings**.
3. **AI connection**: give a Claude-compatible proxy's Tailscale address and key, or leave the server empty and use an
   Anthropic API key. It checks the key before saving. Plain `http://` only works for `*.ts.net` names.
4. **Microphone** and **Contacts** are optional.
5. Also optional: add the Thumbless tile to Quick Settings, to talk to it from any app.

## Design

The four-fingered hand (`Mark.kt`) is the app's one moving part: its fingers rise with your voice, drum while it works,
and light up during setup. It only takes on colour while the agent is working. `Look.kt` has the type, controls and
motion, `Light.kt` the backgrounds (the home sky follows the time of day), `Sheet.kt` the panels, and `Overlay.kt` what
appears over other apps, including a ripple wherever it taps. Everything holds still if animations are off in Android.

## Models

Compared on the Android 17 emulator at low effort, version 0.5, 24 runs each. Times are medians.

| Model | Text someone | Send a page link | Passed | Asked which Sam |
|---|---|---|---|---|
| Sonnet 5.6 | 9 s | 26 s | 21/21 | 3/3 |
| GPT-6 Luna | 11 s | 27 s | 20/21 | 0/3 |
| Opus 5.6 | 9 s | 27 s | 21/21 | 0/3 |
| Haiku 5.5 | 9 s | 43 s | 20/21 | 0/3 |
| GPT-6.1 Terra | 13 s | 32 s | 20/21 | 3/3 |
| GPT-6.2 Sol | 14 s | 29 s | 21/21 | 2/3 |
| GPT-6.3 Astra | 17 s | 34 s | 21/21 | 3/3 |

The last column was with two people called Sam, only one of them visible on screen, and leftover chats from earlier
runs. It led to contact checking (below), which made every model tested ask. Sonnet 5.6 is the default and passed
24/24 again on version 0.6. The GPT models only appear when a proxy is set, and send what is on screen to OpenAI.

## Repeats get faster

After a command works, the app asks Claude for the shortest route and saves it on the phone, with blanks for names
and text. Next time it runs that route in one go. Routes always stop before a press that sends, pays or deletes.
They are listed, step by step, under Settings > What it knows.

## Speech

Dictation uses the phone's own speech services, trying each until one works. **Better speech, on this phone** in
Settings downloads models that do both jobs offline: Parakeet TDT 0.6B v2 (CC BY 4.0) for hearing and Supertonic 3
(OpenRAIL-M, read its use restrictions before distributing) for speaking, run by sherpa-onnx. English only.

## Knowing who you mean

With contacts permission, names in a command are looked up on the phone, and the model is told everyone who fits so it
can ask. Only matching names are sent, never numbers. Without it, the model can only see the names on screen.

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
