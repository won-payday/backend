#!/usr/bin/env python3
"""Generate the approved event header offline. No database connection or write."""
import argparse
import hashlib
import re
import uuid
from datetime import datetime, timezone
from pathlib import Path

NUMERIC = ("userRequests", "totalRequests", "userCalls", "totalCalls",
           "userTokens", "totalTokens", "userMicros", "totalMicros",
           "userConcurrent", "totalConcurrent", "reserveTokens", "reserveMicros", "maxPromptBytes")
KEYS = {"event", "enabled", "expiresAt", "provider", "model", "owners", "outputTokens", *NUMERIC}


def header(path):
    raw = Path(path).read_bytes()
    if len(raw) > 65536:
        raise ValueError("policy too large")
    props = {}
    for line in raw.decode("ascii").splitlines():
        if not line.strip() or line.lstrip().startswith(("#", "!")):
            continue
        match = re.fullmatch(r"([A-Za-z]+)=([^\\\r\n]*)", line)
        if not match or match[1] in props or match[1] not in KEYS:
            raise ValueError("use unique canonical key=value entries")
        props[match[1]] = match[2].strip()
    if set(props) != KEYS or props["enabled"] != "true":
        raise ValueError("complete enabled policy required")
    event = str(uuid.UUID(props["event"]))
    if props["event"] != event:
        raise ValueError("canonical UUID required")
    expiry = props["expiresAt"]
    if not re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z", expiry):
        raise ValueError("expiry must be UTC whole seconds")
    if datetime.fromisoformat(expiry.replace("Z", "+00:00")) <= datetime.now(timezone.utc):
        raise ValueError("expired policy")
    for key in (*NUMERIC, "outputTokens"):
        if not re.fullmatch(r"[1-9][0-9]*", props[key]) or int(props[key]) > 2**63 - 1:
            raise ValueError("invalid positive limit: " + key)
    if int(props["outputTokens"]) > 2**31 - 1 or int(props["reserveTokens"]) <= int(props["maxPromptBytes"]) + int(props["outputTokens"]):
        raise ValueError("invalid token reservation")
    if props["provider"] not in ("gemini", "openai") or not re.fullmatch(r"[A-Za-z0-9._-]+", props["model"]):
        raise ValueError("invalid provider/model")
    owners = []
    if props["owners"]:
        for owner in props["owners"].split(","):
            if not re.fullmatch(r"[1-9][0-9]*", owner.strip()) or int(owner) > 2**63 - 1:
                raise ValueError("invalid owner")
            owners.append(int(owner))
    if len(owners) != len(set(owners)):
        raise ValueError("duplicate owner")
    canonical = "\n".join(["PAYDAY-AI-POLICY-V1", event, "true", expiry, props["provider"],
                           props["model"], props["outputTokens"], str(sorted(owners)),
                           *(props[key] for key in NUMERIC)])
    digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
    return event, f"PAYDAY-AI-BUDGET-V1 {event} {digest}"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("policy")
    args = parser.parse_args()
    event, record = header(args.policy)
    print(f"event={event}")
    print(f"header={record}")


if __name__ == "__main__":
    main()
