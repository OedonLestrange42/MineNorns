# Contributing to MineNorns

Use JDK 25 with the checked-in Gradle wrapper. Run `./gradlew test` during development and `./gradlew clean build` before sharing a change. On Windows run `.\gradlew.bat` with the same tasks. The first build downloads the game and Fabric dependencies. The repository contains no Minecraft jars, account credentials, saves or player skins.

Run `python -m unittest discover -s jev-server` from the repository root for the Python service tests. For a [live inference check](jev-server/README.md), run the smoke script with the selected local model. The Java and Python unit tests run without model weights.

## Check a release

Keep `release/modrinth.index.json` in sync with `gradle.properties`. The build produces a JAR under `build/libs` and a ZIP and MRPACK under `build/distributions`. Run `python release/test_release.py -v` after building. It checks both packages against the current sources. On Windows it also runs the installer in temporary game directories, including upgrade, conflict recovery and damaged files. Set `MINENORNS_ONLINE_TEST=1` to include the real Fabric API download and hash check.

## Trace a Dolores decision

`Deeds` stores a bounded journal of 24 committed world actions, flower donors and spare wheat seeds in the private pursuit snapshot. `PhysicalChoices.perform` dispatches on the server thread after the last observation. Only `Husbandry` and `Sketchbook` can report actual changes to this journal. Revalidate range, visibility, game rules and the block state at the point of use. A failed operation must leave the journal and supplies untouched. The bridge receives action metadata, relative bearings and the current visitor's flower status. Run `DeedsTest` and the bridge tests after changing the format.

`NetworkDraft` stages edits against a frozen forward pass. `NetworkRules` validates the same change set on both sides. A stale touched edge rejects the entire save. The server retains unrelated weights and training samples. Local node positions live under `config/minenorns-layout` and stay out of the server's graph.

Use `InputConstants.MOUSE_BUTTON_LEFT`, `MOUSE_BUTTON_MIDDLE` and `MOUSE_BUTTON_RIGHT` in both panels and game probes. Exercise the world button, marker placement and port dragging with actual `MouseButtonEvent` values. A direct widget callback skips pointer dispatch.

The set of wire destinations is the persisted action list. `NetworkEdit` declares additions and removals explicitly so a stale weight patch cannot reinstall an action. A removed behavior loses its replay samples and is excluded from new Jev ballots. Keep `IDLE` as a fallback and preserve the fixed sleep gate.

`agent.Pursuits` ranks available subjects for the exploration channel. Interest recovers over simulated time. A prior observation in different weather, from another vantage or on a different day can add to a study. The graph chooses between this proposal and the other actions. Each verified observation advances five ticks. A blocked path records a failure. Conversation, sleep and a reload preserve unfinished work. The world stores a rolling notebook of 16 visits and a study of up to three related observations. Only the stage, subject category and percent enter the dashboard.

The format 3 network loader pads format 1 and 2 samples with zeroes for missing inputs and preserves learned edges. The destination input can influence a visit only after an activity or an explicitly named destination matches a desire. `Mind` pairs delivered lines with their actual input, separately for each visitor. `Memory` stores selected player statements and successful food transfers. Narrative replies do not commit actions.

`Roster.atlas` stores public pins and per-resident bearings separately from the active profile. `AtlasDraft` shares coordinates with the profile for linked points. `Editor` validates the two revisions and both sets of changes before committing. Expose only `WorldAtlas.destinations` to the policy. A place with unknown directions must have a null point, even during ranking. Use `Directions` to verify sight and the guide's own knowledge. Run `WorldAtlasTest` when changing lifetime or identity rules.

