# Wake-Word Model ("hey there")

Training pipeline for the on-device wake-word detector used by the Android app.
It is a small CNN on 40-band log-mel spectrograms of 1 s of 16 kHz audio. The model
is trained in PyTorch and exported to TensorFlow Lite.

## Pipeline

| Step | File | What it does |
| --- | --- | --- |
| Data | `generate_tts_samples.py` | Generates synthetic positives with `edge-tts`. It says "hey there", "hey there!" and "hey there?" with every English voice and writes them to `heythere_wavs/`. |
| Data | `01_prepare_negative_clips.ipynb` | Cuts long background or speech recordings into non-overlapping 1 s, 16 kHz negative clips (`neg_<id>_<n>.wav`). |
| Augmentation | `02_data_augmentation.ipynb` | Fixes each clip to 1 s and peak-normalises it. Then it applies a random chain: time shift (±120 ms), gain (0.7 to 1.2), Gaussian noise, time-stretch (0.95 to 1.05) and pitch-shift (±1 semitone). It makes 6 variants per positive and 2 per negative, and keeps the original too. |
| Training | `03_train_wakeword_cnn.ipynb` | Extracts log-mel features (`n_fft=400`, `hop=160`, 40 mels, per-clip mean/std normalisation) and trains `WakeWordCNN`. Training uses Adam (lr 1e-3, batch 8, 15 epochs), then 5 fine-tuning epochs at lr 5e-5 with cross-entropy loss. It reports TP/TN/FP/FN, accuracy, precision and recall on the test split, and includes a sliding-window streaming test. |
| Export | `04_export_to_tflite.ipynb` | Loads `wakeword_cnn.pth` and exports it to ONNX (input `[1, 1, 101, 40]`), then validates the ONNX graph. `onnx2tf` converts it to a TF SavedModel and TFLite (`wakeword_tf/wakeword_float32.tflite`, plus a float16 variant). A sanity check runs the TFLite interpreter on random input. |
| Evaluation | `05_evaluate_tflite_streaming.ipynb` | Runs the exported float32 TFLite model over long recordings. It uses 1 s windows, a configurable step, a softmax threshold, a minimum number of consecutive hits and a cooldown. |

`wakeword_cnn.pth` holds the trained PyTorch weights that the export notebook uses.

## Model

```
Conv(1→16) → MaxPool → Conv(16→32) → MaxPool → Conv(32→64)
→ Global Avg Pool → FC(64→32) → Dropout(0.2) → FC(32→2)
```

- Input: `[1, 101, 40, 1]` for TFLite (101 frames × 40 log-mel bands).
- Output: `[1, 2]` logits. Class `0` is `neg` and class `1` is `heythere`.

The app ships `wakeword_tf/wakeword_float32.tflite` unchanged as
`app/src/main/assets/wake_word.tflite`.

## Data

The audio dataset is **not** included in this repository because it contains personal voice
recordings. The notebooks expect this local layout:

```
Dataset/
  Original/Train/{heythere,neg}/   # raw clips, input to augmentation
  train/{heythere,neg}/            # training set read by 03
  Test/{heythere,neg}/             # test set read by 03
  Test/*.wav                       # long recordings for streaming tests
DatasetAug/Train/{heythere,neg}/   # output of 02
```

The augmentation output (`DatasetAug/Train`) has to be copied into `Dataset/train` before training. The notebooks were run on Windows, so the `test`/`Test` spelling differences in paths resolve to the same folder. On a case-sensitive file system, use one spelling.

## Requirements

Python 3.10 with `torch`, `librosa`, `numpy`, `scipy`, `soundfile`, `onnx`, `onnx2tf`,
`tensorflow` and `edge-tts`.
