# Contributing

Keep contributions engine-oriented and reproducible.

1. Do not add game files or extracted proprietary assets.
2. Add synthetic fixtures for every new detector rule.
3. Keep scanning passive: detection must never launch an executable or evaluate imported scripts.
4. Bind game-specific recipes to stable fingerprints and make every file operation reversible.
5. Record the source, exact version, license and local modifications of every third-party runtime.

Before submitting a change, run:

```bash
./gradlew -PskipAndroid :core:detection:test
```
