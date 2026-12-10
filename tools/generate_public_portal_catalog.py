#!/usr/bin/env python3
"""Generate the bundled public portal catalog from reviewed local sources.

This is a build-time transformation only. Android never reads Markdown at runtime.
The generator does not fetch URLs, authenticate, or mutate external systems.
"""

from __future__ import annotations

import argparse
import hashlib
from datetime import date, datetime, timezone
import json
from pathlib import Path
import re
import tempfile
from urllib.parse import urlsplit

import yaml


LEVELS = {
    "ESTATAL": "STATE",
    "AUTONOMICO": "AUTONOMOUS_COMMUNITY",
    "PROVINCIAL": "LOCAL_ADMINISTRATION",
    "INSULAR": "LOCAL_ADMINISTRATION",
    "MUNICIPAL": "LOCAL_ADMINISTRATION",
    "UNIVERSIDAD_PUBLICA": "UNIVERSITY",
    "OTRA_INSTITUCION_PUBLICA": "PUBLIC_INSTITUTION",
}

# Historical evidence stays in the inventory. Archive the time-limited procedure by its
# exact address, not the ministry or profile: a future procedure can use the same portal ID.
ARCHIVED_ENTRY_URLS = frozenset({
    "https://www.educacionfpydeportes.gob.es/servicios-al-ciudadano/catalogo/general/"
    "20/203317/italia/laboral-liceo-cervantes-roma-2026.html",  # Closed 13 April 2026.
})
MIN_INVENTORY_RECORDS = 182
SITE_PROFILE_ROOT_KEYS = {"schemaVersion", "catalogVersion", "profiles"}

COMMUNITY_REGION_CODES = {
    "Andalucía": "ES-AN",
    "Aragón": "ES-AR",
    "Principado de Asturias": "ES-AS",
    "Cantabria": "ES-CB",
    "Castilla y León": "ES-CL",
    "Castilla-La Mancha": "ES-CM",
    "Canarias": "ES-CN",
    "Cataluña": "ES-CT",
    "Extremadura": "ES-EX",
    "Galicia": "ES-GA",
    "Illes Balears": "ES-IB",
    "Región de Murcia": "ES-MC",
    "Comunidad de Madrid": "ES-MD",
    "Comunidad Foral de Navarra": "ES-NC",
    "País Vasco": "ES-PV",
    "La Rioja": "ES-RI",
    "Comunidad Valenciana": "ES-VC",
    "Comunitat Valenciana": "ES-VC",
    "Ciudad Autónoma de Ceuta": "ES-CE",
    "Ciudad Autónoma de Melilla": "ES-ML",
}

EXPLICIT_REGION_OVERRIDES = {
    "ES-PUB-0015": "ES-CL",
    "ES-PUB-0016": "ES-AN",
    "ES-PUB-0017": "ES-MD",
    "ES-PUB-0018": "ES-AN",
    "ES-PUB-0020": "ES-AR",
    "ES-PUB-0092": "ES",
}

REGION_TERRITORY_NAMES = {
    "ES": "España",
    "ES-AN": "Andalucía",
    "ES-AR": "Aragón",
    "ES-AS": "Principado de Asturias",
    "ES-CB": "Cantabria",
    "ES-CL": "Castilla y León",
    "ES-CM": "Castilla-La Mancha",
    "ES-CN": "Canarias",
    "ES-CT": "Cataluña",
    "ES-EX": "Extremadura",
    "ES-GA": "Galicia",
    "ES-IB": "Illes Balears",
    "ES-MC": "Región de Murcia",
    "ES-MD": "Comunidad de Madrid",
    "ES-NC": "Comunidad Foral de Navarra",
    "ES-PV": "País Vasco",
    "ES-RI": "La Rioja",
    "ES-VC": "Comunitat Valenciana",
    "ES-CE": "Ciudad Autónoma de Ceuta",
    "ES-ML": "Ciudad Autónoma de Melilla",
}


def _unique_members(pairs):
    result = {}
    for key, value in pairs:
        if not isinstance(key, str) or key in result:
            raise ValueError("catalog source has a non-string or duplicate field")
        result[key] = value
    return result


class _InventoryLoader(yaml.SafeLoader):
    def construct_mapping(self, node, deep=False):
        self.flatten_mapping(node)
        return _unique_members(self.construct_pairs(node, deep=deep))


def _wire_id(value, pattern, field):
    if not isinstance(value, str) or not re.fullmatch(pattern, value):
        raise ValueError(f"invalid {field}")
    return value


