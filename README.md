# THEAR: Android Voice Assistant with a Custom Wake-Word Model

**THEAR** ("hey there") is an Android voice assistant written in Java. A small CNN wake-word model, trained from scratch in PyTorch and exported to TensorFlow Lite, runs on-device in an always-on foreground service. When it hears "hey there", the app captures a spoken command and sends it to any OpenAI-compatible LLM endpoint. The LLM replies with strict JSON listing one or more actions, which the app executes in order as Android intents, and then it speaks the reply.

<!-- demo GIF here -->

## Highlights

- **Custom wake-word model**: a 3-layer CNN on 40-band log-mel spectrograms, trained in PyTorch and converted through PyTorch, ONNX, TensorFlow SavedModel and TFLite. The shipped float32 `.tflite` file is about 105 KB.
- **Always-on audio pipeline**: 16 kHz `AudioRecord` input, a 1-second rolling window with a new inference every 250 ms, and log-mel feature extraction in Java that matches the librosa training features (max abs difference about 1e-6 on real clips). The model logits go through softmax, and detection uses a probability threshold with a cooldown.
- **LLM to structured actions**: a system prompt constrains the model to `{"actions":[{"action","value"}, ...],"message"}` JSON, so one request can trigger several actions. They are dispatched in order to **16 device actions** (calls, navigation, alarms, timers, settings, Play Store, Spotify, YouTube and more).
- **Configurable backend**: the endpoint URL, API key, model name and Kokoro TTS URL are set in the app. Hosted providers work, and so do local servers such as LM Studio or Ollama. The API key is stored with `EncryptedSharedPreferences` and excluded from backups.
- **Voice loop with a state machine**: wake word, then "Yes?", then speech-to-text, then LLM, then action, then spoken reply, then back to wake listening. Each stage has recovery paths for errors.

## Architecture

```mermaid
flowchart LR
    MIC[Microphone 16 kHz] --> WWE[WakeWordEngine<br/>log-mel + TFLite CNN]
    WWE -- "hey there" --> SVC[VoiceAssistantService<br/>foreground service + state machine]
    UI[MainActivity<br/>buttons / text input] --> SVC
    SVC --> STT[Android SpeechRecognizer]
    STT --> CORE[AssistantCore]
    CORE -- chat/completions --> LLM[(OpenAI-compatible LLM)]
    LLM -- JSON actions --> CORE
    CORE --> ACT[Action dispatcher<br/>16 Android intents]
    CORE --> TTS[Kokoro TTS server<br/>fallback: Android TextToSpeech]
    TTS --> SVC
    SVC -- broadcast status --> UI
```

**Service states** (`VoiceAssistantService.AssistantState`): `IDLE_WAKE_WORD`, `LISTENING_COMMAND`, `PROCESSING`, `SPEAKING`, `RECOVERING_TO_WAKE`.

The app has three entry points from the main screen:
1. **Start**: always-on wake-word listening.
2. **Voice**: skip the wake word and listen for one command.
3. **Text box**: type a command and send it straight to the LLM.

## Wake-Word Model

| | |
| --- | --- |
| Wake phrase | "hey there" (binary classes: `neg` / `heythere`) |
| Architecture | Conv(1→16) → MaxPool → Conv(16→32) → MaxPool → Conv(32→64) → Global Avg Pool → FC(64→32) → Dropout(0.2) → FC(32→2) |
| Parameters | ~25.4k (calculated from the layer definitions) |
| Input | `[1, 101, 40, 1]`: 101 frames × 40 log-mel bands from 1 s of 16 kHz audio (`n_fft=400`, `hop=160`), per-window mean/std normalised |
| Output | `[1, 2]` logits (class 1 = `heythere`); the app applies softmax |
| Training | PyTorch, Adam (lr 1e-3, batch 8, 15 epochs), then 5 fine-tuning epochs at lr 5e-5, cross-entropy loss |
| Export | PyTorch → ONNX (opset 11 requested) → TF SavedModel + TFLite via `onnx2tf` (float32 shipped; a float16 variant was also produced) |
| Shipped file | `app/src/main/assets/wake_word.tflite`, 105,148 bytes |
| Runtime | TFLite through Google Play services (`play-services-tflite-java`), 2 threads |

