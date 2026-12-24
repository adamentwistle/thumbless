<img src="assets/icon.svg" width="64" height="64" alt="">

# agent-phone-use

An Android app that carries out spoken or typed commands in any app on the phone, for example
"open this website, copy the link, send it to Nadia on WhatsApp and ask what she thinks".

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

## Safety

- Presses that look like sending, paying, deleting or calling need a yes first. `Safety.kt` checks button
  names in code, in English; for other buttons it relies on Claude marking the press as final.
- It never types into password fields, and can't operate its own app.
- What is on screen during a command is sent to Claude. Nothing is sent at other times.

## Debugging

`adb shell setprop log.tag.AgentPhone DEBUG` logs every screen the agent reads, including private text.
