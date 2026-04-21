import asyncio
import edge_tts
from pathlib import Path

TEXTS = ["hey there", "hey there!", "hey there?"]
OUTPUT_DIR = "heythere_wavs"
Path(OUTPUT_DIR).mkdir(exist_ok=True)

async def generate():
    voices = await edge_tts.list_voices()

    # filter English voices
    voices = [v["ShortName"] for v in voices if "en-" in v["ShortName"]]

    count = 0
    for voice in voices:
        for i, text in enumerate(TEXTS, 1):
            out = Path(OUTPUT_DIR) / f"{voice}_{i}.wav"

            tts = edge_tts.Communicate(text, voice)
            await tts.save(str(out))

            count += 1

    print(f"Saved {count} files using {len(voices)} voices")

asyncio.run(generate())