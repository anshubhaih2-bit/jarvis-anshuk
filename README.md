# JARVIS – ANSHU EDITION (Android)
Native Kotlin shell (SpeechRecognizer, TextToSpeech, PackageManager) + HTML UI in app/src/main/assets/index.html.
Build APK: push this folder to a GitHub repo -> Actions -> "Build APK" -> download artifact JARVIS-Anshu-APK (app-debug.apk).
Or open in Android Studio and Build > Build APK(s).

## New: phone control commands
Voice/typed commands (English, Hinglish, Hindi):
- `call mummy` / `mummy ko call karo` / `call 9876543210` – places the call directly
- `message mummy saying I will be late` / `mummy ko message bhejo ki ...` – asks for confirmation, then sends SMS
- `send whatsapp to mummy saying hello` / `mummy ko whatsapp karo ki ...` – confirmation, then opens WhatsApp and (if JARVIS Accessibility is enabled) presses Send
- `mummy ka number batao` / `number of mummy` – reads a contact's number
- `wifi on/off`, `bluetooth on/off`

Permissions asked at first use: Contacts, Phone (call), SMS, Nearby devices (Bluetooth on Android 12+).
Android limits: Android 10+ cannot toggle WiFi from an app (opens WiFi panel); Android 13+ cannot turn Bluetooth OFF from an app (opens Bluetooth settings).
WhatsApp auto-send: Settings > Accessibility > JARVIS > On. On Android 13+ sideloaded apps first need: Settings > Apps > JARVIS > ⋮ > Allow restricted settings.
10-digit numbers are treated as India (+91) for WhatsApp.

## New: "Hey Jarvis" hands-free (background)
Settings (⚙) > "Hey Jarvis (hands-free)" ON. A foreground service (notification "JARVIS is listening") listens for
"Hey Jarvis / Hello Jarvis / Suno Jarvis" and opens the app; anything said after the wake word is run as the command
("Hey Jarvis call mummy"). Needs: Microphone, Notifications, "Display over other apps" (to pop the app up over other apps),
and battery set to Unrestricted. After a phone restart, open the app once to re-arm it.

## One-tap setup
First launch shows "SET UP EVERYTHING" (also Settings > One-tap Setup). It asks Mic, Calls, SMS, Contacts, Notifications and
Bluetooth together, then opens, one after another: Display-over-apps, Battery-unrestricted and Accessibility, and finally turns on "Hey Jarvis".

## Permission switches
Settings > PERMISSIONS lists every permission with an ON/OFF switch that shows the real state.
Switch ON -> JARVIS asks for it (or opens the right system screen). Switch OFF -> opens Android's App permissions page
(Android does not let an app revoke its own permission). In a browser only Microphone is shown.

## New: LIVE MODE (wake by voice + talk to interrupt)
Home screen "LIVE MODE" switch (also Settings > Live Mode). Once ON it stays ON - across app restarts - until YOU turn it OFF
(switch, Settings row, or the "Turn off" button in the notification).
- Outside the app JARVIS stays on standby and wakes ONLY when you say "Hello Jarvis" / "Suno Jarvis" (also "Hey Jarvis").
  The screen lights up and a small JARVIS panel rises from the bottom (like Gemini) over the app you were using, even over the lock screen
  (SheetActivity). Tap outside the panel or the X to close it; it also closes by itself when the conversation ends.
- Then it is a live conversation: JARVIS keeps listening after every reply, and you can talk over it to interrupt
  (or say "stop" / "ruko" / "chup"). Screen stays awake during the conversation.
- After ~15 seconds of silence, or if you say "bye" / "alvida" / "that's all", JARVIS goes back to standby and returns you to the app you were using.
- Needs: Microphone, Notifications, "Display over other apps", battery Unrestricted (same as Hey Jarvis).
- Earphones work best; on loudspeaker JARVIS may hear itself.
- Browser: same switch, but a web page cannot hear you from outside, so it simply keeps listening while the page is open (tap-to-interrupt only, needs https).

