# Contributing to MineNorns

Use JDK 25 with the checked-in Gradle wrapper. Run `./gradlew test` during development and `./gradlew clean build` before sharing a change. On Windows run `.\gradlew.bat` with the same tasks. The first build downloads the game and Fabric dependencies. The repository contains no Minecraft jars, account credentials, saves or player skins.

## Code map

| Package or class | Responsibility |
| --- | --- |
| `dev.minenorns.model` | Immutable profiles and editable settings, node vocabulary, limits and validation |
| `brain.Node`, `brain.Brain`, `brain.Sense` and `brain.Oracle` | Reactive priority tree, schedule, trip state, scene senses, drift checks, impulses and Jev oracle hook |
| `brain.ScriptRunner` | Interpreter for the player's visual tree with a per-NPC cursor, physical actions and deadlines |
| `dev.minenorns.jev` | Pure-Java Jev HTTP client, config loader, circuit breaker and per-NPC `Mind` |
| `Jev`, `Situation` and `Conversation` | Server-thread Minecraft adapters for Jev prompts, chat listening, right-click and hurt reactions |
| `NornEntity` | Server movement, dialogue, synchronized appearance, death and navigation |
| `Roster` and `Editor` | Per-dimension saved data, revision checks, safe placement, revival and deletion |
| `Packets` | Bounded edit and snapshot messages, plus read-only activity updates |
| `client.ui` and `client.render` | Native dashboard, draft model, visual tree controls and player rendering |

The model, `brain.*`, and `dev.minenorns.jev` packages have no Minecraft dependencies—keep `Brain` pure and never block the server thread on HTTP calls. A decision runs every five server ticks. Store per-character runtime data in `Brain.State`, never in a shared node. Keep client classes out of common code. Screen changes must pass server-side validation, including changes sent by older clients.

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

Keep contributions focused. Include the game, loader and API versions with a bug report, plus a minimal reproduction and a screenshot of the relevant tree. Remove personal data from logs before sharing.
