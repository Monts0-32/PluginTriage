# PluginTriage

A Paper server plugin that audits every installed plugin on startup and on
demand, flagging what is broken or at risk so server owners don't have to
check each plugin page by hand.

Built for **Paper 26.1 – 26.4** (Minecraft 26.x) and **Java 25**; an
additional jar covers the older 1.21.x line on Java 21.

> Minecraft moved from `1.21.x` to year-based versions (`26.1`, `26.2`, ...)
> after 1.21.11. PluginTriage understands both schemes when comparing
> plugin `api-version` declarations against the running server: in the
> year scheme the year is the compatibility generation, so a plugin
> declaring `26.1` runs on any later `26.x` without being flagged.

## Downloading

Pre-built jars for each supported Minecraft version live in
[`releases/`](releases/), named by plugin version and supported MC range —
for example `pluginTriage-1.0.0 (MC 1.21 - 1.21.11).jar` and
`pluginTriage-1.0.0 (MC 26.1 - 26.4).jar`. Pick the one matching your
server.

## What it checks

| Check | What gets flagged |
|---|---|
| **Plugin scan** | Every JAR in `plugins/` is parsed (`plugin.yml`, `fabric.mod.json` for bundled mods) and cross-checked against what Bukkit actually loaded - a JAR present but not loaded is flagged `FAILED_TO_LOAD` |
| **API version** | `api-version` older than the running server → *possibly outdated*; newer than the server → *cannot load here*; missing → *legacy plugin* |
| **Staleness** | Last release date looked up on Modrinth / Spiget (rate-limited to 1 req/sec, cached 24 h); no update in 90+ days → *stale* |
| **Dependency graph** | Cycles, missing hard dependencies, broken dependencies, missing soft-depends, and dependency pairs with incompatible `api-version` majors |
| **Deprecated API** | Loaded plugin JARs are byte-scanned for known removed API surfaces (`org.bukkit.material.*`, `org.bukkit.util.Consumer`, versioned NMS, CraftBukkit internals, removed methods) |

## Commands

```
/plugintriage             # colored one-line-per-plugin audit, worst problems first
/plugintriage <name>      # detailed view: deps, last update date, known issues
/plugintriage export      # dump plugins/PluginTriage/report.json
```

`/pluginhealth` works as an alias. Permission: `plugintriage.use` (default: op;
the legacy `plugindoctor.use` permission still grants it).

The audit output is designed to be scanned at a glance - status icons, bold
plugin names, and short issue summaries all on one line:

```
[X] NeedsGhost 0.5 — failed to load · missing dependency 'GhostPlugin'
[!] LegacyPlugin 2.3.1 — api-version 1.16 outdated · removed API: bukkit material data
[+] GoodPlugin 1.0.0
```

Full explanations for every issue are in `/plugintriage <name>`.

## Configuration (`config.yml`)

```yaml
webhook-url: ""            # Discord webhook - startup summary if issues found
auto-stage: false          # download newer releases into staged/ (never replaces a running JAR)
stale-threshold-days: 90   # flag plugins not updated in this many days
api-cache-ttl-hours: 24    # how long API lookups are cached locally
http-rate-limit-ms: 1000   # min gap between outgoing HTTP requests
http-timeout-seconds: 10
scan-on-startup: true
```

## Build

```bash
./gradlew build
# result: build/libs/pluginTriage-<version>.jar
```

Requires a JDK 25 toolchain for compilation (Minecraft 26.4 requires a
Java 25 runtime, and the 26.4 Paper API jar is Java 25 bytecode). Gradle
8.x itself runs on JDK 21 or newer. No external HTTP libraries
(`java.net.http` only); JSON via Gson, which ships with Paper.

## Runtime data

Everything lives under `plugins/PluginTriage/` - no database:

```
plugins/PluginTriage/
├── report.json              # written by /plugintriage export
├── cache/update-checks.json # API lookup cache
└── staged/                  # auto-staged newer releases (auto-stage: true)
```

Update staging is strictly opt-in and strictly manual to apply: files are
downloaded into `staged/` and the running plugin JAR is never touched.

## Notes

- All scanning runs off the main thread on a single worker thread, which
  also enforces the 1 req/sec rate limit across all outgoing requests.
- Name-based lookups on Modrinth/Spiget are best-effort: plugins that are
  not published under a matching name simply report "unknown" for their
  last update date instead of a false flag.