## New: Lock screen rules
When the phone is locked JARVIS (including the bottom panel opened by "Hello Jarvis") can ONLY:
- call a contact or number ("call mummy"), and
- send an SMS ("message mummy saying I will be late"). It asks to confirm; say "yes" / "haan" / "send" (or tap SEND SMS), or "no" / "nahi" to cancel.
It will NOT open apps, the camera, web search, WhatsApp, WiFi/Bluetooth settings, or read out a contact's number - it says
the phone is locked and to unlock it. The rule is also enforced inside the Android code (MainActivity), not only in the page.
Time, date, jokes and simple questions still work. Android may still ask for the screen lock PIN for some calls on some phones.

## IMPORTANT: FreeWebToAPK cannot run this app's native features
FreeWebToAPK (and every similar "website/HTML to APK" tool) only produces a **generic WebView wrapper**. You cannot add your own
Kotlin code to it, so the JavaScript bridge `window.Native` (microphone, installed apps, calls, SMS, WiFi, Bluetooth, Hey Jarvis)
**never exists** inside such an APK. The page then correctly reports that it has no native bridge.
This is a limitation of the tool, not of index.html. Do NOT convert index.html with FreeWebToAPK for the full app.

The APK that has the bridge is built from THIS Android project (the Kotlin code in app/src/main/java):
1. Create a GitHub repo and upload everything in this folder (including the `.github` folder).
2. Open the repo > Actions > "Build APK" > Run workflow (it also runs on every push).
3. Download the artifact `JARVIS-Anshu-APK`, unzip it, and install `app-debug.apk` (uninstall the FreeWebToAPK one first).
(Or open the folder in Android Studio > Build > Build APK(s).)

## How the app now detects where it is running
`index.html` decides from what really exists, in `ENV` (also available as `window.JARVIS_ENV`):
- `apk`     : `window.Native` exists AND the Kotlin side answers (`Native.bridgeVersion()`). Full app control; browser-only warnings are not shown.
- `wrapper` : Android WebView but no bridge (FreeWebToAPK-style). Settings says the native bridge is missing and points here.
- `browser` : normal browser, e.g. Netlify. The original messages ("A browser cannot see your installed apps..." / "Install the Android APK...") are kept.
Settings > About JARVIS shows which mode is active ("Android APK · native bridge v2"). `index.html` in the repo root (Netlify) and
`app/src/main/assets/index.html` (APK) are the same file: copy one over the other whenever you edit.

## Use JARVIS without any APK (web app / PWA)
The same `index.html` also works as a normal website and can be installed like an app, no APK needed:
1. Put these on Netlify (drag the folder or `jarvis-web-netlify.zip` onto app.netlify.com/drop): `index.html`, `manifest.webmanifest`, `sw.js`, `icons/`, `netlify.toml`.
2. Open the https link in Chrome on your phone, menu (⋮) > **Install app** (or JARVIS Settings > **Install JARVIS app**). It then opens full-screen and keeps working offline.
What works in a browser: voice commands (Chrome/Safari, needs https + mic permission), spoken replies, chat, opening popular apps (Quick Actions), your own apps (My Apps), calls/SMS/WhatsApp through your phone's own screens, opening WiFi/Bluetooth settings.
What a browser can NEVER do (Android does not allow it): list your installed apps, switch WiFi/Bluetooth, read contacts, or listen for "Hey Jarvis" in the background. Those need the native APK built from this project.

## Build the APK without GitHub (Google Cloud Shell, free)
1. Open https://shell.cloud.google.com and sign in with your Google account.
2. Menu (three dots) > **Upload** > pick `jarvis-anshu-APK-project-FIXED.zip`.
3. Run:  `unzip -o jarvis-anshu-APK-project-FIXED.zip -d jarvis && cd jarvis && bash build.sh`
4. After 5-10 minutes a download prompt appears for `JARVIS-Anshu.apk` (or: menu > Download > `jarvis/JARVIS-Anshu.apk`). Install it.

