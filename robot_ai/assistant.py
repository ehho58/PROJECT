"""音声認識 → LLM → 音声合成 をつなぐ会話エンジン.

スマホ（Web）からも PC の CLI からも、将来のロボット本体からもここを使う。
"""

from __future__ import annotations

import threading
import time
from dataclasses import dataclass, field
from typing import Any, Optional, Protocol

DEFAULT_IMAGE_PROMPT = "カメラに何が映っているか教えて。"
NOT_HEARD = "ごめんね、うまく聞き取れなかった。もう一回言ってくれる？"


class LLM(Protocol):
    def chat(self, messages: list[dict[str, Any]]) -> str: ...


class STT(Protocol):
    def transcribe(self, audio: Any) -> str: ...


class TTS(Protocol):
    def synthesize(self, text: str) -> Optional[bytes]: ...


@dataclass
class Reply:
    user_text: str
    reply_text: str
    audio_wav: Optional[bytes] = None
    heard: bool = True
    timings_ms: dict[str, int] = field(default_factory=dict)  # stt / llm / tts の処理時間


class Assistant:
    def __init__(self, llm: LLM, stt: STT, tts: TTS, max_history_turns: int = 10):
        self.llm = llm
        self.stt = stt
        self.tts = tts
        self.max_history_turns = max_history_turns
        self._histories: dict[str, list[dict[str, Any]]] = {}
        self._lock = threading.Lock()

    def respond(self, session_id: str, text: str, image: Optional[bytes] = None) -> Reply:
        text = text.strip()
        if not text and image is None:
            return Reply(user_text="", reply_text=NOT_HEARD, audio_wav=self.tts.synthesize(NOT_HEARD), heard=False)
        if not text:
            text = DEFAULT_IMAGE_PROMPT

        with self._lock:
            history = list(self._histories.get(session_id, []))

        user_msg: dict[str, Any] = {"role": "user", "content": text}
        if image is not None:
            user_msg["images"] = [image]
        t0 = time.perf_counter()
        reply_text = self.llm.chat(history + [user_msg])
        t1 = time.perf_counter()

        # 履歴には画像そのものは残さない（文脈が重くなるため）。画像を見た事実だけ残す。
        stored_user = {"role": "user", "content": f"（カメラ画像あり）{text}" if image is not None else text}
        with self._lock:
            h = self._histories.setdefault(session_id, [])
            h.extend([stored_user, {"role": "assistant", "content": reply_text}])
            del h[: max(0, len(h) - self.max_history_turns * 2)]

        audio = self.tts.synthesize(reply_text)
        t2 = time.perf_counter()
        timings = {"llm": round((t1 - t0) * 1000), "tts": round((t2 - t1) * 1000)}
        return Reply(user_text=text, reply_text=reply_text, audio_wav=audio, timings_ms=timings)

    def respond_to_audio(self, session_id: str, audio: Any, image: Optional[bytes] = None) -> Reply:
        t0 = time.perf_counter()
        text = self.stt.transcribe(audio)
        stt_ms = round((time.perf_counter() - t0) * 1000)
        if not text:
            return Reply(user_text="", reply_text=NOT_HEARD, audio_wav=self.tts.synthesize(NOT_HEARD), heard=False)
        reply = self.respond(session_id, text, image)
        reply.timings_ms = {"stt": stt_ms, **reply.timings_ms}
        return reply

    def reset(self, session_id: str) -> None:
        with self._lock:
            self._histories.pop(session_id, None)

    def history(self, session_id: str) -> list[dict[str, Any]]:
        with self._lock:
            return list(self._histories.get(session_id, []))