**Data.** The final training set has 1,256 positive and 15,086 negative 1-second clips. The test split has 22 positive and 482 negative clips.
- Positives come from two sources. Most are synthetic "hey there" utterances generated with `edge-tts` across all English voices (`wakeword-model/generate_tts_samples.py`). The rest are a small set of the author's own recordings.
- Negatives are long background or speech recordings cut into 1-second chunks (`01_prepare_negative_clips.ipynb`).
- Both classes are expanded with augmentation (`02_data_augmentation.ipynb`): time shift, gain, Gaussian noise, time-stretch and pitch-shift.

**Runtime detection.** `WakeWordEngine.java` computes the softmax probability of the `heythere` class for each window and triggers when it is at or above 0.92 (one window is enough; a spoken "hey there" usually stays above the threshold for only 1 to 3 windows at a 250 ms step). A 4 s cooldown follows each detection, and the service adds a further 5 s lock.

**Measured on the held-out data** (Java feature extractor + shipped TFLite model): all 22 test positives score p ≥ 0.92 and none of the 482 test negatives do (highest negative p < 0.001). On about 409 s of held-out negative recordings streamed with the app's 1 s window / 250 ms step, the highest probability is 0.016 and there are no triggers.

> The training pipeline lives in [`wakeword-model/`](wakeword-model/): TTS data generation, negative-clip preparation, augmentation, training (`03_train_wakeword_cnn.ipynb`), export (`04_export_to_tflite.ipynb`) and streaming evaluation of the exported model (`05_evaluate_tflite_streaming.ipynb`), plus the trained PyTorch weights. The audio dataset is not published because it includes personal voice recordings. The notebooks do not include saved accuracy or precision/recall outputs; the numbers above come from re-running the shipped model on the local test data.

## Supported Actions

The LLM is asked to answer with a list of actions and one spoken message:

```json
{ "actions": [ { "action": "timer", "value": "300" },
               { "action": "spotify_search", "value": "jazz" } ],
  "message": "Timer started, and some jazz for you." }
```

An empty `actions` list means a spoken reply only. The parser also accepts the older single-object form `{"action","value","message"}` and a plain array of such objects.

| Action | Value | What happens |
| --- | --- | --- |
| `call` | phone number | `ACTION_CALL` |
| `map` | place | Google Maps turn-by-turn navigation |
| `web` | URL | Open in browser (`https://` added if missing) |
| `search` | query | `ACTION_WEB_SEARCH` |
| `youtube` | query | YouTube in-app search |
| `alarm` | `HH:MM` (24 h) | `AlarmClock.ACTION_SET_ALARM`, skip UI |
| `timer` | seconds | `AlarmClock.ACTION_SET_TIMER`, skip UI |
| `camera` | – | Image capture intent |
| `settings` | – | System settings |
| `wifi_settings` | – | Wi-Fi settings |
| `bluetooth_settings` | – | Bluetooth settings |
| `location_settings` | – | Location settings |
| `playstore_search` | query | Play Store search |
| `playstore_app` | package id | Play Store app page |
| `spotify_search` | query | Spotify search |
| `open_app` | package name | Launch installed app |

Handlers are registered in a `Map<String, Consumer<String>>` in `VoiceAssistantService.setupActionHandlers()`. Actions run in the order given. `none`, `unknown` and unrecognised actions are skipped.

## Tech Stack

- **App:** Java 11, Android SDK (minSdk 30 / targetSdk 36), Gradle Kotlin DSL (AGP 9.0.1, Gradle 9.2.1), AndroidX AppCompat, Material Components, ConstraintLayout, AndroidX Security (`EncryptedSharedPreferences`)
- **On-device ML:** TensorFlow Lite via Google Play services, Java DSP for STFT and the Slaney mel filterbank (librosa-compatible)
- **Speech:** Android `SpeechRecognizer` (STT, may use a network service depending on the device), Kokoro TTS over HTTP with Android `TextToSpeech` as fallback
- **LLM:** any `/v1/chat/completions` endpoint (OpenAI-style), over `HttpURLConnection` with `org.json`
- **Model training:** Python, PyTorch, librosa, ONNX, onnx2tf, TensorFlow, edge-tts

