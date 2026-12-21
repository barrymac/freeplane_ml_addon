# AGENTS.md — freeplane-ml-addon

`PROJECT:freeplane-ml-addon` | `LANG:groovy/gradle` | `SCOPE:software/freeplane-ml-addon` | `Gitea:192.168.10.191/barry/freeplane-ml-addon`

## Purpose
Freeplane LLM add-on with opt-in, domain-agnostic neurOS knowledge integration (map-scoped discovery, mesh visualization, relationship drawing, candidate confirmation with write-back, contradiction detection, and Jev/TypeSafe judgement plane).

## Non-Negotiable Laws
1. **Domain-agnostic & cartridge-driven.** Vocabulary, lenses, state machines, and criteria derive from the mounted cartridge contract (`README.cartridge` / `markerGrammar`) at runtime. Never hardcode per-ontology logic.
2. **Opt-in & fail-honest.** Without a neurOS mount or watched workspace, standard LLM features work unchanged. Never render `EAGAIN`/drain as an empty mesh (`ScopeHealth`: `ok` / `empty` / `degraded`).
3. **Human-first UX.** No UUIDs, FUSE/9P transport jargon, or internal microformats in user-facing dialogs or node text.
4. **Single config gateway.** All settings read/write through `ConfigKeys` (`plugin-settings.properties`). API keys resolve environment first, config file second, and are **never** written into `.mm` map files or committed to git.
5. **Write-back safety.** Dry-run by default (`llm.neuros.dryRun=true`); confirmed candidates require named counterpart + confidence ≥ 0.75 + human attestation (`attestedBy`); hard negatives are unrepresentable as merges.
6. **Epistemic Engine workflow.** Agents move cards to **Review** and stop — never to Tested or Done.

## Build & Test
Requires a local Freeplane installation (`FREEPLANE_HOME`, default `~/bin/freeplane-1.12.11/`) and Java 17–23:

```bash
./gradlew test                  # Spock unit specs
./gradlew check                 # tests + compileAddonScripts against Freeplane jars
tools/headless-build.sh         # full jar + headless package-addon.py build
```

## Key References
- [README.md](README.md) — user guide, shortcuts, prerequisites
- [docs/MESH-SIGHT.md](docs/MESH-SIGHT.md) — mesh-sight architecture and causal chain
- [docs/DEMO.md](docs/DEMO.md) & [docs/LAB.md](docs/LAB.md) — demo walkthrough and lab notes
- `SOFTWARE_KNOWLEDGE` — mounted `software/freeplane-ml-addon` (`sys:software-v1`) neurOS scope
