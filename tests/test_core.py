import base64
import io

import httpx
import pytest
from fastapi.testclient import TestClient

from robot_ai.assistant import NOT_HEARD, Assistant
from robot_ai.config import LLMConfig, load_config
from robot_ai.llm import OllamaClient, clean_for_speech
from robot_ai.server import create_app


class FakeLLM:
    def __init__(self):
        self.calls = []

    def chat(self, messages):
        self.calls.append(messages)
        return f"返答{len(self.calls)}"


class FakeSTT:
    def __init__(self, text="こんにちは"):
        self.text = text

    def transcribe(self, audio):
        return self.text


class FakeTTS:
    def synthesize(self, text):
        return b"RIFFfake"


def make(stt_text="こんにちは", turns=10):
    llm = FakeLLM()
    return Assistant(llm, FakeSTT(stt_text), FakeTTS(), max_history_turns=turns), llm


def test_history_keeps_text_only_and_is_trimmed():
    a, llm = make(turns=2)
    a.respond("s", "見て", image=b"jpeg")
    assert llm.calls[0][-1]["images"] == [b"jpeg"]
    for i in range(3):
        a.respond("s", f"質問{i}")
    h = a.history("s")
    assert len(h) == 4
    assert all("images" not in m for m in h)
    assert h[-2]["content"] == "質問2"


def test_image_only_uses_default_prompt_and_sessions_are_separate():
    a, llm = make()
    r = a.respond("s1", "", image=b"jpeg")
    assert "カメラ" in r.user_text
    assert a.history("s2") == []


def test_unheard_audio_skips_llm():
    a, llm = make(stt_text="")
    r = a.respond_to_audio("s", b"...")
    assert r.reply_text == NOT_HEARD and not r.heard and llm.calls == []


def test_clean_for_speech():
    assert clean_for_speech("**太字**です\n- 項目\n\n# 見出し") == "太字です\n項目\n見出し"


def test_api_endpoints():
    a, llm = make()
    client = TestClient(create_app(a, {"llm": lambda: {"ok": True, "detail": "x"}}))
    assert client.get("/").status_code == 200
    assert client.get("/api/health").json()["ok"] is True

    r = client.post("/api/chat", data={"session_id": "s", "text": "やあ"},
                    files={"image": ("f.jpg", b"jpegbytes", "image/jpeg")})
    body = r.json()
    assert r.status_code == 200 and body["reply_text"] == "返答1"
    assert base64.b64decode(body["audio_wav_b64"]) == b"RIFFfake"
    assert llm.calls[0][-1]["images"] == [b"jpegbytes"]

    r = client.post("/api/voice", data={"session_id": "s"}, files={"audio": ("a.webm", b"audio", "audio/webm")})
    assert r.json()["user_text"] == "こんにちは"
    assert set(r.json()["timings_ms"]) == {"stt", "llm", "tts"}
    assert len(llm.calls[1]) == 3  # 前回の往復 + 今回

    client.post("/api/reset", data={"session_id": "s"})
    assert a.history("s") == []


def test_ollama_payload_encodes_images(monkeypatch):
    seen = {}

    def handler(request):
        import json
        seen.update(json.loads(request.content))
        return httpx.Response(200, json={"message": {"content": "**見えます**"}})

    client = OllamaClient(LLMConfig(model="m"))
    client._http = httpx.Client(base_url="http://x", transport=httpx.MockTransport(handler))
    out = client.chat([{"role": "user", "content": "何？", "images": [b"abc"]}])
    assert out == "見えます"
    assert seen["messages"][0]["role"] == "system"
    assert seen["messages"][1]["images"] == [base64.b64encode(b"abc").decode()]


def test_config_rejects_unknown_key(tmp_path):
    p = tmp_path / "c.toml"
    p.write_text('[llm]\nmodel = "x"\n', encoding="utf-8")
    assert load_config(p).llm.model == "x"
    p.write_text('[llm]\nmodl = "x"\n', encoding="utf-8")
    with pytest.raises(ValueError):
        load_config(p)


def test_certificate_generation(tmp_path):
    from robot_ai.certs import ensure_certificate
    cert, key = ensure_certificate(tmp_path)
    assert cert.read_bytes().startswith(b"-----BEGIN CERTIFICATE")
    assert ensure_certificate(tmp_path) == (cert, key)