* `MineNorns`, `Roster` and `DoloresProfile` enforce the single Overworld profile before entities begin ticking. The editor applies the same restrictions. The per-world roster stores the active row, retired sheets, private memory and the versioned graph separately.
* `NornEntity` observes the ticking world. `PhysicalChoices` exposes server-checked affordances. `agent.Dolores` builds the legal menu and polls the Jev distribution without waiting on the game thread. Recheck changing conditions and handle blocked paths before assigning credit. Ordinary dialogue has no movement tools. The explicit attention requests, safety checks, operator freeze and sleep gate have priority.
* `agent.SemanticNetwork` executes the same program online or offline. A new profile starts from a small set of editable priors. Weights, learned conjunctions and the last 96 trials survive saves. Scalar inputs are quantized to hundredths. A missing Jev vote contributes zero. Each eligible action scores `sum(weight * input) - 0.18 * recentCount`, where `recentCount` counts the last five trials since sleep. A single shared natural-language question supplies all Jev probabilities. The network selects the highest eligible score.
* `Dolores.advance` assigns credit from the outcome. Hunger reduction, fatigue relief, arrival, novelty, social response and shelter matter. Damage and failed travel cost credit. Only the selected action receives a trial. The target is bounded to [-1, 1]. Training fits utility estimates from observed choices and cannot establish how a different choice would have turned out.
* The [heuristic learning reference](https://trinkle23897.github.io/beating-neural-nets/) motivates changing the policy itself. Every fourth trial the graph can search single features and products for the current action. It needs at least four examples. It estimates one weight change from alternating examples with a ridge penalty of 0.65. The rest must show lower squared prediction error after a complexity cost. Newly proposed outputs are bounded to ±0.42 per edit. A program has at most 76 weighted links and 15 distinct pairwise products. Names and directions must pass an allowlist on restore. Inputs, products and action scores form a DAG.
* `Sleep` requests an actual bed or a ground pose. Only confirmed sleep calls consolidation. One pass per advancing world day replays each action with at least two examples, adjusts weights by at most 0.18 per link, and tries new connections again. Near-zero links or those with negligible benefit for three evaluated nights can be pruned, keeping a final input per action. Removing the last consumer removes a product. Replay then starts fresh. Missing an entire night leaves the bounded replay buffer intact.
* `NetworkPanel` and `NetworkLayout` show signed values and wires. The graph also includes deterministic gate and selection links. Eligible links to the result can change every evaluation, independent of the cumulative structural edit counters. Only operators receive this projection. Dragging changes the local layout. Stored training data never travels with an edit.

## Regression checks

Run `SemanticNetworkTest` for input interactions that predict reward only in combination, held-out rejection, changing choices, serialization, pruning, graph bounds and invalid edges. `DoloresTest` covers asynchronous cancellation, offline movement, credit assignment, meals, sleep and operator intervention. `RosterTest` exercises legacy migration and separate NBT graph storage. `NetworkLayoutTest` checks shared inputs, disconnected nodes and dragging.

In a disposable world, let Dolores take several actions, then set the clock to 18000. Test a free bed, an occupied bed and no bed. Reopen the world before dawn and verify the learning counter stays fixed. At 23000 check the bed is free. In the dashboard try a wire, a node, a drag, the scroll wheel, the minimap, F, R and Space. Confirm that an open dashboard leaves the world running.

<details>
<summary>Archived 2.1 scripting and API notes for the legacy simulation tests</summary>

## Code map

| Package or class | Responsibility |
| --- | --- |
| `dev.minenorns.model` | Immutable profiles and editable settings, node vocabulary, limits and validation |
| `agent.Agent` and `agent.Personality` | Per-profile controller, stable traits, changing needs, available actions and arbitration with the authored plan |
| `model.Life`, `model.Ritual` and `agent.DailyLife` | Authored goals, boundaries and daily visits. The agent tracks the current purpose, arrival, retries and dawn reset |
| `agent.Memory` and `jev.Mind` | Durable episodes, bonds and reveries in `Memory`. Volatile cues, recent moments, pending decisions and operator freeze in `Mind` |
| `agent.Context` and `agent.Grounding` | Task-specific selection of context, promise recall and authored prices |
| `agent.Duplex` | Per-entity conversation turn, pending reply, interruption and incremental captions |
| `Town`, `agent.Society`, `agent.PeerDialogue` and `agent.SocialLife` | Per-level scheduling, individual intentions, paired dialogue, relationships and reciprocal travel plans |
| `Perception`, `agent.Surroundings`, `Meals` and `agent.Appetite` | Loaded-world observations, bounded visits, private provisions and explicit donations |
| `agent.Repertoire` and `agent.Roleplay` | Compile soft guidance and approved movements. Recheck offers, run a private motor sequence and persist its cursor and cooldowns |
| `brain.Node`, `brain.Brain`, `brain.Sense` and `brain.Oracle` | Reactive priority tree, schedule, trip state, scene senses, drift checks, impulses and decision hook |
| `brain.ScriptRunner` | Interpreter for the player's visual tree with a per-NPC cursor, physical actions and deadlines |
| `jev.JevClient`, `jev.JevConfig` and `Jev` | Shared HTTP transport, concurrency limits, circuit breaker and configuration |
| `Situation` and `Conversation` | Server-side world observations, chat routing, reply validation, interaction and operator controls |
| `NornEntity` and `Presence` | Server movement, path checks, dialogue, attention, synchronized appearance and death |
| `Roster` and `Editor` | Per-dimension saved data, revision checks, safe placement, revival and deletion |
| `Packets` | Bounded edit and snapshot messages, plus read-only activity updates |
| `client.ui` and `client.render` | Native dashboard, draft model, visual tree controls and player rendering |
| `jev-server/jev_server.py` | `/v1/roleplay` selects actions, `/v1/peer` handles one neighbour's turn and `/v1/intention` proposes a short-lived aim. The older choice and speech endpoints remain available |

Keep `model`, `agent`, `brain` and `jev` free of Minecraft dependencies. Read the world and apply actions on the server thread. Never block it on inference. Keep client classes out of common code. Screen changes must pass server-side validation, including changes sent by older clients.

## Follow a host through a decision

1. `Roster` owns an agent for each profile UUID in its dimension. Every five server ticks, `NornEntity` samples local observations and asks the agent for a decision. `Brain.State` holds route and script progress. Shared behavior nodes must remain stateless.
2. Freezes, safety corrections and approved excursions take priority. With roleplay enabled, the visual tree supplies habits and actions. A passive model request can choose the next activity. An addressed turn supersedes pending inference. Only a completed reply may start its proposed action. The full tree interpreter is retained for scripted mode.
3. Keep coordinates and effects on the game side. Recheck the selected target, world bounds, loaded terrain and remaining path at execution time. Exercise the same checks when the model is offline.
4. Dialogue advances independently on each entity tick. The service returns a complete line. `Duplex` paces its display, cancels a superseded turn and commits only a finished line. A follow-up from the same speaker can use what was visible before interruption. Never feed generated text to the command parser or treat a partial reply as a completed promise.

For rituals, check the period and movement radius again when the model answers. Only the server can mark arrival. The roster exposes the current one-based ritual number and a daily completion mask. The underlying observations and private memory stay on the server. Without a custom scripted tree, rituals also run locally when inference is disabled.

Every ten ticks the level supplies fresh actor references or saved positions to `Society`. Keep a maximum of one pending two-person exchange and one pending personal aim per level. Use profile UUIDs for relationships. Discard stale replies when either actor changes, becomes busy or leaves simulation. Neither user dialogue nor HTTP futures belong in a peer prompt. Read only public visits, the relevant relationship and the character's own observations. Verify both halves of a plan before advancing it. Test unloaded conversations with a world adapter that fails on any terrain read, physical action or audible speech.

The game owns every semantic destination and meal. Check the original offered key and block again before committing a visit. Keep personal wishes as prompt context only. Food comes from saved provisions or an explicit successful `/minenorns offer`. Never manufacture an item stack from model output.

### Limit the context of each request

`Context.Task` defines a budget for each kind of state in UTF-16 code units. The question, options and current direct message travel in separate fields. When adding an observation, decide which task actually needs it and cap that field before appending it. Keep the latest message available even for a host with a long backstory.

| Task | Context to test |
| --- | --- |
| `MATCH` | Latest speaker and message only |
| `SENSE` | Current scene, visible items, mood and relevant person |
| `CHOOSE`, `PLAN` | Local circumstances and at most one recalled episode. Planning offers only legal action labels |
| `REPLY`, `SPEAK` | Up to two relevant episodes for legacy requests |
| `ACT`, `ROLE` | Passive observations or a visitor exchange. Keep persona and habits separate from transient facts, dialogue and allowed tools. A response names one offered tool with no arguments. Only `greet` may include text in a passive turn |

Use the player's UUID to retrieve personal history. Test with two players sharing a display name. Save `Agent.Snapshot` in the optional `agents_v2` list alongside existing `norns_v1` records. Keep these private records out of dashboard packets. The working memory, live conversation and HTTP futures expire with the running session. Dawn consolidates emotional impressions. A narrative reset erases explicit episodes and relationships while retaining reveries.

## Add a condition from a companion mod

A Fabric mod can register callbacks in its common initializer. The example below makes a character named Iris wait for thunder in addition to her normal excursion conditions.

```java
import dev.minenorns.api.NornEvents;

// Inside onInitialize()
NornEvents.ALLOW_EXCURSION.register((level, actor, norn) ->
        !norn.name().equals("Iris") || level.isThundering());
```

Use `norn.id()` for long-lived references. Entity UUIDs can change when an NPC is revived or moved from an unloaded chunk. All gate listeners must return true. A veto leaves the trip available for a later decision. Gates are synchronous, run on the server and should be cheap and free of side effects.

Register `NornEvents.PHASE_CHANGED` to observe transitions such as `OUTBOUND`, `VISIT` and `RETURN`. It receives the server level, actor, immutable profile, previous phase and current phase. It reports the final phase of a decision, so a zero-duration visit may finish within the same decision. This hook covers AI transitions. Use the normal entity lifecycle events for spawning and death.

## Add a visual node to the source

1. Pick a stable string ID. Add its default, value bounds and shape rules to `model.Scripts`. Nodes are in preorder. A parent is followed by its contiguous subtree one level deeper. The empty list selects default behavior. The server rejects missing parents, extra roots, empty branches and invalid parameters.
2. Implement the node in `brain.ScriptRunner`. Return success, failure or running. Store a cursor and any deadline when returning running. A new movement action should call the existing movement logic so determined NPCs retain correction and stall detection.
3. Add labels, explanations and compact descriptions in both language files under `assets/minenorns/lang`. Update the palette grid in `TreePanel` if a new row is needed.
4. Test execution across a save and reload, malformed input, interruption by a trip or drift, and editor round-trips. Preserve old saves by providing defaults for added fields and migrating old node IDs before evaluation.

## Check a change in game

Run `./gradlew runClient` and create a disposable Creative world with open, dry terrain. Create a greeting tree, change its wait duration and confirm the live highlight moves. Build a walk and return sequence, close the game during a wait and reopen it. Check that its progress resumes. Move a determined NPC beyond its drift limit and verify the current scheduled stop, then repeat in Free mode. Check death, revival and the conditional trip with and without a nearby player. Verify both languages at small and large GUI scales.

Try the [baker example](README.md#make-your-first-npc) with the service running and again offline. Interrupt a pending answer, then interrupt a visible caption while the host is walking. Verify the newest complete line reaches chat once. Freeze the actor or edit its profile mid-reply and check that the old response stays silent. Verify a remembered promise across a save and reload. Use `/minenorns mind` to inspect the intended host, reset it in the disposable world, and check that the original words are gone and an emotional impression remains.

Keep contributions focused. Include the game, loader and API versions with a bug report, plus a minimal reproduction and a screenshot of the relevant tree. Remove personal data from logs before sharing.

</details>
