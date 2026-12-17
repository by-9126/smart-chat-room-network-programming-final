"""Small async adapters for OpenAI-compatible Chat Completions and Gemini Generate Content."""
from __future__ import annotations

import os
import math
from urllib.parse import quote

import httpx


class LlmError(Exception):
    def __init__(self, status_code: int, code: str, message: str):
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message


class LlmProvider:
    def __init__(self, provider: str, api_key: str, model: str, base_url: str | None = None,
                 timeout_seconds: float = 20.0, connect_timeout_seconds: float = 2.0,
                 transport: httpx.AsyncBaseTransport | None = None):
        self.provider = provider.strip().lower()
        self.api_key = api_key
        self.model = model
        self.base_url = (base_url or "").rstrip("/")
        self.client = httpx.AsyncClient(
            timeout=httpx.Timeout(timeout_seconds, connect=connect_timeout_seconds),
            transport=transport,
        )

    @classmethod
    def from_environment(cls) -> LlmProvider | None:
        provider = os.environ.get("LLM_PROVIDER", "").strip().lower()
        api_key = os.environ.get("LLM_API_KEY", "").strip()
        model = os.environ.get("LLM_MODEL", "").strip()
        if not (provider and api_key and model) or provider not in {"openai", "gemini"}:
            return None
        try:
            timeout_seconds = _seconds(os.environ.get("LLM_TIMEOUT_SECONDS", "20"), 20.0, 1.0)
            connect_timeout_seconds = _seconds(os.environ.get("LLM_CONNECT_TIMEOUT_SECONDS", "2"), 2.0, 0.5)
        except ValueError:
            return None
        return cls(
            provider=provider,
            api_key=api_key,
            model=model,
            base_url=os.environ.get("LLM_BASE_URL") or None,
            timeout_seconds=timeout_seconds,
            connect_timeout_seconds=connect_timeout_seconds,
        )

    async def complete(self, system_prompt: str, user_prompt: str, max_tokens: int = 512) -> str:
        if self.provider == "openai":
            url = (self.base_url or "https://api.openai.com/v1") + "/chat/completions"
            headers = {"Authorization": f"Bearer {self.api_key}"}
            body = {
                "model": self.model,
                "messages": [
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": user_prompt},
                ],
                "temperature": 0.2,
                "max_tokens": max_tokens,
            }
        elif self.provider == "gemini":
            url = (self.base_url or "https://generativelanguage.googleapis.com/v1beta")
            url += f"/models/{quote(self.model, safe='')}:generateContent"
            headers = {"x-goog-api-key": self.api_key}
            body = {
                "systemInstruction": {"parts": [{"text": system_prompt}]},
                "contents": [{"role": "user", "parts": [{"text": user_prompt}]}],
                "generationConfig": {"temperature": 0.2, "maxOutputTokens": max_tokens},
            }
        else:
            raise LlmError(503, "LLM_NOT_CONFIGURED", "LLM provider chưa được cấu hình.")

        try:
            response = await self.client.post(url, headers=headers, json=body)
        except httpx.TimeoutException as exc:
            raise LlmError(504, "AI_TIMEOUT", "Dịch vụ AI phản hồi quá thời gian.") from exc
        except httpx.RequestError as exc:
            raise LlmError(503, "AI_UNAVAILABLE", "Dịch vụ AI hiện không khả dụng.") from exc

        if response.status_code == 429:
            raise LlmError(429, "RATE_LIMITED", "Nhà cung cấp AI đang giới hạn yêu cầu.")
        if response.status_code < 200 or response.status_code >= 300:
            raise LlmError(503, "AI_UNAVAILABLE", "Nhà cung cấp AI không xử lý được yêu cầu.")
        try:
            data = response.json()
            if self.provider == "openai":
                text = data["choices"][0]["message"]["content"]
            else:
                parts = data["candidates"][0]["content"]["parts"]
                text = "".join(part["text"] for part in parts if isinstance(part.get("text"), str))
            if not isinstance(text, str) or not text.strip() or len(text) > 8192:
                raise ValueError("invalid generated text")
            return text.strip()
        except (KeyError, IndexError, TypeError, ValueError) as exc:
            raise LlmError(502, "AI_INVALID_RESPONSE", "Nhà cung cấp AI trả về kết quả không hợp lệ.") from exc

    async def close(self) -> None:
        await self.client.aclose()


def _seconds(raw_value: str, default: float, minimum: float) -> float:
    try:
        value = float(raw_value)
    except (TypeError, ValueError):
        raise ValueError("timeout setting must be numeric")
    if not math.isfinite(value):
        raise ValueError("timeout setting must be finite")
    return max(minimum, value)
