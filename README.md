# THEAR: Android Voice Assistant with a Custom Wake-Word Model

**THEAR** ("hey there") is an Android voice assistant written in Java. A small CNN wake-word model, trained from scratch in PyTorch and exported to TensorFlow Lite, runs on-device in an always-on foreground service. When it hears "hey there", the app captures a spoken command and sends it to any OpenAI-compatible LLM endpoint. The LLM replies with a strict JSON action, which the app executes as an Android intent, and then it speaks the reply.

<!-- demo GIF here -->

## Highlights

- **Custom wake-word model**: a 3-layer CNN on 40-band log-mel spectrograms, trained in PyTorch and converted through PyTorch, ONNX, TensorFlow SavedModel and TFLite. The shipped float32 `.tflite` file is about 105 KB.
- **Always-on audio pipeline**: 16 kHz `AudioRecord` input, a 1-second rolling window with a new inference every 250 ms, and log-mel feature extraction implemented natively in Java. Detection is debounced with hysteresis, a consecutive-frame count and a cooldown.
- **LLM to structured actions**: a system prompt constrains the model to `{"action","value","message"}` JSON. The response is parsed and dispatched to **16 device actions** (calls, navigation, alarms, timers, settings, Play Store, Spotify, YouTube and more).
- **Configurable backend**: the endpoint URL and API key are set in the app. Hosted providers work, and so do local servers such as LM Studio or Ollama.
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
    LLM -- JSON action --> CORE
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
| Output | `[1, 2]` logits |
| Training | PyTorch, Adam (lr 1e-3, batch 8, 15 epochs), then 5 fine-tuning epochs at lr 5e-5, cross-entropy loss |
| Export | PyTorch → ONNX (opset 11 requested) → TF SavedModel + TFLite via `onnx2tf` (float32 shipped; a float16 variant was also produced) |
| Shipped file | `app/src/main/assets/wake_word.tflite`, 105,148 bytes |
| Runtime | TFLite through Google Play services (`play-services-tflite-java`), 2 threads |

**Data.** The final training set has 1,256 positive and 15,086 negative 1-second clips. The test split has 22 positive and 482 negative clips.
- Positives come from two sources. Most are synthetic "hey there" utterances generated with `edge-tts` across all English voices (`wakeword-model/generate_tts_samples.py`). The rest are a small set of the author's own recordings.
- Negatives are long background or speech recordings cut into 1-second chunks (`01_prepare_negative_clips.ipynb`).
- Both classes are expanded with augmentation (`02_data_augmentation.ipynb`): time shift, gain, Gaussian noise, time-stretch and pitch-shift.

**Runtime detection.** `WakeWordEngine.java` triggers when the score is at or above 0.92 for 5 consecutive windows. The count resets when the score drops to 0.55 or below. A 4 s cooldown follows each detection, and the service adds a further 5 s lock.

> The training pipeline lives in [`wakeword-model/`](wakeword-model/): TTS data generation, negative-clip preparation, augmentation, training (`03_train_wakeword_cnn.ipynb`), export (`04_export_to_tflite.ipynb`) and streaming evaluation of the exported model (`05_evaluate_tflite_streaming.ipynb`), plus the trained PyTorch weights. The audio dataset is not published because it includes personal voice recordings. The notebooks do not include saved accuracy or precision/recall outputs, so this README reports no offline metrics.

## Supported Actions

The LLM must answer with exactly:

```json
{ "action": "search", "value": "weather tomorrow", "message": "Searching now." }
```

| Action | Value | What happens |
| --- | --- | --- |
| `none` | `""` | Spoken reply only (conversation / questions) |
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

Handlers are registered in a `Map<String, Consumer<String>>` in `VoiceAssistantService.setupActionHandlers()`. Unknown actions, including the prompt's `unknown` fallback, are logged and skipped.

## Tech Stack

- **App:** Java 11, Android SDK (minSdk 30 / targetSdk 36), Gradle Kotlin DSL (AGP 9.0.1, Gradle 9.2.1), AndroidX AppCompat, Material Components, ConstraintLayout
- **On-device ML:** TensorFlow Lite via Google Play services, Java DSP for STFT and the mel filterbank
- **Speech:** Android `SpeechRecognizer` (STT), Kokoro TTS over HTTP with Android `TextToSpeech` as fallback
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
   - an API key. It is required unless the URL looks like LM Studio (`:1234`) or Ollama (`:11434`).
   - The request's `model` field is hard-coded to `qwen/qwen3.5-9b` in `AssistantCore.java`. Change it to match your provider.
3. **(Optional) Kokoro TTS.** The service POSTs `{text, voice, speed}` to `KOKORO_TTS_URL` in `VoiceAssistantService.java`, which is currently hard-coded to a LAN address, and plays the returned WAV. If that server is unreachable, it falls back to Android TTS.
4. Grant the microphone permission and tap **Start** to begin wake-word listening.

**Tests:** `./gradlew testDebugUnitTest` / `./gradlew connectedDebugAndroidTest`. Only the Android Studio template tests exist so far.

## Permissions

`RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` (always-on listening), `INTERNET` (LLM / TTS), `CALL_PHONE` (`call` action), `CAMERA`. Camera and telephony hardware are marked optional. Cleartext HTTP is enabled so the app can reach local LLM and TTS servers on the LAN.

## Project Structure

```text
app/src/main/
├── AndroidManifest.xml
├── assets/                    # wake_word.tflite (on-device wake-word model)
├── java/com/example/androidprojetfac/
│   ├── MainActivity.java          # UI, permissions, starts service, receives status broadcasts
│   ├── Settings.java              # LLM endpoint + API key (SharedPreferences)
│   ├── VoiceAssistantService.java # foreground service, state machine, STT, TTS, action dispatch
│   ├── WakeWordEngine.java        # AudioRecord loop, log-mel features, TFLite inference, debouncing
│   └── AssistantCore.java         # system prompt, chat-completions request, JSON parsing
└── res/                       # layouts, theme, icons
wakeword-model/                # data generation, augmentation, training, TFLite export, evaluation
```

## Limitations

- **Feature parity between training and runtime is approximate.** Training uses librosa defaults: Slaney mel scale with normalisation, `power_to_db` with an 80 dB floor, and a periodic Hann window. The Java extractor uses the HTK mel formula without normalisation, natural-log power and a symmetric Hann window. Per-window standardisation reduces the gap but does not remove it.
- The 0.92 / 0.55 thresholds are compared to the model's raw output (logits). No softmax is applied first.
- No offline evaluation metrics have been recorded. Most positive training samples are synthetic TTS voices, so real-speaker robustness is untested.
- The STT step uses Android `SpeechRecognizer`, which may rely on a network service. Only one action per request is handled, and there is no conversation memory.
- The LLM model name and the Kokoro URL are hard-coded. The API key is stored in plain `SharedPreferences`.

## Roadmap

- Turn the training notebooks into a reproducible training script with saved metrics (precision/recall, false accepts per hour).
- Apply softmax to the model output and align the Java mel filterbank with librosa, verified by a parity unit test.
- Collect more real recordings for the positive class, and try int8 quantisation.
- Make the model name and TTS URL configurable, and store the API key with `EncryptedSharedPreferences`.
- Add unit tests for JSON parsing and action mapping. Support multiple actions per request and conversation memory.

## License

Released under the [MIT License](LICENSE).
