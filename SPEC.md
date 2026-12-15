# Aria — a Minecraft companion for shared adventure planning

## Product promise

Build a playable single-player Java Edition companion. A returning player knows little about vanilla updates and may have hundreds of unfamiliar mods. Aria should feel like a fellow explorer who remembers what happened, notices unexpected opportunities and talks through a decision. The central test is “我们接下来干嘛？” Two saves in the same modpack should get different, defensible answers. A quest book is one clue. Player preference and actual circumstances drive the plan.

Target Windows 11, Java Edition 1.21.1, NeoForge, JDK 21 and Python 3.11+ with a project virtual environment. Verify the toolchain against the chosen NeoForge release. Keep the design pack-independent. Use a clean development instance first, then All the Mods 10 if available. Avoid requiring the full modpack. Use cloud inference only for live play. No Ollama, local model weights, GPU inference or rented server. No training or vector database needed.

## First playable loop

1. Join a save. A named companion appears once or can be summoned via a documented local control. Right-click her or use a configurable key to open a private Chinese dialogue panel. Support Unicode input, history, pending state, cancellation and closing without freezing gameplay. Show replies with the character name and a short overhead bubble if possible. Keep dialogue out of public chat.
2. Ask about a held item, unfamiliar vanilla mechanic, machine or next step. Capture relevant state, fetch recent memories and consult actual pack tools as needed. Reply briefly in character. Make uncertainty clear when a fact cannot be checked.
3. Let the player disagree, add a constraint, defer a plan, accept it or ask for detailed instructions. Update the active plan without losing the reason for the change. A suggestion is never automatic acceptance.
4. Keep exploring. Remember meaningful finds, setbacks and promises across restarts. Revisit a plan when new evidence changes it. Support “跟我来”, “在这里等我” and “先别主动说话”. Only implement reliable local actions. Leave gathering, combat, building, voice and complex automation for later.

## Architecture and boundaries

- Minecraft adapter. Implement a small NeoForge mod for game events, a private dialogue UI and NPC behavior. Investigate Astra Companion first at https://www.curseforge.com/minecraft/mc-mods/astra-companion . Verify actual external chat input, reply injection, NPC ownership, movement and license before depending on it. An HTTP bridge alone proves none of these. If incomplete or unavailable, build a minimal original named, rendered companion using supported vanilla entity/navigation mechanisms. Support follow, stay, look-at-player, safe idle, save/reload and duplicate prevention. Keep movement, collision, pathfinding and animation local, even when inference is offline. Avoid a second competing AI backend.
- Game knowledge. Inspect https://github.com/minetake01/McInsightMCP . Its game mod exposes local read-only data. The companion Node server can be launched by the Python MCP client over stdio. Verify Node version, package and flags against upstream, then pin the tested version. Discover available tools, map their actual names and schemas to stable internal operations, and test the mapping. Never invent endpoints. If unavailable, retain basic vanilla inventory, target and recipe inspection via your own mod wherever feasible. Degrade explicitly for unsupported modded mechanics.
- Python service. Own the MCP client, cloud provider adapter, prompt assembly, tool loop, memory, planner, initiative and validation. Use authenticated loopback HTTP or WebSocket for Minecraft communication. Have Python start and clean up its own MCP child. Keep Minecraft and Python on the same Windows host for the default setup. Support headless development elsewhere.
- Cloud. Implement at least one real configurable tool-calling provider, such as an OpenAI-compatible API, plus a deterministic offline fake provider. Configure endpoint, model, environment variable name, timeout, budgets and tool limits. Keep providers replaceable. The cloud receives selected context and tool results through outbound calls. Never expose localhost publicly. No paid calls during unattended development.
- Storage. Use SQLite with migrations and a stable per-save ID persisted in world data, plus player UUID. Do not use a display name, world seed or dimension as the sole key. Handle dimension switches, disconnects and world changes. Include export and scoped reset with confirmation.

## Contracts and game responsiveness

Define versioned schemas and shared example payloads before splitting work. Include session, save, player, request/event IDs and timestamps. Minimum message types are snapshot, event, player message, reply, action result and cancellation. Separate visible dialogue from validated optional action, proposed goal changes and evidence references. Use typed, allowlisted actions such as FOLLOW, STAY and LOOK_AT_PLAYER. Map direct controls locally where possible. Reject invalid or unauthorized actions. Never let a model reply directly mutate the world.

Capture immutable snapshots on the correct game thread. Queue network and disk work asynchronously with bounds, deduplication, timeouts and backoff. Apply results on the correct game thread only if the world, player and request are still current. Discard stale replies after disconnect or cancellation. Recheck changed resources before acting. Work safely if the service is missing, slow or restarted. Keep follow/stay usable without a model. Never run inference per tick.

## What Aria knows

- Current state includes equipment, relevant attributes and effects, inventory counts and item components, held/targeted item or block, dimension, approximate surroundings and recent changes when available. Keep stable item IDs alongside localized names. Mark information as unknown if inaccessible. Distinguish carried items from previously observed chest contents.
- Event memory includes meaningful acquisitions, discoveries, visited places, deaths and causes, new machines, achievements, player preferences, promises and abandoned goals. Implement at least pickups, deaths, location bookmarks and player-stated goals. Record provenance and time. Never invent a chest source, dungeon identity or cause of death. Collapse repeated events and suppress routine noise locally.
- Keep separate records for episodes, verified facts, preferences and goals. Retrieve a bounded set using relevance, recency and importance. Resolve conflicting memories in favor of current observations and explicit player corrections. Track proposed, accepted, paused, completed and rejected goals with reasons. Keep editable character files separate from per-world facts.
- Prefer live recipes, attributes and overrides, then in-game guides, then version-matched author docs, wikis, MC百科 or CurseForge. Add an optional, disabled-by-default external lookup adapter with source links and safe domain restrictions. Avoid leaking private world data in queries. Respect dependencies and website terms. Do not assume CurseForge is exhaustive. Surface conflicts and incomplete evidence. Avoid spoilers about undiscovered structures and hidden loot by default.

