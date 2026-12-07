"""Offline release invariants for the actual signing-profile resource, not the public link list."""
import json
from pathlib import Path
import re
import unittest
from urllib.parse import urlsplit


CATALOG = Path(__file__).resolve().parents[2] / "config" / "site_profiles_v1.json"
LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
PROFILE_ID = re.compile(r"[a-z0-9][a-z0-9-]{0,63}")


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON key {key!r}")
        result[key] = value
    return result


def route_origin(url, *, origin_only=False):
    """Validate the declared authority before using it. Never visit a configured URL."""
    if not isinstance(url, str) or any(c.isspace() or ord(c) < 32 or ord(c) == 127 for c in url):
        raise ValueError("invalid URL text")
    parts = urlsplit(url)
    host = parts.hostname or ""
    if not url.startswith("https://") or not all(LABEL.fullmatch(s) for s in host.split(".")):
        raise ValueError(f"invalid HTTPS host: {url}")
    if host == "localhost" or re.fullmatch(r"[0-9.]+|0x[0-9a-f]+", host):
        raise ValueError(f"expected a catalog DNS name: {url}")
    default_port_only = parts.netloc in {host, f"{host}:443"}
    if not default_port_only or "#" in url or "\\" in url:
        raise ValueError(f"ambiguous URL authority or boundary: {url}")
    if any(s in {".", ".."} for s in parts.path.split("/")):
        raise ValueError(f"noncanonical path: {url}")
    origin = f"https://{host}"
    if origin_only and url != origin:
        raise ValueError(f"noncanonical origin: {url}")
    return origin


class SpainProfileInvariantsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.catalog = json.loads(CATALOG.read_text(encoding="utf-8"), object_pairs_hook=unique_object)

    def test_policy_rejects_duplicate_keys_and_noncanonical_catalog_urls(self):
        with self.assertRaises(ValueError):
            json.loads('{"profileId":"a","profileId":"b"}', object_pairs_hook=unique_object)
        for url in (
            "http://portal.example/form", "https://portal.example:/form",
            "https://name@portal.example/form", "https://portal.example./form",
            "https://portal.example/old/../form", "https://localhost/form",
        ):
            with self.subTest(url=url), self.assertRaises(ValueError):
                route_origin(url)

    def test_profile_ids_and_reviewed_shared_origin_owners(self):
        profiles = self.catalog["profiles"]
        self.assertTrue(profiles)
        ids = [p["profileId"] for p in profiles]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertTrue(all(PROFILE_ID.fullmatch(i) for i in ids))
        for share in self.catalog.get("reviewedOriginShares", []):
            with self.subTest(origin=share["origin"], first=share["firstOwner"]):
                route_origin(share["origin"], origin_only=True)
                route_origin(share["evidence"]["url"])
                self.assertIn(share["firstOwner"], ids)
                self.assertTrue(share["laterOwners"])
                self.assertNotIn(share["firstOwner"], share["laterOwners"])
                self.assertFalse(set(share["laterOwners"]) - set(ids))

    def test_every_profile_binds_its_launch_and_declared_urls(self):
        for profile in self.catalog["profiles"]:
            with self.subTest(profile=profile["profileId"]):
                self.assertIn(route_origin(profile["startUrl"]), profile["initiatorOrigins"])
                for key in ("initiatorOrigins", "redirectOrigins", "trustedBrowseOrigins"):
                    self.assertEqual(len(profile[key]), len(set(profile[key])))
                    for origin in profile[key]:
                        route_origin(origin, origin_only=True)
                for entry in profile["endpoints"] + profile["evidence"]:
                    route_origin(entry["url"])
                policy = profile["clientAuthPolicy"]
                if policy is not None:
                    self.assertTrue(policy["sourceUrls"])
                    self.assertTrue(policy["requestOrigins"])
                    for url in policy["sourceUrls"]:
                        route_origin(url)
                    for origin in policy["requestOrigins"]:
                        route_origin(origin, origin_only=True)
                    constraints = list(policy.get("sourceBase64UrlConstraints", {}).values())
                    constraints.extend(policy.get("requestContinuationUrlConstraints", []))
                    constraints.extend(policy.get("returnUrlConstraints", []))
                    for constraint in constraints:
                        route_origin(constraint["origin"], origin_only=True)
