# External AutoFirma protocol boundary — 2026-11-10

## Status and scope

This review covers Android external `afirma:` delivery, including links opened
from Chrome. It does not establish interoperability with a live portal. No real
E2E, emulator run, certificate use or loopback listener is claimed.
The November refusal of indirect retrieval is historical. The current December 2026
extension implements explicitly authorized external retrieval.

The existing authorization decision is [ADR 0006](../adr/0006-external-afirma-context.md):
an unknown external caller can request an explicitly confirmed native operation.
An Android VIEW URI does not authenticate a website. The exported entry reads
only the action and bounded data URI, uses a short-lived in-process inbox, and
passes through the foreground and shared signing-admission checks. Caller extras,
referrers and an asserted retrieval host must not become a browser `sourceOrigin`
or a trusted portal profile.

## Changes in this slice

`ExternalAfirmaController.receiveResult` returns a bounded enum. MainActivity
releases admission for every refused delivery and maps the enum to fixed local
resources in Spanish, English, Catalan, Galician and Basque. Raw URI values,
certificate data, parser exception messages and recipient tokens never become
error text.

The result distinguishes invalid syntax, the desktop
WebSocket protocol, unsupported certificate filters, unsupported version/key
constraints, attempts to suppress confirmation, busy/unavailable state, and a
failed review. Unknown unsupported variants keep the existing generic refusal.
A refused syntax/feature request reaches neither the identity provider nor
operation preparation; it performs no signing, upload or automatic server CANCEL.
All callers consume the typed result directly.

## Indirect `fileid` retrieval

External indirect requests use a separate immutable external context, never a
browser source origin or a trusted portal profile. The initial native review
identifies the unverified caller, query-free retrieval endpoint, requested
operation and expected result destination (or unknown if not supplied).
No network request is made until explicit fetch confirmation. This is two-step
consent (download, then a separate signing or certificate consent). Recipients
use the validated network HttpUrl, retaining its canonical encoded path and
non-default port; query values are never shown.

The envelope binds the operation, file ID, retrieval URL, optional response ID
and storage URL, and cipher. The existing transport uses one bounded HTTPS POST
with `op=get&v=1_0&id=<fileid>`, public-address DNS checks, no redirects,
no automatic retries, cookies, proxy or client TLS credentials. A short-lived
single-use authorization and replay ledger prevent repeat destructive reads.
A resumed, visible, focused, keyguard-unlocked Activity or its registered own
dialog holds a single-delivery lease. Pause, lock, multi-window, owner focus loss
or destruction revokes authorization; no network start, confirmation or handoff
without the lease. A bounded own-dialog focus transition grants no authority
while neither owner window is focused. Dismissal or backgrounding cancels
retrieval; the same admission remains held
through the handoff to native signing consent.

The decrypted configuration must be a supported, bounded XML request;
depth=1, no recursion; nested retrieval, inconsistent operation/response ID/storage URL, invalid
endpoint, reserved query keys and external consent suppression are refused.
Owned byte buffers are cleared on success and failure; immutable JVM strings
cannot be guaranteed to be erased. The second review binds the actual payload
digest and size, recipients and certificate to the original external context.
Fetch approval is not signing approval. No authenticated website origin is
inferred from the Android VIEW intent.

Cipher interoperability follows the pinned upstream implementation:
[DesServerCipher](https://github.com/ctt-gob-es/clienteafirma/blob/0d7f3cf01fb65d2be5b245622d2c8f490f36e718/afirma-crypto-cipher2/src/main/java/es/gob/afirma/ciphers/DesServerCipher.java)
uses eight-character legacy `key`, DES/ECB/NoPadding and its padding prefix;
[AesServerCipher](https://github.com/ctt-gob-es/clienteafirma/blob/0d7f3cf01fb65d2be5b245622d2c8f490f36e718/afirma-crypto-cipher2/src/main/java/es/gob/afirma/ciphers/AesServerCipher.java)
uses AES/CBC/PKCS5Padding with explicit Base64 key and IV in `cipher`.
AES-ECB with a 16-character legacy `key` is not this protocol and remains
unsupported. No AES-ECB and no cipher downgrade. With no cipher, only bounded
plaintext XML is accepted. Result encryption is configured by the retrieved
invocation; outer retrieval keys are not silently reused for signing results.

## AutoScript parameters and certificate filters

The native parser supports `encodedcert`, `nonexpired`, `authcert` and
`qualified` constraints. Contiguous `filters.1`, `filters.2`, ... clauses are
OR alternatives; predicates inside each clause are AND constraints. Unknown
predicates, ambiguous mixing with the unnumbered aliases, empty effective groups,
gaps in numbering and `mandatoryCertSelection` are refused.

The `sticky` and `resetsticky` URI flags are validated booleans and no-op
certificate-selection hints: no authorization or key selection is persisted.
`stickycert` and properties that suppress external consent remain restricted.
A new request always needs its own native review and authorization.

The explicit `minimumProtocolVersion` metadata is accepted for supported wire
versions 1–4. Non-empty `mcv` and `minkeysize` remain refused: upstream
[clienteafirma](https://github.com/ctt-gob-es/clienteafirma), class ProtocolInvocationLauncherBatch,
checks `mcv` against the minimum *client* version, not the wire version. Firma
Mobile does not claim a desktop AutoFirma version. Batch `needData` is validated
as boolean metadata; an inline descriptor is still mandatory.

Payload fields `dat` and `properties` accept bounded ASCII CR/LF folding at
Base64 quartet boundaries, including retrieved configuration values. Cipher
keys, IVs, certificate DER, PRE values, and non-payload metadata retain their
strict decoder and control-character restrictions.

The inspected primary reference is the pinned
[clienteafirma CertFilterManager at fe60ef3f](https://github.com/ctt-gob-es/clienteafirma/blob/fe60ef3fdbae3c491e97c262a2179e2787b85776/afirma-keystores-filters/src/main/java/es/gob/afirma/keystores/filters/CertFilterManager.java),
not a claim about the latest upstream revision. It defines additional issuer,
subject, key-usage, policy and certificate-class filters. Implementing those
requires exact matching semantics and bounded parsers, with synthetic X.509
fixtures for both matching and rejection. Silently dropping an unfamiliar filter
would change the requested identity constraint and is not a compatibility fix.

## Desktop loopback WebSocket

Recognizing `afirma://websocket` or handing it to the official AutoFirma package
does not implement the desktop local service. The native parser now reports this
particular unsupported protocol instead of an undifferentiated rejection. No
listener is added and no arbitrary localhost access is granted.

Any future service requires a separate reviewed protocol model and pinned
compatibility fixtures. At minimum it needs loopback-only binding, a strong
single-use capability issued by the foreground app, request/session binding,
bounded connections and payloads, expiration, explicit per-operation confirmation,
and complete lifecycle cleanup. An Origin header alone is not authorization.
Unauthenticated certificate enumeration and a general network relay must remain
unavailable. Browser WSS certificate provisioning is a separate compatibility
problem; bypassing TLS validation or silently installing a root is not an answer.

## Verification boundary

Controller and parser cases cover refusal outcomes, two-stage consent,
cancellation, replay, binding mismatches, malformed responses, bounded response
sizes and seeded cipher/hostile-input cases. Android lifecycle coverage checks
that admission remains held while the fetch dialog is visible and is released on
dismissal without network access. These tests are not proof of real Chrome or
portal signing. Executed checks and remaining integration checks are recorded
in the work audit; real E2E remains outside this task's authorization.
