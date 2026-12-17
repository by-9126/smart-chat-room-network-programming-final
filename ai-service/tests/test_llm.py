import httpx
import pytest
from fastapi.testclient import TestClient

import app as moderation_app
from llm import LlmError, LlmProvider


class FakeProvider:
    def __init__(self):
        self.calls = []

    async def complete(self, system_prompt, user_prompt, max_tokens=512):
        self.calls.append((system_prompt, user_prompt, max_tokens))
        return "generated answer"

    async def close(self):
        pass


class FailingProvider:
    def __init__(self, status_code, code):
        self.status_code = status_code
        self.code = code

    async def complete(self, system_prompt, user_prompt, max_tokens=512):
        raise LlmError(self.status_code, self.code, "safe public error")

    async def close(self):
        pass


def setup_llm_app(monkeypatch, provider):
    monkeypatch.setattr(moderation_app, "load_model", lambda _: {
        "pipeline": object(), "threshold": 0.5, "model_version": "test"
    })
    monkeypatch.setattr(moderation_app.LlmProvider, "from_environment", staticmethod(lambda: provider))
    return TestClient(moderation_app.app)


def test_bot_translate_summary_api_and_input_limits(monkeypatch):
    provider = FakeProvider()
    with setup_llm_app(monkeypatch, provider) as client:
        assert client.get("/health").json()["llmConfigured"] is True
        bot = client.post("/api/bot", json={"question": "hello"})
        assert bot.status_code == 200 and bot.json() == {"text": "generated answer"}
        translated = client.post("/api/translate", json={"text": "hello", "target_language": "vi"})
        assert translated.status_code == 200 and translated.json()["text"] == "generated answer"
        summary = client.post("/api/summary", json={"messages": [
            {"sender": "alice", "content": "xin chao"}, {"sender": "bob", "content": "hello"}
        ]})
        assert summary.status_code == 200 and summary.json()["text"] == "generated answer"
        assert "không đáng tin" in provider.calls[0][0].lower()
        assert client.post("/api/translate", json={"text": "hello", "target_language": "fr"}).status_code == 422
        assert client.post("/api/summary", json={"messages": []}).status_code == 422
        assert client.post("/api/summary", json={"messages": [{"sender": "a", "content": "x"}] * 31}).status_code == 422
        too_large = [{"sender": "a", "content": "x" * 4096}] * 4
        assert client.post("/api/summary", json={"messages": too_large}).status_code == 422


def test_llm_timeout_and_rate_limit_are_returned_with_safe_codes(monkeypatch):
    with setup_llm_app(monkeypatch, FailingProvider(504, "AI_TIMEOUT")) as client:
        timed_out = client.post("/api/bot", json={"question": "slow"})
        assert timed_out.status_code == 504
        assert timed_out.json()["detail"] == {"code": "AI_TIMEOUT", "message": "safe public error"}
    with setup_llm_app(monkeypatch, FailingProvider(429, "RATE_LIMITED")) as client:
        limited = client.post("/api/translate", json={"text": "hello", "target_language": "en"})
        assert limited.status_code == 429
        assert limited.json()["detail"]["code"] == "RATE_LIMITED"


def test_missing_llm_key_returns_clear_503(monkeypatch):
    with setup_llm_app(monkeypatch, None) as client:
        response = client.post("/api/bot", json={"question": "hi"})
        assert response.status_code == 503
        assert response.json()["detail"]["code"] == "LLM_NOT_CONFIGURED"
        assert client.get("/health").json()["llmConfigured"] is False


@pytest.mark.parametrize("provider,base_url,expected_path", [
    ("openai", "https://test.invalid/v1", "/v1/chat/completions"),
    ("gemini", "https://test.invalid/v1beta", "/v1beta/models/test-model:generateContent"),
])
@pytest.mark.anyio
async def test_provider_formats_and_keeps_secret_in_header(provider, base_url, expected_path):
    captured = {}

    async def handler(request):
        captured["path"] = request.url.path
        captured["headers"] = request.headers
        captured["body"] = request.read()
        if provider == "openai":
            return httpx.Response(200, json={"choices": [{"message": {"content": "answer"}}]})
        return httpx.Response(200, json={"candidates": [{"content": {"parts": [{"text": "answer"}]}}]})

    client_transport = httpx.MockTransport(handler)
    provider_client = LlmProvider(provider, "do-not-log-me", "test-model", base_url,
                                  transport=client_transport)
    try:
        assert await provider_client.complete("system", "question") == "answer"
        assert captured["path"] == expected_path
        key_header = "authorization" if provider == "openai" else "x-goog-api-key"
        assert captured["headers"][key_header]
        assert b"do-not-log-me" not in captured["body"]
    finally:
        await provider_client.close()


@pytest.mark.anyio
async def test_provider_maps_timeout_and_rate_limit_without_leaking_upstream_body():
    async def timeout_handler(request):
        raise httpx.ReadTimeout("timed out")

    provider = LlmProvider("openai", "key", "model", "https://test.invalid/v1",
                           transport=httpx.MockTransport(timeout_handler))
    with pytest.raises(LlmError) as timed_out:
        await provider.complete("system", "text")
    assert timed_out.value.status_code == 504
    await provider.close()


@pytest.mark.anyio
async def test_provider_rejects_invalid_generated_schema():
    async def invalid_handler(request):
        return httpx.Response(200, json={"choices": []})

    provider = LlmProvider("openai", "key", "model", "https://test.invalid/v1",
                           transport=httpx.MockTransport(invalid_handler))
    with pytest.raises(LlmError) as invalid:
        await provider.complete("system", "text")
    assert invalid.value.status_code == 502
    await provider.close()

    async def limited_handler(request):
        return httpx.Response(429, text="secret provider details")

    provider = LlmProvider("openai", "key", "model", "https://test.invalid/v1",
                           transport=httpx.MockTransport(limited_handler))
    with pytest.raises(LlmError) as limited:
        await provider.complete("system", "text")
    assert limited.value.status_code == 429
    assert "secret provider details" not in limited.value.message
    await provider.close()
