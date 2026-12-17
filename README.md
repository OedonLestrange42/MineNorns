# MineNorns

[![Watch Westworld in Minecraft on YouTube — Dolores in the Sweetwater stable](docs/westworld.jpg)](https://youtu.be/O9JMS9IV6xA)

Build a cast of characters in Minecraft Java Edition. Give a shopkeeper a daily route, teach a guide to greet nearby players, or send someone away from home when it rains. Use the **Tree** tab to connect conditions and actions in the game.

[简体中文玩家指南](docs/zh_cn.md) · [Contributing and API](CONTRIBUTING.md) · [MIT license](LICENSE)

**[Watch Westworld in Minecraft on YouTube](https://youtu.be/O9JMS9IV6xA)** — See Sweetwater through Teddy’s eyes in a short film made with MineNorns.

## Install

Use Minecraft **26.3**, Fabric Loader **0.20.1**, Fabric API **0.169.0+26.3** and Java **25**. Copy `minenorns-0.1.0.jar` into that profile’s `mods` directory and restart the game. On a dedicated server, install the mod and Fabric API on both the server and clients. Axiom is optional.

## Make your first NPC

1. Stand on level ground and press **N** or run `/minenorns`. The first visit opens a new character. Later, choose **+ New** from the roster.
2. Pick a name, a gender label and a skin. The model preview rotates when dragged. Check the home coordinates. **Here** copies the block at your feet.
3. Select **Tree → Use example → Create**. The example adds a greeting if Dialogue is empty. Stay within eight blocks to hear it. Open **Tree** again to see the running node in gold.
4. **Right-click** to hear the next dialogue line. **Shift + right-click** opens that character’s editor. **Ctrl + S** saves every tab.

The single-player host and server operators with game master permissions can edit. Everyone can talk to an NPC. Rebind **Open MineNorns** under Controls if another mod uses N.

## Give a character a routine

| Tab | What you can change |
| --- | --- |
| Profile | **Save** changes the profile. **Save & move** also moves the NPC to home immediately. Set **Dead** and save to remove the actor while keeping its settings. Set **Alive** and save to revive it at home. **Delete** permanently removes the profile after confirmation. |
| Route | Choose **Determined** and add stops. Each time is a departure tick from dawn. Try a market at 1000, a river at 6000 and home at 12000. The editor sorts the stops on save. Before the first stop each day the target is home. |
| Dialogue | Add, reorder or remove up to 16 lines. Right-clicks cycle through them. A tree can speak any line by its one-based number. |
| Event | Enable one trip per day for a determined NPC. Set the earliest tick, optional player radius, weather, destination and stay duration. |
| Tree | Use a visual example, start from scratch or reset to the built-in behavior. The active node updates while viewing a saved tree. Unsaved changes stay local. |

**Free** characters wander close to home. Their normal wandering radius is the smaller of their tolerance or 14 blocks. Rain and rest periods narrow that range. Before wandering, they check the path as well as the destination. A stranded wanderer tries walking home first. After 200 ticks without progress it may use a safe landing near home. Explicit walks and rides can take a character farther away. Add a return leg when you author one.

**Determined** characters follow their plan. A legal journey can take them far from home. The game checks their distance from the current leg, how far they have backtracked, and whether they have stopped making progress for 200 ticks. A correction cancels navigation, clears the running tree and restores the current scheduled stop. The game checks for a safe landing next to the stop or back at home if the exact point is blocked.

### Give a host time to notice the town

Leave a **Wait** of 80–160 ticks at an ordinary stop. A host can look up from a barrel, check a horse, greet a neighbour with a nod or watch a visitor pass. The other host may nod back. Put a trade such as “bartender”, “rancher” or “deputy” in the name or backstory to influence these choices. These gestures leave blocks and inventories alone. Speech, explicit gestures and travel take priority. Custom expressions and hat or hair details use the matching Westworld skin files. Generic skins keep their own faces.

To build a daily loop, put a **Priority** node at the root. Put conversations first. Below them, use a Sequence with **At or after**, **Before**, **Cooldown**, **Walk to** and **Wait**. Put a normal patrol last. The priority node checks the earlier branches again while a patrol runs. An ordinary Selector remembers its running child. Time windows use the world clock, so a world with daylight progression disabled stays in its current window.

For a handoff, place **Listen** after a spoken line and add a **Heard chat** branch above it. Address a character by name or a unique word from their name, such as “Sheriff”. An empty Heard chat condition responds to the addressee. Explicit phrases can also cue another character nearby. With Jev offline, replies use the authored lines and favour matching words while avoiding immediate repeats.

For repeatable rides, walk to the hitch before mounting, ride back to the same fence, then dismount. A horse previously tied there can be tied again. Hosts leave player-owned horses and leads held by players alone.

A day starts at tick 0. Noon is 6000, dusk is 12000 and midnight is 18000. The clock rolls to the next day at 24000. At normal speed, 20 ticks take one second.

### Try a conditional excursion

Give a determined character an accessible home. Set **Event on**, **Earliest tick** to 0, **Player radius** to 8, **Any weather**, **Stay** to 200 and a destination ten blocks away. Save and approach. Once all conditions pass together, the NPC returns to home, walks to the destination, waits ten seconds and rejoins the current schedule. Leaving the radius does not cancel a trip. A radius of 0 disables the proximity check. Enabling **Rain only** adds a weather requirement.

Unlocking consumes that day’s trip, even if a correction interrupts it. Saving, reloading and reviving preserve the consumed day. Changing the plan restarts its behavior tree.

## Build a tree without code

![A greeting tree with a running Wait node](docs/tree.png)

Select **+ New tree** to start with a Sequence. Choose **Walk to**, enter a nearby point, then add **+ Sibling → Wait** for 60 ticks. Add **Go home**, followed by another **Wait** for 100 ticks. Save to watch the character patrol.

Click a node to edit it. **+ Child** appends inside the selected branch. **+ Sibling** inserts after it. The inspector arrows move a whole branch, and its type button changes the node. Scroll long trees with the wheel or canvas arrows. Click **Live** to jump to the running action. **Reset** restores the built-in behavior after saving.

| Nodes | What they do |
| --- | --- |
| Selector, Sequence | A selector tries alternatives in order until one succeeds. A sequence runs each step until one fails. Both remember the running child. |
| Player near, Raining, At or after, Before | Test conditions when the branch reaches them. The time tests use the daily clock. |
| Walk to, Go home | Use the mob pathfinder. Reaching the target block or an adjacent block completes the step. |
| Wait, Wander | Wait in place or wander for a duration. Wander requires Free mode. |
| Say line | Speak a numbered line to players within 16 blocks. A missing line fails the node. Speech has a 40-tick cooldown. |
| Routine | Run one decision of the built-in schedule or free wandering, then reconsider the tree. |

A custom tree runs repeatedly. The built-in routine runs when the tree is empty or fails. Put **Routine** last in a Selector to make that fallback visible. Determined corrections and unlocked events take priority over custom behavior. A tree can contain 48 nodes, with five levels below the root.

* **Scene & physical action nodes:** trees can also check **Heard chat** (`heard`) and **Player has item** (`player_item`), equip or toss items with **Hold item** (`hold`) and **Toss item** (`drop`, e.g. `minecraft:iron_nugget|Tin Can`), perform **Emote** (`swing`, `face`, `crouch`, `stand`, `approach`), and **Mount horse** / **Dismount** (`mount` / `dismount`) to ride along roads.

## Jev: hosts with a mind

MineNorns can connect every Norn to a shared local **Jev** decision server (`jev-server/`), powered by `Jev-Style-Qwen3.5-2B-Decision` (GGUF via `llama.cpp` on Windows/Linux, or MLX on Apple Silicon). Jev never generates unscripted text—it scores your authored options and feelings in a single pass, so characters feel alive while staying bound to their loop.

* **Start the Jev server:** run `powershell -ExecutionPolicy Bypass -File jev-server\setup.ps1` once to download `llama-server` and the Q8_0 GGUF model (~2 GB), then start it before launching Minecraft with `powershell -ExecutionPolicy Bypass -File jev-server\start.ps1`. Check connectivity in-game with `/minenorns jev`.
* **Config:** `config/minenorns-jev.json` is created on first launch (`enabled`, `url`, `timeoutMs`, `maxInFlight`, `hearingRadius`). When Jev is disabled or offline, every node and interaction falls back to deterministic rules cleanly.
* **Three Jev tree nodes:**
  * **Choose (Jev):** picks among its child branches based on the current state, optional question, and custom child option labels; **Whim %** blends occasional spontaneous picks with the top choice. Falls back to Selector order when offline.
  * **Sense (Jev):** checks a free-text feeling or situation (e.g., `"The player seems friendly"`) against a **Certainty %** threshold. Fails when offline.
  * **Reply (Jev):** picks the best-fitting line from the NPC’s Dialogue list (or `"Say nothing"`). Fails when offline.
* **Talking and reactions:** type in normal chat within `hearingRadius` (address an NPC by name, or stand within 6 blocks), **right-click** to converse, or hit a Norn. Add a short **Backstory** in the **Dialogue** tab so Jev knows who the character is.
* **Inside the loop:** each Norn remembers up to 8 recent events, and **wipes its memory every dawn** (day rollover). Determined Norns stay on their loop: death, drift corrections, and unlocked excursions always override Jev impulses, and a distracted determined Norn snaps back to its route once it strays past half its drift tolerance. Operators can also say `"freeze all motor functions"` or `"bring yourself back online"` nearby.
* **Language note:** the v1 Jev decision weights are trained on English tasks; keep backstories, node questions, `Sense` feelings, and dialogue lines in English for best results.

## Skins and world limits

* Cycle through **steve**, **alex**, **ari**, **efe**, **kai**, **makena**, **noor**, **sunny**, and **zuri**, or enter `@Name` for someone currently online. Gender is an independent profile label.
* For your own player-format PNG, put it in an enabled resource pack under `assets/mypack/textures/entity/iris.png` and enter `mypack:textures/entity/iris.png`. Include `/slim/` in the texture path for slim arms. Share the pack with other players. A missing skin falls back to Steve.
* The roster holds 32 profiles per dimension and a route holds 32 stops. Unloaded NPCs remain on the roster. Movement and AI run in ticking chunks. Keep stops on walkable terrain, at least two blocks apart. MineNorns never force-loads a distant destination. Use **Save & move** with a loaded, clear home to recover an inaccessible NPC.
* The dashboard leaves the world running. **Refresh** on the roster fetches current positions. If another operator has changed an NPC since you opened the editor, the server rejects the stale edit.

## Build from source

Use a Java 25 JDK. Run `./gradlew build` on Linux or macOS, or `.\gradlew.bat build` in Windows PowerShell. This runs the tests and builds the mod under `build/libs/`. Use the jar without the `-sources` suffix. Start an isolated development client with `./gradlew runClient`.

MineNorns is an independent community mod. Minecraft and its assets belong to their respective owners.
