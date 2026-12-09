"""音声認識 → LLM → 音声合成 をつなぐ会話エンジン.

スマホ（Web）からも PC の CLI からも、将来のロボット本体からもここを使う。
"""

from __future__ import annotations

import threading
from dataclasses import dataclass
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
        reply_text = self.llm.chat(history + [user_msg])

        # 履歴には画像そのものは残さない（文脈が重くなるため）。画像を見た事実だけ残す。
        stored_user = {"role": "user", "content": f"（カメラ画像あり）{text}" if image is not None else text}
        with self._lock:
            h = self._histories.setdefault(session_id, [])
            h.extend([stored_user, {"role": "assistant", "content": reply_text}])
            del h[: max(0, len(h) - self.max_history_turns * 2)]

        return Reply(user_text=text, reply_text=reply_text, audio_wav=self.tts.synthesize(reply_text))

    def respond_to_audio(self, session_id: str, audio: Any, image: Optional[bytes] = None) -> Reply:
        text = self.stt.transcribe(audio)
        if not text:
            return Reply(user_text="", reply_text=NOT_HEARD, audio_wav=self.tts.synthesize(NOT_HEARD), heard=False)
        return self.respond(session_id, text, image)

    def reset(self, session_id: str) -> None:
        with self._lock:
            self._histories.pop(session_id, None)

    def history(self, session_id: str) -> list[dict[str, Any]]:
        with self._lock:
            return list(self._histories.get(session_id, []))
