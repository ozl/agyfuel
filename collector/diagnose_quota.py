"""Read upstream quotas without exposing account identifiers or authentication data."""
import json
from antigravity_collector import LanguageServerDiscovery, QuotaFetcher


def main():
    fetcher = QuotaFetcher()
    process_id, csrf = LanguageServerDiscovery.find_process(fetcher)
    if not process_id:
        print(json.dumps({"status": "UPSTREAM_NOT_FOUND_OR_AMBIGUOUS"}))
        return 1
    for port in LanguageServerDiscovery.find_listening_ports(process_id):
        snapshot = fetcher.fetch_live_quota(port, csrf)
        if snapshot:
            allowed = ("source", "source_status", "observed_at_epoch_ms",
                       "active_model", "gemini", "claude_gpt")
            print(json.dumps({key: snapshot.get(key) for key in allowed}, indent=2))
            return 0
    print(json.dumps({"status": "UPSTREAM_QUOTA_UNAVAILABLE"}))
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
