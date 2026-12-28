"""Capture forward-only Antigravity CLI usage snapshots from its statusline hook.

Only documented cumulative token counters and a validated model label are retained.
Conversation IDs are hashed; all paths, titles, email, prompts, and other fields are ignored.
"""

from __future__ import annotations

import hashlib
import json
import math
import os
import re
import sqlite3
import sys
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

MAX_STDIN_BYTES = 64 * 1024
MODEL_RE = re.compile(r"^[A-Za-z0-9 ._()/-]{1,80}$")


def _counter(value: Any) -> int | None:
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        return None
    return value


def _percentage(value: Any) -> float | None:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    try:
        result = float(value)
    except OverflowError:
        return None
    return result if math.isfinite(result) and 0.0 <= result <= 100.0 else None


def _cost(value: Any) -> float | None:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    try:
        amount = float(value)
    except OverflowError:
        return None
    if not math.isfinite(amount) or amount < 0:
        return None
    return amount


def normalize_statusline_payload(payload: dict[str, Any], observed_at_epoch_ms: int) -> dict[str, Any] | None:
    """Return an allowlisted snapshot or None; never return raw statusline input."""
    if observed_at_epoch_ms <= 0:
        return None
    session_id = payload.get("session_id") or payload.get("conversation_id")
    if not isinstance(session_id, str) or not session_id or len(session_id) > 256:
        return None
    product = payload.get("product")
    if product != "antigravity":
        return None
    context = payload.get("context_window")
    if not isinstance(context, dict):
        return None
    input_total = _counter(context.get("total_input_tokens"))
    output_total = _counter(context.get("total_output_tokens"))
    if input_total is None or output_total is None:
        return None
    model_obj = payload.get("model")
    model_name = model_obj.get("id") if isinstance(model_obj, dict) else None
    if not isinstance(model_name, str) or not MODEL_RE.fullmatch(model_name):
        model_name = "Unknown model"
    capacity = _counter(context.get("context_window_size"))
    used_percentage = _percentage(context.get("used_percentage"))
    context_snapshot = None
    if capacity is not None and capacity > 0 and used_percentage is not None:
        context_snapshot = {
            "scope": "CLI session",
            "model": model_name,
            "observed_at_epoch_ms": observed_at_epoch_ms,
            "capacity_tokens": capacity,
            "used_percentage": used_percentage,
        }
    cost_obj = payload.get("cost")
    estimated_cost_total = _cost(cost_obj.get("total_usd")) if isinstance(cost_obj, dict) else None
    return {
        "session_key": hashlib.sha256(session_id.encode("utf-8")).hexdigest(),
        "source": "cli",
        "model": model_name,
        "observed_at_epoch_ms": observed_at_epoch_ms,
        "total_input_tokens": input_total,
        "total_output_tokens": output_total,
        "estimated_cost_total_usd": estimated_cost_total,
        "context_window": context_snapshot,
    }


def _open_db(path: Path) -> sqlite3.Connection:
    path.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(path, timeout=0.5)
    # DELETE journaling keeps the data store single-file for simple read-only collector access.
    db.execute("PRAGMA journal_mode=DELETE")
    db.execute("PRAGMA synchronous=NORMAL")
    db.executescript(
        """
        CREATE TABLE IF NOT EXISTS session_snapshots (
            session_key TEXT PRIMARY KEY,
            input_total INTEGER NOT NULL,
            output_total INTEGER NOT NULL,
            estimated_cost_total_usd REAL,
            last_seen_epoch_ms INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS usage_events (
            observed_at_epoch_ms INTEGER NOT NULL,
            source TEXT NOT NULL CHECK(source = 'cli'),
            model TEXT NOT NULL,
            input_delta INTEGER NOT NULL CHECK(input_delta >= 0),
            output_delta INTEGER NOT NULL CHECK(output_delta >= 0),
            est_cost_usd REAL CHECK(est_cost_usd IS NULL OR est_cost_usd >= 0)
        );
        CREATE INDEX IF NOT EXISTS usage_events_time_idx
            ON usage_events(observed_at_epoch_ms);
        CREATE TABLE IF NOT EXISTS context_window_samples (
            session_key TEXT NOT NULL,
            observed_at_epoch_ms INTEGER NOT NULL,
            model TEXT NOT NULL,
            capacity_tokens INTEGER NOT NULL CHECK(capacity_tokens > 0),
            used_percentage REAL NOT NULL CHECK(used_percentage >= 0 AND used_percentage <= 100)
        );
        CREATE INDEX IF NOT EXISTS context_window_samples_time_idx
            ON context_window_samples(observed_at_epoch_ms);
        """
    )
    # Add nullable columns to ledgers created by earlier versions. Existing records
    # remain unknown-cost; they are never assigned a fabricated zero estimate.
    snapshot_columns = {row[1] for row in db.execute("PRAGMA table_info(session_snapshots)")}
    if "estimated_cost_total_usd" not in snapshot_columns:
        db.execute("ALTER TABLE session_snapshots ADD COLUMN estimated_cost_total_usd REAL")
    event_columns = {row[1] for row in db.execute("PRAGMA table_info(usage_events)")}
    if "est_cost_usd" not in event_columns:
        db.execute("ALTER TABLE usage_events ADD COLUMN est_cost_usd REAL")
    return db


