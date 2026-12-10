# Releases

Ready-to-drop-in jars, named by plugin version and the Minecraft versions
they support:

```
pluginTriage-<version> (MC <oldest supported> - <newest supported>).jar   # a version range
pluginTriage-<version> (MC <version>).jar                                # a single version line
```

Minecraft moved from `1.21.x` numbering to year-based versions (`26.1`,
`26.2`, ...) after 1.21.11 — range labels reflect whichever scheme applies.

| Jar | Minecraft | Java | Notes |
|---|---|---|---|
| `pluginTriage-1.0.0 (MC 1.21 - 1.21.11).jar` | 1.21 – 1.21.11 | 21+ | Classic numbering era; declares `api-version: 1.21` |
| `pluginTriage-1.0.0 (MC 26.4).jar` | 26.4 | 25+ | Current line; declares `api-version: 26.4` |

**How to pick:** match your server's Minecraft version to the MC label.
If you're on 26.4 or newer, use the 26.4 jar — Minecraft 26.4+ requires a
Java 25 runtime, so older Java 21 bytecode jars are not the tested path
there.

Both jars contain identical plugin code; only the compile target, the
declared `api-version`, and the Paper API they were built against differ.

To rebuild either variant, see `build.gradle.kts` in the repository root
(the committed default builds the current Minecraft line; flip the
`paper-api` dependency, `apiVersion`, toolchain, and `release` values for
the other).
