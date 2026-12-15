# Changelog

Notable changes to MCEF, newest first. Each section states the Minecraft version it targets.

## 2.1.6-custom.2 — Minecraft 1.20.1 (2026-12-16)

Work on top of `2.1.6-1.20.1`: the java-cef installation is verified and recoverable, initialization
has an observable lifecycle, and the installer and browser internals were split up and cleaned.

### Added

- Explicit initialization lifecycle (`MCEFLifecycle`): `NOT_READY → READY → INITIALIZING →
  INITIALIZED`, with `FAILED`, `SHUTTING_DOWN` and `TERMINATED`. Initialization listeners can be
  registered at any time; a listener registered after a terminal state is notified immediately, and a
  listener that throws is isolated and counted instead of breaking CEF startup.
- Initialization error screen (`MCEFInitializationErrorScreen`) that shows the recorded failure reason
  instead of leaving the player on whatever screen happened to be open.
- `MCEFPaths`: one place for the game directory, `mods/mcef-libraries`, `mods/mcef-cache` and
  `config/mcef/mcef.properties`.
- `JcefCommitResolver`: reads the `java-cef-commit` manifest attribute from the built jar and falls
  back to `git rev-parse HEAD` in a local `common/java-cef` checkout, so development runs and shipped
  jars agree on which java-cef build is installed.
- `MCEF.pumpMessageLoop()`, so mixins no longer reach into `CefApp` directly.
- Periodic browser pool cleanup on a daemon thread, and `BrowserPoolManager` refuses to hand out
  browsers before CEF is initialized.
- CEF audio handler support: `MCEFClient` fans audio events out to registered `CefAudioHandler`s.
- Unit tests for the installer, the lifecycle, MIME detection and drag cursors.

### Changed

- `MCEFClient` fans every CEF callback out through one typed handler registry
  (`addHandler(Class, H)`); the per-interface `addLoadHandler`/`addDisplayHandler`/... helpers remain
  for compatibility.
- The java-cef installer is split by responsibility: `MCEFHttpFetcher` (transport, redirects,
  retries), `MCEFArchiveExtractor` (tar.gz extraction and path validation), `MCEFInstallManifest`
  (manifest validation and atomic writes), `MCEFSha256` (digests and checksum parsing) and
  `MCEFInstalledFile`. `MCEFDownloader` is now orchestration only.
- Platform detection uses a switch expression and accepts the architecture aliases JVMs actually
  report (`amd64`/`x86_64`/`x86-64`, `aarch64`/`arm64`) as well as `macos` in addition to `mac os x`.
- `MCEF`, `CefUtil` and `MCEFSettings` bootstrap code is split into smaller methods, logging uses
  SLF4J placeholders, and shutdown waits for CEF termination with a bounded message-loop pump.
- `CefDownloadMixin` uses NIO paths and runs the installer on a named daemon thread.
- Browser-control shortcuts are decided by `isBrowserControlKey` and applied by
  `handleBrowserControlKey`, so a shortcut can no longer fire on both key press and key release.
- Drag cursors are mapped from the documented `cef_drag_operations_mask_t` values, and combined
  operation masks now resolve (`MOVE`, then `COPY`, then `LINK`, then `DELETE`, then no override).
- MIME detection ignores case, surrounding whitespace and a leading dot, and covers modern web assets
  (`woff2`, `wasm`, `webmanifest`, `avif`, source maps, `mjs`, ...).
- The test source set can compile against the bundled java-cef API.
- Internal download, archive, manifest, MIME and browser helpers were split up or table-driven to keep
  every function at a cyclomatic complexity of at most 10; the public API is unchanged.

### Fixed

- Popup repainting on the off-screen browser texture: the "popup closed" restore path was
  unreachable, restored from the popup size instead of its position, computed the copy range with the
  wrong stride, could dereference a null popup size, and left `GL_UNPACK_*` state changed for every
  other renderer.
- `Ctrl`-based shortcuts no longer reload or zoom twice: key release and typed events used to
  re-trigger them.
- `mod://` requests for missing resources answer with an HTTP 404 instead of failing the request, so
  pages can react to the missing file.
- `MCEFDragContext.stopDragging()` no longer throws when no drag is in progress.
- MIME lookups for uppercase extensions returned `null`, and one-character extensions never resolved
  at all.
- Fatal JVM errors raised by initialization callbacks are rethrown instead of being swallowed.
- Audio stream errors are logged through SLF4J instead of `printStackTrace()`.
- The Windows shutdown hook calls `MCEF.shutdown()` instead of shelling out to `tasklist` and
  `taskkill`, so JCEF helper processes stop through the normal lifecycle.
- Download progress state is now `volatile` and starts as "Preparing".

### Security

- java-cef archives are checked against the SHA-256 value served over HTTPS by the checksum endpoint
  (redirect targets are re-validated against HTTPS), and the installed files are described by a
  per-file length and SHA-256 manifest. The manifest must match the exact installed file set: extra,
  missing or symlinked files are rejected.
- Installation is serialized with a file lock; staging and backup directories are removed only after
  their ownership checks pass, and installation refuses to traverse symbolic links.
- Archive entries are rejected when they are absolute, escape the extraction directory, collide on
  case-insensitive file systems, are duplicated, are links, or exceed the entry and size limits.
- Transient network failures are retried with exponential backoff; checksum parsing and verification
  failures are never retried.
- Archive extraction enforces the archive byte limit before reading entries and rejects Windows
  reserved device names (`CON`, `NUL`, `COM1`, ...) in entry paths.
- The HTTP fetcher only accepts `http`/`https` URLs and redirect targets; other schemes such as
  `file:` fail as ordinary download errors so mirror fallback continues.
- Manifest fast-path validation bounds the entry count, `mod://` provider runtime exceptions answer
  with 404 instead of escaping into CEF callbacks, and cursor updates tolerate a missing listener.

### Build

- Gradle wrapper pinned to 8.2, the version compatible with the NeoGradle 6.0.21 plugin used by the
  Forge module (`net.neoforged.gradle` fails to apply under the 8.14.2 wrapper).
- Tests build against the `jcef` source set output.
- Forge (reobfuscated) and Fabric release jars are produced with Gradle 8.2; `:common:test` passes
  164 tests with 0 failures, errors or skips.
