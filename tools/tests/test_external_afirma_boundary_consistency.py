"""Current external retrieval decisions must agree across both normative docs."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class ExternalAfirmaBoundaryConsistencyTest(unittest.TestCase):
    def test_current_decisions_share_security_invariants(self):
        adr = (ROOT / "docs/adr/0006-external-afirma-context.md").read_text()
        boundary = (
            ROOT / "docs/compatibility/2026-11-10-external-autofirma-protocol-boundary.md"
        ).read_text()
        self.assertIn("Historical decision", adr)
        self.assertIn("November refusal of indirect retrieval is historical", boundary)
        current_adr = adr.split("## Current decision", 1)[1]
        for doc in (current_adr, boundary):
            normalized = re.sub(r"\s+", " ", doc)
            for invariant in (
                "two-step consent (download, then a separate signing or certificate consent)",
                "depth=1, no recursion",
                "DES/ECB/NoPadding",
                "AES/CBC/PKCS5Padding",
                "No AES-ECB and no cipher downgrade",
                "bounded plaintext XML",
                "keyguard-unlocked",
                "single-delivery lease",
                "no network start, confirmation or handoff without the lease",
                "while neither owner window is focused",
            ):
                with self.subTest(invariant=invariant):
                    self.assertIn(invariant, normalized)
            for boundary_word in ("Pause", "lock", "multi-window", "owner focus loss", "destruction"):
                self.assertIn(boundary_word, normalized)


if __name__ == "__main__":
    unittest.main()
