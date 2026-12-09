"""音声認識（faster-whisper, ローカル）."""

from __future__ import annotations

import logging
import os
import sys
import threading
from pathlib import Path
from typing import Any, BinaryIO, Union

from .config import STTConfig

log = logging.getLogger(__name__)

AudioInput = Union[str, BinaryIO, Any]  # ファイルパス / ファイルオブジェクト / float32 ndarray(16kHz)


def _add_windows_cuda_dll_dirs() -> None:
    """Windows: pip で入れた nvidia-cublas-cu12 / nvidia-cudnn-cu12 の DLL を見つけられるようにする."""
    if sys.platform != "win32":
        return
    import site

    for base in site.getsitepackages():
        for bin_dir in Path(base, "nvidia").glob("*/bin"):
            os.add_dll_directory(str(bin_dir))
            os.environ["PATH"] = str(bin_dir) + os.pathsep + os.environ.get("PATH", "")


class SpeechToText:
    def __init__(self, config: STTConfig):
        self.config = config
        self._model = None
        self._device = None
        self._lock = threading.Lock()

    def _load(self, device: str) -> None:
        _add_windows_cuda_dll_dirs()
        from faster_whisper import WhisperModel

        compute_type = self.config.compute_type
        if device == "cpu" and (compute_type == "auto" or "float16" in compute_type):
            compute_type = "int8"
        log.info("Whisper モデル %s を %s で読み込み中...", self.config.model, device)
        self._model = WhisperModel(self.config.model, device=device, compute_type=compute_type)
        self._device = device

    def _ensure_loaded(self) -> None:
        if self._model is not None:
            return
        device = self.config.device
        if device == "auto":
            try:
                self._load("cuda")
                return
            except Exception as e:  # CUDA / cuDNN が無いなど
                log.warning("GPU で読み込めませんでした（%s）。CPU に切り替えます。", e)
                device = "cpu"
        self._load(device)

    def _run(self, audio: AudioInput) -> str:
        segments, _info = self._model.transcribe(
            audio,
            language=self.config.language,
            beam_size=self.config.beam_size,
            vad_filter=True,
        )
        return "".join(s.text for s in segments).strip()

    def transcribe(self, audio: AudioInput) -> str:
        with self._lock:
            self._ensure_loaded()
            try:
                return self._run(audio)
            except RuntimeError as e:
                # cuBLAS / cuDNN の DLL 不足は推論時に初めて出ることがある
                if self._device != "cuda" or self.config.device != "auto":
                    raise
                log.warning("GPU での認識に失敗しました（%s）。CPU に切り替えます。", e)
                self._load("cpu")
                if hasattr(audio, "seek"):
                    audio.seek(0)
                return self._run(audio)

    def health(self) -> dict[str, Any]:
        if self._model is None:
            return {"ok": True, "detail": f"{self.config.model}（未ロード: 最初の発話時に読み込みます）"}
        return {"ok": True, "detail": f"{self.config.model} on {self._device}"}

    def warmup(self) -> None:
        with self._lock:
            self._ensure_loaded()
