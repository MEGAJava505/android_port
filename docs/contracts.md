# Runtime and compatibility contracts

Schema version 1 is defined by:

- `schemas/runtime-manifest-v1.schema.json` for an installable runtime;
- `schemas/compatibility-recipe-v1.schema.json` for a build-specific compatibility recipe.

The Kotlin validators are the enforcement layer used before an object can enter the launcher. JSON Schema is the language-neutral interchange contract. Both reject unknown schema versions; a later incompatible format must receive a new schema file and validator.

## Runtime identity and trust

A runtime declares a stable ID, semantic version, plugin API version, Android/ABI limits, supported engines, Android service entry point and capabilities. `artifactSha256` binds the manifest to the runtime artifact. Schema v1 uses ECDSA P-256 with SHA-256 because Android exposes that primitive on every supported API level; the platform Ed25519 provider starts only at API 33.

Native runtimes explicitly list the page sizes they support. An empty list means that the runtime contains no native code. Declaring support is metadata, not proof; CI and device tests must verify it.

## Recipe safety

A recipe must match at least one versioned fingerprint. Its operation set is deliberately small: disable a plugin in a prepared copy, set an allow-listed runtime option, add a launch argument, or map a save path. Every game path is relative, normalized and traversal-free.

Applying recipes directly to the user's original folder is forbidden. The core adapter store stages declarative overlays in managed storage and provides exact rollback; runtime-specific adapters still have to enforce those overlay effects without mutating the imported original. A signed package is a bounded ZIP containing exactly `recipe-v1.bin`; the trusted recipe store keeps immutable versions and an atomic active pointer, so rollback selects a previously verified digest. The launcher passes the selected recipe ID in the probe and the digest plus declarative effects in the launch request.