def record_statusline_snapshot(path: Path, snapshot: dict[str, Any]) -> bool:
    """Save changed cumulative counters as deltas. First sample only establishes baseline."""
    db = _open_db(path)
    try:
        with db:
            retention_cutoff = snapshot["observed_at_epoch_ms"] - 140 * 24 * 60 * 60 * 1000
            db.execute("DELETE FROM usage_events WHERE observed_at_epoch_ms < ?", (retention_cutoff,))
            db.execute("DELETE FROM session_snapshots WHERE last_seen_epoch_ms < ?", (retention_cutoff,))
            db.execute("DELETE FROM context_window_samples WHERE observed_at_epoch_ms < ?", (retention_cutoff,))
            context = snapshot.get("context_window")
            if isinstance(context, dict):
                exists = db.execute(
                    "SELECT 1 FROM context_window_samples WHERE session_key = ? AND observed_at_epoch_ms = ? LIMIT 1",
                    (snapshot["session_key"], context["observed_at_epoch_ms"]),
                ).fetchone()
                if not exists:
                    db.execute(
                        "INSERT INTO context_window_samples(session_key, observed_at_epoch_ms, model, capacity_tokens, used_percentage) "
                        "VALUES (?, ?, ?, ?, ?)",
                        (snapshot["session_key"], context["observed_at_epoch_ms"], context["model"],
                         context["capacity_tokens"], context["used_percentage"]),
                    )
            row = db.execute(
                "SELECT input_total, output_total, estimated_cost_total_usd FROM session_snapshots WHERE session_key = ?",
                (snapshot["session_key"],),
            ).fetchone()
            current = (snapshot["total_input_tokens"], snapshot["total_output_tokens"])
            current_cost = snapshot.get("estimated_cost_total_usd")
            if row is None:
                db.execute(
                    "INSERT INTO session_snapshots(session_key, input_total, output_total, estimated_cost_total_usd, last_seen_epoch_ms) VALUES (?, ?, ?, ?, ?)",
                    (snapshot["session_key"], *current, current_cost, snapshot["observed_at_epoch_ms"]),
                )
                return False
            prev_input, prev_output, prev_cost = row
            if current[0] < prev_input or current[1] < prev_output:
                # Counter reset/compaction: rebase without guessing a delta.
                db.execute(
                    "UPDATE session_snapshots SET input_total = ?, output_total = ?, estimated_cost_total_usd = ?, last_seen_epoch_ms = ? WHERE session_key = ?",
                    (*current, current_cost, snapshot["observed_at_epoch_ms"], snapshot["session_key"]),
                )
                return False
            input_delta, output_delta = current[0] - prev_input, current[1] - prev_output
            cost_delta = None
            next_cost = prev_cost
            if current_cost is not None:
                if prev_cost is not None and current_cost >= prev_cost:
                    cost_delta = current_cost - prev_cost
                # First cost reading or a reset establishes a baseline only.
                next_cost = current_cost
            db.execute(
                "UPDATE session_snapshots SET input_total = ?, output_total = ?, estimated_cost_total_usd = ?, last_seen_epoch_ms = ? WHERE session_key = ?",
                (*current, next_cost, snapshot["observed_at_epoch_ms"], snapshot["session_key"]),
            )
            if input_delta == 0 and output_delta == 0 and (cost_delta is None or cost_delta == 0):
                return False
            db.execute(
                "INSERT INTO usage_events(observed_at_epoch_ms, source, model, input_delta, output_delta, est_cost_usd) "
                "VALUES (?, 'cli', ?, ?, ?, ?)",
                (snapshot["observed_at_epoch_ms"], snapshot["model"], input_delta, output_delta, cost_delta),
            )
            return True
    finally:
        db.close()


