# Enol: architecture and constraints

    MainActivity (permissions, Start)
          |
    OverlayService (mic foreground service + Compose bubble)
          |-- VoiceEngine   SpeechRecognizer -> text, Reply -> TextToSpeech
          |-- IntentRouter  text -> Android Intent / clipboard / SharedPreferences

Open the folder in Android Studio (JDK 17). No Gradle wrapper is included.

## Commands (long-press the bubble to switch language; Arabic is the default)
| English | العربية |
|---|---|
| open WhatsApp | افتح واتساب |
| call 0551234567 | اتصل على 0551234567 |
| open maps / navigate to X | افتح الخرائط / خذني إلى X |
| open YouTube / search YouTube for X | افتح يوتيوب / ابحث في يوتيوب عن X |
| save prompt X / copy prompt | احفظ X / انسخ |

## Background limits
- A microphone foreground service must be started while the app is visible. No boot auto-start.
- Holding the overlay permission is what lets the service open other apps from the background.
- No wake word: tap to talk. Aggressive battery managers may still kill the service.
- Apps can write the clipboard here, but reading it in the background is blocked.
- Overlays can be hidden on sensitive screens.

## Accessibility Service (deliberately not included)
Intents cover every command here. A service could tap inside apps (for example WhatsApp Send), but:
- the user must enable it by hand in Settings, and sideloaded apps face extra restrictions;
- it breaks when the target app's UI changes and can expose private messages;
- Play bans using it to autonomously initiate, plan and execute actions;
- a general voice assistant does not qualify as an accessibility tool (no isAccessibilityTool);
- a narrow, user-defined automation needs a declaration form, prominent disclosure and consent.

## Play Store review checklist
- Declare the microphone foreground service type in Play Console, usually with a demo video.
- Explain the overlay in the listing and in-app. Never cover permission dialogs or other apps' buttons.
- Publish a privacy policy and complete Data safety, including voice handling by the speech provider.
- Keep ACTION_DIAL: no CALL_PHONE, call log or SMS permissions.
- Recheck target API and policy pages before each submission.

## Next steps
Contact names (READ_CONTACTS or a contact picker), a list of saved prompts, parser unit tests.

## Privacy
- Microphone: used for voice commands. Speech is processed by the phone's speech service, which may send audio online.
- Overlay: draws the floating bubble over other apps; you can turn it off.
- Chat text is sent to the AI provider you choose. API keys and email stay in the app's private storage.