def _catalog_url(value, field):
    """Validate before publishing; do not rewrite the citizen's reviewed destination."""
    if (not isinstance(value, str) or not value.startswith("https://")
            or len(value.encode("utf-16-le")) > 4096
            or any(c.isspace() or ord(c) < 32 or 127 <= ord(c) <= 159 for c in value)
            or any(c in '#<>"{}|^`\\' for c in value) or re.search(r"%(?![0-9A-Fa-f]{2})", value)):
        raise ValueError(f"invalid HTTPS {field}")
    parts = urlsplit(value)
    host = parts.hostname or ""
    if (parts.netloc != host or not host or host == "localhost" or len(host) > 253
            or re.fullmatch(r"(?:[0-9.]+|0x[0-9a-f]+)", host)
            or not all(re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label)
                       for label in host.split("."))
            or "//" in parts.path or "[" in parts.path or "]" in parts.path
            or any(segment in (".", "..") for segment in parts.path.split("/"))):
        raise ValueError(f"invalid HTTPS {field}")
    return value


def _records(markdown: str) -> list[dict[str, object]]:
    records: list[dict[str, object]] = []
    for body in re.findall(r"```yaml\n(.*?)\n```", markdown, flags=re.DOTALL):
        parsed = yaml.load(body, Loader=_InventoryLoader)
        if isinstance(parsed, dict) and "records" in parsed:
            rows = parsed["records"]
            if not isinstance(rows, list) or not all(isinstance(row, dict) for row in rows):
                raise ValueError("inventory records must be a list of objects")
            records.extend(rows)
    return records


def _site_profiles(source: Path) -> list[tuple[str, str]]:
    try:
        parsed = json.loads(source.read_text(encoding="utf-8"), object_pairs_hook=_unique_members)
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise ValueError(f"invalid site profile catalog: {source}") from error
    if not isinstance(parsed, dict) or set(parsed) not in (
        SITE_PROFILE_ROOT_KEYS, SITE_PROFILE_ROOT_KEYS | {"reviewedOriginShares"},
    ):
        raise ValueError("invalid site profile catalog root")
    if type(parsed.get("schemaVersion")) is not int or parsed["schemaVersion"] != 1:
        raise ValueError("unsupported site profile schemaVersion")
    if type(parsed.get("catalogVersion")) is not int or not 1 <= parsed["catalogVersion"] <= 2_147_483_647:
        raise ValueError("invalid site profile catalogVersion")
    raw_profiles = parsed.get("profiles")
    if not isinstance(raw_profiles, list) or not raw_profiles:
        raise ValueError("site profile catalog must contain profiles")

    profiles: list[tuple[str, str]] = []
    profile_ids: set[str] = set()
    start_urls: set[str] = set()
    for index, raw_profile in enumerate(raw_profiles):
        if not isinstance(raw_profile, dict):
            raise ValueError(f"invalid site profile at index {index}")
        if "lastVerifiedOn" in raw_profile:
            raw_date = raw_profile["lastVerifiedOn"]
            if raw_profile.get("compatibilityStatus") != "VERIFIED_E2E":
                raise ValueError("lastVerifiedOn requires VERIFIED_E2E")
            if not isinstance(raw_date, str) or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", raw_date):
                raise ValueError("invalid lastVerifiedOn ISO date")
            if date.fromisoformat(raw_date) > datetime.now(timezone.utc).date():
                raise ValueError("lastVerifiedOn cannot be in the future")
        profile_id = _wire_id(raw_profile.get("profileId"), r"[a-z0-9][a-z0-9-]{0,63}", "profileId")
        start_url = _catalog_url(raw_profile.get("startUrl"), "profile startUrl")
        if profile_id in profile_ids:
            raise ValueError(f"duplicate profileId: {profile_id}")
        if start_url in start_urls:
            raise ValueError(f"duplicate profile startUrl: {start_url}")
        profile_ids.add(profile_id)
        start_urls.add(start_url)
        profiles.append((profile_id, start_url))
    return profiles


