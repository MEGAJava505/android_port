# Runtime catalog

`core:runtime-api` defines a versioned binary transport for runtime catalog metadata. A catalog is not a runtime package and never contains executable bytes. Each entry identifies a runtime version, its bounded package size, SHA-256 digest, HTTPS download URL and optional release notes.

Catalogs are validated before they are parsed into application state. The validator rejects unknown schema versions, duplicate runtime/version pairs, non-HTTPS URLs, invalid hashes, invalid timestamps and entries outside the configured limits. The codec rejects trailing bytes and input streams larger than 512 KiB.

`core:trust` signs the canonical catalog payload with the same ECDSA P-256 policy used by runtime manifests. Verification also rejects expired catalogs. The release trust root remains deliberately empty until a project-controlled public key is selected and documented; an unknown or unsigned catalog must never trigger a download or installation.

The Android app can import a catalog through SAF. It decodes the bounded payload, verifies the signature and expiry, and atomically stores only a trusted catalog. A user can then select an entry for HTTPS download. Redirects and embedded credentials are rejected, timeouts are bounded, and a declared `Content-Length` must match the signed catalog when present. The staged `.aprt` container must match the catalog size, SHA-256, runtime ID and version before its inner signed manifest and artifact are installed. Background update discovery and transactional rollback controls remain future work.
