"""音声合成（VOICEVOX ENGINE, ローカル）."""

from __future__ import annotations

import logging
from typing import Any, Optional

import httpx

from .config import TTSConfig

log = logging.getLogger(__name__)


class TextToSpeech:
    """VOICEVOX ENGINE の HTTP API で WAV を作る. 使えないときは None を返す."""

    def __init__(self, config: TTSConfig):
        self.config = config
        self._http = httpx.Client(base_url=config.base_url, timeout=config.timeout_sec)

    @property
    def enabled(self) -> bool:
        return self.config.engine == "voicevox"

    def synthesize(self, text: str) -> Optional[bytes]:
        if not self.enabled or not text.strip():
            return None
        speaker = {"speaker": self.config.speaker}
        try:
            q = self._http.post("/audio_query", params={"text": text, **speaker})
            q.raise_for_status()
            query = q.json()
            query["speedScale"] = self.config.speed
            s = self._http.post("/synthesis", params=speaker, json=query)
            s.raise_for_status()
            return s.content
        except httpx.HTTPError as e:
            log.warning("VOICEVOX で音声合成できませんでした: %s", e)
            return None

    def health(self) -> dict[str, Any]:
        if not self.enabled:
            return {"ok": True, "detail": "無効（スマホ側の読み上げを使用）"}
        try:
            r = self._http.get("/version", timeout=5)
            r.raise_for_status()
        except httpx.HTTPError as e:
            return {"ok": False, "detail": f"VOICEVOX に接続できません: {e}"}
        return {"ok": True, "detail": f"VOICEVOX {r.text.strip(chr(34))}"}