def _profile_bindings(
    records: list[dict[str, object]],
    profiles: list[tuple[str, str]],
) -> dict[str, str]:
    records_by_entry_url: dict[str, list[dict[str, object]]] = {}
    for record in records:
        entry_url = str(record.get("entry_url", ""))
        records_by_entry_url.setdefault(entry_url, []).append(record)

    bindings: dict[str, str] = {}
    launch_only_owners: set[int] = set()
    profile_by_start_url = {start_url: profile_id for profile_id, start_url in profiles}
    for profile_id, start_url in profiles:
        matches = records_by_entry_url.get(start_url, [])
        if not matches:
            matches = [record for record in records if record.get("launch_url") == start_url]
            if len(matches) == 1:
                launch_only_owners.add(id(matches[0]))
        if not matches:
            raise ValueError(f"profile {profile_id} has no inventory entry for exact startUrl")
        if len(matches) != 1:
            raise ValueError(f"profile {profile_id} has multiple inventory entries for exact startUrl")
        surface_key = str(matches[0].get("surface_key", ""))
        if not surface_key:
            raise ValueError(f"profile {profile_id} matched an invalid inventory surface")
        if surface_key in bindings:
            raise ValueError(f"multiple profiles map to inventory surface: {surface_key}")
        bindings[surface_key] = profile_id

    for record in records:
        if "launch_url" not in record:
            continue
        launch_url = record.get("launch_url")
        if not isinstance(launch_url, str) or not launch_url or launch_url != launch_url.strip():
            raise ValueError("invalid alias launch_url")
        profile_id = profile_by_start_url.get(launch_url)
        if profile_id is None:
            raise ValueError(f"alias launch_url does not match a profile startUrl: {launch_url}")
        surface_key = str(record.get("surface_key", ""))
        if not surface_key:
            raise ValueError("alias launch_url belongs to an invalid inventory surface")
        if id(record) in launch_only_owners:
            continue
        if surface_key in bindings:
            raise ValueError(f"redundant alias launch_url on profile-owned surface: {surface_key}")
        bindings[surface_key] = profile_id
    return bindings


def _mechanisms(record: dict[str, object]) -> list[str]:
    js_client = str(record.get("js_client", "")).strip().upper().replace("@FIRMA", "AFIRMA")
    js_tokens = set(re.split(r"[^A-Z0-9]+", js_client))
    protocol_family = str(record.get("protocol_family", "")).strip().upper()
    protocol_tokens = set(re.split(r"[^A-Z0-9]+", protocol_family))
    client_tls_auth = str(record.get("client_tls_auth", "")).strip().upper()
    result: set[str] = set()
    if record.get("certificate_required") in {"SI", "CONDICIONAL"}:
        result.add("CERTIFICATE_ACCESS")
    if record.get("signature_required") in {"SI", "CONDICIONAL"}:
        result.add("ELECTRONIC_SIGNATURE")
    if "AUTOFIRMA" in js_tokens or "AUTOFIRMA" in protocol_tokens:
        result.add("AUTOFIRMA")
    if "AUTOSCRIPT" in js_tokens or "AUTOSCRIPT" in protocol_tokens:
        result.add("AUTOSCRIPT")
    if "MINIAPPLET" in js_tokens or "MINIAPPLET" in protocol_tokens:
        result.add("MINIAPPLET")
    if client_tls_auth in {"SI", "VERIFIED_E2E"} or (
        "CLIENT" in protocol_tokens and "TLS" in protocol_tokens
    ):
        result.add("CLIENT_TLS_AUTH")
    if "AFIRMA" in js_tokens or "AFIRMA" in protocol_tokens:
        result.add("AFIRMA")
    return sorted(result)


def _formats(record: dict[str, object]) -> list[str]:
    value = str(record.get("signature_format", "")).lower()
    return [name for name in ("CADES", "PADES", "XADES", "FACTURAE") if name.lower() in value]


def _catalog_status(record: dict[str, object]) -> str:
    inventory = str(record["inventory_status"])
    discovery = str(record["discovery_state"])
    if inventory == "VERIFIED_E2E":
        return "E2E_VERIFIED"
    if inventory == "IMPLEMENTED_NOT_E2E":
        return "E2E_PENDING"
    if inventory == "DEPRECATED":
        return "DEPRECATED"
    if inventory in {"UNSUPPORTED_PROTOCOL", "INACCESSIBLE"}:
        return "BLOCKED"
    return "DISCOVERED" if discovery == "DISCOVERED" else "CATALOGED"


def _territory(record: dict[str, object]) -> str:
    community = str(record.get("autonomous_community", "NO_VERIFICADO"))
    locality = str(record.get("province_or_municipality", "NO_VERIFICADO"))
    if community not in {"NO_APLICA", "NO_VERIFICADO"}:
        return community
    if locality not in {"NO_APLICA", "NO_VERIFICADO"}:
        return locality
    return REGION_TERRITORY_NAMES[_region_code(record)]


def _region_code(record: dict[str, object]) -> str:
    inventory_id = str(record.get("inventory_id", ""))
    explicit = record.get("region_code")
    expected_override = EXPLICIT_REGION_OVERRIDES.get(inventory_id)
    if explicit is not None:
        if expected_override is None or explicit != expected_override:
            raise ValueError(f"invalid explicit region_code for {inventory_id}")
        community = record.get("autonomous_community", "NO_VERIFICADO")
        if (community not in ("NO_APLICA", "NO_VERIFICADO")
                and COMMUNITY_REGION_CODES.get(community) != expected_override):
            raise ValueError(f"explicit region_code contradicts community for {inventory_id}")
        return expected_override
    if expected_override is not None:
        raise ValueError(f"missing explicit region_code for {inventory_id}")

    community = str(record.get("autonomous_community", "NO_VERIFICADO"))
    mapped = COMMUNITY_REGION_CODES.get(community)
    if mapped is not None:
        return mapped
    if community == "NO_APLICA" and record.get("administrative_level") == "ESTATAL":
        return "ES"
    raise ValueError(f"region cannot be resolved for {inventory_id}")


