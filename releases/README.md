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
| `pluginTriage-1.0.0 (MC 26.1 - 26.4).jar` | 26.1 – 26.4 | 25+ | Year-based era; declares `api-version: 26.1`, built against the 26.1 API so it runs on every 26.x |

**How to pick:** match your server's Minecraft version to the MC label.
The whole 26.x line requires a Java 25 runtime, so there is one jar for all
of 26.1 through 26.4; a `27.x` server will need a newer release once that
line exists.

Both jars contain identical plugin code; only the compile target, the
declared `api-version`, and the Paper API they were built against differ.

To rebuild either variant, see `build.gradle.kts` in the repository root
(the committed default builds the current Minecraft line; flip the
`paper-api` dependency, `apiVersion`, toolchain, and `release` values for
the other).
