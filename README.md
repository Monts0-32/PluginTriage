# PluginDoctor

A Paper server plugin that audits every installed plugin on startup and on
demand, flagging what is broken or at risk so server owners don't have to
check each plugin page by hand.

Built for **Java 21** and **Paper 1.21.x**.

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
/pluginhealth             # colored health table: Plugin | Version | Status | Issue
/pluginhealth <name>      # detailed view: deps, last update date, known issues
/pluginhealth export      # dump plugins/PluginDoctor/report.json
```

Permission: `plugindoctor.use` (default: op).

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
# result: build/libs/PluginDoctor-<version>.jar
```

Requires a JDK 21 toolchain. No external HTTP libraries (`java.net.http` only);
JSON via Gson, which ships with Paper.

## Runtime data

Everything lives under `plugins/PluginDoctor/` - no database:

```
plugins/PluginDoctor/
├── report.json              # written by /pluginhealth export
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
