# Save snapshots

`core:saves` owns app-managed save namespaces keyed by game ID and exact build fingerprint. Runtimes may write only to the active namespace supplied for their session; imported source folders are never restore targets.

Snapshots are copied into a staging directory with file-count, depth, per-file and total-byte limits. Symbolic links, special files and case-colliding paths are rejected. A domain-separated SHA-256 covers each normalized relative path, declared size and content bytes. Metadata is published only after the complete tree has been copied.

Restore verifies metadata and content, copies the snapshot to a fresh staging tree, verifies it a second time, then swaps the active namespace. If the swap fails, the previous namespace is moved back. Runtime orchestration must pause the game before snapshot or restore so a game cannot intentionally race its own save files.

The current core supports create, list, verify, restore and exact deletion. Android SAF export/import and WebView storage extraction remain separate work because Web storage is not represented as ordinary save files.
