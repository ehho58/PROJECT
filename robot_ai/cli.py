"""PC のマイク・スピーカーで直接会話する（スマホなしで試す用）.

  python -m robot_ai.cli          # Enter で録音開始 → Enter で録音終了
  python -m robot_ai.cli --text   # キーボード入力で会話（マイク不要）
"""

from __future__ import annotations

import argparse
import io
import logging
import queue
import wave

SAMPLE_RATE = 16000


def record_until_enter():
    import numpy as np
    import sounddevice as sd

    chunks: "queue.Queue" = queue.Queue()

    def callback(indata, _frames, _time, status):
        if status:
            logging.debug("mic: %s", status)
        chunks.put(indata.copy())

    with sd.InputStream(samplerate=SAMPLE_RATE, channels=1, dtype="float32", callback=callback):
        input("🎤 録音中... 話し終わったら Enter ")
    frames = []
    while not chunks.empty():
        frames.append(chunks.get())
    if not frames:
        return np.zeros(0, dtype="float32")
    return np.concatenate(frames)[:, 0]


def play_wav(data: bytes) -> None:
    import numpy as np
    import sounddevice as sd

    with wave.open(io.BytesIO(data)) as w:
        rate, width, channels = w.getframerate(), w.getsampwidth(), w.getnchannels()
        frames = w.readframes(w.getnframes())
    dtype = {1: np.uint8, 2: np.int16, 4: np.int32}[width]
    audio = np.frombuffer(frames, dtype=dtype)
    if channels > 1:
        audio = audio.reshape(-1, channels)
    sd.play(audio, rate)
    sd.wait()


def main() -> None:
    from .assistant import Assistant
    from .config import load_config
    from .llm import LLMError, OllamaClient
    from .stt import SpeechToText
    from .tts import TextToSpeech

    parser = argparse.ArgumentParser(description="PC のマイクでロボットAIと会話")
    parser.add_argument("--config")
    parser.add_argument("--text", action="store_true", help="キーボード入力で会話する")
    parser.add_argument("--image", help="最初の発話に添付する画像ファイル（画像認識の動作確認用）")
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")
    cfg = load_config(args.config)
    stt = SpeechToText(cfg.stt)
    assistant = Assistant(OllamaClient(cfg.llm), stt, TextToSpeech(cfg.tts), cfg.conversation.max_history_turns)
    if not args.text:
        stt.warmup()

    image = open(args.image, "rb").read() if args.image else None
    print("終了するには q を入力（または Ctrl+C）")
    while True:
        try:
            cmd = input("\nあなた> " if args.text else "\nEnter で録音開始（q で終了） ")
        except (EOFError, KeyboardInterrupt):
            break
        if cmd.strip().lower() == "q":
            break
        try:
            if args.text:
                reply = assistant.respond("cli", cmd, image)
            else:
                reply = assistant.respond_to_audio("cli", record_until_enter(), image)
                print(f"あなた> {reply.user_text}")
        except LLMError as e:
            print(f"[エラー] {e}")
            continue
        image = None
        print(f"ロボ  > {reply.reply_text}")
        if reply.timings_ms:
            print("        (" + " / ".join(f"{k} {v / 1000:.1f}秒" for k, v in reply.timings_ms.items()) + ")")
        if reply.audio_wav:
            play_wav(reply.audio_wav)


if __name__ == "__main__":
    main()
