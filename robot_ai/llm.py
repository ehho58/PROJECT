"""ローカル LLM（Ollama）クライアント."""

from __future__ import annotations

import base64
import re
from typing import Any

import httpx

from .config import LLMConfig


class LLMError(RuntimeError):
    pass


class OllamaClient:
    def __init__(self, config: LLMConfig):
        self.config = config
        self._http = httpx.Client(base_url=config.base_url, timeout=config.timeout_sec)

    def chat(self, messages: list[dict[str, Any]]) -> str:
        """messages: [{"role": "user", "content": str, "images": [bytes, ...]?}, ...]"""
        payload_messages = [{"role": "system", "content": self.config.system_prompt}]
        for m in messages:
            pm = {"role": m["role"], "content": m["content"]}
            if m.get("images"):
                pm["images"] = [base64.b64encode(img).decode("ascii") for img in m["images"]]
            payload_messages.append(pm)

        payload = {
            "model": self.config.model,
            "messages": payload_messages,
            "stream": False,
            "keep_alive": self.config.keep_alive,
            "options": {
                "temperature": self.config.temperature,
                "num_ctx": self.config.num_ctx,
            },
        }
        try:
            resp = self._http.post("/api/chat", json=payload)
        except httpx.HTTPError as e:
            raise LLMError(f"Ollama に接続できません（{self.config.base_url}）: {e}") from e
        if resp.status_code != 200:
            raise LLMError(f"Ollama エラー {resp.status_code}: {resp.text[:300]}")
        return clean_for_speech(resp.json()["message"]["content"])

    def health(self) -> dict[str, Any]:
        try:
            resp = self._http.get("/api/tags", timeout=5)
            resp.raise_for_status()
        except httpx.HTTPError as e:
            return {"ok": False, "detail": f"Ollama に接続できません: {e}"}
        names = {m.get("name") for m in resp.json().get("models", [])}
        model = self.config.model
        if model not in names and f"{model}:latest" not in names:
            return {"ok": False, "detail": f"モデル {model} が未取得です（ollama pull {model}）"}
        return {"ok": True, "detail": model}


_MD_PATTERNS = [
    (re.compile(r"```.*?```", re.S), ""),
    (re.compile(r"^\s*(#+|>+)\s*", re.M), ""),
    (re.compile(r"[*_#`]+"), ""),
    (re.compile(r"^\s*[-・]\s+", re.M), ""),
    (re.compile(r"\n{2,}"), "\n"),
]


def clean_for_speech(text: str) -> str:
    """読み上げの邪魔になるマークダウン記号を取り除く."""
    for pattern, repl in _MD_PATTERNS:
        text = pattern.sub(repl, text)
    return text.strip()
