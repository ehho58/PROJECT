"""PC で動かす会話サーバー. スマホのブラウザから音声・カメラ画像を送って会話する.

起動:  python -m robot_ai.server
"""

from __future__ import annotations

import argparse
import base64
import io
import logging
from pathlib import Path
from typing import Optional

from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.responses import FileResponse

from .assistant import Assistant, Reply
from .llm import LLMError

log = logging.getLogger(__name__)
WEB_DIR = Path(__file__).parent / "web"
MAX_UPLOAD_BYTES = 15 * 1024 * 1024


def _read_upload(upload: Optional[UploadFile]) -> Optional[bytes]:
    if upload is None:
        return None
    data = upload.file.read(MAX_UPLOAD_BYTES + 1)
    if len(data) > MAX_UPLOAD_BYTES:
        raise HTTPException(413, "ファイルが大きすぎます")
    return data or None


def _to_json(reply: Reply) -> dict:
    return {
        "user_text": reply.user_text,
        "reply_text": reply.reply_text,
        "heard": reply.heard,
        "timings_ms": reply.timings_ms,
        "audio_wav_b64": base64.b64encode(reply.audio_wav).decode("ascii") if reply.audio_wav else None,
    }


def create_app(assistant: Assistant, health_checks: Optional[dict] = None) -> FastAPI:
    app = FastAPI(title="Robot AI")
    health_checks = health_checks or {}

    @app.get("/")
    def index():
        return FileResponse(WEB_DIR / "index.html")

    @app.get("/api/health")
    def health():
        results = {name: check() for name, check in health_checks.items()}
        return {"ok": all(r["ok"] for r in results.values()), "components": results}

    # 同期関数にしておくと FastAPI がスレッドプールで実行する（推論中も他の要求を受け付ける）
    @app.post("/api/chat")
    def chat(
        session_id: str = Form(...),
        text: str = Form(""),
        image: Optional[UploadFile] = File(None),
    ):
        try:
            return _to_json(assistant.respond(session_id, text, _read_upload(image)))
        except LLMError as e:
            raise HTTPException(503, str(e)) from e

    @app.post("/api/voice")
    def voice(
        session_id: str = Form(...),
        audio: UploadFile = File(...),
        image: Optional[UploadFile] = File(None),
    ):
        audio_bytes = _read_upload(audio)
        if not audio_bytes:
            raise HTTPException(400, "音声が空です")
        try:
            return _to_json(assistant.respond_to_audio(session_id, io.BytesIO(audio_bytes), _read_upload(image)))
        except LLMError as e:
            raise HTTPException(503, str(e)) from e

    @app.post("/api/reset")
    def reset(session_id: str = Form(...)):
        assistant.reset(session_id)
        return {"ok": True}

    return app


def main() -> None:
    import uvicorn

    from .certs import ensure_certificate, lan_ip_addresses
    from .config import load_config
    from .llm import OllamaClient
    from .stt import SpeechToText
    from .tts import TextToSpeech

    parser = argparse.ArgumentParser(description="ロボットAI 会話サーバー")
    parser.add_argument("--config", help="設定ファイル（既定: ./config.toml があれば使用）")
    parser.add_argument("--host")
    parser.add_argument("--port", type=int)
    parser.add_argument("--no-https", action="store_true", help="HTTP で起動（PC のブラウザだけで試す場合）")
    parser.add_argument("--no-warmup", action="store_true", help="起動時に Whisper を読み込まない")
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    cfg = load_config(args.config)
    host = args.host or cfg.server.host
    port = args.port or cfg.server.port
    use_https = cfg.server.https and not args.no_https

    llm, stt, tts = OllamaClient(cfg.llm), SpeechToText(cfg.stt), TextToSpeech(cfg.tts)
    assistant = Assistant(llm, stt, tts, cfg.conversation.max_history_turns)
    app = create_app(assistant, {"llm": llm.health, "stt": stt.health, "tts": tts.health})

    for name, check in {"LLM": llm.health, "TTS": tts.health}.items():
        r = check()
        (log.info if r["ok"] else log.warning)("%s: %s", name, r["detail"])
    if not args.no_warmup:
        stt.warmup()

    ssl = {}
    if use_https:
        cert, key = ensure_certificate(cfg.server.cert_dir)
        ssl = {"ssl_certfile": str(cert), "ssl_keyfile": str(key)}
    scheme = "https" if use_https else "http"
    print("\n=== スマホのブラウザで次の URL を開いてください（同じ Wi-Fi に接続） ===")
    for ip in lan_ip_addresses() or ["<PCのIPアドレス>"]:
        print(f"    {scheme}://{ip}:{port}/")
    print(f"    （PC 自身からは {scheme}://localhost:{port}/ ）\n")

    uvicorn.run(app, host=host, port=port, log_level="info", **ssl)


if __name__ == "__main__":
    main()
