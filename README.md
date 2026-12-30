<p align="center">
  <img src="assets/readme/banner.svg" width="100%" alt="Thumbless. Your phone, hands free. Say it once. It taps, types and scrolls, and asks before it sends.">
</p>

<p align="center">
  <a href="https://github.com/adamentwistle/thumbless/releases/latest"><b>Download the APK</b></a>
  &nbsp;·&nbsp; <a href="#get-started">Get started</a>
  &nbsp;·&nbsp; <a href="#use-it-from-your-computer">Use it from your computer</a>
  &nbsp;·&nbsp; <a href="#privacy-and-safety">Privacy and safety</a>
  &nbsp;·&nbsp; <a href="#contributing-and-licence">Contributing</a>
  &nbsp;·&nbsp; <a href="#disclaimer">Disclaimer</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-13%2B-1250D6?style=flat-square" alt="Android 13 or later">
  <img src="https://img.shields.io/badge/Kotlin-040714?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/MCP-server_built_in-040714?style=flat-square" alt="MCP server built in">
  <img src="https://img.shields.io/badge/status-experimental-FF9EC4?style=flat-square" alt="Experimental">
</p>

<p align="center">
  <img src="assets/readme/thumbless.webp" width="100%" alt="The Thumbless video. Picking up your phone is the easiest way to lose your focus. So don't. Say it, it does the tapping, you get the last word.">
</p>
<p align="center"><sub><a href="https://github.com/adamentwistle/thumbless/raw/main/assets/readme/thumbless.mp4">Get the video with sound</a></sub></p>

## Picking up your phone is the easiest way to lose your focus

You only meant to answer one message. But the message is behind a lock screen full of other messages, inside an app built
to keep you there, and ten minutes later you're somewhere else entirely. Ignoring the phone doesn't work either, because
people are waiting to hear back.

The reply was never the problem. **The picking up was.**

Thumbless does that part for you. Say what you want done, and it opens the app, finds the right place, types the words and
asks before it sends them. You stay on what you were doing.

<p align="center">
  <img src="assets/readme/demo.gif" width="100%" alt="A spoken command: open X, go to OpenAI's profile, find the most recent post and comment love this. Thumbless opens the profile, skips the pinned post, types the comment, asks for approval, then posts it.">
</p>
<p align="center"><sub>A real command on a real phone, sped up. It took 27 seconds, not counting the wait for a yes.</sub></p>

## What you can say

| | |
|---|---|
| **Answer people** | "Text Sam on WhatsApp that I'm running ten minutes late" |
| **Catch up** | "What did I miss?" |
| **Pass things on** | "Open the BBC homepage, copy the link and send it to Priya" |
| **Look things up** | "Find the latest post on OpenAI's X profile and tell me what it says" |
| **Set a routine** | "Every weekday at 5, catch me up" |
| **Change settings** | "Turn on the dark theme", "turn the volume down to 30 percent" |
| **Set a timer** | "Set a 5 minute timer" |
| **Follow up** | "Now ask if they're free on Friday" |

It works on the screen the way you do, by reading it and tapping it. So it isn't limited to apps with a special
integration, and it can find its way around ones it has never seen.

## Made to be trusted with your phone

<table>
  <tr>
    <td width="33%" align="center"><img src="assets/readme/sam.gif" width="250" alt="Asked to text Sam, it replies: which Sam do you mean, Sam Jones or Sam Lee?"></td>
    <td width="33%" align="center"><img src="assets/readme/dark.gif" width="250" alt="Turning on dark theme, with a ripple where it taps and a bar naming each step"></td>
    <td width="33%" align="center"><img src="assets/readme/know.gif" width="250" alt="The What it knows page, showing the steps it has learned for a command"></td>
  </tr>
  <tr>
    <td valign="top"><b>It asks when it isn't sure</b><br>Know two people called Sam? It checks your contacts and asks which one.</td>
    <td valign="top"><b>You can see every tap</b><br>A bar names each step, a ripple shows where it touched, and Stop is always there.</td>
    <td valign="top"><b>It remembers the way</b><br>Once a command works, it saves the shortest route. You can read, reuse or forget each one.</td>
  </tr>
