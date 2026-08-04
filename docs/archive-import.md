# Archive import

The archive path supports ZIP, 7z, TAR, TAR.GZ/TGZ, TAR.BZ2/TBZ2 and TAR.XZ/TXZ. File signatures take precedence over filename extensions. Encrypted 7z archives and RAR are not accepted yet.

Android first copies the selected document into a bounded private temporary file. `core:archives` then exposes one random-access reader contract for detection, selected content hashing and managed extraction. Compressed TAR is expanded into another bounded temporary TAR so detectors can reopen only the small marker files they request.

Every format shares the same entry-count, path-depth, declared-size and payload-copy limits. Absolute/traversal paths, special TAR entries, duplicate case-insensitive paths and unsupported 7z anti-items are skipped or rejected. 7z header/decompression memory is capped at 64 MiB. Preparation re-applies limits because a document provider could replace an archive after its first scan.