def _reviewed_on(record: dict[str, object]) -> str | None:
    raw = record.get("reviewed_at")
    if raw == "NO_VERIFICADO":
        return None
    if not isinstance(raw, str) or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", raw):
        raise ValueError(f"invalid reviewed_at ISO date: {record.get('surface_key', '')}")
    try:
        parsed = date.fromisoformat(raw)
    except ValueError as error:
        raise ValueError(f"invalid reviewed_at ISO date: {record.get('surface_key', '')}") from error
    if parsed > datetime.now(timezone.utc).date():
        raise ValueError(f"reviewed_at cannot be in the future: {record.get('surface_key', '')}")
    return raw


def _entry(record: dict[str, object], profile_bindings: dict[str, str]) -> dict[str, object]:
    surface_key = _wire_id(record.get("surface_key"), r"[a-z0-9][a-z0-9-]{0,95}", "surface_key")
    inventory_id = _wire_id(record.get("inventory_id"), r"ES-PUB-[0-9]{4}", "inventory_id")
    entry_url = _catalog_url(record.get("entry_url"), "entry_url")
    evidence_ids = record.get("evidence_ids")
    if (not isinstance(evidence_ids, list) or not evidence_ids
            or not all(isinstance(v, str) and re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}", v)
                       for v in evidence_ids) or len(set(evidence_ids)) != len(evidence_ids)):
        raise ValueError(f"invalid or duplicate evidence IDs: {surface_key}")
    return {
        "portalId": surface_key,
        "inventoryId": inventory_id,
        "profileId": profile_bindings.get(surface_key),
        "displayName": str(record["surface_name"]),
        "organization": str(record["institution_name"]),
        "governmentLevel": LEVELS[str(record["administrative_level"])],
        "regionCode": _region_code(record),
        "territory": _territory(record),
        "purpose": str(record["operation_summary"]),
        "entryUrl": entry_url,
        **({"launchUrl": str(record["launch_url"])} if "launch_url" in record else {}),
        "observedMechanisms": _mechanisms(record),
        "observedSignatureFormats": _formats(record),
        "protocolFamily": str(record["protocol_family"]),
        "catalogStatus": _catalog_status(record),
        "inventoryStatus": str(record["inventory_status"]),
        "discoveryState": str(record["discovery_state"]),
        "evidenceIds": list(evidence_ids),
        "reviewedOn": _reviewed_on(record),
        "limitations": str(record["reason"]),
    }


def generate(source: Path, profiles_source: Path) -> dict[str, object]:
    raw = source.read_bytes()
    markdown = raw.decode("utf-8")
    records = _records(markdown)
    if len(records) < MIN_INVENTORY_RECORDS:
        raise ValueError(
            f"expected at least {MIN_INVENTORY_RECORDS} inventory records, found {len(records)}"
        )
    profiles = _site_profiles(profiles_source)
    active_records = [record for record in records if record["entry_url"] not in ARCHIVED_ENTRY_URLS]
    profile_bindings = _profile_bindings(active_records, profiles)
    entries = [_entry(record, profile_bindings) for record in active_records]

    for field in ("portalId", "inventoryId", "entryUrl"):
        values = [entry[field] for entry in entries]
        if len(values) != len(set(values)):
            raise ValueError(f"duplicate {field}")
    bound_profile_ids = {entry["profileId"] for entry in entries if entry["profileId"] is not None}
    if bound_profile_ids != {profile_id for profile_id, _ in profiles}:
        raise ValueError("not all profiles were mapped")
    return {
        "schemaVersion": 2,
        "catalogVersion": 2,
        "sourceRevision": hashlib.sha256(raw).hexdigest(),
        "entries": entries,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--profiles", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--check", action="store_true", help="Check that the output is byte-for-byte current.")
    args = parser.parse_args()
    catalog = generate(args.source, args.profiles)
    output = (json.dumps(catalog, ensure_ascii=False, indent=2, sort_keys=False) + "\n").encode("utf-8")
    if args.check:
        if not args.output.is_file() or args.output.read_bytes() != output:
            parser.exit(1, f"catalog is missing or stale: {args.output}\n")
        return 0
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=args.output.parent, delete=False) as temporary:
        temporary.write(output)
        temporary.flush()
        temporary_path = Path(temporary.name)
    temporary_path.replace(args.output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