</table>

- **"Hey Thumbless."** Say what you want without touching the phone, then answer its questions out loud: "yes, send it", or "make it half past six instead".
- **Or talk and type.** Use the app, its Quick Settings tile, or hold the power button.
- **Simple things at once.** The torch, a timer, the volume, pausing music, a switch in Settings and opening an app don't wait for an AI, if that is all you say. Changed your mind? Press Undo.
- **Replies without opening the app.** It can answer a recent message through its notification, so nothing takes over your screen.
- **Speech that can stay on your phone.** An optional download listens and talks without the internet, in English.
- **Told when they reply.** After it sends a message, it lets you know when that person answers.
- **At home on a foldable.** The layout opens up when your phone does.

<p align="center">
  <img src="assets/readme/screens.png" width="100%" alt="Four screens: home, what it knows, choosing a model, and setup">
</p>
<p align="center">
  <img src="assets/readme/unfolded.png" width="55%" alt="The home screen on an unfolded phone, with the greeting beside the cards">
</p>

## Get started

You need a phone with **Android 13 or later** and an API key from one of these. You pay the provider for what you use; each
command usually costs pennies or less.

| Provider | What you get |
|---|---|
| [OpenRouter](https://openrouter.ai/settings/keys) | One key for Claude, GPT, Gemini, Grok and many more |
| [Anthropic](https://platform.claude.com/settings/keys) | Claude, straight from the maker |
| [OpenAI](https://platform.openai.com/api-keys) | GPT, straight from the maker |
| Your own server | Anything that speaks Anthropic's format, such as a proxy over Tailscale |

1. Download the APK from the [latest release](https://github.com/adamentwistle/thumbless/releases/latest) and open it on your phone. Android will ask you to allow installs from your browser.
2. Open Thumbless. Setup has four steps, one for each finger:

   | Step | Why |
   |---|---|
   | **Phone control** | Lets it read the screen, tap and type |
   | **AI connection** | The model that works out each step. Pick a provider and paste your key. It is checked, then stored encrypted |
   | **Microphone** (optional) | Talk instead of typing |
   | **Contacts** (optional) | Lets it ask which Sam you mean |

3. Try something harmless first, like "turn on the dark theme".

> [!TIP]
> If Android says phone control is a **restricted setting**, open Settings > Apps > Thumbless, tap the menu at the top right,
> choose **Allow restricted settings**, and try again.

## Hands-free

Turn on **Settings > “Hey Thumbless”**, an 18 MB download. The phrase is recognised on the phone, and nothing is kept or sent
until you say it. Android shows its microphone dot while it listens.

| | |
|---|---|
| **When it listens** | While the screen is on, also while charging (the default), or always. Always uses the most battery |
| **If the phone is locked** | It hears you, then asks you to unlock before doing anything |
| **How well it works** | In tests with ten computer-made voices it caught about 95 in 100 from across a desk and 70 in 100 in a noisy, echoey room, with no false alarms in 5.4 hours of recorded speech |

It works best with **Better speech**, which lets you say the phrase and the command in one breath. To start it by holding the
power button instead, make Thumbless your phone's assistant in the same part of Settings.

## Catch me up

Ask **"What did I miss?"** and Thumbless tells you who needs an answer and what can wait. It suggests a reply or two for each person
waiting. Tap one and, after asking you, it goes out without opening the app. You can also ask *"What did Sam say?"*, or
answer in your own words: *"Tell Sam I'm running late"*.

| | |
|---|---|
| **What it reads** | Messages you haven't opened, cleared or answered, from the apps you picked under **Messages and reply alerts**. Asking about one person includes their recent messages you have seen |
| **What it can't see** | Anything that didn't arrive as a notification while Thumbless was running, or was gone before it started |
| **What leaves the phone** | Those messages go to your AI provider, only when you ask. It asks your permission the first time. It looks for sign-in codes and hides them first, but could miss one |
| **If a message tries to give it orders** | Once a command has read your messages, all it can do is sum them up. It can't tap, open or send anything until you speak again |

## Routines

Ask for something once and it keeps happening: *"Every weekday at 5, catch me up"*. See, pause or delete them in
**Settings > Routines**.

| It can | How |
|---|---|
| **Catch you up at a time** | The summary arrives as a notification. You can have it read out loud instead of only shown |
| **Offer any other command at a time** | A notification with a **Do it** button. It never takes over the phone by itself |
| **Reply for you** | *"On weekdays from 9 to 5, if Sam messages, reply: I'll get back to you after 5"* |

Automatic replies are the only thing Thumbless ever sends without asking at the time, so the limits are strict and built into the
app, not left to the AI:

- You approve the exact words, on the phone's screen. No AI is involved when it sends.
- It goes to one person, by their full name, in a one-to-one chat. Never to a group.
- At most once every 12 hours, only within the hours you set, and not if you were just chatting with them.
- It tells you each time, with a button to turn it off. Repeating ones stop after 30 days unless you switch them on again.

It matches the name the messaging app shows, so someone using the same name would get the reply too. Routines need the phone to be
on. One that is more than 30 minutes late is skipped.

## Use it from your computer

### With Fingerless

[Fingerless](https://github.com/adamentwistle/fingerless) is the desktop version of Thumbless, for Linux with Hyprland. Pair the two and either can use the other: ask your
computer to text someone from your phone, or say *"on my computer, open the slides"* to your phone. Turn on **Settings > Use from
my computer** here, then pair from Settings in Fingerless. When the computer needs your OK for something you asked for on the
phone, it asks on the phone.

<p align="center">
  <img src="assets/readme/pair.webp" width="100%" alt="The Thumbless and Fingerless video. Ask your phone, and your computer starts the slideshow. Ask your computer, and your phone texts Sam the page you have open. It asks before it sends.">
</p>
<p align="center"><sub>Real recordings, sped up, with made-up chats. <a href="https://github.com/adamentwistle/thumbless/raw/main/assets/readme/pair.mp4">Get the video with sound</a></sub></p>

### With Claude Code and other MCP clients

Thumbless includes an [MCP](https://modelcontextprotocol.io) server, so Claude Code and other MCP clients can read your
messages, reply, and run commands on the phone while you stay at your keyboard. It only answers over
[Tailscale](https://tailscale.com), and each computer has to be let in on the phone first.

Turn on **Settings > Use from my computer**, then:

```sh
KEY=$(openssl rand -hex 32)
claude mcp add --scope user --transport http phone http://PHONE.TAILNET.ts.net:8766/mcp \
  --header "Authorization: Bearer $KEY"

# The phone shows a six-character code the first time. It should match this one.
printf %s "$KEY" | sha256sum | cut -c1-6
```

Then just ask: *"Tell me when Sam replies"*, or *"Reply to Priya that I'll call after lunch"*.

> [!IMPORTANT]
> Direct replies from your computer (`reply_to_message`) are sent **without** asking on the phone. Commands
> (`run_command`) follow the same approval setting as everything else, and need the phone to be unlocked. You can choose to
> give those approvals from your computer. That is off by default, because the phone then has to trust your MCP client to
> pass on your answer and not its own.

## How it works

```mermaid
flowchart LR
    A["You say it"] --> B["Read the screen as text"]
    B --> C["Model picks the next step"]
    C --> D{"Would it send,<br>pay or delete?"}
    D -- No --> E["Tap, type or scroll"]
    D -- Yes --> F["Ask you"]
    F -- "OK" --> E
    F -- "Don't" --> H["Stop"]
    E --> B
    C -- "Finished" --> G["Tell you, and save the route"]
```

It uses Android's accessibility service to read what is on screen and press things. The model sees that as text, and only
asks for a picture when the text isn't enough. When a command works, the route is saved on the phone with blanks for names
and messages, so next time it can run several steps in one go.

A plain command such as "turn on the torch" or "set a 5 minute timer" doesn't wait for the model. The phone knows the whole
sentence, does it and says how it went. It has to fit word for word: with anything more in it, or if it doesn't plainly work,
the model takes over. If you ask for something else next, the model is told what was done, so you can say "make it ten".

What Android can do directly doesn't go through the screen at all: timers, alarms, the torch, media volume, playback, and
screenshots, and opening a page of settings, a contact, the dialler, or a contact's chat with your message already typed. It
still asks before pressing send or call. After
turning a setting on or off, it checks that it changed before telling you it worked.

> [!NOTE]
> Android 17 hides a few things from apps like this one, such as the list of Wi-Fi networks, and may ignore its taps on some
> confirmations, such as deleting a contact. There it works from a picture, or leaves the last tap to you.

<details>
<summary><b>Which model should I use?</b></summary>
<br>

Sonnet 5.6 is the default. These are the median times from the Android 17 emulator, 24 runs each, on version 0.5.

| Model | Text someone | Send a page link | Passed | Asked which Sam |
|---|---|---|---|---|
| **Sonnet 5.6** | 9 s | 26 s | 21/21 | 3/3 |
| Opus 5.6 | 9 s | 27 s | 21/21 | 0/3 |
| Haiku 5.5 | 9 s | 43 s | 20/21 | 0/3 |
| GPT-6 Luna | 11 s | 27 s | 20/21 | 0/3 |
| GPT-6.1 Terra | 13 s | 32 s | 20/21 | 3/3 |
| GPT-6.2 Sol | 14 s | 29 s | 21/21 | 2/3 |
| GPT-6.3 Astra | 17 s | 34 s | 21/21 | 3/3 |

The last column was affected by chats left over from earlier runs, and it is why Thumbless now checks your contacts.
With that in place, the three models tested again (Sonnet, Opus and Luna) asked every time.

Version 0.13 is quicker. With Sonnet 5.6, again on the emulator, texting someone takes about 6 seconds, not counting the wait
for your yes, setting a timer 2, and opening a page and sending its link about 12. The other models haven't been timed on it.

Since version 0.8, Sonnet 5.6, GPT-6.2 Sol, Gemini 4 Neon and Grok 4.7 have also passed a short test through OpenRouter:
opening the right part of an app and asking which Sam. All but Sonnet were also tested sending a message there. You can pick
any other model that supports tools, but small ones often lose their way.

</details>

## Privacy and safety

| | |
|---|---|
| **What leaves your phone** | While a command runs, what is on screen goes to the AI provider you chose, and through OpenRouter also to the maker of the model. So does a line about the phone: battery, sound, airplane mode, Wi-Fi, Bluetooth, dark theme, do not disturb and your next alarm. A plain command the phone does by itself sends nothing at the time; it is mentioned along with your next one. At other times nothing about you is sent. Opening the app makes a first contact with your key and the chosen model's name, so your first command doesn't have to wait for that. |
| **Your voice** | Goes to your phone's speech service, or nowhere at all if you download the on-phone speech. |
| **Contacts** | Looked up on the phone. Only names that match your command are sent, and whether they are on WhatsApp. A number only goes along if it is on screen, such as in the dialler or on a contact you asked to see. Its last three digits do if you have to choose between two. |
| **Messages** | Only from apps you pick, and kept in memory only. They go to your AI provider only if you allow **Catch me up** and ask for it, or when they are on screen during a command. |
| **Passwords** | It refuses to type into password fields. |
| **Your key** | Encrypted with Android's keystore. |

**Ask before it sends, pays or deletes** is on by default. Leave it on. It covers everything except
automatic replies you have approved in advance and direct replies from your computer. It recognises risky buttons by their English names
and by sitting next to something you typed, and otherwise relies on the model to flag them, so **it can miss one**. A spoken
answer only counts as yes if it is a plain yes. Text on screen can also try to mislead the model. It
is told to ignore instructions it finds there, but no AI does that perfectly.

## Disclaimer

> [!WARNING]
> **Thumbless controls your real phone and your real accounts, and it can get things wrong.** It might message the wrong
> person, press the wrong button, or post, buy, change or delete something you didn't intend.
>
> It is experimental software, provided "as is", without warranty of any kind. **You use it at your own risk, and you are
> responsible for everything it does on your device and in your accounts.** The authors and contributors are not
> responsible or liable for any action taken by the app or the AI models it uses, or for any resulting loss, damage, cost,
> message, purchase, data loss or account restriction.
>
> Keep approvals on, watch it work, and don't use it for banking, medical, legal, emergency or other high-stakes tasks.
> Some apps don't allow automation, so check their terms first.

Thumbless is an independent project. It is not affiliated with or endorsed by Anthropic, OpenAI, Google, WhatsApp, X or any
other company named here. Their names and logos belong to them.

## Build it yourself

You need Java 21 and the Android SDK (platform 37), with `sdk.dir` set in `local.properties`.

```sh
JAVA_HOME=/path/to/jdk-21 ./gradlew :app:assembleDebug
```

The app is written to `app/build/outputs/apk/debug/app-debug.apk`. A build of your own is signed with your key, so uninstall
the released version first.

<details>
<summary><b>Finding your way around the code</b></summary>
<br>

| File | What it does |
|---|---|
| `Agent.kt` | The loop: ask the model, do the step, show it the new screen |
| `Plain.kt` | Understands the simplest commands without a model |
| `Brain.kt` | Talks to Claude, OpenAI and OpenRouter |
| `PhoneService.kt` | Reads the screen, taps, types and scrolls |
| `Safety.kt`, `Spoken.kt` | Decide which presses need your OK, and what counts as yes |
| `CatchUp.kt`, `Inbox.kt` | Which messages you missed, and what the model gets to see of them |
| `Routine.kt`, `Routines.kt` | When a routine may run, and carrying it out |
| `Wake.kt` | Listens for "Hey Thumbless" |
| `Routes.kt` | Saved routes, and matching names on screen |
| `People.kt` | Works out who you could mean |
| `Speech.kt`, `LocalSpeech.kt` | Listening and talking, through Android or on the phone |
| `DeskServer.kt`, `Mcp.kt` | The MCP server |
| `Computer.kt` | Using the paired computer |
| `Mark.kt`, `Light.kt`, `Look.kt`, `Sheet.kt`, `Overlay.kt` | The living hand, the light, and everything you see |

`adb shell setprop log.tag.AgentPhone DEBUG` logs every screen it reads, including private text.

</details>

<details>
<summary><b>Something not working?</b></summary>
<br>

- **It stopped responding:** if Android force-stops the app, it also switches off phone control and notification access. Turn them on again.
- **Dictation fails:** Settings shows which speech service failed and why. The on-phone speech download avoids them all.
- **Can't reach your server:** plain `http://` only works for Tailscale names ending in `.ts.net`.
- **Why isn't it on Google Play?** Play doesn't allow apps to use the accessibility permission for AI-planned actions.

</details>

## Contributing and licence

Bug reports, ideas and pull requests are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains how.

The app is free to use, including at work. The code is here to read and improve, but **not to reuse in other projects or
redistribute**. The [licence](LICENSE) has the full terms.

## Thanks

[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) runs the on-phone speech, with Parakeet TDT 0.6B v2 (CC BY 4.0) for
hearing, a Zipformer keyword model (Apache 2.0) for the wake phrase, and Supertonic 3 (OpenRAIL-M, which has use restrictions) for speaking. The app downloads them from [our own unchanged copies](https://github.com/adamentwistle/thumbless/releases/tag/speech-1). The typeface is
[Hanken Grotesk](app/licenses/HankenGrotesk-OFL.txt) (SIL Open Font License).

<p align="center"><br><img src="assets/icon.svg" width="56" alt=""><br><sub>Four fingers. No thumbs needed.</sub></p>
