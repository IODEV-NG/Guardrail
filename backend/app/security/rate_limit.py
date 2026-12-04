"""Authentication rate limiting backed by Redis.

Sliding window over a sorted set, evaluated by a Lua script so the count and the
append are atomic: a pipeline would let two concurrent requests both observe a
count below the limit.

Failure policy (approved in `docs/phase-1-plan.md` §6, documented in
`docs/security.md` §2): if Redis is unreachable the limiter **fails open** and the
degradation is logged. A Redis outage must not lock every user out of login; the
trade-off is that login throttling is absent for the outage's duration.
"""

from __future__ import annotations

import time
import uuid
from typing import Protocol

import redis.asyncio as redis_async
from redis.asyncio import Redis

from app.config import Settings

_SLIDING_WINDOW = """
local key = KEYS[1]
local now = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local limit = tonumber(ARGV[3])
local member = ARGV[4]
redis.call('ZREMRANGEBYSCORE', key, 0, now - window)
local count = redis.call('ZCARD', key)
if count >= limit then
  return {0, count}
end
redis.call('ZADD', key, now, member)
redis.call('PEXPIRE', key, window)
return {1, count + 1}
"""


class RateLimiter(Protocol):
    """Returns True when the request is allowed."""

    async def hit(self, key: str, *, limit: int, window_seconds: int) -> bool: ...


class RedisRateLimiter:
    def __init__(self, client: Redis, *, prefix: str = "guardrail:rl") -> None:
        self._client = client
        self._prefix = prefix

    async def hit(self, key: str, *, limit: int, window_seconds: int) -> bool:
        now_ms = int(time.time() * 1000)
        member = f"{now_ms}-{uuid.uuid4().hex}"
        result = await self._client.execute_command(
            "EVAL",
            _SLIDING_WINDOW,
            1,
            f"{self._prefix}:{key}",
            str(now_ms),
            str(window_seconds * 1000),
            str(limit),
            member,
        )
        allowed, _count = int(result[0]), int(result[1])
        return bool(allowed)

    async def aclose(self) -> None:
        await self._client.aclose()


class NoopRateLimiter:
    """Used only when rate limiting is explicitly disabled in configuration."""

    async def hit(self, key: str, *, limit: int, window_seconds: int) -> bool:
        return True

    async def aclose(self) -> None:
        return None


def build_rate_limiter(settings: Settings) -> RateLimiter:
    if not settings.rate_limit_enabled:
        return NoopRateLimiter()
    client = redis_async.from_url(
        settings.redis_url,
        socket_connect_timeout=0.5,
        socket_timeout=0.5,
        decode_responses=False,
    )
    return RedisRateLimiter(client)
