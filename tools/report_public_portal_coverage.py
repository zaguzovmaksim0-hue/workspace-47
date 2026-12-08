#!/usr/bin/env python3
"""Report the canonical public-portal implementation counts for this checkout."""

from __future__ import annotations

import argparse
from collections import Counter
import json
from pathlib import Path
import re
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CATALOG = ROOT / "app" / "src" / "main" / "res" / "raw" / "public_portal_catalog_v1.json"
IMPLEMENTED_STATUSES = {"VERIFIED_E2E", "IMPLEMENTED_NOT_E2E"}
INVENTORY_STATES = IMPLEMENTED_STATUSES | {
    "VERIFIED_CONTRACT", "REQUIRES_AUTHENTICATED_RESEARCH", "BROWSE_ONLY",
    "UNSUPPORTED_PROTOCOL", "INACCESSIBLE", "DEPRECATED",
}
CATALOG_STATES = {"DISCOVERED", "CATALOGED", "IMPLEMENTED", "SMOKE_VERIFIED", "E2E_PENDING",
                  "E2E_VERIFIED", "BLOCKED", "DEPRECATED"}
DISCOVERY_STATES = {"DISCOVERED", "REVIEWED", "RECHECK_REQUIRED"}
REGIONS = frozenset(("ES ES-AN ES-AR ES-AS ES-CB ES-CL ES-CM ES-CN ES-CT ES-EX ES-GA "
                     "ES-IB ES-MC ES-MD ES-NC ES-PV ES-RI ES-VC ES-CE ES-ML").split())
PORTAL_ID = re.compile(r"[a-z0-9][a-z0-9-]{0,95}")
INVENTORY_ID = re.compile(r"ES-PUB-[0-9]{4}")
MAX_CATALOG_BYTES = 8 * 1024 * 1024


def _unique_keys(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate public portal catalog key")
        result[key] = value
    return result


def _status(entry, field, allowed):
    value = entry.get(field)
    if not isinstance(value, str) or value not in allowed:
        raise ValueError(f"unknown or missing {field} in public portal catalog")
    return value


def summarize(catalog_path: Path = DEFAULT_CATALOG) -> dict[str, Any]:
    with catalog_path.open("rb") as stream:
        raw = stream.read(MAX_CATALOG_BYTES + 1)
    if len(raw) > MAX_CATALOG_BYTES:
        raise ValueError("public portal catalog exceeds the report size limit")
    catalog = json.loads(raw.decode("utf-8"), object_pairs_hook=_unique_keys)
    if not isinstance(catalog, dict) or type(catalog.get("schemaVersion")) is not int or catalog["schemaVersion"] != 2:
        raise ValueError("unsupported public portal catalog schema")
    entries = catalog.get("entries")
    if not isinstance(entries, list) or not entries:
        raise ValueError("public portal catalog has no entries")

    inventory, catalog_status, discovery = Counter(), Counter(), Counter()
    regions = dict.fromkeys(sorted(REGIONS), 0)
    portal_ids, inventory_ids = set(), set()
    for entry in entries:
        if not isinstance(entry, dict):
            raise ValueError("public portal entry is not an object")
        portal_id = entry.get("portalId")
        if not isinstance(portal_id, str) or not PORTAL_ID.fullmatch(portal_id) or portal_id in portal_ids:
            raise ValueError("invalid or duplicate portalId")
        portal_ids.add(portal_id)
        if "inventoryId" not in entry:
            raise ValueError("missing inventoryId")
        inventory_id = entry["inventoryId"]
        if inventory_id is not None:
            if not isinstance(inventory_id, str) or not INVENTORY_ID.fullmatch(inventory_id) or inventory_id in inventory_ids:
                raise ValueError("invalid or duplicate inventoryId")
            inventory_ids.add(inventory_id)
        inventory[_status(entry, "inventoryStatus", INVENTORY_STATES)] += 1
        catalog_status[_status(entry, "catalogStatus", CATALOG_STATES)] += 1
        discovery[_status(entry, "discoveryState", DISCOVERY_STATES)] += 1
        regions[_status(entry, "regionCode", REGIONS)] += 1
    implemented = sum(inventory[status] for status in IMPLEMENTED_STATUSES)

    return {
        "total": len(entries),
        "region_counts": regions,
        "verified_e2e": inventory["VERIFIED_E2E"],
        "implemented_not_e2e": inventory["IMPLEMENTED_NOT_E2E"],
        "implemented_total": implemented,
        "remaining": len(entries) - implemented,
        "inventory_status": dict(sorted(inventory.items())),
        "catalog_status": dict(sorted(catalog_status.items())),
        "discovery_state": dict(sorted(discovery.items())),
    }


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Report public-portal coverage from the generated catalog in this checkout."
    )
    parser.add_argument("--catalog", type=Path, default=DEFAULT_CATALOG)
    parser.add_argument("--json", action="store_true", dest="as_json")
    args = parser.parse_args()

    try:
        summary = summarize(args.catalog)
    except (OSError, ValueError, RecursionError) as error:
        parser.exit(2, f"Cannot report public portal coverage: {error}\n")
    if args.as_json:
        print(json.dumps(summary, ensure_ascii=False, indent=2, sort_keys=True))
        return 0

    print(f"total={summary['total']}")
    print(f"verified_e2e={summary['verified_e2e']}")
    print(f"implemented_not_e2e={summary['implemented_not_e2e']}")
    print(f"implemented_total={summary['implemented_total']}")
    print(f"remaining={summary['remaining']}")
    print("inventory_status=" + json.dumps(summary["inventory_status"], sort_keys=True))
    print("catalog_status=" + json.dumps(summary["catalog_status"], sort_keys=True))
    print("discovery_state=" + json.dumps(summary["discovery_state"], sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
