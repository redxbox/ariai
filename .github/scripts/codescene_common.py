"""Shared types, errors, and artifact helpers for CodeScene exports."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
import json
from pathlib import Path
from typing import Any

Json = Any

class CodeSceneError(RuntimeError):
    """An expected, safely reportable CodeScene error."""


class ApiError(CodeSceneError):
    """A non-successful HTTP response from CodeScene."""

    def __init__(self, method: str, path: str, status: int, body: str) -> None:
        self.method = method
        self.path = path
        self.status = status
        self.body = body
        detail = f": {body}" if body else ""
        super().__init__(f"{method} {path} returned HTTP {status}{detail}")


@dataclass(frozen=True)
class TransportRequest:
    method: str
    url: str
    headers: dict[str, str]
    timeout: float


@dataclass(frozen=True)
class TransportResponse:
    status: int
    body: bytes
    headers: dict[str, str]


@dataclass(frozen=True)
class ApiResponse:
    status: int
    data: Json
    raw_body: bytes

def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat()


def write_json(path: Path, data: Json) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(data, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )


def analysis_id_of(analysis: Json) -> str | None:
    if not isinstance(analysis, dict) or analysis.get("id") is None:
        return None
    return str(analysis["id"])
