# VOICE ASSISTANT — ANDROID (LLM + STT + TTS)

## OVERVIEW

A modular Android voice assistant built with:
- Service-based runtime (always-on assistant)
- Speech-to-Text (Android SpeechRecognizer)
- Text-to-Speech (Android TTS)
- LLM-powered reasoning (AssistantCore via HTTP API)
- Action execution (call / map / share)
- UI communication via BroadcastReceiver

---

## ARCHITECTURE

MainActivity (UI layer)
→ sends commands (text / start listening)
→ receives assistant updates via broadcast

VoiceAssistantService (core runtime)
→ owns STT (SpeechRecognizer)
→ owns TTS
→ processes commands
→ executes actions
→ manages continuous listening loop
→ communicates with UI via broadcast

AssistantCore (LLM layer)
→ builds system prompt
→ sends HTTP request to LLM endpoint
→ parses JSON response → {action, value, message}

---

## DATA FLOW

### TEXT INPUT

User types
→ MainActivity.sendCommandToService(text)
→ VoiceAssistantService.processCommand(text)
→ AssistantCore.process(...)
→ parse JSON result
→ executeAction(action, value)
→ speak(message)
→ broadcast → UI update

---

### VOICE INPUT

User presses mic
→ ACTION_START_LISTENING
→ VoiceAssistantService.startVoiceInput()

Loop:
listen
→ speech detected
→ onResults()
→ processCommand(text)
→ AssistantCore
→ execute + speak
→ restart listening

---

## BROADCAST SYSTEM

Action: "ASSISTANT_UPDATE"

Service sends:
- message
- action
- value

Activity receives:
→ updates UI (resultText)

---

## CONTINUOUS LISTENING (CORE FEATURE)

State variables:
- isListening
- continuousMode

Flow:

start listening
→ onResults OR onError
→ schedule restart (≈800ms)
→ repeat indefinitely

Important:
- Listening restarts after:
  - valid result
  - empty result
  - error
- Listening resumes AFTER TTS finishes to reduce self-triggering

---

## LLM PROTOCOL

Request:
- POST to configured endpoint
- model: qwen/qwen3.5-9b
- messages:
  - system (strict JSON rules)
  - user (input text)

Response format (STRICT):

{
  "action": "<action>",
  "value": "<value>",
  "message": "<message>"
}

---

## SUPPORTED ACTIONS

| Action | Behavior |
|--------|----------|
| call   | Opens dialer with number |
| map    | Opens maps with query |
| share  | Opens share intent |

If no action is needed:

"action": "none"
"value": ""

---

## SYSTEM PROMPT RULES (IMPORTANT)

- Output MUST be valid JSON
- No markdown
- No text outside JSON
- Only allowed actions: call, map, share
- Otherwise use:
  - action = "none"
- Message must be:
  - short
  - natural
  - refined
  - confident

---

## PERMISSIONS REQUIRED

AndroidManifest.xml:

<uses-permission android:name="android.permission.RECORD_AUDIO"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE"/>

---

## FOREGROUND SERVICE

Required for persistent assistant.

Notification:
- "Voice Assistant"
- runs continuously in background

---

## WAKE WORD MODEL ASSET

The wake-word model is intentionally not committed to git.

Place the local model here before building/running wake detection:

app/src/main/assets/wake_word.tflite

Expected runtime contract:
- TensorFlow Lite model
- Input shape currently expected by the Android log-mel pipeline: [1, 101, 40, 1]
- Output should expose a wake score; for multi-class output, index 1 is treated as the wake class

Current preprocessing computes a native log-mel spectrogram with center padding, Hann-windowed STFT, mel projection, log compression, and per-window mean/std normalization. It should still be compared against the exact Python/librosa training pipeline before threshold tuning.

---

## CURRENT FEATURES

- Text command execution
- Voice command execution
- Continuous listening loop
- Experimental local wake-word runtime with TFLite + AudioRecord
- LLM integration (remote endpoint)
- Action execution (call/map/share)
- Text-to-speech responses
- Broadcast-based UI updates
- Foreground service runtime

---

## KNOWN LIMITATIONS

- Wake-word preprocessing still needs Python/librosa parity verification
- Wake-word model asset is local-only and must be placed manually
- STT accuracy depends on Android SpeechRecognizer
- LLM JSON parsing is fragile (no fallback handling)
- No conversation memory
- No offline STT

---

## NEXT STEPS

### 1. Wake Word

Compare the Android log-mel preprocessing against the exact Python/librosa preprocessing used during model training.

Then tune:
- detection threshold
- smoothing
- cooldown
- false-positive handling

---

### 2. Better STT

Replace Android STT with:
→ whisper.cpp (local, CPU-based)

Benefits:
- higher accuracy
- offline support
- better control

---

### 3. LLM Robustness

Improve:
- JSON validation
- fallback parsing
- retry logic

---

### 4. Conversation Memory

Add:
- short-term memory buffer
- context injection into prompt

---

### 5. Performance Optimization

- debounce listening restarts
- manage CPU usage (important with local LLM)
- optionally separate STT and LLM threads

---

## FINAL TARGET ARCHITECTURE

Wake word
→ continuous listening
→ transcription (Whisper)
→ AssistantCore (LLM)
→ action execution
→ TTS response
→ UI update
→ loop

---

## NOTES

- Designed to evolve into a fully local assistant
- Current version uses a remote LLM but supports migration
- Service-based architecture allows future headless operation
- Clean separation between UI, runtime, and intelligence

---

## STATUS

Architecture: DONE
Service runtime: DONE
Continuous listening: DONE
LLM integration: DONE

Next:
Wake word → Whisper STT → Local-first assistant

## License

MIT License