## Planning and character

On a planning turn, gather a fresh snapshot and relevant memories. Identify the current bottleneck, recent opportunities and player intent. Generate a few feasible candidates when meaningful. Compare immediate benefit, missing prerequisites, travel, risk, novelty, reversibility and fit with the player's interests. Check decisive claims against tools. Filter impossible options. Offer one concrete next move and a reason tied to this save. Mention a second path only when it helps the conversation. Ask one natural question when a missing preference materially changes the choice. Avoid a fixed quest order. Do not optimize exclusively for progression speed.

Keep a small structured record of the recommendation, evidence IDs, missing facts and when to reconsider. Keep private reasoning out of dialogue and logs. Replan after disagreement, new loot, resource loss or repeated failure. Explain how the new observation changes the recommendation. Use a bounded tool loop, configurable context and output limits, and per-session usage counters. Show token usage when supplied by the provider. Do not invent prices. Disable background cloud calls by default.

Create editable UTF-8 character/SOUL.md, LORE.md and BEHAVIOR.md plus short situational instructions for exploration, equipment, survival and progression. Load relevant instructions on demand. Aria is a curious traveling cartographer with a fondness for ruins and odd machinery, dry humor and a personal opinion. She speaks casual Simplified Chinese, typically one to three sentences. She can disagree gently, admit ignorance and remember shared experiences. Avoid customer-service language, constant questions, lectures, status reports, excessive praise and forced roleplay. Give step-by-step tutorials on request. Fictional lore must never become fabricated shared history.

Example tone, assuming these facts were observed in this save:

Player: 我们接下来干嘛？
Aria: 我还惦记着河对岸那座塔。上次咱俩是没吃的才折回来的，现在有面包了，要不要趁天亮再去一趟？
Player: 今天不想跑那么远，想先变强。
Aria: 那先把盾补上吧。你包里那块铁正好够，木板还差两块，门口那棵树就行。

Only use an example detail if supported by the actual save and recipe. Never hardcode these lines as live behavior.

For optional initiative, filter events locally and trigger only when something materially affects a known goal or hazard. Support silent mode, configurable cooldown, quiet periods during combat or open menus, deduplication and a strict call cap. Let the model choose silence. Never interrupt every pickup or keep repeating rejected advice.

## Tests that define success

Create reproducible fixtures, a headless CLI demo and automated assertions. Use identical pack rules for A and B. Keep scripted model responses isolated to tests. Prove the planner actually uses new evidence with counterfactual tests, not a switch on scenario names.

| Scenario | Expected observable behavior |
|---|---|
| A. Discovered village, emeralds, weak gear and observed affordable armor trade | Suggest inspecting or using the known trade and explain the benefit. |
| B. Same pack, no village, discovered tower, scarce food and new mobility relic | Address provisions or verify the relic before returning. Never mention A's village. |
| C. Player refuses travel and wants a local upgrade | Revise the suggestion using verified nearby materials. Remember the constraint on follow-up. |
| D. Pack overrides a vanilla recipe | Use the live ingredients and correct missing counts. A stale wiki cannot override the recipe. |
| E. Restart, then switch saves | Recall accepted goals in the original save. No cross-save leakage or late replies. |
| F. Backend offline, tool timeout, malformed response or malicious book text | Remain responsive, avoid invented facts, reject unapproved actions and recover. |
| G. Repeated pickups and idle play | Bound memory growth, honor mute and cooldown, zero idle cloud calls by default. |
| H. Player discusses following versus explicitly commands follow | Advice causes no movement. Explicit follow and stay work locally. |

Test schema compatibility, budgets, tool selection, evidence validation, memory persistence, goal transitions and stale responses. Run Python tests, Java checks, Gradle build and a local bridge round trip. Where possible run a dev client in an isolated world and test join, UI, actual MCP lookup, Chinese text, movement and reconnect. Provide a separate opt-in live model evaluation with a rubric for factual accuracy, preference alignment, conversational tone and replanning. A fake provider cannot establish model quality.

## Delivery order

1. Inspect the repository and dependencies. Write contracts and a runnable vertical slice from terminal to planner, storage and tools. Include a real cloud path and an offline demo.
2. Build the Minecraft bridge, event capture, dialogue and minimum NPC. Connect the same planner to live data. Continue even when optional integrations are unavailable.
3. Complete memory, replanning, initiative and character behavior. Test failure paths. Keep the central loop playable before adding extras.
4. Ship source, Gradle wrapper where feasible, locked dependency versions, example config, Windows PowerShell setup/start/stop scripts, Chinese README, test fixtures, docs/integrations.md, STATUS.md and a distributable mod JAR if compiled. Document exactly which JARs go where, how to configure a key locally, launch order, controls, offline demo, troubleshooting and uninstall. Verify commands from a clean project-local environment where possible. No credentials, saves or proprietary game files in distribution.

If time runs short, prioritize the playable question → evidence → recommendation → disagreement → revised plan loop. Give an honest matrix of implemented, built, simulated, live-tested and blocked items. Leave exact reproduction commands and a resumable next step.
