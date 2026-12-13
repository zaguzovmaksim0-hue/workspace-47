# Where a Firma Mobile feature belongs

Start with the visitor's task and the safe outcome, not a directory name. Keep the four roots
(**Inicio**, **Portales**, **Documentos**, **Asistente**) stable. Each root has at most three to five
primary visual groups. No feature gets its own top-level tab or a permanent row of buttons.

## Decision tree

1. **Can existing work benefit automatically?** Add an autopilot at the point where the user is
   already looking (e.g. certificate expiry, upload budget, duplicate page, domain or format advice).
   Advice cannot change trust, clear a session, send a form, sign or accept a warning. Keep
   consequential choices explicit. Silence is better than an unsupported assurance.
2. **An action on something already open?** Put it in the existing contextual controls. Portal starts
   resolve through the bundled catalogue, never through a string typed into a calculator. A document
   action belongs to `DocumentToolRegistry` in the matching shelf or verification panel. Maintenance,
   practice and diagnostics belong to `SettingsToolRegistry`. Add the actual worker, feedback and
   failure path with the declaration. Avoid a second parser or workflow.
3. **A standalone life event?** Add one entry to `AssistantToolRegistry` in work, housing, tax,
   residency or administration. Search and recent items use that registry. Keep input in memory;
   only a trusted catalogue ID crosses into Portales. State the offline estimate's limitations.
4. **Developer tooling only?** `l10nparity` and `scaleaudit` are the two audited QA-only packages
   (`DEV_ONLY_PACKAGES`). Do not add an exception for unfinished production work. New build-time
   utilities normally belong outside the shipped source set.

## Acceptance checklist

- Trace the route from a manifest entry point through a real call, including Back, dismissal,
  recreation, locked/busy and error states. Verify the outcome with a synthetic test, not a label
  assertion alone. An exported intent or widget may only navigate to a review; never to approval.
- No secrets in routes, logs, preferences, screenshots or tests. Never weaken overlay protection,
  local confirmation, expiry, or revocation. Only the NFC certificate dates are available via DNIe.
- Check both themes, reduced motion and system animations off, keyboard, TalkBack, 320 dp and
  200% type. Keep 48 dp touch targets, high contrast and five-locale parity. See
  [localization](localization.md).
- Run `python -m unittest tools.tests.test_package_reachability_policy -v` before publishing.
  CI runs this through normal policy discovery. The check follows declared Android entries and
  source references (including aliases, local calls and qualified names), not comments, folder
  names or unused imports. It's a static tripwire, not proof of runtime coverage: a reachable
  file can still contain an unused function. Always include a user-journey test and the exact
  commit's Android CI results.
