# Manifest trust

Runtime manifest and compatibility recipe schema version 1 use `ECDSA_P256_SHA256`: ECDSA on the NIST P-256 curve with SHA-256. Public keys are stored in X.509 SubjectPublicKeyInfo form and addressed by a stable `keyId`.

The signed bytes are not an implementation-dependent JSON serialization. `ManifestCanonicalizer` writes a domain-separated, length-prefixed binary representation of the validated model. Sets and maps are sorted, while operation and argument lists retain their declared order. Signature fields are excluded from their own payload.

A runtime is trusted only after all of these checks succeed:

1. the schema validator accepts the manifest;
2. streaming SHA-256 of the runtime artifact equals `artifactSha256`;
3. `keyId` resolves to an active P-256 key in the local trust store;
4. the ECDSA signature matches the canonical manifest.

Recipes use the same key and signature policy but do not carry an executable artifact. Unsigned, unknown-key, revoked-key and invalid-signature results are distinct and fail closed. Key distribution and rotation remain part of the runtime updater milestone; no downloaded key becomes trusted merely because a manifest references it.