def default_ledger_path() -> Path:
    base = os.environ.get("LOCALAPPDATA")
    if base:
        return Path(base) / "AntigravityLimits" / "token_history.sqlite3"
    return Path.home() / ".local" / "share" / "AntigravityLimits" / "token_history.sqlite3"


def get_token_history_snapshot(path: Path, now_epoch_ms: int | None = None) -> dict[str, Any]:
    """Return a CLI-only, UTC summary; missing history is unavailable, never measured zero."""
    now_ms = now_epoch_ms or int(time.time() * 1000)
    today = datetime.fromtimestamp(now_ms / 1000, tz=timezone.utc).date()
    first_day = today - timedelta(days=139)
    events: list[tuple[int, str, int, int, float | None]] = []
    context_samples: list[tuple[int, str, int, float]] = []
    if path.is_file():
        try:
            db = sqlite3.connect(f"{path.resolve().as_uri()}?mode=ro", uri=True, timeout=0.5)
            try:
                event_columns = {row[1] for row in db.execute("PRAGMA table_info(usage_events)")}
                cost_column = "est_cost_usd" if "est_cost_usd" in event_columns else "NULL"
                events = db.execute(
                    f"SELECT observed_at_epoch_ms, model, input_delta, output_delta, {cost_column} "
                    "FROM usage_events WHERE observed_at_epoch_ms >= ? AND observed_at_epoch_ms <= ? "
                    "ORDER BY observed_at_epoch_ms",
                    (int(datetime.combine(first_day, datetime.min.time(), timezone.utc).timestamp() * 1000), now_ms),
                ).fetchall()
                if "context_window_samples" in {
                    row[0] for row in db.execute("SELECT name FROM sqlite_master WHERE type='table'")
                }:
                    latest = db.execute(
                        "SELECT session_key FROM context_window_samples WHERE observed_at_epoch_ms <= ? "
                        "ORDER BY observed_at_epoch_ms DESC LIMIT 1", (now_ms,),
                    ).fetchone()
                    if latest:
                        context_samples = db.execute(
                            "SELECT observed_at_epoch_ms, model, capacity_tokens, used_percentage "
                            "FROM context_window_samples WHERE session_key = ? AND observed_at_epoch_ms <= ? "
                            "ORDER BY observed_at_epoch_ms DESC LIMIT 48",
                            (latest[0], now_ms),
                        ).fetchall()
            finally:
                db.close()
        except sqlite3.Error:
            events = []

    days: dict[str, int] = {}
    input_by_day: dict[str, int] = {}
    output_by_day: dict[str, int] = {}
    costs_by_day: dict[str, float] = {}
    cost_events_by_day: dict[str, int] = {}
    usage_events_by_day: dict[str, int] = {}
    total_cost_events = 0
    known_cost_events = 0
    models_by_day: dict[str, dict[str, int]] = {}
    total_cost = 0.0
    cli_total = 0
    for timestamp_ms, model, input_delta, output_delta, cost_delta in events:
        day = datetime.fromtimestamp(timestamp_ms / 1000, tz=timezone.utc).date().isoformat()
        count = max(0, int(input_delta)) + max(0, int(output_delta))
        days[day] = days.get(day, 0) + count
        input_by_day[day] = input_by_day.get(day, 0) + max(0, int(input_delta))
        output_by_day[day] = output_by_day.get(day, 0) + max(0, int(output_delta))
        usage_events_by_day[day] = usage_events_by_day.get(day, 0) + 1
        total_cost_events += 1
        cost_events_by_day[day] = cost_events_by_day.get(day, 0)
        if cost_delta is not None:
            costs_by_day[day] = costs_by_day.get(day, 0.0) + float(cost_delta)
            cost_events_by_day[day] += 1
            total_cost += float(cost_delta)
            known_cost_events += 1
        cli_total += count
        model_totals = models_by_day.setdefault(day, {})
        model_totals[model] = model_totals.get(model, 0) + count

    available = bool(events)
    last_7_start = (today - timedelta(days=6)).isoformat()
    today_str = today.isoformat()
    context_window = None
    if context_samples:
        ordered_context = list(reversed(context_samples))
        latest_context = ordered_context[-1]
        context_window = {
            "available": True,
            "scope": "CLI session",
            "observed_at_epoch_ms": latest_context[0],
            "model": latest_context[1],
            "capacity_tokens": latest_context[2],
            "used_percentage": latest_context[3],
            "history": [
                {"observed_at_epoch_ms": row[0], "used_percentage": row[3]}
                for row in ordered_context
            ],
        }
    return {
        "schema_version": 1,
        "available": available,
        "scope": "CLI sessions only",
        "source": "antigravity_cli_statusline",
        "observed_at_epoch_ms": now_ms,
        "today_tokens": days.get(today_str) if available else None,
        "last_7d_tokens": sum(v for d, v in days.items() if last_7_start <= d <= today_str) if available else None,
        "total_tokens": cli_total if available else None,
        "ide_tokens": None,
        "cli_tokens": cli_total if available else None,
        "cache_tokens": None,
        "thinking_tokens": None,
        # These sums include only usage events with a reported cost delta. Coverage
        # counts make partial sums explicit instead of presenting them as complete.
        "est_api_cost_usd": total_cost if available and known_cost_events else None,
        "est_api_cost_known_events": known_cost_events if available else None,
        "est_api_cost_event_count": total_cost_events if available else None,
        "est_api_cost_complete": (known_cost_events == total_cost_events) if available else None,
        "today_est_cost_usd": costs_by_day.get(today_str) if cost_events_by_day.get(today_str, 0) else None,
        "today_est_cost_known_events": cost_events_by_day.get(today_str, 0) if today_str in cost_events_by_day else None,
        "today_est_cost_event_count": usage_events_by_day.get(today_str) if available else None,
        "today_est_cost_complete": (
            cost_events_by_day.get(today_str, 0) == usage_events_by_day[today_str]
            if today_str in usage_events_by_day else None
        ),
        "last_7d_est_cost_usd": sum(
            value for day, value in costs_by_day.items() if last_7_start <= day <= today_str
        ) if any(last_7_start <= day <= today_str for day in cost_events_by_day) else None,
        "last_7d_est_cost_known_events": sum(
            count for day, count in cost_events_by_day.items() if last_7_start <= day <= today_str
        ) if any(last_7_start <= day <= today_str for day in usage_events_by_day) else None,
        "last_7d_est_cost_event_count": sum(
            count for day, count in usage_events_by_day.items() if last_7_start <= day <= today_str
        ) if any(last_7_start <= day <= today_str for day in usage_events_by_day) else None,
        "last_7d_est_cost_complete": (
            sum(count for day, count in cost_events_by_day.items() if last_7_start <= day <= today_str)
            == sum(count for day, count in usage_events_by_day.items() if last_7_start <= day <= today_str)
            if any(last_7_start <= day <= today_str for day in usage_events_by_day) else None
        ),
        "daily_activity": [{"date": d, "tokens": days[d]} for d in sorted(days)],
        "daily_breakdown": {
            d: {
                "input_tokens": input_by_day[d],
                "output_tokens": output_by_day[d],
                "est_cost_usd": costs_by_day.get(d),
                "est_cost_events": cost_events_by_day.get(d, 0),
                "usage_events": usage_events_by_day[d],
            }
            for d in days
        },
        "daily_model_breakdown": {
            d: [{"model": model, "tokens": count} for model, count in sorted(models.items(), key=lambda item: (-item[1], item[0]))[:12]]
            for d, models in models_by_day.items()
        },
        "context_window": context_window,
    }


def main() -> int:
    try:
        raw = sys.stdin.buffer.read(MAX_STDIN_BYTES + 1)
        if len(raw) > MAX_STDIN_BYTES:
            return 0
        payload = json.loads(raw)
        if not isinstance(payload, dict):
            return 0
        snapshot = normalize_statusline_payload(payload, int(time.time() * 1000))
        if snapshot is not None:
            record_statusline_snapshot(default_ledger_path(), snapshot)
    except (OSError, ValueError, TypeError, sqlite3.Error):
        # Statusline capture is best effort and must not emit sensitive diagnostics.
        pass
    # The command is opt-in. Keep status output concise and never echo payload strings.
    sys.stdout.write("AGY usage capture active")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
