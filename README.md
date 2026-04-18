# THEAR

**THEAR** is an Android voice assistant prototype built around a foreground service, wake-word detection, Android speech recognition, text-to-speech, and an OpenAI-compatible chat-completions LLM endpoint.

The app can accept typed or spoken commands, ask a configured LLM to convert them into structured JSON, execute supported Android actions, and speak a short response back to the user.

## Features

- Foreground voice assistant service for persistent background operation
- Wake-word listening through a bundled TensorFlow Lite model
- Speech command capture with Android `SpeechRecognizer`
- Text-to-speech responses with Android `TextToSpeech`
- Manual text command input from the main screen
- Configurable LLM endpoint and API key from the settings screen
- Broadcast-based communication from service to UI
- Android intent actions for calls, maps, web search, media, settings, alarms, timers, and apps

## Screens

- **Main screen**: assistant status, voice/start/stop controls, latest response, and manual command input
- **Settings screen**: LLM endpoint and API key configuration

## How It Works

```text
User
  -> MainActivity
  -> VoiceAssistantService
  -> AssistantCore
  -> LLM endpoint
  -> strict JSON result
  -> Android action
  -> TTS response
  -> UI status broadcast
```

Wake-word mode follows a separate loop:

```text
AudioRecord
  -> 1-second rolling audio window
  -> log-mel feature extraction
  -> TensorFlow Lite inference
  -> wake detection threshold
  -> "Yes?"
  -> command listening
```

## Supported Actions

The LLM must return one of the supported action names. If no device action is needed, it should return `none`.

| Action | Behavior |
| --- | --- |
| `none` | Respond without launching a device action |
| `call` | Place a phone call with `ACTION_CALL` |
| `map` | Start Google Maps navigation |
| `web` | Open a website URL |
| `search` | Run a web search |
| `youtube` | Search YouTube |
| `alarm` | Set an alarm using `HH:MM` 24-hour format |
| `timer` | Start a timer using seconds |
| `camera` | Open the camera |
| `settings` | Open Android settings |
| `wifi_settings` | Open Wi-Fi settings |
| `bluetooth_settings` | Open Bluetooth settings |
| `location_settings` | Open location settings |
| `playstore_search` | Search the Play Store |
| `playstore_app` | Open a Play Store app details page |
| `spotify_search` | Search Spotify |
| `open_app` | Open an installed app by package name |

Expected LLM response format:

```json
{
  "action": "search",
  "value": "weather tomorrow",
  "message": "Searching now."
}
```

## Tech Stack

- Java
- Android SDK
- Gradle Kotlin DSL
- AndroidX AppCompat
- Material Components
- ConstraintLayout
- Google Play Services TensorFlow Lite Java
- Android `SpeechRecognizer`
- Android `TextToSpeech`

## Requirements

- Android Studio
- JDK 11 or newer
- Android SDK with compile SDK 36 support
- Android device or emulator running Android 11/API 30 or newer
- Microphone permission
- LLM endpoint compatible with `/v1/chat/completions`

## Project Structure

```text
.
|-- app/
|   |-- src/main/
|   |   |-- AndroidManifest.xml
|   |   |-- assets/
|   |   |   `-- wake_word.tflite
|   |   |-- java/com/example/androidprojetfac/
|   |   |   |-- AssistantCore.java
|   |   |   |-- MainActivity.java
|   |   |   |-- Settings.java
|   |   |   |-- VoiceAssistantService.java
|   |   |   `-- WakeWordEngine.java
|   |   `-- res/
|   |-- build.gradle.kts
|   `-- proguard-rules.pro
|-- gradle/libs.versions.toml
|-- build.gradle.kts
|-- settings.gradle.kts
|-- gradlew
`-- gradlew.bat
```

## LLM Configuration

Open **Settings** in the app and provide:

- **LLM endpoint**: a chat-completions URL, for example `http://192.168.1.10:1234/v1/chat/completions`
- **API key**: required for hosted providers, optional for local endpoints such as LM Studio or Ollama-compatible local setups

For LM Studio-style URLs that point to port `1234`, the app automatically appends `/v1/chat/completions` when needed.

The current model field sent by the app is:

```text
qwen/qwen3.5-9b
```

Change this in `AssistantCore.java` if your provider expects a different model name.

## Permissions

The app declares these permissions:

- `INTERNET` for LLM requests
- `RECORD_AUDIO` for voice and wake-word capture
- `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_MICROPHONE` for persistent microphone service behavior
- `CALL_PHONE` for direct call actions
- `CAMERA` for camera intent support

Camera and telephony are declared as optional hardware features, so the app can still install on devices without them.

## Wake Word Model

The wake-word engine loads:

```text
app/src/main/assets/wake_word.tflite
```

Runtime audio processing uses:

- 16 kHz mono microphone input
- 1-second rolling audio window
- 250 ms inference step
- native log-mel spectrogram extraction
- TensorFlow Lite inference through Google Play Services

The Java preprocessing must remain aligned with the preprocessing used to train the model. If wake detection performs poorly, check the model input shape, normalization, mel settings, threshold, and cooldown values in `WakeWordEngine.java`.

## Development Commands

Run local unit tests:

```bash
./gradlew testDebugUnitTest
```

Run Android instrumented tests on a connected device or emulator:

```bash
./gradlew connectedDebugAndroidTest
```

Build a debug APK:

```bash
./gradlew :app:assembleDebug
```

On Windows, use `.\gradlew.bat` instead of `./gradlew`.

## Current Limitations

- The LLM parser expects an OpenAI-style `choices[0].message.content` response
- The model response must be valid JSON after optional markdown fence cleanup
- Wake-word performance depends on exact preprocessing and model calibration
- Offline speech-to-text is not implemented yet
- Conversation memory is not implemented yet
- Some actions depend on installed apps, device permissions, or Android system support

## Roadmap

- Improve response validation and fallback handling
- Add configurable model selection
- Add conversation memory
- Add offline speech-to-text support
- Add stronger wake-word calibration tools
- Add more focused unit tests for LLM parsing and action mapping
- Add screenshots or demo GIFs for the GitHub project page

## License

MIT License