# AT Home Assistant

**Author:** Aaryan Tyagi  
**Assistant / Bot Name:** **AT** (wake word: `"Hey AT"`)  
**License:** GNU GPLv3 ([LICENSE](LICENSE))

![AT Home Assistant — Modern Studio UI](docs/preview-modern.png)

**AT Home Assistant** turns an unlocked Android smart display (tested on **Amazon Echo Show 5 2nd Gen `cronos` running LineageOS 18.1 / Android 11**) or landscape Android tablet into a 24/7 expressive desktop AI companion powered by **Gemini Live**, **offline Vosk wake-word detection + personal voiceprint**, **Home Assistant LAN smart home control**, **free two-way Linphone SIP audio/video calling**, **music playback echo cancellation**, **camera vision**, and **interactive mini-games**.

> **Privacy First:** No API keys, tokens, or personal credentials are bundled in this repository. Each user provides their own free [Google AI Studio Gemini key](https://aistudio.google.com/apikey), stored locally in Android `SharedPreferences` on-device only.

---

## Screenshots & Features in Action

| Modern Studio (Adult Desk UI) | Kids Storybook (Illustrated World) |
|---|---|
| ![Modern Studio UI](docs/preview-modern.png)<br>*Hovering dark-titanium & pearl-silver companion, StandBy clock, frosted `Talk` / `Call` / `Settings` controls.* | ![Kids Storybook UI](docs/preview-kids.png)<br>*Painted cottage & yard, seasonal outfits (Santa hat + snow), hanging wooden sign clock.* |

| Autonomous Activities (Football, Fishing, Costumes) | Mini-Games (Tic-Tac-Toe + Celebrations) |
|---|---|
| ![Kids Football Activity](docs/preview-kids-football.png)<br>*AT lives on screen when idle — playing football, catching fish, reading, stargazing & dressing up.* | ![Tic-Tac-Toe Celebration](docs/preview-games.png)<br>*Play Tic-Tac-Toe, Connect-4, Memory Match & Simon Pulse via touch or voice with live reactions.* |

| Connect-4 Mini | Dynamic Island Overlay |
|---|---|
| ![Connect-4 Mini](docs/preview-connect4.png)<br>*Turn-based AI board game card on the right while AT watches & responds.* | ![Modern Dynamic Island](docs/preview-island.png)<br>*Floating cyan OLED visor pill stays active on top when using YouTube Music or other apps.* |

| Clock Hub (Alarms, Timers, Stopwatch, Calendar) | 6-Tab On-Device Settings & Equalizer |
|---|---|
| ![Clock Hub](docs/preview-clock.png)<br>*Dedicated Alarms, Timers, Stopwatch & Calendar Reminders UI.* | ![Settings & Audio Equalizer](docs/preview-settings.png)<br>*Built-in 5-band Equalizer, acoustic echo cancelling, voiceprint training, SIP & Home Assistant.* |

---

## Key Features

- **Dual Adaptive Themes (Settings → Screen → Theme):**
  - **Modern Studio (default):** Hovering dark-titanium & pearl-silver desk-buddy robot with obsidian OLED visor, glowing ice-cyan eyes, StandBy clock, and calm adult assistant persona.
  - **Kids Storybook:** Animated character living in a painted cottage & yard with autonomous activities, costumes, seasons, and weather props.
- **Offline Wake Word + Personal Voiceprint:** On-device Vosk (`vosk-model-small-en-us-0.15`) + 10-take MFCC/DTW voice calibration (`"Hey AT"`).
- **Real-Time Speech-to-Speech Voice (Gemini Live):** Natural low-latency voice conversation in English, Hindi, and Hinglish with follow-up listening and automatic music acoustic echo cancellation (`PROJECT_MEDIA` + custom NLMS/STFT AEC).
- **Smart Home Control (Home Assistant):** English & Hinglish LAN control for lights, fans (`pankha`), AC, switches, covers/curtains, scenes, and routines via Home Assistant REST API.
- **Free Two-Way Audio & Video Calling (Linphone SIP):** Hands-free calls between AT and your iPhone/Android phone (`"Hey AT, call <name>"` / `"video call <name>"`).
- **Camera Vision & Document Reader:** Live camera preview for games like Rock-Paper-Scissors (`"Hey AT, look at this"`) and crisp high-res snapshot reading (`"Hey AT, read this page"`).
- **Clock Hub, Mini-Games & Dynamic Island:** Tap top-right clock for Alarms, Timers, Stopwatch & Reminders; play voice/touch **Tic-Tac-Toe, Connect-4, Memory Match, Simon Pulse**; sleek Dynamic Island overlay while using YouTube Music or other apps.

---

## Quick Start (Beginners — No AI Help Needed)

Full step-by-step instructions (including preparing an Echo Show 5, permissions, Home Assistant LAN setup, SIP calling, and troubleshooting) are in **[SETUP.txt](SETUP.txt)**.

### 1. Install PC Prerequisites (Windows, One-Time)
```powershell
winget install Google.PlatformTools EclipseAdoptium.Temurin.17.JDK
```
*(If building from source, also install Android Studio once via `winget install Google.AndroidStudio` and launch it once so Android SDK Platform 34 is downloaded.)*

### 2. Plug In Your Echo Show 5 / Android 11+ Device & Run Setup
Double-click **`setup.bat`** (or run in PowerShell):
```powershell
powershell -ExecutionPolicy Bypass -File .\setup.ps1
```
If you downloaded a prebuilt APK from Releases (no JDK/SDK required):
```powershell
powershell -ExecutionPolicy Bypass -File .\setup.ps1 -ApkPath app-debug.apk
```

The installer automatically checks tools & ADB, builds/installs the APK, grants all runtime permissions + appops, downloads and pushes the ~40 MB offline Vosk model, injects your free Gemini key, and launches AT.

---

## Built With

- **Voice & AI:** Google Gemini Live (`gemini-3.1-flash-live-preview`) + Gemini Flash Lite fallback
- **Offline Wake Word:** [Vosk Android](https://alphacephei.com/vosk/) (`Apache-2.0`)
- **Calling:** [Linphone Android SDK](https://www.linphone.org/) (`GPLv3`)
- **Networking:** [OkHttp](https://square.github.io/okhttp/) (`Apache-2.0`)
- **Smart Home:** Home Assistant Local REST API + Open-Meteo / Wikipedia

---

## License

This project is open source under the **GNU General Public License v3.0 (GPLv3)** — see [LICENSE](LICENSE) for details.
