"""Optional Jev evaluation of curated synthetic routing fixtures only.

Never accepts phone text, screenshots, quota snapshots, or credential files.
Results are observations and cannot execute actions or replace collector facts.
"""
import json
import math
import os
import urllib.request

FIXTURES = {
    "reset": "When does my weekly quota reset?",
    "quota": "How much Claude quota remains?",
    "models": "Which models are available?",
    "sync": "Refresh the latest quota values.",
    "general": "Explain what a weekly quota means.",
}
CRITERIA = {
    "RESET_TIME": "Requests an actual reset or refill time.",
    "QUOTA_STATUS": "Requests current quota remaining or usage.",
    "MODELS": "Requests the model catalog.",
    "SYNC": "Requests a fresh collector sync.",
    "GENERAL": "General explanation without a current-value request.",
}


def evaluate_fixture(fixture_id, *, api_key=None, opener=None):
    """Evaluate only a closed-set fixture; never log authentication headers."""
    if fixture_id not in FIXTURES:
        raise ValueError("Unknown synthetic fixture")
    key = api_key if api_key is not None else os.environ.get("TYPESAFE_API_KEY")
    if not key:
        return {"status": "ACCESS_PENDING", "shadowOnly": True}
    payload = {"model": "jev-latest", "state": FIXTURES[fixture_id], "questions": {
        "intent": {"type": "choice", "instructions": "Select the requested intent; prioritize reset time over a provider name.", "criteria": CRITERIA}
    }}
    request = urllib.request.Request(
        "https://api.typesafe.ai/v1/systemone",
        data=json.dumps(payload).encode("utf-8"),
        headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"},
        method="POST",
    )
    transport = opener or urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect()).open
    try:
        with transport(request, timeout=8) as response:
            raw = response.read(32769)
        if len(raw) > 32768:
            raise ValueError("Response too large")
        data = json.loads(raw)
        answer = data["answers"]["intent"]
        probabilities = answer["probabilities"]
        confidence = answer["confidence"]
        if (answer["type"] != "choice" or answer["choice"] not in CRITERIA
                or set(probabilities) != set(CRITERIA)
                or isinstance(confidence, bool) or not isinstance(confidence, (int, float))
                or not math.isfinite(confidence) or not 0 <= confidence <= 1
                or any(isinstance(p, bool) or not isinstance(p, (int, float)) or not math.isfinite(p) or not 0 <= p <= 1 for p in probabilities.values())
                or abs(sum(probabilities.values()) - 1) > 0.001):
            raise ValueError("Invalid typed response")
        return {"status": "OBSERVED", "shadowOnly": True, "fixture": fixture_id,
                "choice": answer["choice"], "confidence": confidence}
    except Exception:
        # Errors may contain headers or network configuration; never retain them.
        return {"status": "UNAVAILABLE", "shadowOnly": True}


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


if __name__ == "__main__":
    print(json.dumps({name: evaluate_fixture(name) for name in FIXTURES}, indent=2))