## Build and Run

**Requirements:** Android Studio (recent, supporting AGP 9), JDK 11+, Android SDK 36, and a device or emulator on Android 11 (API 30) or newer **with Google Play services**. The TFLite runtime is loaded from Play services.

```bash
git clone https://github.com/MrGhol/Thear.git
cd Thear
./gradlew :app:assembleDebug        # Windows: .\gradlew.bat :app:assembleDebug
./gradlew :app:installDebug         # with a device connected
```

1. **Wake-word model.** The trained `wake_word.tflite` (input `[1,101,40,1]`, output `[1,2]`) ships in `app/src/main/assets/`. To use a retrained model, regenerate it with the notebooks in `wakeword-model/` and replace that file.
2. **Configure the LLM.** Open **Settings** in the app and enter:
   - the endpoint, e.g. `http://<host>:1234/v1/chat/completions`. For LM Studio URLs on port `1234` the path is appended automatically.
   - an API key. It is required unless the URL looks like LM Studio (`:1234`) or Ollama (`:11434`). It is stored encrypted on the device.
   - the model name sent in the request's `model` field. Leave it empty to use `qwen/qwen3.5-9b`.
3. **(Optional) Kokoro TTS.** In **Settings**, set the Kokoro TTS URL (default `http://192.168.1.11:8000/tts`). The service POSTs `{text, voice, speed}` to it and plays the returned WAV. Clear the field to use Android TTS only. If the server is unreachable, the app falls back to Android TTS.
4. Grant the microphone permission and tap **Start** to begin wake-word listening.

## Tests

JVM unit tests live in `app/src/test/` and run without a device:

```bash
./gradlew :app:testDebugUnitTest    # Windows: .\gradlew.bat :app:testDebugUnitTest
```

They cover the LLM response parser (`{"actions":[...],"message"}`, plain arrays, the legacy single object, skipped `none`/`unknown` actions, ordering and malformed JSON), `LogMelFeatureExtractor` (output shape, determinism and values checked against librosa) and the wake-word softmax, threshold and cooldown logic. The real `org.json` library is added for these tests because Android's version is only a stub off-device. Reports are written to `app/build/reports/tests/testDebugUnitTest/`.

## Permissions

`RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` (always-on listening), `INTERNET` (LLM / TTS), `CALL_PHONE` (`call` action), `CAMERA`. Camera and telephony hardware are marked optional. Cleartext HTTP is enabled app-wide because the LLM and TTS URLs are user-defined and often point to servers on the LAN. App backup is disabled, and the settings and API key are excluded from cloud backup and device transfer.

## Project Structure

```text
app/src/main/
├── AndroidManifest.xml
├── assets/                    # wake_word.tflite (on-device wake-word model)
├── java/com/example/androidprojetfac/
│   ├── MainActivity.java          # UI, permissions, starts service, receives status broadcasts
│   ├── Settings.java              # settings screen: LLM endpoint, API key, model, Kokoro URL
│   ├── AppSettings.java           # settings storage and defaults, encrypted API key
│   ├── VoiceAssistantService.java # foreground service, state machine, STT, TTS, action dispatch
│   ├── WakeWordEngine.java        # AudioRecord loop, TFLite inference
│   ├── WakeWordDetector.java      # softmax wake score, threshold, debouncing, cooldown
│   ├── LogMelFeatureExtractor.java # librosa-compatible log-mel features
│   └── AssistantCore.java         # system prompt, chat-completions request, multi-action JSON parsing
└── res/                       # layouts, theme, icons
app/src/test/                  # JVM unit tests (parser, log-mel features, wake-word decisions)
wakeword-model/                # data generation, augmentation, training, TFLite export, evaluation
```

## License

Released under the [MIT License](LICENSE).
