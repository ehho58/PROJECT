"""設定の読み込み.

config.toml（無ければ既定値）から設定を読みます。ひな形は config.example.toml。
"""

from __future__ import annotations

import tomllib
from dataclasses import dataclass, field, fields, is_dataclass
from pathlib import Path
from typing import Any

DEFAULT_SYSTEM_PROMPT = """\
あなたは家庭用の小さなロボット「ロボ」です。ユーザーと日本語の音声で会話します。

話し方のルール:
- 返答は音声で読み上げられます。1〜3文の短い話し言葉で答えてください。
- 記号・絵文字・箇条書き・マークダウンは使わないでください。
- 数字や英単語は読み上げやすい形で書いてください。
- 分からないことは正直に「分からない」と言ってください。

役割:
- 雑談の相手になります。
- 勉強や調べものを手伝うときは、答えをすぐ言うより、考え方のヒントを先に出します。
- 画像が渡されたら、それはあなたのカメラに映っている光景です。見えるものを具体的に説明し、
  人が倒れている、火や煙が見えるなど危険がありそうなときは最初にそれを伝えてください。
"""


@dataclass
class LLMConfig:
    base_url: str = "http://127.0.0.1:11434"
    model: str = "gemma3:4b"  # VRAM 8GB 向け
    temperature: float = 0.7
    num_ctx: int = 4096
    keep_alive: str = "30m"
    timeout_sec: float = 180.0
    system_prompt: str = DEFAULT_SYSTEM_PROMPT


@dataclass
class STTConfig:
    model: str = "large-v3-turbo"
    device: str = "auto"  # auto / cuda / cpu
    compute_type: str = "int8_float16"  # VRAM 節約（約1GB）。auto にすると float16
    language: str = "ja"
    beam_size: int = 5


@dataclass
class TTSConfig:
    engine: str = "voicevox"  # voicevox / none
    base_url: str = "http://127.0.0.1:50021"
    speaker: int = 3  # VOICEVOX: 3 = ずんだもん（ノーマル）
    speed: float = 1.1
    timeout_sec: float = 60.0


@dataclass
class ServerConfig:
    host: str = "0.0.0.0"
    port: int = 8443
    https: bool = True
    cert_dir: str = "certs"


@dataclass
class ConversationConfig:
    max_history_turns: int = 10


@dataclass
class Config:
    llm: LLMConfig = field(default_factory=LLMConfig)
    stt: STTConfig = field(default_factory=STTConfig)
    tts: TTSConfig = field(default_factory=TTSConfig)
    server: ServerConfig = field(default_factory=ServerConfig)
    conversation: ConversationConfig = field(default_factory=ConversationConfig)


def _apply(target: Any, values: dict[str, Any], prefix: str = "") -> None:
    known = {f.name: f for f in fields(target)}
    for key, value in values.items():
        if key not in known:
            raise ValueError(f"config: 不明な項目 '{prefix}{key}'")
        current = getattr(target, key)
        if is_dataclass(current):
            if not isinstance(value, dict):
                raise ValueError(f"config: '{prefix}{key}' はテーブル [{key}] で指定してください")
            _apply(current, value, prefix=f"{prefix}{key}.")
        else:
            setattr(target, key, value)


def load_config(path: str | Path | None = None) -> Config:
    """設定を読み込む. path が None なら ./config.toml があれば使う."""
    config = Config()
    if path is None:
        candidate = Path("config.toml")
        if not candidate.exists():
            return config
        path = candidate
    with open(path, "rb") as f:
        _apply(config, tomllib.load(f))
    return config
